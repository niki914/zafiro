from __future__ import annotations

import ast
import io
import re
import tokenize
from dataclasses import dataclass
from pathlib import Path

from core.ignore import extract_file_ignores, extract_line_ignores, is_rule_ignored
from core.models import Category, CheckResult, Finding, Rule, Severity

EXCLUDE_PREFIXES = (
    "libs/libterm/",
    "libs/shizuku/",
)
TARGET_SUFFIX = ".kt"
GENERAL_CODE_SUFFIXES = (".kt", ".kts", ".py", ".sh", ".swift")
BUILD_EXCLUDE_SEGMENTS = ("/build/", "/DerivedData/", "/SourcePackages/", "/.swiftpm/")

LOG_TAG_PREFIX = "niki914_zafiro_"
TAGISH_NAMES = ("tag", "log_tag", "logtag", "logging_tag")

NARRATIVE = re.compile(
    r"不再|改为|改成|此前|原来|原本|原先|原为|曾经|旧版|解决|修复"
    r"|\bno longer\b|\bused to\b|\bformerly\b|\bpreviously\b|\bsolve\b|\bfixed\b"
    r"|\brenamed from\b|\bwas renamed\b",
    re.IGNORECASE,
)
ALLOWED_COMMENT_PREFIX = re.compile(
    r"^(?:///|//|#)\s*(?:WHY:|githooks:ignore(?:-file)?\b|noqa\b|type:\s*ignore\b|pragma:|ktlint|noinspection\b)"
)
SHELL_COMMENT_HASH = re.compile(r"(?:^|(?<=[\s;|&()]))#")

IMPORT = re.compile(r"^\s*import\s+([\w.]+)")
MONITOR_LOCK = re.compile(r"\bsynchronized\s*\(|@Synchronized\b")
FQN = re.compile(
    r"(?<![\w.])(?:com|org|android|androidx|java|kotlin|javax)\.(?:[a-z]\w*\.)+([A-Z]\w*)"
)
SWIFT_IMPORT = re.compile(
    r"^\s*(?:@[\w()]+(?:\s+))?(?:(?:public|internal|private|package)\s+)?import\s+(?:(?:typealias|struct|class|enum|protocol|let|var|func)\s+)?([\w.]+)"
)
SWIFT_FQN = re.compile(
    r"(?<![\w.])(?:SwiftUI|Foundation|UIKit|AppKit|Combine|ZafiroCore|Observation|CoreGraphics|UniformTypeIdentifiers|OSLog)\.([A-Z]\w*)"
)
SWIFT_OSLOG_IMPORT = re.compile(
    r"^\s*(?:@[\w()]+(?:\s+))?(?:(?:public|internal|private|package)\s+)?import\s+(?:OSLog|os\.log)\b"
)
SWIFT_OS_IMPORT = re.compile(
    r"^\s*(?:@[\w()]+(?:\s+))?(?:(?:public|internal|private|package)\s+)?import\s+(?:OSLog|os(?:\.log)?)\b"
)
SWIFT_LOG_CALL = re.compile(
    r"(?<![\w.])(?:Swift\.)?(?:print|debugPrint|dump)\s*\("
    r"|(?<![\w.])(?:Foundation\.)?NSLog\s*\("
    r"|(?<![\w.])(?:os\.)?os_log\s*\("
    r"|(?<![\w.])(?:os|OSLog)\.Logger\b"
)
SWIFT_OSLOG_LOGGER_CALL = re.compile(r"(?<![\w.])Logger\s*\(")
SWIFT_MONITOR_LOCK = re.compile(
    r"\b(?:NSLock|NSRecursiveLock|os_unfair_lock|OSAllocatedUnfairLock"
    r"|objc_sync_enter|objc_sync_exit|DispatchSemaphore)\b"
    r"|\bDispatchQueue(?:\.(?:main|global\([^)]*\))|\([^)]*\))\s*\.sync\s*[\(\{]"
)
SWIFT_QUEUE_SYNC_CALL = re.compile(r"\b(\w+)\??\.sync\s*[\(\{]")
SWIFT_QUEUE_DECL = re.compile(
    r"\b(?:let|var)\s+(\w+)\s*(?::\s*DispatchQueue\??)?\s*=\s*DispatchQueue\b"
    r"|\b(\w+)\s*:\s*DispatchQueue\b"
)
STRING_LITERAL = re.compile(
    r'""".*?"""|\'\'\'.*?\'\'\'|"(?:[^"\\]|\\.)*"|\'(?:[^\'\\]|\\.)*\''
)
ANDROID_LOG_IMPORT = re.compile(r"^\s*import\s+android\.util\.Log\b")
ANDROID_LOG_FQN = re.compile(r"(?<![\w.])android\.util\.Log\b")
ANDROID_LOG_CALL = re.compile(r"(?<![\w.])Log\.(?:v|d|i|w|e|wtf|println)\s*\(")
PRINT_CALL = re.compile(r"(?<![\w.])(?:println|print)\s*\(|System\.out\b")
TAG_DECL = re.compile(r'(?i)(?:val|var)\s+(\w+)\s*(?::\s*[\w<>?.]+\s*)?=\s*"([^"]*)"')
LOGGER_LITERAL_TAG = re.compile(r'Logger\.[dviwe]\s*\(\s*"([^"]*)"')
RUN_CATCHING_WORD = re.compile(r"\b(?:runCatching\w*|try[A-Z]\w*|try)\b")
REQUIRE_SERVICE_WORD = re.compile(r"\brequireService\b")
SERVICE_API_WORD = re.compile(r"\b(?:requireService|findService)\b")
CLASS_HEADER_WORD = re.compile(r"\b(?:class|interface|object)\b")
FUN_WORD = re.compile(r"\bfun\b")
GETTER_ASSIGNMENT = re.compile(r"\bget\(\)\s*=")
EAGER_SERVICE_MEMBER = re.compile(
    r"^\s*(?:private\s+|internal\s+|protected\s+|public\s+)?val\s+\w+"
    r"(?:\s*:\s*[\w<>?.]+)?\s*=\s*(?:requireService|findService)\b"
)
SERVICE_LOOKUP_EXEMPT_SUFFIXES = (
    "/service/ServiceRegistry.kt",
    "app/src/main/java/com/niki914/zafiro/app/AppServices.kt",
)
SCOPE_BOUNDARY = re.compile(r"\b(?:fun|class|interface|object)\b")
UNCANCELLABLE_RUN_CATCHING = re.compile(
    r"\b(?:runCatching|mapCatching)\s*(?:[\(\{]|::)|^\s*import\s+[\w.]*\b(?:runCatching|mapCatching)\b"
)
BARE_CATCH = re.compile(
    r"\bcatch\s*\(\s*(?:\w+|_)\s*:\s*(?:[\w.]+\.)?(?:Throwable|Exception)\s*\)"
)
ROUNDED_CORNER_SHAPE = re.compile(
    r"\bRoundedCornerShape\s*\(|^\s*import\s+[\w.]*\bRoundedCornerShape\b"
)
CONTENT_DESC_ASSIGN_I18N = re.compile(
    r"\bcontentDescription\s*(?::\s*[\w<>?.]+\s*)?=\s*(?:stringResource|stringResourceOrNull|getString\s*\(\s*R\.string)\b"
)
CONTENT_DESC_TRAILING_ASSIGN = re.compile(
    r"\bcontentDescription\s*(?::\s*[\w<>?.]+\s*)?=\s*$"
)
I18N_RESOURCE_CALL = re.compile(
    r"\b(?:stringResource|stringResourceOrNull|getString\s*\(\s*R\.string)\b"
)
CONTENT_DESC_LITERAL = re.compile(
    r'\bcontentDescription\s*(?::\s*[\w<>?.]+\s*)?=\s*"([^"]*)"'
)
SETTINGS_ITEM_DIVIDER = re.compile(r"\bSettingsItemDivider\b")
BUSINESS_MAIN_PREFIX = "app/src/main/"
STORE_REGISTRY_SUFFIX = "com/niki914/store/StoreDescriptorRegistry.kt"
STORE_DESCRIPTOR_CALL = re.compile(r"\bStoreDescriptor\s*\(")
STORE_DESCRIPTOR_WITH_ID = re.compile(
    r"\bStoreDescriptor\s*\(\s*([A-Za-z0-9_]+|\"[^\"]+\")"
)
EXCLUDED_STATIC_STORE_IDS = frozenset({
    "WEB_SETTINGS_ID",
    "LOCAL_SETTINGS_ID",
    "AGENT_REGISTRY_ID",
    "LLM_MODEL_FACTS_ID",
    "OPENROUTER_CATALOG_ID",
    "web_settings",
    "local_settings",
    "agents.registry",
    "llm.model_facts",
    "llm.openrouter_catalog",
})

