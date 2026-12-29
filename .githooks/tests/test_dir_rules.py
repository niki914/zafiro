#!/usr/bin/env python3
from __future__ import annotations

import sys
import unittest
from pathlib import Path

HOOKS_DIR = Path(__file__).resolve().parent.parent
if str(HOOKS_DIR) not in sys.path:
    sys.path.insert(0, str(HOOKS_DIR))

from checks.dir_rules import check_directory_layout


class DirRulesTest(unittest.TestCase):
    def test_dir_file_count_and_nesting_depth(self):
        crowded_dir = [
            f"app/src/main/java/com/niki914/zafiro/feature/F{i}.kt" for i in range(13)
        ]
        deep_file = "app/src/main/java/com/niki914/zafiro/a/b/c/d/e/Deep.kt"
        excluded_libs = [
            f"libs/libterm/src/main/java/com/niki914/term/T{i}.kt" for i in range(20)
        ]
        generated = [
            f"app/src/main/java/com/niki914/zafiro/gen/Foo{i}Binding.kt" for i in range(20)
        ]
        all_paths = crowded_dir + [deep_file] + excluded_libs + generated

        res = check_directory_layout(all_paths)
        self.assertEqual(
            [(f.path, f.rule, f.severity) for f in res.findings],
            [
                ("app/src/main/java/com/niki914/zafiro/a/b/c/d/e", "dir-nesting-depth", "warn"),
                ("app/src/main/java/com/niki914/zafiro/feature", "dir-file-count", "warn"),
            ],
        )

    def test_added_paths_only_reports_touched_directory(self):
        crowded_dir = [
            f"app/src/main/java/com/niki914/zafiro/feature/F{i}.kt" for i in range(13)
        ]
        deep_file = "app/src/main/java/com/niki914/zafiro/a/b/c/d/e/Deep.kt"
        res = check_directory_layout(
            crowded_dir + [deep_file],
            added_paths={"app/src/main/java/com/niki914/zafiro/feature/F0.kt"},
        )
        self.assertEqual(
            [(f.path, f.rule) for f in res.findings],
            [("app/src/main/java/com/niki914/zafiro/feature", "dir-file-count")],
        )

    def test_module_file_count(self):
        module_files = [
            f"agent-runtime/src/main/java/com/niki914/zafiro/sub{i // 10}/F{i}.kt"
            for i in range(81)
        ]
        res = check_directory_layout(module_files)
        self.assertEqual(
            [(f.path, f.rule, f.severity) for f in res.findings],
            [("agent-runtime/src/main", "module-file-count", "warn")],
        )

    def test_scope_filters_findings(self):
        all_paths = [
            f"app/src/main/java/com/niki914/zafiro/feature/F{i}.kt" for i in range(13)
        ] + [
            f"ui-kit/src/main/java/com/niki914/uikit/crowded/C{i}.kt" for i in range(13)
        ]
        res = check_directory_layout(all_paths, scope=["ui-kit/"])
        self.assertEqual(
            [(f.path, f.rule) for f in res.findings],
            [("ui-kit/src/main/java/com/niki914/uikit/crowded", "dir-file-count")],
        )

    def test_swift_dir_limits_and_skips_module_file_count(self):
        crowded = [f"appleApp/Zafiro/Features/Crowded/F{i}.swift" for i in range(13)]
        spread = [f"appleApp/Zafiro/Features/Mod{i // 10}/S{i}.swift" for i in range(85)]
        deep = ["appleApp/Zafiro/A/B/C/D/E/Deep.swift"]
        ok_depth = ["appleApp/Zafiro/A/B/C/D/Ok.swift"]
        build_files = [f"appleApp/build/Gen/B{i}.swift" for i in range(20)]
        gen_files = [f"appleApp/Zafiro/Gen/G{i}.generated.swift" for i in range(20)]

        res = check_directory_layout(
            crowded + spread + deep + ok_depth + build_files + gen_files
        )
        self.assertEqual(
            [(f.path, f.rule, f.severity) for f in res.findings],
            [
                ("appleApp/Zafiro/A/B/C/D/E", "dir-nesting-depth", "warn"),
                ("appleApp/Zafiro/Features/Crowded", "dir-file-count", "warn"),
            ],
        )

    def test_scope_respects_directory_boundaries(self):
        from core.git import path_in_scope

        paths = [
            "appleApp/Zafiro/A/B/C/D/E/Deep.swift",
            "app/src/main/java/com/niki914/zafiro/a/b/c/d/e/Deep.kt",
        ]
        res = check_directory_layout(paths, scope=["app"])
        self.assertEqual(
            [(f.path, f.rule) for f in res.findings],
            [("app/src/main/java/com/niki914/zafiro/a/b/c/d/e", "dir-nesting-depth")],
        )
        self.assertFalse(path_in_scope("appleApp/Zafiro/App.swift", ["app"]))
        self.assertTrue(path_in_scope("appleApp/Zafiro/App.swift", ["appleApp"]))
        self.assertTrue(path_in_scope("appleApp/Zafiro/App.swift", ["appleApp/"]))
        self.assertTrue(path_in_scope("app/src/main", ["app/src/main/java"], allow_ancestor=True))
        self.assertFalse(path_in_scope("app/src/main/Foo.kt", ["app/src/main/Foo"]))


if __name__ == "__main__":
    unittest.main()
