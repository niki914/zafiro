from __future__ import annotations

import re
import xml.etree.ElementTree as ET
from collections import Counter
from dataclasses import dataclass
from pathlib import Path
from typing import Callable

from core.ignore import (
    IGNORE_DIRECTIVE,
    extract_file_ignores,
    extract_line_ignores,
    is_rule_ignored,
)
from core.models import Category, CheckResult, Finding, Rule, Severity

STRINGS_PATTERN = re.compile(r"^(.*?/res)/values([^/]*)/strings\.xml$")
APP_MAIN_RES_DIR = "app/src/main/res"
THEME_SETTINGS_PATH = "app/src/main/java/com/niki914/zafiro/app/ui/content/ThemeSettingsContent.kt"

KNOWN_LOCALES = (
    "values",
    "values-en",
    "values-b+zh+Hant",
    "values-es",
    "values-ja",
    "values-ru",
    "values-ar",
    "values-fa",
)

RE_ALLOWED_PARENS = re.compile(
    r"\(\s*%\d*\$?(?:\.\d+)?(?:hh|ll|h|l|q|j|z|t|L)?[@a-zA-Z]\s*\)"
    r"|（\s*%\d*\$?(?:\.\d+)?(?:hh|ll|h|l|q|j|z|t|L)?[@a-zA-Z]\s*）"
    r"|\b[a-zA-Z_][a-zA-Z0-9_]*\([^)]*\)"
)

ALIGNMENT_RULE = Rule(
    name="strings-alignment",
    category=Category.I18N,
    severity=Severity.BLOCK,
    description="多语言资源键值集合与基准版本未对齐 (存在缺失、多余或重复键)",
    hint="请在对应语言文件中补齐缺失键，或在基准文件中标记 translatable=\"false\"",
)

VERBOSE_UI_RULE = Rule(
    name="verbose-ui",
    category=Category.UI,
    severity=Severity.WARN,
    description="中文 UI 文案包含分号或解释性括号，文案应保持专业简洁、拒绝话痨",
    hint="建议去掉多余解释括号；分号精简为短句或改用换行；确实需要时加 <!-- githooks:ignore verbose-ui --> 放行",
)

LANGUAGE_UI_RULE = Rule(
    name="language-ui-registration",
    category=Category.I18N,
    severity=Severity.BLOCK,
    description="多语言资源目录与 UI 语言选项 (ThemeSettingsContent.kt) 未保持双向同步",
    hint="请在 ThemeSettingsContent.kt 的 languageOptions() 中注册新增语言，或使用 <!-- githooks:ignore-file language-ui-registration --> 放行",
)

APPLE_STRINGS_ALIGNMENT_RULE = Rule(
    name="apple-strings-alignment",
    category=Category.I18N,
    severity=Severity.BLOCK,
    description="Apple .lproj/*.strings 存在语法错误、重复键、缺失基准/语种键、多余键、空译文或格式占位符不一致",
    hint="修复 .strings 语法与重复键，以 en.lproj 为基准补齐/清理键集合并保持 printf 格式占位符一致",
)

APPLE_STRINGS_VERBOSE_HINT = (
    "建议去掉多余解释括号；分号精简为短句或改用换行；确实需要时加 // githooks:ignore verbose-ui 放行"
)

APPLE_STRINGS_ANCHOR_LOCALE = "en"
APPLE_STRINGS_PATTERN = re.compile(r"^(?:(.*)/)?([^/]+)\.lproj/([^/]+\.strings)$")
APPLE_STRINGS_EXCLUDE_SEGMENTS = (
    "/build/",
    "/DerivedData/",
    "/SourcePackages/",
    "/.swiftpm/",
    "/.git/",
)

PRINTF_SPEC_RE = re.compile(
    r"%%"
    r"|%(?:(?P<pos>\d+)\$)?[-+#0]*(?:\d+|\*)?(?P<prec>\.(?:\d+|\*))?"
    r"(?P<len>hh|ll|h|l|q|j|z|t|L)?"
    r"(?P<conv>[@dDiIuUxXoOfFeEgGaAcCsSp])"
)


@dataclass(frozen=True)
class VerboseUiWarning:
    path: str
    key: str
    text: str
    reasons: tuple[str, ...]
    lineno: int | None = None


@dataclass(frozen=True)
class AppleStringEntry:
    key: str
    value: str
    lineno: int
    value_lineno: int
    end_lineno: int


@dataclass(frozen=True)
class ParsedAppleStrings:
    entries: tuple[AppleStringEntry, ...]
    by_key: dict[str, AppleStringEntry]
    duplicates: tuple[tuple[str, int], ...]
    errors: tuple[tuple[int, str], ...]


@dataclass(frozen=True)
class ParsedStrings:
    all_keys: frozenset[str]
    translatable_keys: frozenset[str]
    untranslatable_keys: frozenset[str]
    duplicates: tuple[str, ...]
    total_count: int


@dataclass(frozen=True)
class TargetLanguageReport:
    path: str
    locale: str
    total_count: int
    missing_keys: tuple[str, ...]
    extra_keys: tuple[str, ...]
    duplicates: tuple[str, ...]
    xml_error: str | None = None

    @property
    def has_error(self) -> bool:
        return bool(self.xml_error or self.missing_keys or self.extra_keys or self.duplicates)


@dataclass(frozen=True)
class ModuleReport:
    res_dir: str
    base_file: str | None
    base_total: int
    target_reports: list[TargetLanguageReport]
    base_error: str | None = None
    verbose_warnings: tuple[VerboseUiWarning, ...] = ()

    @property
    def has_error(self) -> bool:
        return bool(self.base_error or any(t.has_error for t in self.target_reports))


