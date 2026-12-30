#!/usr/bin/env python3
from __future__ import annotations

import argparse
import sys
from pathlib import Path

HOOKS_DIR = Path(__file__).resolve().parent
if str(HOOKS_DIR) not in sys.path:
    sys.path.insert(0, str(HOOKS_DIR))

from checks import ALL_RULE_NAMES, ALL_RULES, RULES_BY_NAME
from checks.code_rules import (
    CODE_RULE_DICT,
    EXCLUDE_PREFIXES as CODE_EXCLUDE_PREFIXES,
    TARGET_SUFFIX as KT_SUFFIX,
    check_code_files,
    is_general_code_path,
)
from checks.dir_rules import DIR_RULE_NAMES, check_directory_layout
from checks.strings_rules import (
    APP_MAIN_RES_DIR,
    APPLE_STRINGS_ALIGNMENT_RULE,
    LANGUAGE_UI_RULE,
    STRINGS_PATTERN,
    THEME_SETTINGS_PATH,
    VERBOSE_UI_RULE,
    check_apple_strings_group,
    check_res_dir,
    check_ui_language_registration,
    discover_apple_strings_group_files,
    discover_locale_files,
    get_effective_locales,
    is_apple_strings_path,
    parse_apple_strings_group,
    reports_to_check_result,
)
from checks.tokens_rules import (
    EXCLUDE_PREFIXES as TOKEN_EXCLUDE_PREFIXES,
    TARGET_SUFFIXES as TOKEN_SUFFIXES,
    check_token_limits,
    format_splitting_recipes,
    is_excluded_prefix as is_token_excluded_prefix,
)
from core.git import (
    collect_repo_tree_state,
    get_all_tracked_files,
    get_repo_root,
    get_staged_content,
    get_staged_contents,
    get_staged_line_candidates,
    get_staged_size,
    get_untracked_files,
    get_worktree_line_candidates,
    git_exec,
    parse_name_status,
    path_in_scope,
)
from core.models import Category, CheckResult, Finding, Severity
from core.reporter import print_findings, print_rules_catalog, print_stat


def resolve_active_rules(
    category_filters: list[str] | None,
    rule_filters: list[str] | None,
) -> set[str]:
    active_rules = set(ALL_RULE_NAMES)

    if category_filters:
        cats = {c.strip().lower() for cf in category_filters for c in cf.split(",") if c.strip()}
        active_rules = {
            r.name for r in ALL_RULES if r.category.value.lower() in cats
        }

    if rule_filters:
        specific = {rf.strip() for item in rule_filters for rf in item.split(",") if rf.strip()}
        active_rules = active_rules & specific

    return active_rules


