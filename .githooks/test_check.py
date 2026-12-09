#!/usr/bin/env python3
from __future__ import annotations

import unittest

from check import RULE_NAMES, SEVERITY, collect_findings, excluded, parse_diff


def findings_for(source: str, rules: tuple[str, ...] = RULE_NAMES):
    lines = list(range(1, len(source.splitlines()) + 1))
    return collect_findings({"f.kt": source}, {"f.kt": lines}, rules)


def rules_hit(source: str, rules: tuple[str, ...] = RULE_NAMES) -> list[str]:
    return [f.rule for f in findings_for(source, rules)[0]]


class ParseDiffTest(unittest.TestCase):
    DIFF = (
        "diff --git a/a.kt b/a.kt\n"
        "--- a/a.kt\n"
        "+++ b/a.kt\n"
        "@@ -1,2 +1,3 @@\n"
        "+first\n"
        " second\n"
        "+third\n"
        "diff --git a/b.md b/b.md\n"
        "--- a/b.md\n"
        "+++ b/b.md\n"
        "@@ -0,0 +1,1 @@\n"
        "+doc\n"
    )

    def test_added_lines_are_collected_with_line_numbers(self):
        self.assertEqual(parse_diff(self.DIFF), {"a.kt": [1, 3]})

    def test_non_kotlin_files_are_skipped(self):
        self.assertNotIn("b.md", parse_diff(self.DIFF))


class MonitorLockTest(unittest.TestCase):
    def test_synchronized_is_flagged(self):
        self.assertEqual(rules_hit("    synchronized(lock) { x() }\n"), ["monitor-lock"])

    def test_annotation_is_flagged(self):
        self.assertEqual(rules_hit("@Synchronized\nfun f() {}\n"), ["monitor-lock"])

    def test_mention_in_comment_is_not_flagged(self):
        self.assertEqual(rules_hit("// WHY: 不用 synchronized，改用 Mutex\n"), [])
        self.assertEqual(rules_hit("// 不用 synchronized，改用 Mutex\n", ("monitor-lock",)), [])


class NoCommentTest(unittest.TestCase):
    def test_regular_and_trailing_comments_are_flagged(self):
        self.assertEqual(rules_hit("// plain comment\n"), ["no-comment"])
        self.assertEqual(rules_hit("val a = 1 // trailing\n"), ["no-comment"])

    def test_why_and_ignore_and_url_are_allowed(self):
        src = (
            "// WHY: Android Binder requires flat payload\n"
            "// githooks:ignore-file log-api\n"
            'val url = "https://example.invalid/a/b"\n'
        )
        self.assertEqual(rules_hit(src), [])


class LegacyCommentTest(unittest.TestCase):
    def test_chinese_change_narration_is_flagged(self):
        self.assertEqual(rules_hit("// WHY: 不再走旧路径\n"), ["legacy-comment"])

    def test_english_change_narration_is_flagged(self):
        self.assertEqual(rules_hit("// WHY: no longer reachable\nexport\n"), ["legacy-comment"])

    def test_ordering_meaning_is_not_flagged(self):
        self.assertEqual(rules_hit("// WHY: 截在下一个条目之前\n"), [])

    def test_code_line_with_such_word_is_not_flagged(self):
        self.assertEqual(rules_hit('    log("不再")\n'), [])


class InlineFqnTest(unittest.TestCase):
    def test_fqn_without_import_is_flagged(self):
        self.assertEqual(rules_hit("val d = java.security.MessageDigest.getInstance()\n"), ["inline-fqn"])

    def test_fqn_with_same_import_is_allowed(self):
        source = "import java.security.MessageDigest\nval d = java.security.MessageDigest.getInstance()\n"
        self.assertEqual(rules_hit(source), [])

    def test_fqn_inside_string_literal_is_not_flagged(self):
        self.assertEqual(rules_hit('val a = "android.intent.action.MAIN"\n'), [])

    def test_import_line_is_not_flagged(self):
        self.assertEqual(rules_hit("import java.security.MessageDigest\n"), [])

    def test_kdoc_link_is_not_flagged(self):
        self.assertEqual(
            rules_hit("/**\n * 见 [com.niki914.zafiro.api.TurnStart]\n */\n", ("inline-fqn",)),
            [],
        )


