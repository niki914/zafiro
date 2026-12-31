from __future__ import annotations

import re
from collections import defaultdict
from dataclasses import dataclass
from pathlib import Path

from core.git import DEFAULT_EXCLUDE_PREFIXES, path_in_scope
from core.models import Category, CheckResult, Finding, Rule, Severity

DIR_FILE_COUNT_RULE = Rule(
    name="dir-file-count",
    category=Category.ARCHITECTURE,
    severity=Severity.WARN,
    description="单目录源文件数超过推荐上限 (12 个)",
    hint="按领域职责拆分为内聚子包，防止单目录平铺膨胀",
)

DIR_NESTING_DEPTH_RULE = Rule(
    name="dir-nesting-depth",
    category=Category.ARCHITECTURE,
    severity=Severity.WARN,
    description="源码目录相对模块基础包嵌套超过 4 层",
    hint="拍平过深子包，控制相对基础包不超过 4 层",
)

MODULE_FILE_COUNT_RULE = Rule(
    name="module-file-count",
    category=Category.ARCHITECTURE,
    severity=Severity.WARN,
    description="单模块源集文件数超过推荐上限 (80 个)",
    hint="考虑按业务边界拆分为更小的 Gradle 子模块",
)

DIR_RULES: tuple[Rule, ...] = (
    DIR_FILE_COUNT_RULE,
    DIR_NESTING_DEPTH_RULE,
    MODULE_FILE_COUNT_RULE,
)
DIR_RULE_NAMES: frozenset[str] = frozenset(r.name for r in DIR_RULES)

SOURCE_SUFFIXES = (".kt", ".swift")
CODEGEN_NAME_PATTERNS = re.compile(
    r"(?:Binding|Directions|_Impl|\.generated|__generated__|_pb2|\.pb)\.kt$"
    r"|^BuildConfig\.kt$|^R\.kt$"
    r"|(?:\.generated|__generated__|\.pb)\.swift$",
    re.IGNORECASE,
)
ANDROID_SRC_ROOT_RE = re.compile(
    r"^((?:business|libs)/[^/]+|[^/]+)/src/(main|test|androidTest)/(kotlin|java)/(.+)$"
)
APPLE_SRC_ROOT_RE = re.compile(r"^(appleApp/Zafiro)/(.+)$")
EXCLUDED_SEGMENTS = ("/build/", "/.gradle/", "/DerivedData/", "/SourcePackages/", "/.swiftpm/")
BASE_PKG_PREFIX_RE = re.compile(r"^com/niki914/[^/]+")

DEFAULT_DIR_LIMIT = 12
MAX_NESTING_DEPTH = 4
DEFAULT_MODULE_LIMIT = 80


@dataclass(frozen=True)
class SourceLocation:
    module_root: str
    logical_root: str
    dir_path: str
    dir_limit: int = DEFAULT_DIR_LIMIT
    module_limit: int = DEFAULT_MODULE_LIMIT
    check_module_limit: bool = True


def is_source_file(
    path: str,
    exclude_prefixes: tuple[str, ...] = DEFAULT_EXCLUDE_PREFIXES,
) -> bool:
    normalized = path.replace("\\", "/")
    if any(seg in f"/{normalized}" for seg in EXCLUDED_SEGMENTS):
        return False
    if any(normalized.startswith(prefix) for prefix in exclude_prefixes):
        return False
    name = Path(normalized).name
    if CODEGEN_NAME_PATTERNS.search(name):
        return False
    return normalized.endswith(SOURCE_SUFFIXES)


def classify_source_location(
    path: str,
    exclude_prefixes: tuple[str, ...] = DEFAULT_EXCLUDE_PREFIXES,
) -> SourceLocation | None:
    normalized = path.replace("\\", "/")
    if not is_source_file(normalized, exclude_prefixes):
        return None

    apple_match = APPLE_SRC_ROOT_RE.match(normalized)
    if apple_match and normalized.endswith(".swift"):
        apple_root = apple_match.group(1)
        dir_path = str(Path(normalized).parent).replace("\\", "/")
        return SourceLocation(
            module_root=apple_root,
            logical_root=apple_root,
            dir_path=dir_path,
            check_module_limit=False,
        )

    match = ANDROID_SRC_ROOT_RE.match(normalized)
    if not match or not normalized.endswith(".kt"):
        return None

    module_name, src_set, lang_dir, rel_path = match.groups()
    src_root = f"{module_name}/src/{src_set}/{lang_dir}"
    module_root = f"{module_name}/src/{src_set}"
    dir_path = str(Path(normalized).parent).replace("\\", "/")

    pkg_match = BASE_PKG_PREFIX_RE.match(rel_path)
    if pkg_match:
        logical_root = f"{src_root}/{pkg_match.group(0)}"
    else:
        logical_root = src_root

    return SourceLocation(
        module_root=module_root,
        logical_root=logical_root,
        dir_path=dir_path,
    )


