from __future__ import annotations

import re
import subprocess
from collections import defaultdict
from pathlib import Path
from typing import Callable


def git_exec(
    root: str, *args: str, text: bool = True
) -> subprocess.CompletedProcess[str] | subprocess.CompletedProcess[bytes]:
    return subprocess.run(
        ["git", "-C", root, *args],
        text=text,
        capture_output=True,
        check=False,
    )


def get_repo_root(cwd: str | Path | None = None) -> str:
    working_dir = str(cwd or Path.cwd())
    proc = subprocess.run(
        ["git", "-C", working_dir, "rev-parse", "--show-toplevel"],
        text=True,
        capture_output=True,
        check=False,
    )
    return proc.stdout.strip()


DEFAULT_EXCLUDE_PREFIXES = (
    "libs/libterm/",
    "libs/shizuku/",
)


def path_in_scope(
    path: str,
    scope: list[str] | tuple[str, ...] | None,
    allow_ancestor: bool = False,
) -> bool:
    if not scope:
        return True
    normalized = path.replace("\\", "/").rstrip("/")
    for raw in scope:
        entry = raw.replace("\\", "/").rstrip("/")
        if not entry:
            continue
        if normalized == entry or normalized.startswith(f"{entry}/"):
            return True
        if allow_ancestor and entry.startswith(f"{normalized}/"):
            return True
    return False


def _matches_path(
    path: str,
    target_suffix: str | tuple[str, ...] | None,
    exclude_prefixes: tuple[str, ...],
    path_filter: Callable[[str], bool] | None = None,
) -> bool:
    if any(path.startswith(p) for p in exclude_prefixes):
        return False
    if path_filter is not None:
        return path_filter(path)
    if target_suffix:
        return path.endswith(target_suffix)
    return True


def parse_diff_added_lines(
    diff_text: str,
    target_suffix: str | tuple[str, ...] | None = ".kt",
    exclude_prefixes: tuple[str, ...] = DEFAULT_EXCLUDE_PREFIXES,
    path_filter: Callable[[str], bool] | None = None,
) -> dict[str, list[int]]:
    candidates: dict[str, list[int]] = defaultdict(list)
    path = None
    lineno = 0

    for line in diff_text.splitlines():
        if line.startswith("+++ b/"):
            path = line[6:]
        elif line.startswith("@@"):
            m = re.search(r"\+(\d+)", line)
            lineno = int(m.group(1)) if m else 0
        elif line.startswith("+") and not line.startswith("+++"):
            if path and _matches_path(path, target_suffix, exclude_prefixes, path_filter):
                candidates[path].append(lineno)
            lineno += 1
        elif line.startswith(" "):
            lineno += 1

    return dict(candidates)


def get_staged_line_candidates(
    root: str,
    target_suffix: str | tuple[str, ...] | None = ".kt",
    exclude_prefixes: tuple[str, ...] = DEFAULT_EXCLUDE_PREFIXES,
    path_filter: Callable[[str], bool] | None = None,
) -> dict[str, list[int]]:
    diff_args = [
        "-c",
        "core.quotePath=false",
        "diff",
        "--cached",
        "-U0",
        "--diff-filter=ACMR",
    ]
    if path_filter is None and isinstance(target_suffix, str) and target_suffix:
        diff_args.extend(["--", f"*{target_suffix}"])
    res = git_exec(root, *diff_args)
    if res.returncode != 0 or not isinstance(res.stdout, str):
        return {}
    return parse_diff_added_lines(res.stdout, target_suffix, exclude_prefixes, path_filter)


def get_untracked_files(
    root: str,
    target_suffix: str | tuple[str, ...] | None = ".kt",
    exclude_prefixes: tuple[str, ...] = DEFAULT_EXCLUDE_PREFIXES,
    scope: list[str] | None = None,
    path_filter: Callable[[str], bool] | None = None,
) -> list[str]:
    res = git_exec(
        root,
        "-c",
        "core.quotePath=false",
        "ls-files",
        "--others",
        "--exclude-standard",
        "-z",
    )
    if res.returncode != 0 or not isinstance(res.stdout, str):
        return []

    paths: list[str] = []
    for p in res.stdout.split("\0"):
        if not p:
            continue
        if not _matches_path(p, target_suffix, exclude_prefixes, path_filter):
            continue
        if not path_in_scope(p, scope):
            continue
        paths.append(p)
    return paths