class IgnoreMarkerTest(unittest.TestCase):
    def test_same_line_marker_allows(self):
        source = "    synchronized(lock) { x() } // githooks:ignore monitor-lock 必须原子交换\n"
        findings, ignored = findings_for(source)
        self.assertEqual(findings, [])
        self.assertEqual(ignored, 1)

    def test_previous_line_marker_allows(self):
        source = "// githooks:ignore monitor-lock\n    synchronized(lock) { x() }\n"
        findings, ignored = findings_for(source)
        self.assertEqual(findings, [])
        self.assertEqual(ignored, 1)

    def test_file_marker_allows_everywhere(self):
        source = "// githooks:ignore-file monitor-lock\nsynchronized(a) {}\nsynchronized(b) {}\n"
        findings, ignored = findings_for(source)
        self.assertEqual(findings, [])
        self.assertEqual(ignored, 2)

    def test_all_keyword_allows_every_rule(self):
        source = "// githooks:ignore all\n// 曾经的老路径\n"
        findings, ignored = findings_for(source)
        self.assertEqual(findings, [])
        self.assertEqual(ignored, 2)

    def test_marker_for_other_rule_does_not_leak(self):
        source = "// githooks:ignore inline-fqn\nsynchronized(lock) {}\n"
        findings, ignored = findings_for(source)
        self.assertEqual([f.rule for f in findings], ["monitor-lock"])
        self.assertEqual(ignored, 0)

    def test_rule_filter_limits_findings(self):
        source = "synchronized(lock) {}\n// 不再走旧路径\n"
        self.assertEqual(rules_hit(source, ("legacy-comment",)), ["legacy-comment"])


class LogApiTest(unittest.TestCase):
    def test_android_log_import_and_call_are_flagged(self):
        source = 'import android.util.Log\nfun f() { Log.d("t", "m") }\n'
        self.assertEqual(rules_hit(source), ["log-api", "log-api"])

    def test_unrelated_log_symbol_is_not_flagged(self):
        self.assertEqual(rules_hit('fun f() { myLog.d("t", "m") }\n'), [])

    def test_println_is_flagged(self):
        self.assertEqual(rules_hit("    println(answer)\n"), ["log-api"])

    def test_system_out_is_flagged(self):
        self.assertEqual(rules_hit("System.out.println(1)\n"), ["log-api"])

    def test_print_inside_raw_string_is_not_flagged(self):
        self.assertEqual(rules_hit('val md = """\n    print(json.dumps(x))\n"""\n'), [])

    def test_print_inside_single_line_raw_string_is_not_flagged(self):
        self.assertEqual(rules_hit('val c = """{"code":"print(1)"}"""\n'), [])


class LogTagTest(unittest.TestCase):
    def test_tag_without_convention_prefix_is_flagged(self):
        self.assertEqual(rules_hit('private const val LOG_TAG = "old_tag"\n'), ["log-tag"])

    def test_convention_prefix_is_allowed(self):
        self.assertEqual(rules_hit('private const val LOG_TAG = "niki914_zafiro_Foo"\n'), [])

    def test_camel_case_name_is_recognized(self):
        self.assertEqual(rules_hit('private val logTag = "nope"\n'), ["log-tag"])

    def test_inline_literal_tag_is_flagged(self):
        self.assertEqual(rules_hit('Logger.w("foo", "m")\n'), ["log-tag"])

    def test_tag_reference_is_allowed(self):
        self.assertEqual(rules_hit('Logger.w(LOG_TAG, "m")\n'), [])

    def test_unrelated_tag_constant_is_not_flagged(self):
        self.assertEqual(rules_hit('const val TAG_PREFIX = "zfr-"\n'), [])

    def test_code_block_tag_is_not_flagged(self):
        self.assertEqual(rules_hit('const val TAG = "files"\n'), ["log-tag"])