def _compute_depth(dir_path: str, logical_root: str) -> int:
    if dir_path == logical_root:
        return 0
    prefix = f"{logical_root}/"
    if not dir_path.startswith(prefix):
        return 0
    return len(dir_path[len(prefix) :].split("/"))


def check_directory_layout(
    all_paths: list[str],
    added_paths: set[str] | None = None,
    active_rules: set[str] | None = None,
    scope: list[str] | None = None,
    exclude_prefixes: tuple[str, ...] = DEFAULT_EXCLUDE_PREFIXES,
) -> CheckResult:
    check_dir_count = active_rules is None or DIR_FILE_COUNT_RULE.name in active_rules
    check_depth = active_rules is None or DIR_NESTING_DEPTH_RULE.name in active_rules
    check_module = active_rules is None or MODULE_FILE_COUNT_RULE.name in active_rules
    if not (check_dir_count or check_depth or check_module):
        return CheckResult(findings=[], ignored=0, scanned_count=0)

    dir_files: dict[str, list[str]] = defaultdict(list)
    dir_meta: dict[str, SourceLocation] = {}
    module_files: dict[str, list[str]] = defaultdict(list)
    module_limit_map: dict[str, int] = {}

    touched_dirs: set[str] | None = None if added_paths is None else set()
    touched_modules: set[str] | None = None if added_paths is None else set()

    for raw_path in all_paths:
        normalized = raw_path.replace("\\", "/")
        loc = classify_source_location(normalized, exclude_prefixes)
        if loc is None:
            continue
        dir_files[loc.dir_path].append(normalized)
        dir_meta[loc.dir_path] = loc
        if loc.check_module_limit:
            module_files[loc.module_root].append(normalized)
            module_limit_map[loc.module_root] = loc.module_limit
        if added_paths is not None and normalized in added_paths:
            touched_dirs.add(loc.dir_path)
            if loc.check_module_limit:
                touched_modules.add(loc.module_root)

    def in_scope(path: str) -> bool:
        return path_in_scope(path, scope, allow_ancestor=True)

    findings: list[Finding] = []

    for dir_path in sorted(dir_files):
        if touched_dirs is not None and dir_path not in touched_dirs:
            continue
        if not in_scope(dir_path):
            continue
        loc = dir_meta[dir_path]
        count = len(dir_files[dir_path])
        if check_dir_count and count > loc.dir_limit:
            findings.append(
                Finding(
                    path=dir_path,
                    lineno=None,
                    rule=DIR_FILE_COUNT_RULE.name,
                    category=DIR_FILE_COUNT_RULE.category.value,
                    severity=DIR_FILE_COUNT_RULE.severity.value,
                    message=f"包含 {count} 个源文件，超过推荐上限 {loc.dir_limit} 个",
                    hint=DIR_FILE_COUNT_RULE.hint,
                )
            )
        depth = _compute_depth(dir_path, loc.logical_root)
        if check_depth and depth > MAX_NESTING_DEPTH:
            findings.append(
                Finding(
                    path=dir_path,
                    lineno=None,
                    rule=DIR_NESTING_DEPTH_RULE.name,
                    category=DIR_NESTING_DEPTH_RULE.category.value,
                    severity=DIR_NESTING_DEPTH_RULE.severity.value,
                    message=f"相对基础包嵌套 {depth} 层，超过推荐上限 {MAX_NESTING_DEPTH} 层",
                    hint=DIR_NESTING_DEPTH_RULE.hint,
                )
            )

    if check_module:
        for module_root in sorted(module_files):
            if touched_modules is not None and module_root not in touched_modules:
                continue
            if not in_scope(module_root):
                continue
            count = len(module_files[module_root])
            limit = module_limit_map[module_root]
            if count > limit:
                findings.append(
                    Finding(
                        path=module_root,
                        lineno=None,
                        rule=MODULE_FILE_COUNT_RULE.name,
                        category=MODULE_FILE_COUNT_RULE.category.value,
                        severity=MODULE_FILE_COUNT_RULE.severity.value,
                        message=f"模块源集包含 {count} 个源文件，超过推荐上限 {limit} 个",
                        hint=MODULE_FILE_COUNT_RULE.hint,
                    )
                )

    return CheckResult(findings=findings, ignored=0, scanned_count=len(dir_files))