def parse_strings_xml(content: str) -> tuple[ParsedStrings | None, str | None]:
    try:
        root = ET.fromstring(content)
    except ET.ParseError as e:
        return None, str(e)

    raw_names: list[str] = []
    translatable_keys: set[str] = set()
    untranslatable_keys: set[str] = set()

    for child in root:
        if child.tag in ("string", "plurals", "string-array"):
            name = child.attrib.get("name")
            if not name:
                continue
            raw_names.append(name)
            is_trans = child.attrib.get("translatable", "true").lower() != "false"
            if is_trans:
                translatable_keys.add(name)
            else:
                untranslatable_keys.add(name)

    counts = Counter(raw_names)
    duplicates = tuple(sorted(n for n, c in counts.items() if c > 1))

    return (
        ParsedStrings(
            all_keys=frozenset(raw_names),
            translatable_keys=frozenset(translatable_keys),
            untranslatable_keys=frozenset(untranslatable_keys),
            duplicates=duplicates,
            total_count=len(raw_names),
        ),
        None,
    )


def is_key_ignored(raw_content: str, key: str) -> bool:
    pattern = (
        r"<!--[^\n]*?githooks:ignore[^\n]*?(?:all|verbose-ui)[^\n]*?-->"
        r"\s*<(?:string|plurals|string-array)[^>]*name=[\"']"
        + re.escape(key)
        + r"[\"']"
    )
    return re.search(pattern, raw_content, re.DOTALL) is not None


def _find_verbose_ui_reasons(text: str) -> tuple[str, ...]:
    reasons: list[str] = []
    if "；" in text or ";" in text:
        reasons.append("分号")

    stripped = RE_ALLOWED_PARENS.sub("", text)
    if any(p in stripped for p in ("（", "）", "(", ")")):
        reasons.append("括号")
    return tuple(reasons)


def check_verbose_ui(content: str, path: str) -> list[VerboseUiWarning]:
    m = STRINGS_PATTERN.match(path)
    if not m:
        return []
    suffix = m.group(2)
    if suffix != "" and not ("zh" in suffix):
        return []

    if re.search(r"<!--.*?githooks:ignore-file\s+(?:all|verbose-ui).*?-->", content):
        return []

    try:
        root = ET.fromstring(content)
    except ET.ParseError:
        return []

    warnings: list[VerboseUiWarning] = []
    for child in root:
        if child.tag in ("string", "plurals", "string-array"):
            key = child.attrib.get("name", "")
            if not key or is_key_ignored(content, key):
                continue

            texts: list[str] = []
            if child.tag == "string":
                if child.text:
                    texts.append(child.text)
            else:
                for item in child.findall("item"):
                    if item.text:
                        texts.append(item.text)

            for text in texts:
                reasons = _find_verbose_ui_reasons(text)
                if reasons:
                    warnings.append(
                        VerboseUiWarning(
                            path=path,
                            key=key,
                            text=text.strip().replace("\n", " "),
                            reasons=reasons,
                        )
                    )
                    break
    return warnings


def discover_locales_from_fs(root: str, res_dir: str = APP_MAIN_RES_DIR) -> set[str]:
    res_path = Path(root, res_dir)
    locales: set[str] = set()
    if res_path.is_dir():
        for p in res_path.glob("values*/strings.xml"):
            try:
                rel = p.relative_to(Path(root)).as_posix()
                m = STRINGS_PATTERN.match(rel)
                if m:
                    locales.add(f"values{m.group(2)}")
            except ValueError:
                pass
    return locales


def get_effective_locales(
    root: str | None = None,
    res_dir: str = APP_MAIN_RES_DIR,
    extra_paths: set[str] | None = None,
    base_known: tuple[str, ...] = KNOWN_LOCALES,
) -> tuple[set[str], set[str]]:
    discovered: set[str] = set()
    if root:
        discovered.update(discover_locales_from_fs(root, res_dir))
    if extra_paths:
        for p in extra_paths:
            m = STRINGS_PATTERN.match(p)
            if m and (not res_dir or m.group(1) == res_dir):
                discovered.add(f"values{m.group(2)}")
    new_locales = discovered - set(base_known)
    effective = set(base_known) | discovered
    return effective, new_locales