def run_checks(
    root: str,
    active_rules: set[str],
    mode: str,
    scope: list[str],
) -> CheckResult:
    all_findings: list[Finding] = []
    total_ignored = 0
    scanned_count = 0
    notices: list[str] = []

    need_code = any(r in CODE_RULE_DICT for r in active_rules)
    need_tokens = "file-token-limit" in active_rules
    need_dir = any(r in DIR_RULE_NAMES for r in active_rules)
    need_strings = any(
        r in ("strings-alignment", "verbose-ui", "language-ui-registration")
        for r in active_rules
    )
    need_apple_strings = any(
        r in (APPLE_STRINGS_ALIGNMENT_RULE.name, VERBOSE_UI_RULE.name)
        for r in active_rules
    )

    if need_code or need_tokens:
        if mode == "all":
            all_code_files = (
                get_all_tracked_files(
                    root,
                    target_suffix=None,
                    exclude_prefixes=CODE_EXCLUDE_PREFIXES,
                    scope=scope,
                    path_filter=is_general_code_path,
                )
                if need_code
                else []
            )
            all_token_files = (
                [p for p in all_code_files if p.endswith(TOKEN_SUFFIXES)]
                if need_code
                else get_all_tracked_files(
                    root,
                    TOKEN_SUFFIXES,
                    TOKEN_EXCLUDE_PREFIXES,
                    scope,
                    path_filter=lambda p: p.endswith(TOKEN_SUFFIXES) and not is_token_excluded_prefix(p),
                )
            )
            scanned_count += len(all_code_files) if need_code else len(all_token_files)

            if need_code:
                files_content: dict[str, str] = {}
                candidates: dict[str, list[int]] = {}
                for p in all_code_files:
                    try:
                        content = Path(root, p).read_text(encoding="utf-8", errors="replace")
                        files_content[p] = content
                        candidates[p] = list(range(1, len(content.splitlines()) + 1))
                    except OSError:
                        continue
                code_res = check_code_files(files_content, candidates, active_rules)
                all_findings.extend(code_res.findings)
                total_ignored += code_res.ignored

            if need_tokens:
                def fs_size(p: str) -> int:
                    try:
                        return Path(root, p).stat().st_size
                    except OSError:
                        return 0

                def fs_content(p: str) -> str:
                    try:
                        with open(Path(root, p), "r", encoding="utf-8", errors="replace") as f:
                            lines = [f.readline() for _ in range(20)]
                            return "".join(lines)
                    except OSError:
                        return ""

                token_res = check_token_limits(all_token_files, fs_size, fs_content, active_rules)
                all_findings.extend(token_res.findings)
                total_ignored += token_res.ignored

        elif mode == "worktree":
            worktree_lines = (
                get_worktree_line_candidates(
                    root,
                    target_suffix=None,
                    exclude_prefixes=CODE_EXCLUDE_PREFIXES,
                    path_filter=is_general_code_path,
                )
                if need_code
                else {}
            )
            worktree_code_files = list(worktree_lines.keys())
            scanned_count += len(worktree_code_files)

            if need_code and worktree_lines:
                files_content = {}
                for p in worktree_code_files:
                    try:
                        files_content[p] = Path(root, p).read_text(encoding="utf-8", errors="replace")
                    except OSError:
                        continue
                code_res = check_code_files(files_content, worktree_lines, active_rules)
                all_findings.extend(code_res.findings)
                total_ignored += code_res.ignored

            if need_tokens:
                res = git_exec(
                    root,
                    "-c", "core.quotePath=false",
                    "diff", "HEAD", "--name-only", "--diff-filter=ACMR",
                    "--", *[f"*{s}" for s in TOKEN_SUFFIXES],
                )
                diff_paths = [
                    p.strip()
                    for p in (res.stdout.splitlines() if isinstance(res.stdout, str) else [])
                    if p.strip() and not is_token_excluded_prefix(p.strip())
                ]
                untracked_paths = get_untracked_files(
                    root,
                    TOKEN_SUFFIXES,
                    TOKEN_EXCLUDE_PREFIXES,
                    path_filter=lambda p: p.endswith(TOKEN_SUFFIXES) and not is_token_excluded_prefix(p),
                )
                candidate_paths = sorted(set(diff_paths) | set(untracked_paths))

                def wt_size(p: str) -> int:
                    try:
                        return Path(root, p).stat().st_size
                    except OSError:
                        return 0

                def wt_content(p: str) -> str:
                    try:
                        with open(Path(root, p), "r", encoding="utf-8", errors="replace") as f:
                            lines = [f.readline() for _ in range(20)]
                            return "".join(lines)
                    except OSError:
                        return ""

                token_res = check_token_limits(candidate_paths, wt_size, wt_content, active_rules)
                all_findings.extend(token_res.findings)
                total_ignored += token_res.ignored

        else:
            staged_lines = (
                get_staged_line_candidates(
                    root,
                    target_suffix=None,
                    exclude_prefixes=CODE_EXCLUDE_PREFIXES,
                    path_filter=is_general_code_path,
                )
                if need_code
                else {}
            )
            staged_code_files = list(staged_lines.keys())
            scanned_count += len(staged_code_files)

            if need_code and staged_lines:
                files_content = get_staged_contents(root, staged_code_files)
                code_res = check_code_files(files_content, staged_lines, active_rules)
                all_findings.extend(code_res.findings)
                total_ignored += code_res.ignored

            if need_tokens:
                res = git_exec(
                    root,
                    "-c", "core.quotePath=false",
                    "diff", "--cached", "--name-only", "--diff-filter=ACMR",
                    "--", *[f"*{s}" for s in TOKEN_SUFFIXES],
                )
                candidate_paths = [
                    p.strip()
                    for p in (res.stdout.splitlines() if isinstance(res.stdout, str) else [])
                    if p.strip() and not is_token_excluded_prefix(p.strip())
                ]

                def stg_size(p: str) -> int:
                    return get_staged_size(root, p)

                def stg_content(p: str) -> str:
                    content = get_staged_content(root, p)
                    if content is None:
                        return ""
                    return "\n".join(content.splitlines()[:20])

                token_res = check_token_limits(candidate_paths, stg_size, stg_content, active_rules)
                all_findings.extend(token_res.findings)
                total_ignored += token_res.ignored

    if need_strings:
        res_dirs: set[str] = set()
        new_lang_files: list[str] = []
        staged_contents_map: dict[str, str] = {}

        if mode == "all":
            for p in Path(root).glob("**/res/values/strings.xml"):
                try:
                    rel = p.relative_to(Path(root)).as_posix()
                    if not path_in_scope(rel, scope):
                        continue
                    m = STRINGS_PATTERN.match(rel)
                    if m:
                        res_dirs.add(m.group(1))
                except ValueError:
                    pass

            def content_provider(rel_path: str) -> str | None:
                p = Path(root, rel_path)
                if not p.is_file():
                    return None
                try:
                    return p.read_text(encoding="utf-8", errors="replace")
                except OSError:
                    return None

        elif mode == "worktree":
            staged_diff = git_exec(
                root, "-c", "core.quotePath=false", "diff", "--cached", "--name-status", "-z"
            ).stdout
            unstaged_diff = git_exec(
                root, "-c", "core.quotePath=false", "diff", "--name-status", "-z"
            ).stdout
            untracked_out = git_exec(
                root, "-c", "core.quotePath=false", "ls-files", "--others", "--exclude-standard", "-z"
            ).stdout

            entries = parse_name_status(staged_diff) + parse_name_status(unstaged_diff)
            for p in (untracked_out.split("\0") if isinstance(untracked_out, str) else []):
                if p:
                    entries.append(("A", p))

            for status, path in entries:
                m = STRINGS_PATTERN.match(path)
                if not m:
                    continue
                res_dirs.add(m.group(1))
                if status.startswith("A"):
                    new_lang_files.append(path)

            def content_provider(rel_path: str) -> str | None:
                p = Path(root, rel_path)
                if not p.is_file():
                    return None
                try:
                    return p.read_text(encoding="utf-8", errors="replace")
                except OSError:
                    return None

        else:
            raw_diff = git_exec(
                root, "-c", "core.quotePath=false", "diff", "--cached", "--name-status", "-z"
            ).stdout
            entries = parse_name_status(raw_diff)

            for status, path in entries:
                m = STRINGS_PATTERN.match(path)
                if not m:
                    continue
                res_dirs.add(m.group(1))
                if status.startswith("A"):
                    new_lang_files.append(path)
                if not status.startswith("D"):
                    content = get_staged_content(root, path)
                    if content is not None:
                        staged_contents_map[path] = content

            def content_provider(rel_path: str) -> str | None:
                if rel_path in staged_contents_map:
                    return staged_contents_map[rel_path]
                p = Path(root, rel_path)
                if not p.is_file():
                    return None
                try:
                    return p.read_text(encoding="utf-8", errors="replace")
                except OSError:
                    return None

        ui_findings: list[Finding] = []
        is_theme_settings_touched = False
        if mode in ("worktree", "staged"):
            is_theme_settings_touched = any(
                path == THEME_SETTINGS_PATH or path.endswith("ThemeSettingsContent.kt")
                for _, path in entries
            )

        reports = []
        for r_dir in sorted(res_dirs):
            extra = set(staged_contents_map.keys()) if staged_contents_map else None
            rep = check_res_dir(root, r_dir, content_provider, extra)
            if rep:
                reports.append(rep)

        extra_staged_keys = set(staged_contents_map.keys()) if staged_contents_map else None
        effective_app_locales, new_discovered_locales = get_effective_locales(
            root, APP_MAIN_RES_DIR, extra_staged_keys
        )

        if active_rules is None or LANGUAGE_UI_RULE.name in active_rules:
            should_check_ui = (
                mode == "all"
                or APP_MAIN_RES_DIR in res_dirs
                or is_theme_settings_touched
                or bool(new_lang_files)
            )
            if should_check_ui:
                app_locales_map = discover_locale_files(
                    root, APP_MAIN_RES_DIR, extra_staged_keys
                )
                app_res_locales = {f"values{s}" for s in app_locales_map.keys()}
                combined_locales = app_res_locales | effective_app_locales
                ui_findings = check_ui_language_registration(
                    app_res_locales=combined_locales,
                    content_provider=content_provider,
                    theme_settings_path=THEME_SETTINGS_PATH,
                    app_res_dir=APP_MAIN_RES_DIR,
                )

        strings_res = reports_to_check_result(
            reports,
            new_lang_files,
            active_rules,
            new_locales=new_discovered_locales,
            extra_findings=ui_findings,
        )
        all_findings.extend(strings_res.findings)
        total_ignored += strings_res.ignored
        scanned_count += strings_res.scanned_count
        if strings_res.notices:
            notices.extend(strings_res.notices)

    if need_apple_strings:
        apple_groups: set[tuple[str, str]] = set()
        staged_apple_contents: dict[str, str] = {}
        apple_read_errors: dict[str, str] = {}
        deleted_apple_paths: set[str] = set()

        def _read_apple_fs(rel_path: str) -> str | None:
            file_path = Path(root, rel_path)
            if not file_path.is_file():
                return None
            try:
                return file_path.read_text(encoding="utf-8", errors="strict")
            except UnicodeDecodeError as e:
                apple_read_errors[rel_path] = f"UTF-8 解码失败: {e}"
                return None
            except OSError as e:
                apple_read_errors[rel_path] = f"无法读取文件: {e}"
                return None

        if mode == "all":
            tracked_apple = get_all_tracked_files(
                root,
                target_suffix=".strings",
                exclude_prefixes=(),
                scope=scope,
                path_filter=is_apple_strings_path,
            )
            for p in tracked_apple:
                info = parse_apple_strings_group(p)
                if info:
                    apple_groups.add((info[0], info[2]))

            def apple_content_provider(rel_path: str) -> str | None:
                return _read_apple_fs(rel_path)

        elif mode == "worktree":
            staged_diff = git_exec(
                root, "-c", "core.quotePath=false", "diff", "--cached", "--name-status", "-z"
            ).stdout
            unstaged_diff = git_exec(
                root, "-c", "core.quotePath=false", "diff", "--name-status", "-z"
            ).stdout
            untracked_out = git_exec(
                root, "-c", "core.quotePath=false", "ls-files", "--others", "--exclude-standard", "-z"
            ).stdout
            entries = parse_name_status(staged_diff) + parse_name_status(unstaged_diff)
            for p in (untracked_out.split("\0") if isinstance(untracked_out, str) else []):
                if p:
                    entries.append(("A", p))
            for _status, path in entries:
                info = parse_apple_strings_group(path)
                if info:
                    apple_groups.add((info[0], info[2]))

            def apple_content_provider(rel_path: str) -> str | None:
                return _read_apple_fs(rel_path)

        else:
            raw_diff = git_exec(
                root, "-c", "core.quotePath=false", "diff", "--cached", "--name-status", "-z"
            ).stdout
            entries = parse_name_status(raw_diff)
            for status, path in entries:
                info = parse_apple_strings_group(path)
                if not info:
                    continue
                apple_groups.add((info[0], info[2]))
                if status.startswith("D"):
                    deleted_apple_paths.add(path)
                    staged_apple_contents.pop(path, None)
                    apple_read_errors.pop(path, None)
                else:
                    deleted_apple_paths.discard(path)
                    raw = git_exec(root, "show", f":{path}", text=False)
                    if raw.returncode == 0 and isinstance(raw.stdout, bytes):
                        try:
                            staged_apple_contents[path] = raw.stdout.decode("utf-8")
                        except UnicodeDecodeError as e:
                            apple_read_errors[path] = f"UTF-8 解码失败: {e}"

            def apple_content_provider(rel_path: str) -> str | None:
                if rel_path in staged_apple_contents:
                    return staged_apple_contents[rel_path]
                if rel_path in deleted_apple_paths or rel_path in apple_read_errors:
                    return None
                return _read_apple_fs(rel_path)

        extra_apple_paths = (
            set(staged_apple_contents.keys()) | set(apple_read_errors.keys())
            if mode == "staged"
            else None
        )
        for parent_dir, table_name in sorted(apple_groups):
            locale_files = discover_apple_strings_group_files(
                root,
                parent_dir,
                table_name,
                extra_paths=extra_apple_paths,
                deleted_paths=deleted_apple_paths if mode == "staged" else None,
            )
            scanned_count += len(locale_files)
            all_findings.extend(
                check_apple_strings_group(
                    parent_dir,
                    table_name,
                    locale_files,
                    apple_content_provider,
                    active_rules=active_rules,
                    read_errors=apple_read_errors,
                )
            )

    if need_dir:
        all_paths, added_paths = collect_repo_tree_state(root, mode)
        dir_res = check_directory_layout(
            all_paths,
            added_paths=added_paths,
            active_rules=active_rules,
            scope=scope if mode == "all" else None,
        )
        all_findings.extend(dir_res.findings)
        if not (need_code or need_tokens or need_strings or need_apple_strings):
            scanned_count += dir_res.scanned_count

    return CheckResult(
        findings=all_findings,
        ignored=total_ignored,
        scanned_count=scanned_count,
        notices=notices,
    )


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        prog="cli.py",
        description="githooks 统一代码与规范检查器。",
    )
    parser.add_argument(
        "--all", action="store_true",
        help="全量扫描工作区（可跟路径参数限定模块）。",
    )
    parser.add_argument(
        "--staged", action="store_true",
        help="仅检查暂存区增量变动（git pre-commit 钩子使用）。",
    )
    parser.add_argument(
        "--worktree", action="store_true",
        help="检查工作区变动（含未暂存与已暂存，默认行为）。",
    )
    parser.add_argument(
        "--category", "-c", action="append", dest="categories",
        help="按领域分类过滤规则 (safety, ui, hygiene, i18n, architecture，支持逗号分隔)。",
    )
    parser.add_argument(
        "--rule", "-r", action="append", dest="rules",
        help="按具体规则名过滤（支持逗号分隔）。",
    )
    parser.add_argument(
        "--stat", action="store_true",
        help="输出按模块统计的动态列宽大盘表格。",
    )
    parser.add_argument(
        "--list-rules", action="store_true",
        help="列出所有受支持的规则分类目录字典。",
    )
    parser.add_argument("scope", nargs="*", help="限定的模块或路径前缀。")

    args = parser.parse_args(argv)

    if args.list_rules:
        return print_rules_catalog(ALL_RULES)

    root = get_repo_root()
    if not root:
        print("githooks: 不在 git 仓库内", file=sys.stderr)
        return 0

    mode = "all" if args.all else ("staged" if args.staged else "worktree")
    active_rules = resolve_active_rules(args.categories, args.rules)

    result = run_checks(root, active_rules, mode, args.scope)

    if args.stat:
        evaluated = tuple(r for r in ALL_RULE_NAMES if r in active_rules)
        return print_stat(result.findings, result.scanned_count, evaluated)

    exit_code = print_findings(result.findings, result.ignored, notices=result.notices)

    token_violations = [f for f in result.findings if f.rule == "file-token-limit"]
    if token_violations:
        print()
        print(format_splitting_recipes([]))

    return exit_code


if __name__ == "__main__":
    sys.exit(main())
