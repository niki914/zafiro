// WHY: 保护：KMP ExecutionPreflightEvaluator 的规则模式分流（ALWAYS/LOCKED_ONLY/DISABLED/CONFIRM）、嵌套 shell 拆解、root 提权注入与审批 matchedText 透传，写坏会导致危险命令绕过拦截或审批弹窗展示原始正则
package com.niki914.zafiro.chat.agentic

import com.niki914.zafiro.api.AgentControl
import com.niki914.zafiro.api.Approver
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.api.model.ApprovalDecision
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.settings.model.RuntimeExecutionRule
import com.niki914.zafiro.settings.model.RuntimeExecutionRuleEnabledMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExecutionPreflightEvaluatorTest {

    @Test
    fun alwaysModeBlocksMatchingCommandWithRuleDetails() = runTest {
        val evaluator = ExecutionPreflightEvaluator(
            listExecutionRules = { listOf(dangerousRule(RuntimeExecutionRuleEnabledMode.ALWAYS)) },
        )

        val decision = evaluator.evaluate("rm -rf /tmp/cache", toolName = "execute_js")

        assertFalse(decision.allowed)
        assertEquals("RULE_BLOCKED", decision.code)
        assertEquals("dangerous", decision.matchedRuleId)
    }

    @Test
    fun disabledModeSkipsMatchingRule() = runTest {
        val evaluator = ExecutionPreflightEvaluator(
            listExecutionRules = { listOf(dangerousRule(RuntimeExecutionRuleEnabledMode.DISABLED)) },
        )

        val decision = evaluator.evaluate("rm -rf /tmp/cache", toolName = "execute_js")

        assertTrue(decision.allowed)
        assertEquals("OK", decision.code)
    }

    @Test
    fun lockedOnlyBlocksWhenLockedAndAllowsWhenUnlocked() = runTest {
        val rules = listOf(dangerousRule(RuntimeExecutionRuleEnabledMode.LOCKED_ONLY))

        val unlockedDecision = ExecutionPreflightEvaluator(
            listExecutionRules = { rules },
            isUnlocked = { true },
        ).evaluate("rm -rf /tmp/cache", toolName = "terminal")
        val lockedDecision = ExecutionPreflightEvaluator(
            listExecutionRules = { rules },
            isUnlocked = { false },
        ).evaluate("rm -rf /tmp/cache", toolName = "terminal")

        assertTrue(unlockedDecision.allowed)
        assertFalse(lockedDecision.allowed)
        assertEquals("RULE_BLOCKED", lockedDecision.code)
    }

    @Test
    fun confirmAllowProceedsToEvaluateSubsequentRules() = runTest {
        val evaluator = ExecutionPreflightEvaluator(
            listExecutionRules = {
                listOf(
                    dangerousRule(RuntimeExecutionRuleEnabledMode.CONFIRM),
                    uninstallRule(),
                )
            },
            agentControlProvider = { StubAgentControl(ApprovalDecision.Allow) },
        )

        val allowedOnly = evaluator.evaluate("rm -rf /tmp/cache", toolName = "terminal")
        val blockedByNext = evaluator.evaluate(
            "rm -rf /tmp/cache; pm uninstall com.example.app",
            toolName = "terminal",
        )

        assertTrue(allowedOnly.allowed)
        assertFalse(blockedByNext.allowed)
        assertEquals("uninstall", blockedByNext.matchedRuleId)
    }

    @Test
    fun confirmDenyReturnsConfirmDenied() = runTest {
        val evaluator = ExecutionPreflightEvaluator(
            listExecutionRules = { listOf(dangerousRule(RuntimeExecutionRuleEnabledMode.CONFIRM)) },
            agentControlProvider = { StubAgentControl(ApprovalDecision.Deny) },
        )

        val decision = evaluator.evaluate("rm -rf /tmp/cache", toolName = "execute_js")

        assertFalse(decision.allowed)
        assertEquals("CONFIRM_DENIED", decision.code)
    }

    @Test
    fun confirmAbstainOrMissingControlReturnsConfirmUnavailable() = runTest {
        val rules = listOf(dangerousRule(RuntimeExecutionRuleEnabledMode.CONFIRM))

        val abstained = ExecutionPreflightEvaluator(
            listExecutionRules = { rules },
            agentControlProvider = { StubAgentControl(ApprovalDecision.Abstain) },
        ).evaluate("rm -rf /tmp/cache", toolName = "execute_js")
        val missingControl = ExecutionPreflightEvaluator(
            listExecutionRules = { rules },
            agentControlProvider = { null },
        ).evaluate("rm -rf /tmp/cache", toolName = "execute_js")

        assertEquals("CONFIRM_UNAVAILABLE", abstained.code)
        assertEquals("CONFIRM_UNAVAILABLE", missingControl.code)
    }

    @Test
    fun confirmForwardsMatchedSubstringToApprovalRequestAndPrefersContextControl() = runTest {
        var captured: ApprovalRequest.ToolExecution? = null
        val contextControl = StubAgentControl(
            decision = ApprovalDecision.Allow,
            onRequest = { captured = it as? ApprovalRequest.ToolExecution },
        )
        val evaluator = ExecutionPreflightEvaluator(
            listExecutionRules = { listOf(dangerousRule(RuntimeExecutionRuleEnabledMode.CONFIRM)) },
            agentControlProvider = { StubAgentControl(ApprovalDecision.Deny) },
        )

        val decision = withContext(
            AgentTenantContext(tenantId = "t1", agentControl = contextControl)
        ) {
            evaluator.evaluate("rm -rf /tmp/cache", toolName = "execute_js")
        }

        assertTrue(decision.allowed)
        assertEquals("rm -rf", captured?.matchedPattern)
        assertEquals("execute_js", captured?.toolName)
    }

    @Test
    fun nestedShellAndEvalPayloadsAreBlocked() = runTest {
        val evaluator = ExecutionPreflightEvaluator(
            listExecutionRules = { listOf(uninstallRule()) },
        )

        val shDecision = evaluator.evaluate("sh -c 'pm uninstall com.example.app'", toolName = "terminal")
        val evalDecision = evaluator.evaluate("eval 'cmd package uninstall com.example.app'", toolName = "terminal")

        assertFalse(shDecision.allowed)
        assertFalse(evalDecision.allowed)
    }

    @Test
    fun rootIdentityInjectsSuTokenForSuRule() = runTest {
        val evaluator = ExecutionPreflightEvaluator(
            listExecutionRules = {
                listOf(
                    RuntimeExecutionRule(
                        id = "su",
                        name = "su",
                        enabledMode = RuntimeExecutionRuleEnabledMode.ALWAYS,
                        patterns = listOf("\\bsu\\b"),
                    )
                )
            },
        )

        val rootDecision = evaluator.evaluate("ls /tmp", toolName = "terminal", identity = "root")
        val userDecision = evaluator.evaluate("ls /tmp", toolName = "terminal", identity = "user")

        assertFalse(rootDecision.allowed)
        assertTrue(userDecision.allowed)
    }

    private fun dangerousRule(mode: RuntimeExecutionRuleEnabledMode) = RuntimeExecutionRule(
        id = "dangerous",
        name = "default",
        enabledMode = mode,
        patterns = listOf("\\brm\\s+-rf\\b"),
    )

    private fun uninstallRule() = RuntimeExecutionRule(
        id = "uninstall",
        name = "uninstall",
        enabledMode = RuntimeExecutionRuleEnabledMode.ALWAYS,
        patterns = listOf("\\bpm\\s+uninstall\\b", "\\bcmd\\s+package\\s+uninstall\\b"),
    )
}

private class StubAgentControl(
    private val decision: ApprovalDecision,
    private val onRequest: ((ApprovalRequest) -> Unit)? = null,
) : AgentControl {
    override val status = MutableStateFlow<AgentState>(AgentState.Idle())
    override fun stop() = Unit
    override fun addApprover(approver: Approver) = Unit
    override fun removeApprover(approver: Approver) = Unit
    override suspend fun decideApproval(request: ApprovalRequest): ApprovalDecision {
        onRequest?.invoke(request)
        return decision
    }
}