def parse_ui_language_options(
    content: str, path: str = THEME_SETTINGS_PATH
) -> tuple[dict[str, str] | None, str | None]:
    constants: dict[str, str] = {}
    const_matches = re.finditer(
        r'\b(?:(?:private|internal|public)\s+)?(?:const\s+)?val\s+([A-Za-z0-9_]+)(?:\s*:\s*String)?\s*=\s*"([^"]*)"',
        content,
    )
    for m in const_matches:
        constants[m.group(1)] = m.group(2)

    func_marker = "fun languageOptions"
    func_idx = content.find(func_marker)
    if func_idx == -1:
        return (
            None,
            f"在 {path} 中未匹配到 'languageOptions()' 函数声明。"
            f"若语言选项函数已更名、迁移为独立 Provider 或被重构，请同步更新 .githooks/checks/strings_rules.py 中的解析逻辑。",
        )

    body: str | None = None
    open_brace_idx = content.find("{", func_idx)
    assign_idx = content.find("=", func_idx)

    if open_brace_idx != -1 and (assign_idx == -1 or open_brace_idx < assign_idx):
        depth = 1
        start_pos = open_brace_idx + 1
        end_pos = -1
        for i in range(start_pos, len(content)):
            char = content[i]
            if char == "{":
                depth += 1
            elif char == "}":
                depth -= 1
                if depth == 0:
                    end_pos = i
                    break
        if end_pos != -1:
            body = content[start_pos:end_pos]
    elif assign_idx != -1:
        rest = content[assign_idx + 1 :]
        m = re.search(r"\n\s*(?:@Composable|fun\b|class\b|private\b|internal\b|public\b|$)", rest)
        body = rest[: m.start()] if m else rest

    if body is None:
        return (
            None,
            f"在 {path} 中无法界定 'languageOptions()' 的函数体边界。"
            f"若代码语法结构调整，请同步更新 .githooks/checks/strings_rules.py。",
        )

    options: dict[str, str] = {}
    option_matches = re.finditer(r"\bLanguageOption\s*\(([^)]+)\)", body)
    for opt in option_matches:
        args_str = opt.group(1).strip()
        tag: str | None = None
        tag_named = re.search(r'\btag\s*=\s*(?:"([^"]*)"|([A-Za-z0-9_]+))', args_str)
        if tag_named:
            if tag_named.group(1) is not None:
                tag = tag_named.group(1)
            elif tag_named.group(2) is not None:
                tag = constants.get(tag_named.group(2), tag_named.group(2))
        else:
            first_arg = args_str.split(",", 1)[0].strip()
            if first_arg.startswith('"') and first_arg.endswith('"'):
                tag = first_arg[1:-1]
            elif first_arg in constants:
                tag = constants[first_arg]
            elif first_arg:
                tag = first_arg

        label: str = ""
        label_named = re.search(
            r'\blabel\s*=\s*(?:"([^"]*)"|stringResource\([^)]+\)|([A-Za-z0-9_]+))',
            args_str,
        )
        if label_named:
            if label_named.group(1) is not None:
                label = label_named.group(1)
            elif label_named.group(2) is not None:
                label = constants.get(label_named.group(2), label_named.group(2))
            else:
                label = "res"
        else:
            parts = [p.strip() for p in args_str.split(",")]
            if len(parts) >= 2:
                second_arg = parts[1]
                if second_arg.startswith('"') and second_arg.endswith('"'):
                    label = second_arg[1:-1]
                elif second_arg in constants:
                    label = constants[second_arg]
                else:
                    label = second_arg

        if tag is not None:
            options[tag] = label

    if not options:
        return (
            None,
            f"在 {path} 的 languageOptions() 中未解析到任何有效的 LanguageOption(...) 项。"
            f"若选项构造方式或数据类型已重构，请同步更新 .githooks/checks/strings_rules.py。",
        )

    return options, None


def locale_to_tags(locale: str) -> set[str]:
    if locale == "values":
        return {"zh-CN", "zh", ""}
    suffix = locale[len("values-") :] if locale.startswith("values-") else locale
    candidates = {suffix}
    if suffix.startswith("b+"):
        clean = suffix[2:].replace("+", "-")
        candidates.add(clean)
        if clean == "zh-Hant":
            candidates.update({"zh-TW", "zh-HK"})
    elif "-r" in suffix:
        clean = suffix.replace("-r", "-")
        candidates.add(clean)
        if clean == "zh-TW":
            candidates.update({"zh-Hant", "b+zh+Hant"})
    return candidates


def tag_matches_locale(tag: str, locale: str) -> bool:
    if not tag:
        return locale == "values"
    candidates = locale_to_tags(locale)
    if tag in candidates:
        return True
    tag_clean = tag.lower().replace("_", "-")
    for c in candidates:
        c_clean = c.lower().replace("_", "-")
        if c_clean == tag_clean:
            return True
        if tag_clean.startswith("zh-tw") and "zh-hant" in c_clean:
            return True
        if tag_clean.startswith("zh-hant") and "zh-tw" in c_clean:
            return True
    return False


def check_ui_language_registration(
    app_res_locales: set[str],
    content_provider: Callable[[str], str | None],
    theme_settings_path: str = THEME_SETTINGS_PATH,
    app_res_dir: str = APP_MAIN_RES_DIR,
) -> list[Finding]:
    findings: list[Finding] = []
    content = content_provider(theme_settings_path)
    if content is None:
        findings.append(
            Finding(
                path=theme_settings_path,
                lineno=None,
                rule=LANGUAGE_UI_RULE.name,
                category=LANGUAGE_UI_RULE.category.value,
                severity=LANGUAGE_UI_RULE.severity.value,
                message=(
                    f"未找到 UI 语言注册文件: '{theme_settings_path}'。"
                    f"若该文件已被移动、重命名或重构，请同步更新 .githooks/checks/strings_rules.py 中的配置路径！"
                ),
                hint=LANGUAGE_UI_RULE.hint,
            )
        )
        return findings

    lines = content.splitlines()
    file_ignores = extract_file_ignores(lines)
    if is_rule_ignored(LANGUAGE_UI_RULE.name, file_ignores):
        return []

    parsed_options, parse_err = parse_ui_language_options(content, theme_settings_path)
    if parse_err:
        findings.append(
            Finding(
                path=theme_settings_path,
                lineno=None,
                rule=LANGUAGE_UI_RULE.name,
                category=LANGUAGE_UI_RULE.category.value,
                severity=LANGUAGE_UI_RULE.severity.value,
                message=f"UI 语言注册解析失败: {parse_err}",
                hint=(
                    "若语言注册结构或方法已重构，请同步更新 .githooks/checks/strings_rules.py 中的解析逻辑；"
                    "若确定无需检查，可在文件顶部添加 // githooks:ignore-file language-ui-registration 放行"
                ),
            )
        )
        return findings

    assert parsed_options is not None
    registered_tags = set(parsed_options.keys())

    for locale in sorted(app_res_locales):
        matched = any(tag_matches_locale(tag, locale) for tag in registered_tags)
        if not matched:
            strings_file_path = f"{app_res_dir}/{locale}/strings.xml"
            strings_content = content_provider(strings_file_path) or ""
            strings_lines = strings_content.splitlines()
            strings_ignores = extract_file_ignores(strings_lines)
            if is_rule_ignored(LANGUAGE_UI_RULE.name, strings_ignores):
                continue

            suggested_tag = (
                locale[len("values-") :] if locale.startswith("values-") else "zh-CN"
            )
            findings.append(
                Finding(
                    path=strings_file_path,
                    lineno=None,
                    rule=LANGUAGE_UI_RULE.name,
                    category=LANGUAGE_UI_RULE.category.value,
                    severity=LANGUAGE_UI_RULE.severity.value,
                    message=(
                        f"检测到语言资源目录 '{locale}'，但未在 {theme_settings_path} 的 languageOptions() 中注册 UI 选项！"
                        f"(缺少对应 tag: '{suggested_tag}')"
                    ),
                    hint=(
                        f"请在 {theme_settings_path} 中添加对应语言的 LanguageOption(tag = \"{suggested_tag}\", label = \"...\")；"
                        f"若该语言暂不在 UI 界面暴露，可在对应 strings.xml 中添加 <!-- githooks:ignore-file language-ui-registration --> 放行"
                    ),
                )
            )

    for tag, label in sorted(parsed_options.items()):
        if not tag:
            continue
        matched = any(tag_matches_locale(tag, locale) for locale in app_res_locales)
        if not matched:
            findings.append(
                Finding(
                    path=theme_settings_path,
                    lineno=None,
                    rule=LANGUAGE_UI_RULE.name,
                    category=LANGUAGE_UI_RULE.category.value,
                    severity=LANGUAGE_UI_RULE.severity.value,
                    message=(
                        f"UI 语言选项中注册了 tag: '{tag}' (label: '{label}')，但在 {app_res_dir} 下未找到对应的 values 资源目录！"
                    ),
                    hint=(
                        f"请在 {app_res_dir} 下创建对应语言目录 (如 values-{tag}/strings.xml) 并对齐翻译键；"
                        f"或在 {theme_settings_path} 中移除未就绪的语言选项"
                    ),
                )
            )

    return findings


