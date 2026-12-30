#!/usr/bin/env python3
from __future__ import annotations

import sys
import unittest
from pathlib import Path

HOOKS_DIR = Path(__file__).resolve().parent.parent
if str(HOOKS_DIR) not in sys.path:
    sys.path.insert(0, str(HOOKS_DIR))

from checks.strings_rules import (
    APP_MAIN_RES_DIR,
    KNOWN_LOCALES,
    LANGUAGE_UI_RULE,
    THEME_SETTINGS_PATH,
    check_res_dir,
    check_ui_language_registration,
    check_verbose_ui,
    get_effective_locales,
    parse_strings_xml,
    parse_ui_language_options,
    reports_to_check_result,
    tag_matches_locale,
)
from core.git import parse_name_status


class ParseStringsXmlTest(unittest.TestCase):
    def test_parse_normal_strings(self):
        xml = """<?xml version="1.0" encoding="utf-8"?>
        <resources>
            <string name="app_name">Zafiro</string>
            <string name="welcome">Hello %1$s</string>
        </resources>
        """
        parsed, err = parse_strings_xml(xml)
        self.assertIsNone(err)
        self.assertIsNotNone(parsed)
        self.assertEqual(parsed.total_count, 2)
        self.assertIn("app_name", parsed.all_keys)
        self.assertIn("welcome", parsed.translatable_keys)
        self.assertEqual(len(parsed.duplicates), 0)

    def test_untranslatable_flag(self):
        xml = """<?xml version="1.0" encoding="utf-8"?>
        <resources>
            <string name="app_name" translatable="false">Zafiro</string>
            <string name="action_ok">OK</string>
        </resources>
        """
        parsed, err = parse_strings_xml(xml)
        self.assertIsNone(err)
        self.assertIn("app_name", parsed.untranslatable_keys)
        self.assertNotIn("app_name", parsed.translatable_keys)


class VerboseUiTest(unittest.TestCase):
    def test_semicolon_is_flagged(self):
        xml = """<resources><string name="foo">请点击；继续操作</string></resources>"""
        warnings = check_verbose_ui(xml, "app/res/values/strings.xml")
        self.assertEqual(len(warnings), 1)
        self.assertIn("分号", warnings[0].reasons)

    def test_explanatory_parentheses_is_flagged(self):
        xml = """<resources><string name="foo">启用服务（推荐）</string></resources>"""
        warnings = check_verbose_ui(xml, "app/res/values/strings.xml")
        self.assertEqual(len(warnings), 1)
        self.assertIn("括号", warnings[0].reasons)

    def test_dynamic_format_placeholder_is_allowed(self):
        xml = """<resources><string name="foo">已选择 (%1$s) 个项目</string></resources>"""
        warnings = check_verbose_ui(xml, "app/res/values/strings.xml")
        self.assertEqual(len(warnings), 0)

    def test_code_syntax_is_allowed(self):
        xml = """<resources><string name="foo">调用 main() 函数</string></resources>"""
        warnings = check_verbose_ui(xml, "app/res/values/strings.xml")
        self.assertEqual(len(warnings), 0)


    def test_target_locale_verbose_ui_is_collected(self):
        files = {
            "app/src/main/res/values/strings.xml": '<resources><string name="k1">正常文案</string></resources>',
            "app/src/main/res/values-b+zh+Hant/strings.xml": '<resources><string name="k1">說明（括號解釋）</string></resources>',
        }
        rep = check_res_dir("/dummy", "app/src/main/res", lambda p: files.get(p), set(files.keys()))
        self.assertIsNotNone(rep)
        self.assertEqual(len(rep.verbose_warnings), 1)
        self.assertEqual(rep.verbose_warnings[0].key, "k1")
        self.assertIn("括号", rep.verbose_warnings[0].reasons)
        self.assertEqual(rep.verbose_warnings[0].path, "app/src/main/res/values-b+zh+Hant/strings.xml")


