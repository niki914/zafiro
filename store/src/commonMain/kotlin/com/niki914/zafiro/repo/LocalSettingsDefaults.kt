package com.niki914.zafiro.repo

import com.niki914.zafiro.settings.model.RuntimeExecutionRule
import com.niki914.zafiro.settings.model.RuntimeExecutionRuleEnabledMode
import com.niki914.zafiro.settings.model.RuntimeMaskingRule

object LocalSettingsDefaults {
    const val DEFAULT_SYSTEM_PROMPT = ""

    const val DEFAULT_EXECUTION_RULE_ID = "builtin-dangerous"

    const val DEFAULT_EXECUTION_RULE_NAME = "default"

    const val DEFAULT_MASKING_RULE_ID = "builtin-default"
    const val DEFAULT_MASKING_RULE_NAME = "default"

    // WHY: onboarding reads initial patterns from the single defaultExecutionRule entry.
    val defaultExecutionRule: RuntimeExecutionRule
        get() = defaultExecutionRules.first()

    val defaultExecutionPatterns: List<String>
        get() = defaultExecutionRule.patterns

    val defaultExecutionRules = listOf(
        RuntimeExecutionRule(
            id = DEFAULT_EXECUTION_RULE_ID,
            name = DEFAULT_EXECUTION_RULE_NAME,
            enabledMode = RuntimeExecutionRuleEnabledMode.CONFIRM,
            patterns = listOf(
                "\\brm\\s+-rf\\b",
                "\\brm\\s+-(?=[^\\s]*r)(?=[^\\s]*f)[^\\s]*\\b",
                "\\brm\\s+-r\\s+-f\\b",
                "\\brm\\s+(?=[^\\n]*--recursive\\b)(?=[^\\n]*--force\\b)[^\\n]*",
                "\\brm\\s+(?=[^\\n]*-(?:[^\\s-]*r[^\\s-]*|-[^-\\s]*recursive)\\b)(?=[^\\n]*-(?:[^\\s-]*f[^\\s-]*|-[^-\\s]*force)\\b)[^\\n]*",
                "\\bmkfs\\b",
                "\\bpm\\s+uninstall\\b",
                "\\bcmd\\s+package\\s+uninstall\\b",
                "\\bsu\\b",
                "\\bsetprop\\b",
                "\\bdd\\b",
                "\\breboot\\b",
            ),
        ),
    )

    val defaultAppleExecutionRules: List<RuntimeExecutionRule> = listOf(
        RuntimeExecutionRule(
            id = DEFAULT_EXECUTION_RULE_ID,
            name = DEFAULT_EXECUTION_RULE_NAME,
            enabledMode = RuntimeExecutionRuleEnabledMode.CONFIRM,
            patterns = defaultExecutionPatterns + listOf(
                "\\bfs\\.rm\\b",
                "conversations\\.db",
                "Zafiro/data",
                "execution_rules\\.json",
            ),
        ),
    )

    val defaultMaskingRules = listOf(
        RuntimeMaskingRule(
            id = DEFAULT_MASKING_RULE_ID,
            name = DEFAULT_MASKING_RULE_NAME,
            enabled = true,
            kind = "API_KEY",
            patterns = listOf(
                """\bsk-[a-zA-Z0-9_\-]{20,}\b""",
            ),
        ),
    )
}