def discover_locale_files(root: str, res_dir: str, extra_paths: set[str] | None = None) -> dict[str, str]:
    res_path = Path(root, res_dir)
    results: dict[str, str] = {}
    all_candidate_paths: set[str] = set()

    if res_path.is_dir():
        for p in res_path.glob("values*/strings.xml"):
            try:
                all_candidate_paths.add(p.relative_to(Path(root)).as_posix())
            except ValueError:
                pass

    if extra_paths:
        for p in extra_paths:
            if p.startswith(res_dir + "/values"):
                all_candidate_paths.add(p)

    for rel in all_candidate_paths:
        m = STRINGS_PATTERN.match(rel)
        if m:
            suffix = m.group(2)
            results[suffix] = rel

    return results


def check_res_dir(
    root: str,
    res_dir: str,
    content_provider: Callable[[str], str | None],
    extra_paths: set[str] | None = None,
    expected_locales: set[str] | None = None,
) -> ModuleReport | None:
    locale_map = discover_locale_files(root, res_dir, extra_paths)
    if not locale_map and not expected_locales:
        return None

    if expected_locales is None and res_dir == APP_MAIN_RES_DIR:
        expected_locales, _ = get_effective_locales(root, res_dir, extra_paths)

    base_path = locale_map.get("")
    if not base_path:
        return ModuleReport(
            res_dir=res_dir,
            base_file=None,
            base_total=0,
            target_reports=[],
            base_error="缺少基准语言文件 (values/strings.xml)",
        )

    base_content = content_provider(base_path)
    if base_content is None:
        return ModuleReport(
            res_dir=res_dir,
            base_file=base_path,
            base_total=0,
            target_reports=[],
            base_error=f"无法读取基准语言文件: {base_path}",
        )

    base_parsed, base_err = parse_strings_xml(base_content)
    if base_err or not base_parsed:
        return ModuleReport(
            res_dir=res_dir,
            base_file=base_path,
            base_total=0,
            target_reports=[],
            base_error=f"基准语言 XML 解析失败: {base_err}",
        )

    verbose_warnings: list[VerboseUiWarning] = []
    verbose_warnings.extend(check_verbose_ui(base_content, base_path))
    target_reports: list[TargetLanguageReport] = []

    for suffix, target_path in sorted(locale_map.items()):
        if suffix == "":
            continue
        locale_name = f"values{suffix}"
        content = content_provider(target_path)
        if content is None:
            target_reports.append(
                TargetLanguageReport(
                    path=target_path,
                    locale=locale_name,
                    total_count=0,
                    missing_keys=(),
                    extra_keys=(),
                    duplicates=(),
                    xml_error=f"无法读取文件: {target_path}",
                )
            )
            continue

        target_parsed, target_err = parse_strings_xml(content)
        if target_err or not target_parsed:
            target_reports.append(
                TargetLanguageReport(
                    path=target_path,
                    locale=locale_name,
                    total_count=0,
                    missing_keys=(),
                    extra_keys=(),
                    duplicates=(),
                    xml_error=f"XML 解析失败: {target_err}",
                )
            )
            continue

        verbose_warnings.extend(check_verbose_ui(content, target_path))

        missing = tuple(sorted(base_parsed.translatable_keys - target_parsed.all_keys))
        extra = tuple(sorted(target_parsed.all_keys - base_parsed.all_keys))
        target_reports.append(
            TargetLanguageReport(
                path=target_path,
                locale=locale_name,
                total_count=target_parsed.total_count,
                missing_keys=missing,
                extra_keys=extra,
                duplicates=target_parsed.duplicates,
            )
        )

    if expected_locales:
        existing_locales = {f"values{suffix}" for suffix in locale_map.keys()}
        for exp_loc in sorted(expected_locales):
            if exp_loc == "values":
                continue
            if exp_loc not in existing_locales:
                missing_path = f"{res_dir}/{exp_loc}/strings.xml"
                target_reports.append(
                    TargetLanguageReport(
                        path=missing_path,
                        locale=exp_loc,
                        total_count=0,
                        missing_keys=(),
                        extra_keys=(),
                        duplicates=(),
                        xml_error=f"缺少语言资源文件: {missing_path}",
                    )
                )

    return ModuleReport(
        res_dir=res_dir,
        base_file=base_path,
        base_total=base_parsed.total_count,
        target_reports=target_reports,
        verbose_warnings=tuple(verbose_warnings),
    )