class AlignmentIntegrationTest(unittest.TestCase):
    def test_missing_and_extra_keys_flagged_in_check_result(self):
        base_xml = """<resources><string name="k1">A</string><string name="k2">B</string></resources>"""
        target_xml = """<resources><string name="k2">B</string><string name="k3">C</string></resources>"""

        files = {
            "app/src/main/res/values/strings.xml": base_xml,
            "app/src/main/res/values-en/strings.xml": target_xml,
        }

        from checks.strings_rules import ModuleReport, TargetLanguageReport
        rep = ModuleReport(
            res_dir="app/src/main/res",
            base_file="app/src/main/res/values/strings.xml",
            base_total=2,
            target_reports=[
                TargetLanguageReport(
                    path="app/src/main/res/values-en/strings.xml",
                    locale="values-en",
                    total_count=2,
                    missing_keys=("k1",),
                    extra_keys=("k3",),
                    duplicates=(),
                )
            ],
        )

        res = reports_to_check_result([rep], [])
        self.assertEqual(len(res.findings), 1)
        self.assertEqual(res.findings[0].rule, "strings-alignment")
        self.assertEqual(res.findings[0].category, "i18n")
        self.assertEqual(res.findings[0].severity, "block")
        self.assertIn("缺失键: [k1]", res.findings[0].message)


class DynamicLocaleDiscoveryTest(unittest.TestCase):
    def test_get_effective_locales_unions_base_and_discovered(self):
        base = ("values", "values-en")
        extra_paths = {"app/src/main/res/values-de/strings.xml", "app/src/main/res/values-fr/strings.xml"}
        effective, new_locales = get_effective_locales(
            root=None,
            res_dir="app/src/main/res",
            extra_paths=extra_paths,
            base_known=base,
        )
        self.assertEqual(effective, {"values", "values-en", "values-de", "values-fr"})
        self.assertEqual(new_locales, {"values-de", "values-fr"})

    def test_missing_expected_locale_in_res_dir_is_flagged(self):
        files = {
            "app/src/main/res/values/strings.xml": '<resources><string name="k1">A</string></resources>',
            "app/src/main/res/values-en/strings.xml": '<resources><string name="k1">A</string></resources>',
        }
        rep = check_res_dir(
            root="/dummy",
            res_dir="app/src/main/res",
            content_provider=lambda p: files.get(p),
            extra_paths=set(files.keys()),
            expected_locales={"values", "values-en", "values-de"},
        )
        self.assertIsNotNone(rep)
        self.assertTrue(rep.has_error)
        missing_reports = [t for t in rep.target_reports if "缺少语言资源文件" in (t.xml_error or "")]
        self.assertEqual(len(missing_reports), 1)
        self.assertEqual(missing_reports[0].locale, "values-de")
        self.assertIn("app/src/main/res/values-de/strings.xml", missing_reports[0].xml_error)


class ParseUiLanguageOptionsTest(unittest.TestCase):
    VALID_KT = """
    private const val LANGUAGE_TAG_ZH_CN = "zh-CN"
    private const val LANGUAGE_TAG_ZH_TW = "zh-TW"
    private const val LANGUAGE_TAG_EN = "en"
    private const val LANGUAGE_TAG_DE = "de"

    @Composable
    private fun languageOptions(): List<LanguageOption> {
        return listOf(
            LanguageOption(tag = "", label = "跟随系统"),
            LanguageOption(tag = LANGUAGE_TAG_ZH_CN, label = "简体中文"),
            LanguageOption(tag = LANGUAGE_TAG_ZH_TW, label = "繁體中文"),
            LanguageOption(tag = LANGUAGE_TAG_EN, label = "English"),
            LanguageOption(tag = LANGUAGE_TAG_DE, label = "Deutsch"),
        )
    }
    """

    def test_parse_valid_content(self):
        opts, err = parse_ui_language_options(self.VALID_KT, "ThemeSettingsContent.kt")
        self.assertIsNone(err)
        self.assertIsNotNone(opts)
        self.assertEqual(len(opts), 5)
        self.assertIn("zh-CN", opts)
        self.assertEqual(opts["de"], "Deutsch")
        self.assertIn("", opts)

    def test_missing_language_options_function_reports_actionable_error(self):
        refactored_kt = """
        // 重构：已改名为 getSupportedLocales
        fun getSupportedLocales(): List<LocaleItem> = emptyList()
        """
        opts, err = parse_ui_language_options(refactored_kt, "ThemeSettingsContent.kt")
        self.assertIsNone(opts)
        self.assertIsNotNone(err)
        self.assertIn("未匹配到 'languageOptions()' 函数声明", err)
        self.assertIn(".githooks/checks/strings_rules.py", err)

    def test_empty_options_reports_actionable_error(self):
        empty_kt = """
        fun languageOptions(): List<LanguageOption> {
            return emptyList()
        }
        """
        opts, err = parse_ui_language_options(empty_kt, "ThemeSettingsContent.kt")
        self.assertIsNone(opts)
        self.assertIsNotNone(err)
        self.assertIn("未解析到任何有效的 LanguageOption(...) 项", err)
        self.assertIn(".githooks/checks/strings_rules.py", err)