_BACKUP_STORE_CACHE: str | None = None


def get_backup_store_text() -> str:
    global _BACKUP_STORE_CACHE
    if _BACKUP_STORE_CACHE is not None:
        return _BACKUP_STORE_CACHE
    try:
        from core.git import get_repo_root, get_staged_content

        root = get_repo_root()
        staged = get_staged_content(
            root, "app/src/main/java/com/niki914/zafiro/backup/BackupStore.kt"
        )
        if staged is not None:
            _BACKUP_STORE_CACHE = staged
            return _BACKUP_STORE_CACHE
        local_path = Path(root, "app/src/main/java/com/niki914/zafiro/backup/BackupStore.kt")
        if local_path.is_file():
            _BACKUP_STORE_CACHE = local_path.read_text(
                encoding="utf-8", errors="replace"
            )
            return _BACKUP_STORE_CACHE
    except Exception:
        pass
    _BACKUP_STORE_CACHE = ""
    return _BACKUP_STORE_CACHE


def set_backup_store_cache_for_testing(content: str | None) -> None:
    global _BACKUP_STORE_CACHE
    _BACKUP_STORE_CACHE = content


def extract_store_descriptor_id(line: str, ctx: LineContext) -> str | None:
    match = STORE_DESCRIPTOR_WITH_ID.search(line)
    if match:
        return match.group(1).strip('"')
    if STORE_DESCRIPTOR_CALL.search(line):
        for idx in range(ctx.lineno, min(len(ctx.lines), ctx.lineno + 3)):
            next_line = ctx.lines[idx].strip()
            if next_line and not next_line.startswith(("//", "*", "/*")):
                m = re.match(r"^([A-Za-z0-9_]+|\"[^\"]+\")", next_line)
                if m:
                    return m.group(1).strip('"')
    return None


