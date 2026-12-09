from __future__ import annotations

from dataclasses import dataclass
from enum import Enum


class Severity(str, Enum):
    BLOCK = "block"
    WARN = "warn"


class Category(str, Enum):
    SAFETY = "safety"
    UI = "ui"
    HYGIENE = "hygiene"
    I18N = "i18n"
    ARCHITECTURE = "architecture"


@dataclass(frozen=True)
class Rule:
    name: str
    category: Category
    severity: Severity
    description: str
    hint: str


@dataclass(frozen=True)
class Finding:
    path: str
    lineno: int | None
    rule: str
    category: str
    severity: str
    message: str
    hint: str


@dataclass
class CheckResult:
    findings: list[Finding]
    ignored: int = 0
    scanned_count: int = 0
    notices: list[str] | None = None