def print_stat_table(reports: list[ModuleReport]) -> int:
    all_locales: set[str] = set(KNOWN_LOCALES) - {"values"}
    for r in reports:
        for t in r.target_reports:
            all_locales.add(t.locale)
    sorted_targets = sorted(all_locales)

    headers = ["module", "values"] + sorted_targets + ["status"]
    rows = []
    for r in sorted(reports, key=lambda x: x.res_dir):
        row = [r.res_dir]
        if r.base_error:
            row.extend(["ERR"] * (len(headers) - 2))
            row.append(f"错误: {r.base_error}")
        else:
            row.append(str(r.base_total))
            loc_counts = {t.locale: t.total_count for t in r.target_reports}
            for loc in sorted_targets:
                if loc in loc_counts:
                    row.append(str(loc_counts[loc]))
                else:
                    row.append("-")

            if r.has_error:
                issues = []
                for t in r.target_reports:
                    if t.missing_keys:
                        issues.append(f"{t.locale} 缺 {len(t.missing_keys)}")
                    if t.extra_keys:
                        issues.append(f"{t.locale} 多 {len(t.extra_keys)}")
                status_str = f"不一致 ({', '.join(issues)})"
            else:
                status_str = "对齐"
            row.append(status_str)
        rows.append(row)

    col_widths = [max(len(row[i]) for row in ([headers] + rows)) for i in range(len(headers))]
    line_format = "  ".join(f"{{:<{w}}}" for w in col_widths)

    print(line_format.format(*headers))
    print("  ".join("-" * w for w in col_widths))
    for row in rows:
        print(line_format.format(*row))
    return 0


def reports_to_check_result(
    reports: list[ModuleReport],
    new_language_files: list[str],
    active_rules: set[str] | None = None,
    new_locales: set[str] | None = None,
    extra_findings: list[Finding] | None = None,
) -> CheckResult:
    findings: list[Finding] = []
    notices: list[str] = []

    if new_locales:
        notices.append(
            f"检测到新增语言目录: {', '.join(sorted(new_locales))}。"
            f"已自动合并至生效语言集合并进行对齐检查。"
        )

    if new_language_files:
        notices.append(
            f"检测到新增语言文件: {', '.join(new_language_files)}。"
            f"请确认项目支持的语种范围 ({', '.join(KNOWN_LOCALES)})，检查其他模块是否需同步补齐。"
        )

    if active_rules is None or VERBOSE_UI_RULE.name in active_rules:
        for r in reports:
            for w in r.verbose_warnings:
                reasons_str = "与".join(w.reasons)
                findings.append(
                    Finding(
                        path=w.path,
                        lineno=None,
                        rule=VERBOSE_UI_RULE.name,
                        category=VERBOSE_UI_RULE.category.value,
                        severity=VERBOSE_UI_RULE.severity.value,
                        message=f"条目 [{w.key}] 包含{reasons_str}: \"{w.text}\"",
                        hint=VERBOSE_UI_RULE.hint,
                    )
                )

    if active_rules is None or ALIGNMENT_RULE.name in active_rules:
        for r in reports:
            if r.base_error:
                findings.append(
                    Finding(
                        path=r.base_file or r.res_dir,
                        lineno=None,
                        rule=ALIGNMENT_RULE.name,
                        category=ALIGNMENT_RULE.category.value,
                        severity=ALIGNMENT_RULE.severity.value,
                        message=r.base_error,
                        hint=ALIGNMENT_RULE.hint,
                    )
                )
            for t in r.target_reports:
                if not t.has_error:
                    continue
                diff_parts = []
                if t.missing_keys:
                    diff_parts.append(f"缺少 {len(t.missing_keys)} 个")
                if t.extra_keys:
                    diff_parts.append(f"多余 {len(t.extra_keys)} 个")
                if t.duplicates:
                    diff_parts.append(f"重复定义 {len(t.duplicates)} 个")

                detail_msg = f"{t.locale} ({', '.join(diff_parts)})"
                if t.xml_error:
                    detail_msg = f"{t.locale}: {t.xml_error}"
                elif t.missing_keys:
                    top_missing = ", ".join(t.missing_keys[:5])
                    if len(t.missing_keys) > 5:
                        top_missing += f" 等 {len(t.missing_keys)} 个"
                    detail_msg += f" ➔ 缺失键: [{top_missing}]"

                findings.append(
                    Finding(
                        path=t.path,
                        lineno=None,
                        rule=ALIGNMENT_RULE.name,
                        category=ALIGNMENT_RULE.category.value,
                        severity=ALIGNMENT_RULE.severity.value,
                        message=detail_msg,
                        hint=ALIGNMENT_RULE.hint,
                    )
                )

    if extra_findings:
        for f in extra_findings:
            if active_rules is None or f.rule in active_rules:
                findings.append(f)

    return CheckResult(
        findings=findings,
        ignored=0,
        scanned_count=len(reports),
        notices=notices,
    )


def parse_apple_strings_group(path: str) -> tuple[str, str, str] | None:
    normalized = path.replace("\\", "/")
    if any(seg in f"/{normalized}" for seg in APPLE_STRINGS_EXCLUDE_SEGMENTS):
        return None
    m = APPLE_STRINGS_PATTERN.match(normalized)
    if not m:
        return None
    return (m.group(1) or "", m.group(2), m.group(3))