def is_general_code_path(path: str) -> bool:
    normalized = path.replace("\\", "/")
    if any(normalized.startswith(prefix) for prefix in EXCLUDE_PREFIXES):
        return False
    if any(seg in f"/{normalized}" for seg in BUILD_EXCLUDE_SEGMENTS):
        return False
    if normalized.endswith(GENERAL_CODE_SUFFIXES):
        return True
    return normalized == ".githooks/pre-commit" or normalized.endswith("/.githooks/pre-commit")


def hit_store_backup_pairing(line: str, ctx: LineContext) -> bool:
    if not ctx.is_kotlin or is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    path = ctx.path.replace("\\", "/")
    if not path.endswith(STORE_REGISTRY_SUFFIX):
        return False
    store_id = extract_store_descriptor_id(line, ctx)
    if not store_id:
        return False
    if store_id in EXCLUDED_STATIC_STORE_IDS:
        return False
    backup_text = get_backup_store_text()
    if not backup_text:
        return False
    return store_id not in backup_text


@dataclass(frozen=True)
class LineContext:
    imported: frozenset[str]
    android_log: bool
    lines: tuple[str, ...] = ()
    lineno: int = 0
    path: str = ""
    is_kotlin: bool = True
    is_hash_lang: bool = False
    is_shell: bool = False
    in_block_comment: bool = False
    py_docstrings: frozenset[int] = frozenset()
    is_swift: bool = False
    os_log: bool = False
    dispatch_queues: frozenset[str] = frozenset()


def is_comment(
    line: str,
    is_hash_lang: bool = False,
    in_block_comment: bool = False,
) -> bool:
    if in_block_comment:
        return True
    stripped = line.strip()
    if is_hash_lang:
        return stripped.startswith("#") and not stripped.startswith("#!")
    return stripped.startswith(("//", "/*"))


def _match_swift_string_start(text: str, i: int) -> tuple[int, str, int] | None:
    n = len(text)
    if text[i] == "#":
        j = i
        while j < n and text[j] == "#":
            j += 1
        hash_count = j - i
        if text[j : j + 3] == '"""':
            return j + 3, '"""', hash_count
        if j < n and text[j] == '"':
            return j + 1, '"', hash_count
        return None
    if text[i : i + 3] == '"""':
        return i + 3, '"""', 0
    if text[i] == '"':
        return i + 1, '"', 0
    return None


def _scan_swift_interpolation_end(text: str, start: int) -> int | None:
    n = len(text)
    i = start
    depth = 1
    while i < n:
        ch = text[i]
        if text[i : i + 2] == "//":
            nl = text.find("\n", i)
            if nl == -1:
                return None
            i = nl + 1
            continue
        if text[i : i + 2] == "/*":
            comment_depth = 1
            i += 2
            while i < n and comment_depth > 0:
                if text[i : i + 2] == "/*":
                    comment_depth += 1
                    i += 2
                elif text[i : i + 2] == "*/":
                    comment_depth -= 1
                    i += 2
                else:
                    i += 1
            continue
        str_start = _match_swift_string_start(text, i)
        if str_start is not None:
            content_start, inner_quote, inner_hashes = str_start
            inner_end = _scan_swift_string_end(text, content_start, inner_quote, inner_hashes)
            if inner_end is None:
                return None
            i = inner_end
            continue
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    return None


def _scan_swift_string_end(text: str, start: int, quote: str, hash_count: int) -> int | None:
    n = len(text)
    i = start
    escape_hashes = "#" * hash_count
    close_token = quote + escape_hashes
    while i < n:
        if text[i] == "\\":
            if text[i + 1 : i + 1 + hash_count] == escape_hashes:
                after_hashes = i + 1 + hash_count
                if after_hashes < n and text[after_hashes] == "(":
                    interp_end = _scan_swift_interpolation_end(text, after_hashes + 1)
                    if interp_end is None:
                        return None
                    i = interp_end
                    continue
                i += 2 + hash_count
                continue
        if text[i : i + len(close_token)] == close_token:
            return i + len(close_token)
        i += 1
    return None


def _strip_swift_strings_on_line(line: str) -> str:
    out: list[str] = []
    i = 0
    n = len(line)
    while i < n:
        if line[i : i + 2] == "//":
            out.append(line[i:])
            break
        if line[i : i + 2] == "/*":
            depth = 1
            j = i + 2
            while j < n and depth > 0:
                if line[j : j + 2] == "/*":
                    depth += 1
                    j += 2
                elif line[j : j + 2] == "*/":
                    depth -= 1
                    j += 2
                else:
                    j += 1
            out.append(line[i:j])
            i = j
            continue
        str_start = _match_swift_string_start(line, i)
        if str_start is not None:
            content_start, quote, hash_count = str_start
            end = _scan_swift_string_end(line, content_start, quote, hash_count)
            out.append('""')
            i = n if end is None else end
            continue
        out.append(line[i])
        i += 1
    return "".join(out)


def strip_strings(line: str, is_swift: bool = False) -> str:
    if is_swift:
        return _strip_swift_strings_on_line(line)
    return STRING_LITERAL.sub('""', line)