def get_worktree_line_candidates(
    root: str,
    target_suffix: str | tuple[str, ...] | None = ".kt",
    exclude_prefixes: tuple[str, ...] = DEFAULT_EXCLUDE_PREFIXES,
    path_filter: Callable[[str], bool] | None = None,
) -> dict[str, list[int]]:
    candidates: dict[str, list[int]] = {}
    diff_args = [
        "-c",
        "core.quotePath=false",
        "diff",
        "HEAD",
        "-U0",
        "--diff-filter=ACMR",
    ]
    if path_filter is None and isinstance(target_suffix, str) and target_suffix:
        diff_args.extend(["--", f"*{target_suffix}"])
    res = git_exec(root, *diff_args)
    if res.returncode == 0 and isinstance(res.stdout, str):
        candidates = parse_diff_added_lines(res.stdout, target_suffix, exclude_prefixes, path_filter)

    for rel_path in get_untracked_files(root, target_suffix, exclude_prefixes, path_filter=path_filter):
        full_path = Path(root, rel_path)
        if not full_path.is_file():
            continue
        try:
            line_count = len(full_path.read_text(encoding="utf-8", errors="replace").splitlines())
        except OSError:
            continue
        if line_count > 0:
            candidates[rel_path] = list(range(1, line_count + 1))

    return candidates


def get_staged_content(root: str, path: str) -> str | None:
    res = git_exec(root, "show", f":{path}")
    if res.returncode == 0 and isinstance(res.stdout, str):
        return res.stdout
    return None


def get_staged_contents(root: str, paths: list[str]) -> dict[str, str]:
    files: dict[str, str] = {}
    for p in paths:
        content = get_staged_content(root, p)
        if content is not None:
            files[p] = content
    return files


def get_staged_size(root: str, path: str) -> int:
    res = git_exec(root, "cat-file", "-s", f":{path}")
    if res.returncode == 0 and isinstance(res.stdout, str) and res.stdout.strip().isdigit():
        return int(res.stdout.strip())
    return 0


def get_all_tracked_files(
    root: str,
    target_suffix: str | tuple[str, ...] | None = ".kt",
    exclude_prefixes: tuple[str, ...] = DEFAULT_EXCLUDE_PREFIXES,
    scope: list[str] | None = None,
    path_filter: Callable[[str], bool] | None = None,
) -> list[str]:
    ls_args = ["-c", "core.quotePath=false", "ls-files", "-z"]
    if path_filter is None and isinstance(target_suffix, str) and target_suffix:
        ls_args.append(f"*{target_suffix}")
    res = git_exec(root, *ls_args)
    if res.returncode != 0 or not isinstance(res.stdout, str):
        return []

    paths: list[str] = []
    for p in res.stdout.split("\0"):
        if not p:
            continue
        if not _matches_path(p, target_suffix, exclude_prefixes, path_filter):
            continue
        if not path_in_scope(p, scope):
            continue
        paths.append(p)
    return paths


def parse_name_status(data: bytes | str) -> list[tuple[str, str]]:
    if isinstance(data, bytes):
        raw_parts = [p.decode("utf-8", errors="replace") for p in data.split(b"\x00") if p]
    else:
        raw_parts = [p for p in data.split("\0") if p]

    results: list[tuple[str, str]] = []
    i = 0
    while i < len(raw_parts):
        status = raw_parts[i]
        if status.startswith(("R", "C")):
            new_path = raw_parts[i + 2] if i + 2 < len(raw_parts) else ""
            results.append((status, new_path))
            i += 3
        else:
            path = raw_parts[i + 1] if i + 1 < len(raw_parts) else ""
            results.append((status, path))
            i += 2
    return results


def collect_repo_tree_state(root: str, mode: str) -> tuple[list[str], set[str] | None]:
    def _split_z(output: str | bytes | None) -> set[str]:
        if not isinstance(output, str):
            return set()
        return {p for p in output.split("\0") if p}

    if mode == "all":
        res = git_exec(
            root,
            "-c",
            "core.quotePath=false",
            "ls-files",
            "--cached",
            "--others",
            "--exclude-standard",
            "-z",
        )
        deleted = _split_z(
            git_exec(root, "-c", "core.quotePath=false", "ls-files", "--deleted", "-z").stdout
        )
        paths = sorted(_split_z(res.stdout) - deleted)
        return paths, None

    if mode == "worktree":
        all_paths = _split_z(
            git_exec(
                root,
                "-c",
                "core.quotePath=false",
                "ls-files",
                "--cached",
                "--others",
                "--exclude-standard",
                "-z",
            ).stdout
        )
        deleted = _split_z(
            git_exec(root, "-c", "core.quotePath=false", "ls-files", "--deleted", "-z").stdout
        )
        added: set[str] = set()
        for diff_args in (
            ("diff", "--cached", "--name-only", "--diff-filter=AR", "-z"),
            ("diff", "--name-only", "--diff-filter=AR", "-z"),
            ("ls-files", "--others", "--exclude-standard", "-z"),
        ):
            added |= _split_z(
                git_exec(root, "-c", "core.quotePath=false", *diff_args).stdout
            )
        return sorted(all_paths - deleted), added

    idx_paths = sorted(
        _split_z(
            git_exec(root, "-c", "core.quotePath=false", "ls-files", "--cached", "-z").stdout
        )
    )
    added = _split_z(
        git_exec(
            root,
            "-c",
            "core.quotePath=false",
            "diff",
            "--cached",
            "--name-only",
            "--diff-filter=AR",
            "-z",
        ).stdout
    )
    return idx_paths, added