class RawStringTest(unittest.TestCase):
    def test_lines_inside_raw_string_are_skipped(self):
        source = 'val md = """\ncom.niki914.Foo.bar()\n// 不再走旧路径\n"""\n'
        self.assertEqual(rules_hit(source), [])

    def test_single_line_raw_string_does_not_hide_following_lines(self):
        self.assertEqual(rules_hit('val a = """x"""\n// WHY: 不再走\n'), ["legacy-comment"])


class UncancellableRunCatchingTest(unittest.TestCase):
    def test_bare_run_catching_is_flagged(self):
        self.assertEqual(rules_hit("    val r = runCatching { work() }\n"), ["uncancellable-run-catching"])

    def test_receiver_run_catching_is_flagged(self):
        self.assertEqual(rules_hit("    val r = obj.runCatching { work() }\n"), ["uncancellable-run-catching"])

    def test_map_catching_is_flagged(self):
        self.assertEqual(rules_hit("    val r = res.mapCatching { it.toString() }\n"), ["uncancellable-run-catching"])

    def test_import_run_catching_is_flagged(self):
        self.assertEqual(rules_hit("import kotlin.runCatching\n"), ["uncancellable-run-catching"])

    def test_cancellable_variants_are_allowed(self):
        source = (
            "    val a = runCatchingCancellable { work() }\n"
            "    val b = obj.runCatchingCancellable { work() }\n"
            "    val c = res.mapCatchingCancellable { it.toString() }\n"
        )
        self.assertEqual(rules_hit(source), [])

    def test_comment_is_not_flagged(self):
        self.assertEqual(rules_hit("// runCatching { work() }\n", ("uncancellable-run-catching",)), [])

    def test_string_literal_is_not_flagged(self):
        self.assertEqual(rules_hit('val msg = "runCatching is not safe here"\n'), [])

    def test_ignore_marker_allows(self):
        source = "    runCatching { work() } // githooks:ignore uncancellable-run-catching\n"
        findings, ignored = findings_for(source)
        self.assertEqual(findings, [])
        self.assertEqual(ignored, 1)


class RunCatchingRequireServiceTest(unittest.TestCase):
    def test_run_catching_cancellable_with_require_service_is_flagged(self):
        self.assertEqual(
            rules_hit("val s = runCatchingCancellable { requireService<Foo>() }\n"),
            ["run-catching-require-service"],
        )

    def test_run_catching_with_require_service_is_flagged(self):
        self.assertEqual(
            rules_hit("val s = runCatching { requireService<Foo>() }\n"),
            ["uncancellable-run-catching", "run-catching-require-service"],
        )

    def test_multiline_run_catching_require_service_is_flagged(self):
        source = "val s = runCatchingCancellable {\n    requireService<Foo>()\n}\n"
        self.assertEqual(
            rules_hit(source),
            ["run-catching-require-service", "run-catching-require-service"],
        )

    def test_find_service_is_allowed(self):
        self.assertEqual(rules_hit("val s = findService<Foo>()\n"), [])

    def test_standalone_require_service_is_allowed(self):
        source = "class A {\n    fun f() {\n        val s = requireService<Foo>()\n    }\n}\n"
        self.assertEqual(rules_hit(source), [])

    def test_ignore_marker_allows(self):
        source = "val s = runCatchingCancellable { requireService<Foo>() } // githooks:ignore run-catching-require-service\n"
        findings, ignored = findings_for(source)
        self.assertEqual(findings, [])
        self.assertEqual(ignored, 1)


class BareCatchTest(unittest.TestCase):
    def test_catch_throwable_is_flagged(self):
        self.assertEqual(rules_hit("    } catch (t: Throwable) {\n"), ["bare-catch"])

    def test_catch_exception_is_flagged(self):
        self.assertEqual(rules_hit("    } catch (e: Exception) {\n"), ["bare-catch"])

    def test_catch_underscore_exception_is_flagged(self):
        self.assertEqual(rules_hit("    } catch (_: Exception) {\n"), ["bare-catch"])

    def test_catch_specific_exception_is_allowed(self):
        source = (
            "    } catch (e: IOException) {\n"
            "    } catch (e: CancellationException) {\n"
            "    } catch (e: NoSuchFieldException) {\n"
        )
        self.assertEqual(rules_hit(source), [])

    def test_comment_is_not_flagged(self):
        self.assertEqual(rules_hit("// } catch (e: Exception) {\n", ("bare-catch",)), [])

    def test_string_literal_is_not_flagged(self):
        self.assertEqual(rules_hit('val s = "catch (e: Exception)"\n'), [])

    def test_ignore_marker_allows(self):
        source = "    } catch (e: Throwable) { // githooks:ignore bare-catch\n"
        findings, ignored = findings_for(source)
        self.assertEqual(findings, [])
        self.assertEqual(ignored, 1)