def collect_block_comment_lines(
    lines: list[str],
    raw: set[int],
    is_swift: bool = False,
) -> frozenset[int]:
    depth = 0
    result: set[int] = set()
    for lineno, line in enumerate(lines, 1):
        if depth > 0:
            result.add(lineno)
        if lineno in raw and depth == 0:
            continue
        clean = strip_strings(line, is_swift=is_swift) if depth == 0 else line
        i = 0
        n = len(clean)
        while i < n:
            if depth == 0 and clean[i : i + 2] == "//":
                break
            if clean[i : i + 2] == "/*":
                depth += 1
                i += 2
            elif depth > 0 and clean[i : i + 2] == "*/":
                depth -= 1
                i += 2
                if depth == 0:
                    clean = clean[:i] + strip_strings(clean[i:], is_swift=is_swift)
                    n = len(clean)
            else:
                i += 1
    return frozenset(result)


def extract_comment_segment(
    line: str,
    is_hash_lang: bool = False,
    lineno: int = 0,
    is_shell: bool = False,
    in_block_comment: bool = False,
    is_swift: bool = False,
) -> str | None:
    stripped = line.strip()
    if is_hash_lang:
        if lineno == 1 and stripped.startswith("#!"):
            return None
        if stripped.startswith("#"):
            return stripped
        clean = strip_strings(line)
        if is_shell:
            m = SHELL_COMMENT_HASH.search(clean)
            return clean[m.start() :].strip() if m else None
        idx = clean.find("#")
        return clean[idx:].strip() if idx != -1 else None
    if in_block_comment:
        return stripped or "/*"
    if stripped.startswith(("//", "/*")):
        return stripped
    clean = strip_strings(line, is_swift=is_swift)
    idx = clean.find("//")
    bidx = clean.find("/*")
    if idx != -1 and (bidx == -1 or idx < bidx):
        return clean[idx:].strip()
    if bidx != -1:
        return clean[bidx:].strip()
    return None


def strip_inline_comment(
    line: str,
    is_hash_lang: bool = False,
    is_swift: bool = False,
) -> str:
    clean = strip_strings(line, is_swift=is_swift)
    marker = "#" if is_hash_lang else "//"
    idx = clean.find(marker)
    if idx != -1:
        clean = clean[:idx]
    return clean


def _swift_raw_lines(lines: list[str]) -> set[int]:
    text = "\n".join(lines)
    n = len(text)
    i = 0
    lineno = 1
    block_depth = 0
    raw: set[int] = set()

    while i < n:
        ch = text[i]
        if block_depth > 0:
            if ch == "\n":
                lineno += 1
                i += 1
            elif text[i : i + 2] == "/*":
                block_depth += 1
                i += 2
            elif text[i : i + 2] == "*/":
                block_depth -= 1
                i += 2
            else:
                i += 1
            continue
        if ch == "\n":
            lineno += 1
            i += 1
            continue
        if text[i : i + 2] == "//":
            nl = text.find("\n", i)
            i = n if nl == -1 else nl
            continue
        if text[i : i + 2] == "/*":
            block_depth = 1
            i += 2
            continue
        str_start = _match_swift_string_start(text, i)
        if str_start is not None:
            content_start, quote, hash_count = str_start
            start_line = lineno
            end = _scan_swift_string_end(text, content_start, quote, hash_count)
            stop = n if end is None else end
            lineno += text.count("\n", content_start, stop)
            if lineno > start_line or (quote == '"""' and end is None):
                raw.update(range(start_line, lineno + 1))
            i = stop
            continue
        i += 1
    return raw


def raw_lines(
    lines: list[str],
    source: str = "",
    is_python: bool = False,
    is_swift: bool = False,
) -> set[int]:
    if is_python and source:
        py_raw: set[int] = set()
        try:
            for tok in tokenize.generate_tokens(io.StringIO(source).readline):
                if tok.type == tokenize.STRING and tok.end[0] > tok.start[0]:
                    for ln in range(tok.start[0], tok.end[0] + 1):
                        py_raw.add(ln)
        except tokenize.TokenError:
            pass
        return py_raw
    if is_swift:
        return _swift_raw_lines(lines)
    inside = False
    raw: set[int] = set()
    for number, line in enumerate(lines, 1):
        quotes = line.count('"""')
        if inside or quotes % 2 == 1:
            raw.add(number)
        if quotes % 2 == 1:
            inside = not inside
    return raw


def collect_py_docstring_lines(source: str) -> frozenset[int]:
    try:
        tree = ast.parse(source)
    except SyntaxError:
        return frozenset()
    doc_lines: set[int] = set()
    for node in ast.walk(tree):
        if isinstance(node, (ast.Module, ast.ClassDef, ast.FunctionDef, ast.AsyncFunctionDef)):
            if node.body and isinstance(node.body[0], ast.Expr):
                val = node.body[0].value
                if isinstance(val, ast.Constant) and isinstance(val.value, str):
                    doc_lines.add(node.body[0].lineno)
    return frozenset(doc_lines)


def hit_monitor_lock(line: str, ctx: LineContext) -> bool:
    if is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    if ctx.is_swift:
        clean = strip_inline_comment(line, is_swift=True)
        if SWIFT_MONITOR_LOCK.search(clean):
            return True
        for m in SWIFT_QUEUE_SYNC_CALL.finditer(clean):
            name = m.group(1)
            if name in ctx.dispatch_queues or name.endswith(("queue", "Queue")):
                return True
        return False
    if not ctx.is_kotlin:
        return False
    return MONITOR_LOCK.search(strip_inline_comment(line)) is not None