class CheckUiLanguageRegistrationTest(unittest.TestCase):
    THEME_KT = """
    private const val LANGUAGE_TAG_ZH_CN = "zh-CN"
    private const val LANGUAGE_TAG_EN = "en"

    private fun languageOptions(): List<LanguageOption> {
        return listOf(
            LanguageOption(tag = "", label = "跟随系统"),
            LanguageOption(tag = LANGUAGE_TAG_ZH_CN, label = "简体中文"),
            LanguageOption(tag = LANGUAGE_TAG_EN, label = "English"),
        )
    }
    """

    def test_missing_file_reports_actionable_finding(self):
        findings = check_ui_language_registration(
            app_res_locales={"values", "values-en"},
            content_provider=lambda p: None,
            theme_settings_path="ThemeSettingsContent.kt",
            app_res_dir="app/src/main/res",
        )
        self.assertEqual(len(findings), 1)
        self.assertEqual(findings[0].rule, "language-ui-registration")
        self.assertIn("未找到 UI 语言注册文件", findings[0].message)
        self.assertIn(".githooks/checks/strings_rules.py", findings[0].message)

    def test_refactored_content_reports_actionable_finding(self):
        refactored = "fun completelyDifferentCode() {}"
        findings = check_ui_language_registration(
            app_res_locales={"values", "values-en"},
            content_provider=lambda p: refactored,
            theme_settings_path="ThemeSettingsContent.kt",
            app_res_dir="app/src/main/res",
        )
        self.assertEqual(len(findings), 1)
        self.assertEqual(findings[0].rule, "language-ui-registration")
        self.assertIn("UI 语言注册解析失败", findings[0].message)
        self.assertIn("未匹配到 'languageOptions()' 函数声明", findings[0].message)

    def test_unregistered_locale_in_res_is_flagged(self):
        files = {
            "ThemeSettingsContent.kt": self.THEME_KT,
            "app/src/main/res/values-de/strings.xml": "<resources></resources>",
        }
        findings = check_ui_language_registration(
            app_res_locales={"values", "values-en", "values-de"},
            content_provider=lambda p: files.get(p),
            theme_settings_path="ThemeSettingsContent.kt",
            app_res_dir="app/src/main/res",
        )
        self.assertEqual(len(findings), 1)
        self.assertEqual(findings[0].rule, "language-ui-registration")
        self.assertIn("检测到语言资源目录 'values-de'", findings[0].message)
        self.assertIn("缺少对应 tag: 'de'", findings[0].message)
        self.assertIn("LanguageOption(tag = \"de\", label = \"...\")", findings[0].hint)

    def test_unregistered_locale_with_ignore_comment_passes(self):
        ignored_xml = '<!-- githooks:ignore-file language-ui-registration 暂不对外开放 -->\n<resources></resources>'
        files = {
            "ThemeSettingsContent.kt": self.THEME_KT,
            "app/src/main/res/values-de/strings.xml": ignored_xml,
        }
        findings = check_ui_language_registration(
            app_res_locales={"values", "values-en", "values-de"},
            content_provider=lambda p: files.get(p),
            theme_settings_path="ThemeSettingsContent.kt",
            app_res_dir="app/src/main/res",
        )
        self.assertEqual(len(findings), 0)

    def test_registered_tag_missing_resource_dir_is_flagged(self):
        theme_with_extra = """
        private fun languageOptions(): List<LanguageOption> {
            return listOf(
                LanguageOption(tag = "", label = "跟随系统"),
                LanguageOption(tag = "fr", label = "Français"),
            )
        }
        """
        findings = check_ui_language_registration(
            app_res_locales={"values"},
            content_provider=lambda p: theme_with_extra,
            theme_settings_path="ThemeSettingsContent.kt",
            app_res_dir="app/src/main/res",
        )
        self.assertEqual(len(findings), 1)
        self.assertEqual(findings[0].rule, "language-ui-registration")
        self.assertIn("UI 语言选项中注册了 tag: 'fr'", findings[0].message)
        self.assertIn("未找到对应的 values 资源目录", findings[0].message)

    def test_aligned_locales_pass_cleanly(self):
        files = {
            "ThemeSettingsContent.kt": self.THEME_KT,
            "app/src/main/res/values/strings.xml": "<resources></resources>",
            "app/src/main/res/values-en/strings.xml": "<resources></resources>",
        }
        findings = check_ui_language_registration(
            app_res_locales={"values", "values-en"},
            content_provider=lambda p: files.get(p),
            theme_settings_path="ThemeSettingsContent.kt",
            app_res_dir="app/src/main/res",
        )
        self.assertEqual(len(findings), 0)