def is_apple_strings_path(path: str) -> bool:
    return parse_apple_strings_group(path) is not None


def extract_printf_specifiers(text: str) -> tuple[dict[int, str], list[str]]:
    specs: dict[int, str] = {}
    errors: list[str] = []
    has_positional = False
    has_non_positional = False
    next_pos = 1
    for m in PRINTF_SPEC_RE.finditer(text):
        if m.group(0) == "%%":
            continue
        prec = m.group("prec") or ""
        length = m.group("len") or ""
        conv = m.group("conv")
        spec = f"{prec}{length}{conv}"
        pos_raw = m.group("pos")
        if pos_raw is not None:
            has_positional = True
            pos = int(pos_raw)
            if pos == 0:
                errors.append(f"无效的占位符索引 '{m.group(0)}' (位置参数须从 1 开始)")
                continue
        else:
            has_non_positional = True
            pos = next_pos
            next_pos += 1

        existing = specs.get(pos)
        if existing is not None and existing != spec:
            errors.append(
                f"占位符索引 %{pos}$ 类型冲突: %{pos}${existing} 与 %{pos}${spec}"
            )
        else:
            specs[pos] = spec

    if has_positional and has_non_positional:
        errors.append("不能混用位置占位符 (%1$@) 与非位置占位符 (%@)")
    return specs, errors


def _format_spec_counter(specs: dict[int, str]) -> str:
    if not specs:
        return "无"
    return ", ".join(f"%{pos}${spec}" for pos, spec in sorted(specs.items()))


def _apple_strings_finding(path: str, lineno: int | None, message: str) -> Finding:
    return Finding(
        path=path,
        lineno=lineno,
        rule=APPLE_STRINGS_ALIGNMENT_RULE.name,
        category=APPLE_STRINGS_ALIGNMENT_RULE.category.value,
        severity=APPLE_STRINGS_ALIGNMENT_RULE.severity.value,
        message=message,
        hint=APPLE_STRINGS_ALIGNMENT_RULE.hint,
    )


def _skip_strings_ws_and_comments(
    content: str,
    pos: int,
    lineno: int,
    errors: list[tuple[int, str]],
) -> tuple[int, int]:
    length = len(content)
    while pos < length:
        ch = content[pos]
        if ch in " \t\f\v":
            pos += 1
        elif ch == "\r":
            if pos + 1 < length and content[pos + 1] == "\n":
                pos += 2
            else:
                pos += 1
            lineno += 1
        elif ch == "\n":
            pos += 1
            lineno += 1
        elif ch == "/" and pos + 1 < length and content[pos + 1] == "/":
            pos += 2
            while pos < length and content[pos] not in ("\n", "\r"):
                pos += 1
        elif ch == "/" and pos + 1 < length and content[pos + 1] == "*":
            start_line = lineno
            pos += 2
            closed = False
            while pos < length:
                c = content[pos]
                if c == "*" and pos + 1 < length and content[pos + 1] == "/":
                    pos += 2
                    closed = True
                    break
                if c == "\r":
                    if pos + 1 < length and content[pos + 1] == "\n":
                        pos += 2
                    else:
                        pos += 1
                    lineno += 1
                elif c == "\n":
                    pos += 1
                    lineno += 1
                else:
                    pos += 1
            if not closed:
                errors.append((start_line, "未闭合的块注释 '/*'"))
        else:
            break
    return pos, lineno


def _read_strings_quoted(
    content: str,
    pos: int,
    lineno: int,
    errors: list[tuple[int, str]],
) -> tuple[str | None, int, int, int]:
    length = len(content)
    start_line = lineno
    pos += 1
    chars: list[str] = []
    simple_escapes = {
        '"': '"',
        "'": "'",
        "\\": "\\",
        "n": "\n",
        "r": "\r",
        "t": "\t",
        "a": "\a",
        "b": "\b",
        "f": "\f",
        "v": "\v",
    }

    while pos < length:
        ch = content[pos]
        if ch == '"':
            return "".join(chars), pos + 1, lineno, lineno
        if ch == "\\":
            if pos + 1 >= length:
                errors.append((lineno, "未闭合的转义序列"))
                return None, pos + 1, lineno, lineno
            nxt = content[pos + 1]
            if nxt in simple_escapes:
                chars.append(simple_escapes[nxt])
                pos += 2
            elif nxt == "\n":
                pos += 2
                lineno += 1
            elif nxt == "\r":
                if pos + 2 < length and content[pos + 2] == "\n":
                    pos += 3
                else:
                    pos += 2
                lineno += 1
            elif nxt == "u":
                hex_part = content[pos + 2 : pos + 6]
                if len(hex_part) != 4 or not all(c in "0123456789abcdefABCDEF" for c in hex_part):
                    errors.append((lineno, f"无效的 Unicode 转义 '\\u{hex_part}'"))
                    pos += 2
                else:
                    chars.append(chr(int(hex_part, 16)))
                    pos += 6
            elif nxt == "U":
                hex_part = content[pos + 2 : pos + 10]
                if len(hex_part) != 8 or not all(c in "0123456789abcdefABCDEF" for c in hex_part):
                    errors.append((lineno, f"无效的 Unicode 转义 '\\U{hex_part}'"))
                    pos += 2
                else:
                    chars.append(chr(int(hex_part, 16)))
                    pos += 10
            elif nxt in "01234567":
                oct_end = pos + 2
                while oct_end < min(length, pos + 4) and content[oct_end] in "01234567":
                    oct_end += 1
                chars.append(chr(int(content[pos + 1 : oct_end], 8)))
                pos = oct_end
            else:
                chars.append(nxt)
                pos += 2
        elif ch == "\r":
            if pos + 1 < length and content[pos + 1] == "\n":
                chars.append("\n")
                pos += 2
            else:
                chars.append("\n")
                pos += 1
            lineno += 1
        elif ch == "\n":
            chars.append("\n")
            pos += 1
            lineno += 1
        else:
            chars.append(ch)
            pos += 1

    errors.append((start_line, "未闭合的字符串字面量"))
    return None, pos, lineno, lineno