class ScopeTest(unittest.TestCase):
    def test_libs_is_excluded(self):
        self.assertTrue(excluded("libs/libterm/Foo.kt"))
        self.assertFalse(excluded("libs/okia/Foo.kt"))
        self.assertFalse(excluded("app/Foo.kt"))

    def test_severity_policy(self):
        self.assertEqual(SEVERITY["monitor-lock"], "block")
        self.assertEqual(SEVERITY["no-comment"], "block")
        self.assertEqual(SEVERITY["legacy-comment"], "warn")
        self.assertEqual(SEVERITY["inline-fqn"], "warn")
        self.assertEqual(SEVERITY["log-api"], "block")
        self.assertEqual(SEVERITY["log-tag"], "warn")
        self.assertEqual(SEVERITY["uncancellable-run-catching"], "block")
        self.assertEqual(SEVERITY["run-catching-require-service"], "block")
        self.assertEqual(SEVERITY["bare-catch"], "warn")
        self.assertEqual(SEVERITY["rounded-corner-shape"], "block")
        self.assertEqual(SEVERITY["content-description-i18n"], "block")


class RoundedCornerShapeTest(unittest.TestCase):
    def test_rounded_corner_shape_call_is_flagged(self):
        self.assertEqual(
            rules_hit("    val shape = RoundedCornerShape(16.dp)\n"),
            ["rounded-corner-shape"],
        )

    def test_rounded_corner_shape_import_is_flagged(self):
        self.assertEqual(
            rules_hit("import androidx.compose.foundation.shape.RoundedCornerShape\n"),
            ["rounded-corner-shape"],
        )

    def test_comment_is_not_flagged(self):
        self.assertEqual(rules_hit("    // RoundedCornerShape(16.dp)\n", ("rounded-corner-shape",)), [])

    def test_ignore_marker_allows(self):
        self.assertEqual(
            rules_hit("    val s = RoundedCornerShape(16.dp) // githooks:ignore rounded-corner-shape\n"),
            [],
        )


class ContentDescriptionI18nTest(unittest.TestCase):
    def test_string_resource_call_is_flagged(self):
        self.assertEqual(
            rules_hit('Icon(Icons.Default.Close, contentDescription = stringResource(R.string.exit))\n'),
            ["content-description-i18n"],
        )

    def test_multiline_string_resource_is_flagged(self):
        source = 'Icon(\n    contentDescription =\n        stringResource(R.string.exit)\n)\n'
        self.assertEqual(
            rules_hit(source),
            ["content-description-i18n", "content-description-i18n"],
        )

    def test_non_ascii_literal_is_flagged(self):
        self.assertEqual(
            rules_hit('Icon(Icons.Default.Close, contentDescription = "退出搜索")\n'),
            ["content-description-i18n"],
        )

    def test_english_literal_is_allowed(self):
        self.assertEqual(
            rules_hit('Icon(Icons.Default.Close, contentDescription = "Close")\n'),
            [],
        )

    def test_null_content_description_is_allowed(self):
        self.assertEqual(
            rules_hit('Icon(Icons.Default.Close, contentDescription = null)\n'),
            [],
        )

    def test_comment_is_not_flagged(self):
        self.assertEqual(
            rules_hit('// contentDescription = stringResource(R.string.exit)\n', ("content-description-i18n",)),
            [],
        )

    def test_ignore_marker_allows(self):
        source = 'Icon(Icons.Default.Close, contentDescription = stringResource(R.string.exit)) // githooks:ignore content-description-i18n\n'
        findings, ignored = findings_for(source)
        self.assertEqual(findings, [])
        self.assertEqual(ignored, 1)


if __name__ == "__main__":
    unittest.main(verbosity=2)