class AppleStringsParserTest(unittest.TestCase):
    def test_parse_escapes_comments_and_multiline(self):
        from checks.strings_rules import parse_apple_strings

        content = (
            "// line comment\n"
            "/* block\n"
            "   comment */\n"
            '"a.escaped" = "hi \\"world\\" \\\\ \\n \\t \\r \\u4e2d";\n'
            '"b.multi" = "line1\n'
            'line2";\n'
            '"key \\"q\\"" = "val";\n'
        )
        parsed = parse_apple_strings(content)
        self.assertEqual(parsed.errors, ())
        self.assertEqual(parsed.duplicates, ())
        self.assertEqual(len(parsed.entries), 3)
        self.assertEqual(parsed.by_key["a.escaped"].value, 'hi "world" \\ \n \t \r 中')
        self.assertEqual(parsed.by_key["a.escaped"].lineno, 4)
        self.assertEqual(parsed.by_key["b.multi"].value, "line1\nline2")
        self.assertEqual(parsed.by_key["b.multi"].lineno, 5)
        self.assertEqual(parsed.by_key["b.multi"].end_lineno, 6)
        self.assertEqual(parsed.by_key['key "q"'].value, "val")
        self.assertEqual(parsed.by_key['key "q"'].lineno, 7)

    def test_parse_malformed_syntax_and_line_numbers(self):
        from checks.strings_rules import parse_apple_strings

        missing_semi = '"a" = "1"\n"b" = "2";\n'
        parsed = parse_apple_strings(missing_semi)
        self.assertEqual(len(parsed.errors), 1)
        self.assertEqual(parsed.errors[0][0], 1)
        self.assertIn("分号", parsed.errors[0][1])

        unterminated = '"a" = "1";\n"b" = "oops\n'
        parsed = parse_apple_strings(unterminated)
        self.assertEqual(len(parsed.errors), 1)
        self.assertEqual(parsed.errors[0][0], 2)
        self.assertIn("未闭合", parsed.errors[0][1])

        missing_eq = '"a" "1";\n'
        parsed = parse_apple_strings(missing_eq)
        self.assertEqual(len(parsed.errors), 1)
        self.assertEqual(parsed.errors[0][0], 1)

        bad_unicode = '"a" = "\\u12zz";\n'
        parsed = parse_apple_strings(bad_unicode)
        self.assertEqual(len(parsed.errors), 1)
        self.assertEqual(parsed.errors[0][0], 1)

        unclosed_comment = '/* oops\n"a" = "1";\n'
        parsed = parse_apple_strings(unclosed_comment)
        self.assertEqual(len(parsed.errors), 1)
        self.assertEqual(parsed.errors[0][0], 1)

    def test_parse_duplicate_keys(self):
        from checks.strings_rules import parse_apple_strings

        content = '"dup" = "first";\n"ok" = "1";\n"dup" = "second";\n'
        parsed = parse_apple_strings(content)
        self.assertEqual(parsed.errors, ())
        self.assertEqual(parsed.duplicates, (("dup", 3),))
        self.assertEqual(parsed.by_key["dup"].value, "first")