def hit_no_comment(line: str, ctx: LineContext) -> bool:
    if ctx.lineno in ctx.py_docstrings:
        return True
    segment = extract_comment_segment(
        line,
        ctx.is_hash_lang,
        ctx.lineno,
        is_shell=ctx.is_shell,
        in_block_comment=ctx.in_block_comment,
        is_swift=ctx.is_swift,
    )
    if segment is None:
        return False
    if ctx.is_swift and segment.startswith("///"):
        return True
    return ALLOWED_COMMENT_PREFIX.match(segment) is None


def hit_legacy_comment(line: str, ctx: LineContext) -> bool:
    segment = extract_comment_segment(
        line,
        ctx.is_hash_lang,
        ctx.lineno,
        is_shell=ctx.is_shell,
        in_block_comment=ctx.in_block_comment,
        is_swift=ctx.is_swift,
    )
    if segment is None:
        return False
    return NARRATIVE.search(segment) is not None


def hit_inline_fqn(line: str, ctx: LineContext) -> bool:
    if is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    if ctx.is_swift:
        if SWIFT_IMPORT.match(line) or line.strip().startswith("import "):
            return False
        return SWIFT_FQN.search(strip_inline_comment(line, is_swift=True)) is not None
    if (
        not ctx.is_kotlin
        or line.strip().startswith(("import ", "package "))
    ):
        return False
    return any(
        m.group(1) not in ctx.imported for m in FQN.finditer(strip_inline_comment(line))
    )


def hit_log_api(line: str, ctx: LineContext) -> bool:
    if is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    if ctx.is_swift:
        clean = strip_inline_comment(line, is_swift=True)
        if SWIFT_OSLOG_IMPORT.match(clean):
            return True
        if SWIFT_LOG_CALL.search(clean):
            return True
        return ctx.os_log and SWIFT_OSLOG_LOGGER_CALL.search(clean) is not None
    if not ctx.is_kotlin:
        return False
    clean = strip_inline_comment(line)
    if ANDROID_LOG_IMPORT.match(clean) or ANDROID_LOG_FQN.search(clean):
        return True
    if ctx.android_log and ANDROID_LOG_CALL.search(clean):
        return True
    return PRINT_CALL.search(clean) is not None


def hit_log_tag(line: str, ctx: LineContext) -> bool:
    if not ctx.is_kotlin or is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    decl = TAG_DECL.search(line)
    if decl and decl.group(1).lower() in TAGISH_NAMES:
        return not decl.group(2).startswith(LOG_TAG_PREFIX)
    literal = LOGGER_LITERAL_TAG.search(line)
    if literal:
        return not literal.group(1).startswith(LOG_TAG_PREFIX)
    return False


def hit_uncancellable_run_catching(line: str, ctx: LineContext) -> bool:
    if not ctx.is_kotlin or is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    return UNCANCELLABLE_RUN_CATCHING.search(strip_inline_comment(line)) is not None


def hit_run_catching_require_service(line: str, ctx: LineContext) -> bool:
    if not ctx.is_kotlin or is_comment(line, in_block_comment=ctx.in_block_comment):
        return False

    clean = strip_inline_comment(line)
    has_rc = RUN_CATCHING_WORD.search(clean) is not None
    has_req = REQUIRE_SERVICE_WORD.search(clean) is not None

    if not has_rc and not has_req:
        return False

    if has_req:
        req_match = REQUIRE_SERVICE_WORD.search(clean)
        depth = 0
        prefix = clean[: req_match.start()]
        found_enclosing_rc = False

        for i in range(len(prefix) - 1, -1, -1):
            ch = prefix[i]
            if ch == "}":
                depth += 1
            elif ch == "{":
                if depth > 0:
                    depth -= 1
                else:
                    sub = prefix[:i]
                    if RUN_CATCHING_WORD.search(sub):
                        return True
                    if SCOPE_BOUNDARY.search(sub):
                        return False
                    break

        if not found_enclosing_rc:
            for line_idx in range(ctx.lineno - 2, max(-1, ctx.lineno - 42), -1):
                prev_line = ctx.lines[line_idx]
                if is_comment(prev_line):
                    continue
                prev_clean = strip_inline_comment(prev_line)
                for i in range(len(prev_clean) - 1, -1, -1):
                    ch = prev_clean[i]
                    if ch == "}":
                        depth += 1
                    elif ch == "{":
                        if depth > 0:
                            depth -= 1
                        else:
                            sub = prev_clean[:i]
                            if RUN_CATCHING_WORD.search(sub):
                                return True
                            if not sub.strip() and line_idx > 0:
                                above_line = strip_inline_comment(ctx.lines[line_idx - 1])
                                if RUN_CATCHING_WORD.search(above_line):
                                    return True
                            if SCOPE_BOUNDARY.search(sub):
                                return False
                            break

    if has_rc:
        rc_match = RUN_CATCHING_WORD.search(clean)
        depth = 0
        found_open = False
        first_rest = clean[rc_match.end() :]

        lines_to_scan = [(ctx.lineno, first_rest)] + [
            (i + 1, strip_inline_comment(ctx.lines[i]))
            for i in range(ctx.lineno, min(len(ctx.lines), ctx.lineno + 40))
        ]

        for lineno, text in lines_to_scan:
            if found_open and depth > 0:
                for req_m in REQUIRE_SERVICE_WORD.finditer(text):
                    prefix_depth = (
                        depth
                        + text[: req_m.start()].count("{")
                        - text[: req_m.start()].count("}")
                    )
                    if prefix_depth > 0:
                        return True

            for ch in text:
                if ch == "{":
                    depth += 1
                    found_open = True
                elif ch == "}":
                    if depth > 0:
                        depth -= 1
                        if depth == 0 and found_open:
                            return False

            if not found_open and lineno > ctx.lineno + 3:
                break

    return False


