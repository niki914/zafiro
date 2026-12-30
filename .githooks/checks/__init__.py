from __future__ import annotations

from core.models import Category, Rule, Severity
from checks.code_rules import CODE_RULES, check_code_files
from checks.dir_rules import DIR_RULE_NAMES, DIR_RULES, check_directory_layout
from checks.strings_rules import (
    ALIGNMENT_RULE,
    APPLE_STRINGS_ALIGNMENT_RULE,
    LANGUAGE_UI_RULE,
    VERBOSE_UI_RULE,
    check_res_dir,
    reports_to_check_result,
)
from checks.tokens_rules import TOKEN_RULE, check_token_limits

ALL_RULES: list[Rule] = [
    *(r for r, _ in CODE_RULES),
    TOKEN_RULE,
    *DIR_RULES,
    ALIGNMENT_RULE,
    LANGUAGE_UI_RULE,
    VERBOSE_UI_RULE,
    APPLE_STRINGS_ALIGNMENT_RULE,
]

RULES_BY_NAME: dict[str, Rule] = {r.name: r for r in ALL_RULES}
ALL_RULE_NAMES: tuple[str, ...] = tuple(r.name for r in ALL_RULES)