class AppleStringsAlignmentTest(unittest.TestCase):
    PARENT = "appleApp/Zafiro/Resources"
    TABLE = "Localizable.strings"

    def _check(self, files, active_rules=None):
        from checks.strings_rules import check_apple_strings_group

        return check_apple_strings_group(
            self.PARENT,
            self.TABLE,
            {loc: f"{self.PARENT}/{loc}.lproj/{self.TABLE}" for loc in files},
            lambda p: files.get(p.split("/")[-2].removesuffix(".lproj")),
            active_rules=active_rules,
        )

    def test_valid_group_with_positional_reorder_and_percent_escape(self):
        files = {
            "en": (
                '"greet" = "%@ has %lld items (50% off, 100%%)";\n'
                '"key.spec %@" = "Hello %@";\n'
            ),
            "zh-Hans": (
                '"greet" = "%2$lld 项属于 %1$@ 100%%";\n'
                '"key.spec %@" = "你好 %@";\n'
            ),
            "ja": (
                '"greet" = "%@ は %lld 件 100%%";\n'
                '"key.spec %@" = "こんにちは %1$@";\n'
            ),
        }
        self.assertEqual(self._check(files), [])

    def test_missing_anchor_locale_blocked(self):
        files = {"zh-Hans": '"a" = "甲";\n'}
        findings = self._check(files)
        self.assertEqual(len(findings), 1)
        self.assertEqual(findings[0].rule, "apple-strings-alignment")
        self.assertEqual(findings[0].path, f"{self.PARENT}/en.lproj/{self.TABLE}")
        self.assertIn("缺少基准语言文件", findings[0].message)

    def test_empty_group_returns_no_findings(self):
        self.assertEqual(self._check({}), [])

    def test_invalid_printf_specifiers_rejected(self):
        files = {
            "en": (
                '"zero" = "%0$@";\n'
                '"mixed" = "%@";\n'
                '"mixed_pair" = "%@ %lld";\n'
                '"conflict" = "%@ %lld";\n'
                '"reordered" = "%@ %lld";\n'
            ),
            "zh-Hans": (
                '"zero" = "%0$@";\n'
                '"mixed" = "%1$@ %@";\n'
                '"mixed_pair" = "%2$lld %@";\n'
                '"conflict" = "%1$@ %1$lld";\n'
                '"reordered" = "%2$lld %1$@";\n'
            ),
        }
        findings = self._check(files)
        msgs = [(f.path.split("/")[-2], f.lineno, f.message) for f in findings]
        self.assertTrue(any(loc == "en.lproj" and ln == 1 and "从 1 开始" in m for loc, ln, m in msgs))
        self.assertTrue(any(loc == "zh-Hans.lproj" and ln == 1 and "从 1 开始" in m for loc, ln, m in msgs))
        self.assertTrue(any(loc == "zh-Hans.lproj" and ln == 2 and "不能混用" in m for loc, ln, m in msgs))
        self.assertTrue(any(loc == "zh-Hans.lproj" and ln == 3 and "不能混用" in m for loc, ln, m in msgs))
        self.assertTrue(any(loc == "zh-Hans.lproj" and ln == 4 and "类型冲突" in m for loc, ln, m in msgs))
        self.assertFalse(any("[reordered]" in m for _, _, m in msgs))
        self.assertEqual(len(findings), 5)

    def test_missing_extra_empty_and_duplicate_keys(self):
        files = {
            "en": (
                '"a" = "Alpha";\n'
                '"b" = "Beta";\n'
                '"empty.ok" = "";\n'
            ),
            "zh-Hans": (
                '"b" = "";\n'
                '"c" = "丙";\n'
                '"c" = "丁";\n'
                '"empty.ok" = "";\n'
            ),
        }
        findings = self._check(files)
        msgs = [(f.lineno, f.message) for f in findings]
        self.assertTrue(any("重复键 [c]" in m and ln == 3 for ln, m in msgs))
        self.assertTrue(any("缺少键 [a]" in m for _, m in msgs))
        self.assertTrue(any("多余键 [c]" in m and ln == 2 for ln, m in msgs))
        self.assertTrue(any("[b]" in m and "译文为空" in m and ln == 1 for ln, m in msgs))
        self.assertFalse(any("[empty.ok]" in m for _, m in msgs))

    def test_format_specifier_mismatch_and_key_ignored(self):
        files = {
            "en": (
                '"approval.intro %@" = "Approve %@ in %lld s";\n'
                '"plain %lld" = "No placeholder";\n'
                '"ratio" = "Rate %.1f";\n'
            ),
            "zh-Hans": (
                '"approval.intro %@" = "在 %2$@ 秒内批准 %1$@";\n'
                '"plain %lld" = "无占位符";\n'
                '"ratio" = "比率 %f";\n'
            ),
        }
        findings = self._check(files)
        self.assertEqual(len(findings), 2)
        self.assertTrue(any("[approval.intro %@]" in f.message and f.lineno == 1 for f in findings))
        self.assertTrue(any("[ratio]" in f.message and f.lineno == 3 for f in findings))

    def test_missing_single_placeholder_rejected(self):
        files = {
            "en": '"pair" = "%@ %lld";\n',
            "zh-Hans": '"pair" = "%1$@";\n',
        }
        findings = self._check(files)
        self.assertEqual(len(findings), 1)
        self.assertIn("格式占位符不一致", findings[0].message)

    def test_path_filter_excludes_build_dirs(self):
        from checks.strings_rules import is_apple_strings_path, parse_apple_strings_group

        self.assertEqual(
            parse_apple_strings_group("appleApp/Zafiro/Resources/en.lproj/Localizable.strings"),
            ("appleApp/Zafiro/Resources", "en", "Localizable.strings"),
        )
        self.assertEqual(
            parse_apple_strings_group("en.lproj/InfoPlist.strings"),
            ("", "en", "InfoPlist.strings"),
        )
        self.assertFalse(is_apple_strings_path("appleApp/build/en.lproj/Localizable.strings"))
        self.assertFalse(is_apple_strings_path("appleApp/DerivedData/en.lproj/Localizable.strings"))
        self.assertFalse(is_apple_strings_path("appleApp/SourcePackages/en.lproj/Localizable.strings"))
        self.assertFalse(is_apple_strings_path("appleApp/.swiftpm/en.lproj/Localizable.strings"))
        self.assertFalse(is_apple_strings_path(".git/en.lproj/Localizable.strings"))
        self.assertFalse(is_apple_strings_path("appleApp/Zafiro/Resources/Localizable.xcstrings"))

    def test_apple_verbose_ui_detection_and_ignores(self):
        from checks.strings_rules import check_apple_verbose_ui

        zh_path = "appleApp/Zafiro/Resources/zh-Hans.lproj/Localizable.strings"
        content = (
            '"ok" = "已选择 (%@) 项 (%1$lld) 比例 (%.1f)";\n'
            '"semi" = "第一句；第二句";\n'
            '"semi.en" = "a; b";\n'
            '"paren.zh" = "端点（Endpoint）";\n'
            '"paren.en" = "接口地址 (URL)";\n'
            '"ignored.same" = "保留（说明）"; // githooks:ignore verbose-ui\n'
            '// githooks:ignore verbose-ui\n'
            '"ignored.prev" = "保留分号；说明";\n'
        )
        findings = check_apple_verbose_ui(zh_path, content)
        by_line = {f.lineno: f for f in findings}
        self.assertEqual(sorted(by_line.keys()), [2, 3, 4, 5])
        for f in findings:
            self.assertEqual(f.rule, "verbose-ui")
            self.assertEqual(f.category, "ui")
            self.assertEqual(f.severity, "warn")
            self.assertEqual(f.path, zh_path)
        self.assertIn("分号", by_line[2].message)
        self.assertIn("分号", by_line[3].message)
        self.assertIn("括号", by_line[4].message)
        self.assertIn("括号", by_line[5].message)

        file_ignored = '// githooks:ignore-file verbose-ui\n"a" = "说明（解释）";\n'
        self.assertEqual(check_apple_verbose_ui(zh_path, file_ignored), [])

        en_path = "appleApp/Zafiro/Resources/en.lproj/Localizable.strings"
        self.assertEqual(check_apple_verbose_ui(en_path, '"a" = "Hello; world (ok)";\n'), [])

        hant_path = "appleApp/Zafiro/Resources/zh-Hant.lproj/Localizable.strings"
        self.assertEqual(check_apple_verbose_ui(hant_path, '"a" = "說明（註解）";\n'), [])

    def test_group_verbose_only_mode(self):
        files = {
            "en": '"a" = "Hello %@";\n"missing" = "Missing";\n',
            "zh-Hans": '"a" = "你好（World）";\n',
        }
        findings = self._check(files, active_rules={"verbose-ui"})
        self.assertEqual(len(findings), 1)
        self.assertEqual(findings[0].rule, "verbose-ui")
        self.assertEqual(findings[0].lineno, 1)


if __name__ == "__main__":
    unittest.main()