def _service_lookup_exempt_path(ctx: LineContext) -> bool:
    path = ctx.path.replace("\\", "/")
    if "/test/" in path or "/androidTest/" in path:
        return True
    return any(path.endswith(suffix) for suffix in SERVICE_LOOKUP_EXEMPT_SUFFIXES)


def _inside_ctor_param_list(ctx: LineContext, api_start: int) -> bool:
    depth = 0
    lower = max(0, ctx.lineno - 41)
    for idx in range(ctx.lineno - 1, lower - 1, -1):
        if idx >= len(ctx.lines):
            continue
        clean = strip_inline_comment(ctx.lines[idx])
        stop = api_start if idx == ctx.lineno - 1 else len(clean)
        for i in range(min(stop, len(clean)) - 1, -1, -1):
            ch = clean[i]
            if ch == ")":
                depth += 1
            elif ch == "(":
                if depth == 0:
                    prefix = clean[:i]
                    word = re.search(r"(\w+)\s*$", prefix)
                    if word and word.group(1) in ("requireService", "findService"):
                        continue
                    return bool(
                        CLASS_HEADER_WORD.search(prefix)
                        or re.search(r"\bconstructor\s*$", prefix)
                    )
                depth -= 1
    return False


def hit_ctor_service_default(line: str, ctx: LineContext) -> bool:
    if not ctx.is_kotlin or is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    if _service_lookup_exempt_path(ctx):
        return False
    clean = strip_inline_comment(line)
    if clean.lstrip().startswith(("import ", "package ")):
        return False
    api = SERVICE_API_WORD.search(clean)
    if not api:
        return False
    if GETTER_ASSIGNMENT.search(clean[: api.start()]):
        return False
    return _inside_ctor_param_list(ctx, api.start())


def _enclosing_block_is_class(ctx: LineContext) -> bool:
    depth = 0
    seeking = False
    lower = max(0, ctx.lineno - 401)
    for idx in range(ctx.lineno - 2, lower - 1, -1):
        if idx >= len(ctx.lines):
            continue
        clean = strip_inline_comment(ctx.lines[idx])
        if seeking:
            if CLASS_HEADER_WORD.search(clean):
                return True
            if FUN_WORD.search(clean):
                return False
            continue
        for i in range(len(clean) - 1, -1, -1):
            ch = clean[i]
            if ch == "}":
                depth += 1
            elif ch == "{":
                depth -= 1
                if depth < 0:
                    if CLASS_HEADER_WORD.search(clean) and not FUN_WORD.search(clean):
                        return True
                    if FUN_WORD.search(clean) or re.search(r"\binit\b", clean):
                        return False
                    seeking = True
                    break
    return False


def hit_eager_service_member(line: str, ctx: LineContext) -> bool:
    if not ctx.is_kotlin or is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    if _service_lookup_exempt_path(ctx):
        return False
    clean = strip_inline_comment(line)
    if not EAGER_SERVICE_MEMBER.match(clean):
        return False
    return _enclosing_block_is_class(ctx)


def hit_bare_catch(line: str, ctx: LineContext) -> bool:
    if not ctx.is_kotlin or is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    return BARE_CATCH.search(strip_inline_comment(line)) is not None


def hit_rounded_corner_shape(line: str, ctx: LineContext) -> bool:
    if not ctx.is_kotlin or is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    return ROUNDED_CORNER_SHAPE.search(strip_inline_comment(line)) is not None


def hit_content_description_i18n(line: str, ctx: LineContext) -> bool:
    if not ctx.is_kotlin or is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    literal_match = CONTENT_DESC_LITERAL.search(line)
    if literal_match and any(ord(c) > 127 for c in literal_match.group(1)):
        return True

    clean = strip_strings(line)
    if CONTENT_DESC_ASSIGN_I18N.search(clean):
        return True

    if CONTENT_DESC_TRAILING_ASSIGN.search(clean):
        for next_line in ctx.lines[ctx.lineno : ctx.lineno + 3]:
            stripped = strip_strings(next_line).strip()
            if not stripped or is_comment(next_line):
                continue
            if I18N_RESOURCE_CALL.search(stripped):
                return True
            break
    elif I18N_RESOURCE_CALL.search(clean):
        for prev_line in reversed(ctx.lines[max(0, ctx.lineno - 4) : ctx.lineno - 1]):
            stripped = strip_strings(prev_line).strip()
            if not stripped or is_comment(prev_line):
                continue
            if CONTENT_DESC_TRAILING_ASSIGN.search(stripped):
                return True
            break
    return False


