#!/usr/bin/env python3
from __future__ import annotations

import sys
import unittest
from pathlib import Path

HOOKS_DIR = Path(__file__).resolve().parent.parent
if str(HOOKS_DIR) not in sys.path:
    sys.path.insert(0, str(HOOKS_DIR))

from cli import resolve_active_rules
from core.models import Category


class CliResolutionTest(unittest.TestCase):
    def test_default_resolves_all_rules(self):
        rules = resolve_active_rules(None, None)
        self.assertIn("monitor-lock", rules)
        self.assertIn("file-token-limit", rules)
        self.assertIn("strings-alignment", rules)
        self.assertIn("language-ui-registration", rules)
        self.assertIn("content-description-i18n", rules)
        self.assertIn("rounded-corner-shape", rules)
        self.assertIn("store-backup-pairing", rules)
        self.assertIn("no-comment", rules)
        self.assertIn("dir-file-count", rules)
        self.assertIn("dir-nesting-depth", rules)
        self.assertIn("module-file-count", rules)
        self.assertEqual(len(rules), 20)

    def test_category_filter_limits_rules(self):
        rules = resolve_active_rules(["ui"], None)
        self.assertEqual(rules, {"rounded-corner-shape", "settings-item-divider", "verbose-ui"})

        arch_rules = resolve_active_rules(["architecture"], None)
        self.assertEqual(
            arch_rules,
            {
                "file-token-limit",
                "store-backup-pairing",
                "dir-file-count",
                "dir-nesting-depth",
                "module-file-count",
            },
        )

        hygiene_rules = resolve_active_rules(["hygiene"], None)
        self.assertEqual(hygiene_rules, {"no-comment", "legacy-comment", "inline-fqn"})

        safety_rules = resolve_active_rules(["safety"], None)
        self.assertEqual(
            safety_rules,
            {
                "monitor-lock",
                "uncancellable-run-catching",
                "run-catching-require-service",
                "bare-catch",
                "log-api",
                "log-tag",
            },
        )

        i18n_rules = resolve_active_rules(["i18n"], None)
        self.assertEqual(
            i18n_rules,
            {"strings-alignment", "content-description-i18n", "language-ui-registration"},
        )

    def test_specific_rule_filter(self):
        rules = resolve_active_rules(None, ["monitor-lock,log-api"])
        self.assertEqual(rules, {"monitor-lock", "log-api"})

    def test_strings_wrapper_rules_resolve_both_alignment_and_verbose_ui(self):
        from check_strings import STRING_RULE_NAMES
        rules = resolve_active_rules(None, [",".join(STRING_RULE_NAMES)])
        self.assertEqual(rules, {"strings-alignment", "verbose-ui", "language-ui-registration"})

    def test_code_wrapper_rules_resolve_only_code_rules(self):
        from check import RULE_NAMES
        rules = resolve_active_rules(None, [",".join(RULE_NAMES)])
        self.assertEqual(len(rules), 13)
        self.assertIn("no-comment", rules)
        self.assertNotIn("strings-alignment", rules)
        self.assertNotIn("verbose-ui", rules)
        self.assertNotIn("language-ui-registration", rules)
        self.assertNotIn("file-token-limit", rules)
        self.assertNotIn("dir-file-count", rules)

    def test_hooks_directory_passes_comment_rules(self):
        from checks.code_rules import check_code_files, is_general_code_path

        repo_root = HOOKS_DIR.parent
        files: dict[str, str] = {}
        candidates: dict[str, list[int]] = {}
        for path in sorted(HOOKS_DIR.rglob("*")):
            if not path.is_file() or "__pycache__" in path.parts:
                continue
            rel = path.relative_to(repo_root).as_posix()
            if not is_general_code_path(rel):
                continue
            text = path.read_text(encoding="utf-8", errors="replace")
            files[rel] = text
            candidates[rel] = list(range(1, len(text.splitlines()) + 1))

        res = check_code_files(files, candidates, {"no-comment", "legacy-comment"})
        self.assertEqual(res.findings, [])


if __name__ == "__main__":
    unittest.main()