def _sync_strings_recovery(content: str, pos: int, lineno: int) -> tuple[int, int]:
    length = len(content)
    while pos < length:
        ch = content[pos]
        if ch == ";":
            return pos + 1, lineno
        if ch == "\r":
            if pos + 1 < length and content[pos + 1] == "\n":
                return pos + 2, lineno + 1
            return pos + 1, lineno + 1
        if ch == "\n":
            return pos + 1, lineno + 1
        pos += 1
    return pos, lineno


def parse_apple_strings(content: str) -> ParsedAppleStrings:
    if content.startswith("\ufeff"):
        content = content[1:]

    entries: list[AppleStringEntry] = []
    by_key: dict[str, AppleStringEntry] = {}
    duplicates: list[tuple[str, int]] = []
    errors: list[tuple[int, str]] = []

    pos = 0
    lineno = 1
    length = len(content)

    while pos < length:
        pos, lineno = _skip_strings_ws_and_comments(content, pos, lineno, errors)
        if pos >= length:
            break

        if content[pos] != '"':
            errors.append((lineno, f"语法错误: 期望字符串键的引号 '\"'，实际为 {content[pos]!r}"))
            pos, lineno = _sync_strings_recovery(content, pos + 1, lineno)
            continue

        key_line = lineno
        key, pos, lineno, _ = _read_strings_quoted(content, pos, lineno, errors)
        if key is None:
            break

        pos, lineno = _skip_strings_ws_and_comments(content, pos, lineno, errors)
        if pos >= length or content[pos] != "=":
            actual = content[pos] if pos < length else "EOF"
            errors.append((lineno, f"语法错误: 条目 [{key}] 缺少 '='，实际为 {actual!r}"))
            pos, lineno = _sync_strings_recovery(content, pos, lineno)
            continue
        pos += 1

        pos, lineno = _skip_strings_ws_and_comments(content, pos, lineno, errors)
        if pos >= length or content[pos] != '"':
            actual = content[pos] if pos < length else "EOF"
            errors.append((lineno, f"语法错误: 条目 [{key}] 的值必须为双引号字符串，实际为 {actual!r}"))
            pos, lineno = _sync_strings_recovery(content, pos, lineno)
            continue

        value_line = lineno
        value, pos, lineno, value_end_line = _read_strings_quoted(content, pos, lineno, errors)
        if value is None:
            break

        pos, lineno = _skip_strings_ws_and_comments(content, pos, lineno, errors)
        if pos >= length or content[pos] != ";":
            errors.append((value_end_line, f"语法错误: 条目 [{key}] 缺少结尾分号 ';'"))
        else:
            pos += 1

        entry = AppleStringEntry(
            key=key,
            value=value,
            lineno=key_line,
            value_lineno=value_line,
            end_lineno=value_end_line,
        )
        entries.append(entry)
        if key in by_key:
            duplicates.append((key, key_line))
        else:
            by_key[key] = entry

    return ParsedAppleStrings(
        entries=tuple(entries),
        by_key=by_key,
        duplicates=tuple(duplicates),
        errors=tuple(errors),
    )


def discover_apple_strings_group_files(
    root: str,
    parent_dir: str,
    table_name: str,
    extra_paths: set[str] | None = None,
    deleted_paths: set[str] | None = None,
) -> dict[str, str]:
    results: dict[str, str] = {}
    base_dir = Path(root, parent_dir) if parent_dir else Path(root)
    if base_dir.is_dir():
        for p in base_dir.glob(f"*.lproj/{table_name}"):
            if not p.is_file():
                continue
            try:
                rel = p.relative_to(Path(root)).as_posix()
            except ValueError:
                continue
            info = parse_apple_strings_group(rel)
            if info and info[0] == parent_dir and info[2] == table_name:
                results[info[1]] = rel

    if extra_paths:
        for rel in extra_paths:
            info = parse_apple_strings_group(rel)
            if info and info[0] == parent_dir and info[2] == table_name:
                results[info[1]] = rel

    if deleted_paths:
        for rel in deleted_paths:
            info = parse_apple_strings_group(rel)
            if info and info[0] == parent_dir and info[2] == table_name:
                results.pop(info[1], None)

    return results


def _apple_entry_ignored(lines: list[str], entry: AppleStringEntry, rule_name: str) -> bool:
    if is_rule_ignored(rule_name, extract_line_ignores(lines, entry.lineno)):
        return True
    if entry.end_lineno != entry.lineno and 1 <= entry.end_lineno <= len(lines):
        m = IGNORE_DIRECTIVE.search(lines[entry.end_lineno - 1])
        if m and not m.group(1):
            allowed = {t.strip() for t in re.split(r"[,\s]+", m.group(2)) if t.strip()}
            if is_rule_ignored(rule_name, allowed):
                return True
    return False


def check_apple_verbose_ui(
    path: str,
    content: str,
    parsed: ParsedAppleStrings | None = None,
) -> list[Finding]:
    info = parse_apple_strings_group(path)
    if not info or info[1] != "zh-Hans":
        return []

    lines = content.splitlines()
    if is_rule_ignored(VERBOSE_UI_RULE.name, extract_file_ignores(lines)):
        return []

    parsed_data = parsed if parsed is not None else parse_apple_strings(content)
    findings: list[Finding] = []
    for entry in parsed_data.entries:
        if _apple_entry_ignored(lines, entry, VERBOSE_UI_RULE.name):
            continue
        reasons = _find_verbose_ui_reasons(entry.value)
        if not reasons:
            continue
        reasons_str = "与".join(reasons)
        preview = entry.value.strip().replace("\n", " ")
        findings.append(
            Finding(
                path=path,
                lineno=entry.value_lineno,
                rule=VERBOSE_UI_RULE.name,
                category=VERBOSE_UI_RULE.category.value,
                severity=VERBOSE_UI_RULE.severity.value,
                message=f"条目 [{entry.key}] 包含{reasons_str}: \"{preview}\"",
                hint=APPLE_STRINGS_VERBOSE_HINT,
            )
        )
    return findings


