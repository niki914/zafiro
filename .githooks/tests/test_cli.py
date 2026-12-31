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
        self.assertIn("apple-strings-alignment", rules)
        self.assertIn("language-ui-registration", rules)
        self.assertIn("content-description-i18n", rules)
        self.assertIn("rounded-corner-shape", rules)
        self.assertIn("store-backup-pairing", rules)
        self.assertIn("no-comment", rules)
        self.assertIn("dir-file-count", rules)
        self.assertIn("dir-nesting-depth", rules)
        self.assertIn("module-file-count", rules)
        self.assertEqual(len(rules), 23)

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
                "ctor-service-default",
                "eager-service-member",
                "bare-catch",
                "log-api",
                "log-tag",
            },
        )

        i18n_rules = resolve_active_rules(["i18n"], None)
        self.assertEqual(
            i18n_rules,
            {
                "strings-alignment",
                "apple-strings-alignment",
                "content-description-i18n",
                "language-ui-registration",
            },
        )

    def test_specific_rule_filter(self):
        rules = resolve_active_rules(None, ["monitor-lock,log-api"])
        self.assertEqual(rules, {"monitor-lock", "log-api"})

    def test_strings_wrapper_rules_resolve_both_alignment_and_verbose_ui(self):
        from check_strings import STRING_RULE_NAMES
        rules = resolve_active_rules(None, [",".join(STRING_RULE_NAMES)])
        self.assertEqual(
            rules,
            {
                "strings-alignment",
                "verbose-ui",
                "language-ui-registration",
                "apple-strings-alignment",
            },
        )

    def test_code_wrapper_rules_resolve_only_code_rules(self):
        from check import RULE_NAMES
        rules = resolve_active_rules(None, [",".join(RULE_NAMES)])
        self.assertEqual(len(rules), 15)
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


class WarnDedupePrintTest(unittest.TestCase):
    def test_warn_findings_print_once_per_rule(self):
        import io
        from contextlib import redirect_stdout

        from core.models import Finding
        from core.reporter import print_findings

        findings = [
            Finding("a.kt", 3, "ctor-service-default", "safety", "warn", "msg", "hint-text"),
            Finding("b.kt", 7, "ctor-service-default", "safety", "warn", "msg", "hint-text"),
            Finding("a.kt", 9, "ctor-service-default", "safety", "warn", "msg", "hint-text"),
        ]
        out = io.StringIO()
        with redirect_stdout(out):
            code = print_findings(findings, 0)
        text = out.getvalue()
        self.assertEqual(code, 0)
        self.assertEqual(text.count("ctor-service-default"), 1)
        self.assertEqual(text.count("hint-text"), 1)
        self.assertIn("a.kt:3", text)
        self.assertIn("b.kt:7", text)
        self.assertIn("a.kt:9", text)
        self.assertIn("共 3 处", text)


class AppleStringsCliDiscoveryTest(unittest.TestCase):
    def _git(self, repo: Path, *args: str) -> None:
        import subprocess

        subprocess.run(
            ["git", "-C", str(repo), *args],
            check=True,
            capture_output=True,
            text=True,
        )

    def _write(self, repo: Path, rel: str, text: str) -> Path:
        p = repo / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(text, encoding="utf-8")
        return p

    def test_all_worktree_and_staged_discovery_and_build_exclusion(self):
        import tempfile
        from cli import run_checks

        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            self._git(repo, "init")
            self._git(repo, "config", "user.email", "test@example.com")
            self._git(repo, "config", "user.name", "Test")

            en = "appleApp/Zafiro/Resources/en.lproj/Localizable.strings"
            zh = "appleApp/Zafiro/Resources/zh-Hans.lproj/Localizable.strings"
            build = "appleApp/build/en.lproj/Localizable.strings"
            self._write(repo, en, '"a" = "Alpha";\n"b" = "Beta";\n')
            self._write(repo, zh, '"a" = "甲";\n"b" = "乙";\n')
            self._write(repo, build, '"broken =\n')
            self._git(repo, "add", "-A")
            self._git(repo, "commit", "-m", "init")

            res_all = run_checks(str(repo), {"apple-strings-alignment", "verbose-ui"}, "all", [])
            self.assertEqual(res_all.findings, [])

            self._write(repo, en, '"a" = "Alpha";\n"b" = "Beta";\n"c" = "Gamma";\n')
            res_wt = run_checks(str(repo), {"apple-strings-alignment", "verbose-ui"}, "worktree", [])
            self.assertEqual(len(res_wt.findings), 1)
            self.assertEqual(res_wt.findings[0].path, zh)
            self.assertIn("缺少键 [c]", res_wt.findings[0].message)

            self._git(repo, "add", en)
            res_staged = run_checks(str(repo), {"apple-strings-alignment", "verbose-ui"}, "staged", [])
            self.assertEqual(len(res_staged.findings), 1)
            self.assertEqual(res_staged.findings[0].path, zh)
            self.assertIn("缺少键 [c]", res_staged.findings[0].message)

            self._write(repo, zh, '"a" = "甲";\n"b" = "乙";\n"c" = "丙（解释）";\n')
            res_verbose = run_checks(str(repo), {"verbose-ui"}, "worktree", [])
            self.assertEqual(len(res_verbose.findings), 1)
            self.assertEqual(res_verbose.findings[0].rule, "verbose-ui")
            self.assertEqual(res_verbose.findings[0].lineno, 3)

            self._git(repo, "add", zh)
            self._git(repo, "rm", "--cached", en)
            res_del = run_checks(str(repo), {"apple-strings-alignment"}, "staged", [])
            self.assertEqual(len(res_del.findings), 1)
            self.assertEqual(res_del.findings[0].path, en)
            self.assertIn("缺少基准语言文件", res_del.findings[0].message)

            self._git(repo, "rm", "--cached", zh)
            res_del_all = run_checks(str(repo), {"apple-strings-alignment"}, "staged", [])
            self.assertEqual(res_del_all.findings, [])

    def test_code_token_and_dir_rules_ignore_strings_files(self):
        from checks.code_rules import is_general_code_path
        from checks.dir_rules import is_source_file
        from checks.tokens_rules import TARGET_SUFFIXES

        rel = "appleApp/Zafiro/Resources/zh-Hans.lproj/Localizable.strings"
        self.assertFalse(is_general_code_path(rel))
        self.assertFalse(is_source_file(rel))
        self.assertFalse(rel.endswith(TARGET_SUFFIXES))


if __name__ == "__main__":
    unittest.main()
