from __future__ import annotations

import re

IGNORE_DIRECTIVE = re.compile(
    r"(?://|#|<!--)\s*githooks:ignore(-file)?\s+([\w,\-]+)"
)


def split_rules(text: str) -> set[str]:
    return {t.strip() for t in re.split(r"[,\s]+", text) if t.strip()}


def extract_file_ignores(lines: list[str]) -> set[str]:
    allowed: set[str] = set()
    for line in lines:
        if not line.lstrip().startswith(("//", "#", "<!--")):
            continue
        m = IGNORE_DIRECTIVE.search(line)
        if m and m.group(1):
            allowed |= split_rules(m.group(2))
    return allowed


def extract_line_ignores(lines: list[str], lineno: int) -> set[str]:
    allowed: set[str] = set()
    if lineno < 1 or lineno > len(lines):
        return allowed

    probes = [lines[lineno - 1]]
    if lineno >= 2:
        probes.append(lines[lineno - 2])

    for probe in probes:
        m = IGNORE_DIRECTIVE.search(probe)
        if m and not m.group(1):
            allowed |= split_rules(m.group(2))
    return allowed


def is_rule_ignored(rule_name: str, allowed_rules: set[str]) -> bool:
    return rule_name in allowed_rules or "all" in allowed_rules


def is_file_ignored(content: str, rule_name: str) -> bool:
    lines = content.splitlines()
    file_ignores = extract_file_ignores(lines)
    return is_rule_ignored(rule_name, file_ignores)