def hit_settings_item_divider(line: str, ctx: LineContext) -> bool:
    if not ctx.is_kotlin or is_comment(line, in_block_comment=ctx.in_block_comment):
        return False
    path = ctx.path.replace("\\", "/")
    if not path.startswith(BUSINESS_MAIN_PREFIX):
        return False
    if "/preview/" in path or path.rsplit("/", 1)[-1].endswith("Preview.kt"):
        return False
    return SETTINGS_ITEM_DIVIDER.search(strip_inline_comment(line)) is not None


CODE_RULES: list[tuple[Rule, callable]] = [
    (
        Rule(
            name="monitor-lock",
            category=Category.SAFETY,
            severity=Severity.BLOCK,
            description="使用了监视器锁 synchronized",
            hint="改用 Mutex / 协程；确实需要时在本行或上一行加 // githooks:ignore monitor-lock",
        ),
        hit_monitor_lock,
    ),
    (
        Rule(
            name="uncancellable-run-catching",
            category=Category.SAFETY,
            severity=Severity.BLOCK,
            description="用了未处理协程取消的标准库 runCatching / mapCatching",
            hint="改用 runCatchingCancellable / mapCatchingCancellable；确实需要生吞取消时加 // githooks:ignore uncancellable-run-catching",
        ),
        hit_uncancellable_run_catching,
    ),
    (
        Rule(
            name="run-catching-require-service",
            category=Category.SAFETY,
            severity=Severity.BLOCK,
            description="使用了异常捕获或容错包装器包裹 requireService，可选服务应使用 findService",
            hint="改用 findService<T>()；确实需要时加 // githooks:ignore run-catching-require-service",
        ),
        hit_run_catching_require_service,
    ),
    (
        Rule(
            name="ctor-service-default",
            category=Category.SAFETY,
            severity=Severity.WARN,
            description="构造器参数默认值里调用了 requireService/findService",
            hint="参数里不要做服务定位；改在成员 getter 或函数体内调用，测试缝确有需要时加 // githooks:ignore ctor-service-default",
        ),
        hit_ctor_service_default,
    ),
    (
        Rule(
            name="eager-service-member",
            category=Category.SAFETY,
            severity=Severity.WARN,
            description="类成员属性在构造期急切调用了 requireService/findService",
            hint="改用 get() 惰性属性避免装配顺序耦合；确有需要时加 // githooks:ignore eager-service-member",
        ),
        hit_eager_service_member,
    ),
    (
        Rule(
            name="bare-catch",
            category=Category.SAFETY,
            severity=Severity.WARN,
            description="捕获了泛化异常 (Throwable/Exception)",
            hint="建议改用 runCatchingCancellable / tryOrNull，或捕获具体异常类型；确实需要时加 // githooks:ignore bare-catch",
        ),
        hit_bare_catch,
    ),
    (
        Rule(
            name="log-api",
            category=Category.SAFETY,
            severity=Severity.BLOCK,
            description="用了 android.util.Log / println，绕过业务 Logger",
            hint="改用 com.niki914.logging.Logger；或加 // githooks:ignore log-api",
        ),
        hit_log_api,
    ),
    (
        Rule(
            name="log-tag",
            category=Category.SAFETY,
            severity=Severity.WARN,
            description=f"日志 TAG 不以 {LOG_TAG_PREFIX} 开头",
            hint=f"改成 {LOG_TAG_PREFIX}<ClassName>；或加 // githooks:ignore log-tag",
        ),
        hit_log_tag,
    ),
    (
        Rule(
            name="rounded-corner-shape",
            category=Category.UI,
            severity=Severity.BLOCK,
            description="使用了 RoundedCornerShape，项目要求统一使用 G2 连续圆角",
            hint="改用 G2FieldShape / G2CardShape / G2BubbleShape；确实需要普通圆角时加 // githooks:ignore rounded-corner-shape",
        ),
        hit_rounded_corner_shape,
    ),
    (
        Rule(
            name="settings-item-divider",
            category=Category.UI,
            severity=Severity.BLOCK,
            description="业务页面手写了 SettingsItemDivider",
            hint="设置行改用 SettingsConnectedGroup，接缝由分组按主题绘制；整段文案和空状态继续用 SettingsGroupCard。确实要写时加 // githooks:ignore settings-item-divider",
        ),
        hit_settings_item_divider,
    ),
    (
        Rule(
            name="no-comment",
            category=Category.HYGIENE,
            severity=Severity.BLOCK,
            description="默认禁止注释、KDoc 与 Python docstring",
            hint="删除注释；确属非显而易见的外部约束/不变量时改写为 // WHY: 或 # WHY: <当前原因>；工具豁免用 githooks:ignore",
        ),
        hit_no_comment,
    ),
    (
        Rule(
            name="legacy-comment",
            category=Category.HYGIENE,
            severity=Severity.WARN,
            description="注释在描述已经被替换掉的旧状态",
            hint="只描述当前行为；或在本行或上一行加 // githooks:ignore legacy-comment",
        ),
        hit_legacy_comment,
    ),
    (
        Rule(
            name="inline-fqn",
            category=Category.HYGIENE,
            severity=Severity.WARN,
            description="内联写全限定名而不 import",
            hint="补 import；若为消歧义则加 // githooks:ignore inline-fqn",
        ),
        hit_inline_fqn,
    ),
    (
        Rule(
            name="content-description-i18n",
            category=Category.I18N,
            severity=Severity.BLOCK,
            description="contentDescription 使用了多语言资源或非英文文案，预期统一使用纯英文硬编码或 null",
            hint="改用纯英文字符串（如 \"Close\"、\"Clear\"）或 null；确实需要多语言时加 // githooks:ignore content-description-i18n",
        ),
        hit_content_description_i18n,
    ),
    (
        Rule(
            name="store-backup-pairing",
            category=Category.ARCHITECTURE,
            severity=Severity.BLOCK,
            description="新增了持久化 StoreDescriptor，但未在 BackupStore 中声明备份映射",
            hint="在 BackupModels/BackupStore 接入备份；若明确无需备份，在声明处加 // githooks:ignore store-backup-pairing <理由>",
        ),
        hit_store_backup_pairing,
    ),
]