def check_apple_strings_group(
    parent_dir: str,
    table_name: str,
    locale_files: dict[str, str],
    content_provider: Callable[[str], str | None],
    active_rules: set[str] | None = None,
    read_errors: dict[str, str] | None = None,
) -> list[Finding]:
    if not locale_files:
        return []

    check_alignment = active_rules is None or APPLE_STRINGS_ALIGNMENT_RULE.name in active_rules
    check_verbose = active_rules is None or VERBOSE_UI_RULE.name in active_rules
    findings: list[Finding] = []
    parsed_by_locale: dict[str, ParsedAppleStrings] = {}
    errors_map = read_errors or {}

    for locale, rel_path in sorted(locale_files.items()):
        if rel_path in errors_map:
            if check_alignment:
                findings.append(_apple_strings_finding(rel_path, None, errors_map[rel_path]))
            continue

        content = content_provider(rel_path)
        if content is None:
            if check_alignment:
                err_msg = errors_map.get(rel_path, f"无法读取文件: {rel_path}")
                findings.append(_apple_strings_finding(rel_path, None, err_msg))
            continue

        parsed = parse_apple_strings(content)
        parsed_by_locale[locale] = parsed

        if check_alignment:
            for err_line, err_msg in parsed.errors:
                findings.append(_apple_strings_finding(rel_path, err_line, err_msg))
            for dup_key, dup_line in parsed.duplicates:
                findings.append(
                    _apple_strings_finding(rel_path, dup_line, f"重复键 [{dup_key}]")
                )

        if check_verbose and locale == "zh-Hans":
            findings.extend(check_apple_verbose_ui(rel_path, content, parsed))

    if not check_alignment:
        return findings

    anchor_path = locale_files.get(APPLE_STRINGS_ANCHOR_LOCALE)
    if anchor_path is None:
        expected_anchor = (
            f"{parent_dir}/{APPLE_STRINGS_ANCHOR_LOCALE}.lproj/{table_name}"
            if parent_dir
            else f"{APPLE_STRINGS_ANCHOR_LOCALE}.lproj/{table_name}"
        )
        findings.append(
            _apple_strings_finding(
                expected_anchor,
                None,
                f"缺少基准语言文件 ({APPLE_STRINGS_ANCHOR_LOCALE}.lproj/{table_name})",
            )
        )
        return findings

    anchor_parsed = parsed_by_locale.get(APPLE_STRINGS_ANCHOR_LOCALE)
    if anchor_parsed is None or anchor_parsed.errors:
        return findings

    anchor_keys = set(anchor_parsed.by_key.keys())
    anchor_specs: dict[str, dict[int, str]] = {}
    anchor_spec_errors: set[str] = set()
    for k, entry in anchor_parsed.by_key.items():
        specs, spec_errors = extract_printf_specifiers(entry.value)
        anchor_specs[k] = specs
        if spec_errors:
            anchor_spec_errors.add(k)
            for err in spec_errors:
                findings.append(
                    _apple_strings_finding(
                        anchor_path,
                        entry.lineno,
                        f"条目 [{k}] ({APPLE_STRINGS_ANCHOR_LOCALE}.lproj) {err}",
                    )
                )

    for locale, rel_path in sorted(locale_files.items()):
        if locale == APPLE_STRINGS_ANCHOR_LOCALE:
            continue
        parsed = parsed_by_locale.get(locale)
        if parsed is None or parsed.errors:
            continue

        target_keys = set(parsed.by_key.keys())
        for missing_key in sorted(anchor_keys - target_keys):
            findings.append(
                _apple_strings_finding(
                    rel_path,
                    None,
                    f"{locale}.lproj 缺少键 [{missing_key}]",
                )
            )

        for extra_key in sorted(target_keys - anchor_keys):
            entry = parsed.by_key[extra_key]
            findings.append(
                _apple_strings_finding(
                    rel_path,
                    entry.lineno,
                    f"{locale}.lproj 存在多余键 [{extra_key}]",
                )
            )

        for key in sorted(anchor_keys & target_keys):
            anchor_entry = anchor_parsed.by_key[key]
            target_entry = parsed.by_key[key]
            if anchor_entry.value != "" and target_entry.value == "":
                findings.append(
                    _apple_strings_finding(
                        rel_path,
                        target_entry.lineno,
                        f"条目 [{key}] ({locale}.lproj) 译文为空",
                    )
                )
                continue

            actual_specs, actual_spec_errors = extract_printf_specifiers(target_entry.value)
            if actual_spec_errors:
                for err in actual_spec_errors:
                    findings.append(
                        _apple_strings_finding(
                            rel_path,
                            target_entry.lineno,
                            f"条目 [{key}] ({locale}.lproj) {err}",
                        )
                    )
                continue

            if key in anchor_spec_errors:
                continue

            expected_specs = anchor_specs[key]
            if actual_specs != expected_specs:
                findings.append(
                    _apple_strings_finding(
                        rel_path,
                        target_entry.lineno,
                        f"条目 [{key}] ({locale}.lproj) 格式占位符不一致: "
                        f"基准 ({APPLE_STRINGS_ANCHOR_LOCALE}) [{_format_spec_counter(expected_specs)}]，"
                        f"当前 [{_format_spec_counter(actual_specs)}]",
                    )
                )

    return findings