CODE_RULE_DICT: dict[str, Rule] = {r.name: r for r, _ in CODE_RULES}


def file_context(lines: list[str]) -> LineContext:
    imported = frozenset(
        m.group(1).rsplit(".", 1)[-1] for m in map(IMPORT.match, lines) if m
    )
    return LineContext(
        imported=imported,
        android_log=any(
            not is_comment(l) and ANDROID_LOG_IMPORT.match(strip_inline_comment(l))
            for l in lines
        ),
        lines=tuple(lines),
    )


def swift_file_context(
    lines: list[str],
    raw: set[int] | None = None,
    block_comments: frozenset[int] = frozenset(),
) -> LineContext:
    os_log = False
    dispatch_queues: set[str] = set()
    raw_lines_set = raw or set()
    for lineno, line in enumerate(lines, 1):
        if lineno in raw_lines_set or lineno in block_comments:
            continue
        if is_comment(line):
            continue
        clean = strip_inline_comment(line, is_swift=True)
        if SWIFT_OS_IMPORT.match(clean):
            os_log = True
        for m in SWIFT_QUEUE_DECL.finditer(clean):
            name = m.group(1) or m.group(2)
            if name:
                dispatch_queues.add(name)
    return LineContext(
        imported=frozenset(),
        android_log=False,
        lines=tuple(lines),
        is_kotlin=False,
        is_swift=True,
        os_log=os_log,
        dispatch_queues=frozenset(dispatch_queues),
    )


def check_code_files(
    files: dict[str, str],
    candidates: dict[str, list[int]],
    active_rules: set[str] | None = None,
) -> CheckResult:
    findings: list[Finding] = []
    ignored_count = 0

    target_rules = [
        (r, fn)
        for r, fn in CODE_RULES
        if active_rules is None or r.name in active_rules
    ]

    for path, linenos in candidates.items():
        source = files.get(path)
        if source is None:
            continue
        lines = source.splitlines()
        normalized_path = path.replace("\\", "/")
        is_kotlin = normalized_path.endswith(".kt")
        is_swift = normalized_path.endswith(".swift")
        is_python = normalized_path.endswith(".py")
        is_shell = (
            normalized_path.endswith(".sh")
            or normalized_path == ".githooks/pre-commit"
            or normalized_path.endswith("/.githooks/pre-commit")
        )
        is_hash_lang = is_python or is_shell
        py_docstrings = collect_py_docstring_lines(source) if is_python else frozenset()
        raw = raw_lines(lines, source=source, is_python=is_python, is_swift=is_swift)
        block_comments = (
            frozenset()
            if is_hash_lang
            else collect_block_comment_lines(lines, raw, is_swift=is_swift)
        )
        if is_kotlin:
            ctx = file_context(lines)
        elif is_swift:
            ctx = swift_file_context(lines, raw=raw, block_comments=block_comments)
        else:
            ctx = LineContext(frozenset(), False, tuple(lines))
        file_ignores = extract_file_ignores(lines)

        for lineno in linenos:
            if lineno < 1 or lineno > len(lines) or (lineno in raw and lineno not in py_docstrings):
                continue
            line_text = lines[lineno - 1]
            line_ignores = extract_line_ignores(lines, lineno)
            allowed = file_ignores | line_ignores
            line_ctx = LineContext(
                ctx.imported,
                ctx.android_log,
                ctx.lines,
                lineno,
                path,
                is_kotlin=is_kotlin,
                is_hash_lang=is_hash_lang,
                is_shell=is_shell,
                in_block_comment=lineno in block_comments,
                py_docstrings=py_docstrings,
                is_swift=is_swift,
                os_log=ctx.os_log,
                dispatch_queues=ctx.dispatch_queues,
            )

            for rule, hit_fn in target_rules:
                if not hit_fn(line_text, line_ctx):
                    continue
                if is_rule_ignored(rule.name, allowed):
                    ignored_count += 1
                    continue

                findings.append(
                    Finding(
                        path=path,
                        lineno=lineno,
                        rule=rule.name,
                        category=rule.category.value,
                        severity=rule.severity.value,
                        message=rule.description,
                        hint=rule.hint,
                    )
                )

    return CheckResult(
        findings=findings,
        ignored=ignored_count,
        scanned_count=len(files),
    )
