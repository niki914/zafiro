package com.niki914.zafiro.remoteview.floatingball

import com.niki914.xsettings.XSettings
import com.niki914.zafiro.api.model.ApprovalDecision
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.api.model.TurnOutcome
import com.niki914.zafiro.service.ServiceRegistry
import com.niki914.zafiro.service.installService
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FloatingBallViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class FakeXSettings(
        override val floatingBallAutoExpand: MutableStateFlow<Boolean> = MutableStateFlow(true),
        override val appLanguageTag: MutableStateFlow<String> = MutableStateFlow(""),
    ) : XSettings

    private val settings = FakeXSettings()

    @Before
    fun setUp() {
        installService<XSettings>(settings)
    }

    @After
    fun tearDown() {
        ServiceRegistry.clearForTest()
    }

    @Test
    fun requestExpand_emitsExpandCardEffect() = runTest {
        val viewModel = FloatingBallViewModel()
        val effectDeferred = async { viewModel.uiEffect.first() }
        viewModel.sendIntent(FloatingBallIntent.RequestExpand)
        advanceUntilIdle()

        assertEquals(FloatingBallEffect.ExpandCard, effectDeferred.await())
    }

    @Test
    fun commitExpand_expandsAndUnsubmerges() = runTest {
        val viewModel = FloatingBallViewModel()
        viewModel.sendIntent(FloatingBallIntent.CommitExpand)
        advanceUntilIdle()

        val state = viewModel.uiStateFlow.value
        assertEquals(FloatingBallState.Expanded, state.ballState)
        assertFalse(state.isSubmerged)
    }

    @Test
    fun requestCollapse_collapsesAndClosesDetail() = runTest {
        val viewModel = FloatingBallViewModel()
        viewModel.sendIntent(FloatingBallIntent.CommitExpand)
        advanceUntilIdle()
        viewModel.sendIntent(
            FloatingBallIntent.UpdateApprovalRequest(
                ApprovalRequest.ToolExecution("sh", "echo 1", "test_rule", "echo")
            )
        )
        advanceUntilIdle()
        viewModel.sendIntent(FloatingBallIntent.OpenDetail)
        advanceUntilIdle()
        assertTrue(viewModel.uiStateFlow.value.isDetailOpen)

        viewModel.sendIntent(FloatingBallIntent.RequestCollapse(DockSide.Left))
        advanceUntilIdle()
        val state = viewModel.uiStateFlow.value
        assertEquals(FloatingBallState.Collapsed, state.ballState)
        assertFalse(state.isDetailOpen)
    }

    @Test
    fun approvalRequest_autoExpandsIfCollapsed() = runTest {
        val viewModel = FloatingBallViewModel()
        assertEquals(FloatingBallState.Collapsed, viewModel.uiStateFlow.value.ballState)

        val effectDeferred = async { viewModel.uiEffect.first() }
        val request = ApprovalRequest.ToolExecution("terminal", "rm -rf /tmp", "dangerous_rm", "rm -rf")
        viewModel.sendIntent(FloatingBallIntent.UpdateApprovalRequest(request))
        advanceUntilIdle()

        assertEquals(request, viewModel.uiStateFlow.value.approvalRequest)
        assertTrue(viewModel.uiStateFlow.value.isApprovalPending)
        assertEquals(FloatingBallEffect.ExpandCard, effectDeferred.await())

        viewModel.sendIntent(FloatingBallIntent.CommitExpand)
        advanceUntilIdle()
        val state = viewModel.uiStateFlow.value
        assertEquals(FloatingBallState.Expanded, state.ballState)
        assertFalse(state.isSubmerged)
    }

    @Test
    fun openAndCloseDetail_togglesState() = runTest {
        val viewModel = FloatingBallViewModel()
        val request = ApprovalRequest.ToolExecution("terminal", "ls", "safe_ls", "ls")
        viewModel.sendIntent(FloatingBallIntent.UpdateApprovalRequest(request))
        viewModel.sendIntent(FloatingBallIntent.CommitExpand)
        advanceUntilIdle()

        viewModel.sendIntent(FloatingBallIntent.OpenDetail)
        advanceUntilIdle()
        assertTrue(viewModel.uiStateFlow.value.isDetailOpen)

        viewModel.sendIntent(FloatingBallIntent.CloseDetail)
        advanceUntilIdle()
        assertFalse(viewModel.uiStateFlow.value.isDetailOpen)
    }

    @Test
    fun allowApproval_settlesAndClearsRequest() = runTest {
        val viewModel = FloatingBallViewModel()
        val request = ApprovalRequest.ToolExecution("terminal", "id", "safe_id", "id")
        viewModel.sendIntent(FloatingBallIntent.UpdateApprovalRequest(request))
        viewModel.sendIntent(FloatingBallIntent.CommitExpand)
        advanceUntilIdle()
        viewModel.sendIntent(FloatingBallIntent.OpenDetail)
        advanceUntilIdle()

        val effectDeferred = async { viewModel.uiEffect.first() }
        viewModel.sendIntent(FloatingBallIntent.AllowApproval)
        advanceUntilIdle()

        val state = viewModel.uiStateFlow.value
        assertFalse(state.isDetailOpen)
        assertNull(state.approvalRequest)
        assertEquals(
            FloatingBallEffect.SettleApproval(ApprovalDecision.Allow),
            effectDeferred.await()
        )
    }

    @Test
    fun denyApproval_settlesAndClearsRequest() = runTest {
        val viewModel = FloatingBallViewModel()
        val request = ApprovalRequest.ToolExecution("terminal", "shutdown", "danger", "shutdown")
        viewModel.sendIntent(FloatingBallIntent.UpdateApprovalRequest(request))
        advanceUntilIdle()

        val effectDeferred = async { viewModel.uiEffect.first() }
        viewModel.sendIntent(FloatingBallIntent.DenyApproval)
        advanceUntilIdle()

        val state = viewModel.uiStateFlow.value
        assertFalse(state.isDetailOpen)
        assertNull(state.approvalRequest)
        assertEquals(
            FloatingBallEffect.SettleApproval(ApprovalDecision.Deny),
            effectDeferred.await()
        )
    }

    @Test
    fun updateAgentStatus_updatesPreviewAndRunning() = runTest {
        val viewModel = FloatingBallViewModel()
        viewModel.sendIntent(FloatingBallIntent.UpdateAgentStatus("正在生成天气信息...", true))
        advanceUntilIdle()

        val state = viewModel.uiStateFlow.value
        assertEquals("正在生成天气信息...", state.preview)
        assertTrue(state.isStopEnabled)
    }

    @Test
    fun updateAgentStatus_clampsPreviewToTokenLimit() = runTest {
        val viewModel = FloatingBallViewModel()
        viewModel.sendIntent(FloatingBallIntent.UpdateAgentStatus("字".repeat(500), true))
        advanceUntilIdle()

        assertEquals(FloatingBallTokens.previewMaxChars, viewModel.uiStateFlow.value.preview?.length)
    }

    @Test
    fun updateAgentStatus_clampNeverSplitsSurrogatePair() = runTest {
        val viewModel = FloatingBallViewModel()
        val emoji = "\uD83D\uDE00"
        viewModel.sendIntent(FloatingBallIntent.UpdateAgentStatus("a".repeat(99) + emoji + "tail", true))
        advanceUntilIdle()

        val preview = viewModel.uiStateFlow.value.preview!!
        assertEquals(99, preview.length)
        assertFalse(Character.isHighSurrogate(preview.last()))
    }

    @Test
    fun updateAgentStatus_identicalPreviewDoesNotReemitState() = runTest {
        val viewModel = FloatingBallViewModel()
        val saturated = "字".repeat(500)
        viewModel.sendIntent(FloatingBallIntent.UpdateAgentStatus(saturated, true))
        advanceUntilIdle()

        val emissions = mutableListOf<String?>()
        val collector = async { viewModel.uiStateFlow.collect { emissions += it.preview } }

        viewModel.sendIntent(FloatingBallIntent.UpdateAgentStatus(saturated, true))
        advanceUntilIdle()
        collector.cancel()

        assertEquals(listOf(FloatingBallTokens.previewMaxChars.let { "字".repeat(it) }), emissions)
    }

    @Test
    fun outcomeArrived_autoExpandsOnlyWhenSettingEnabled() = runTest {
        val viewModel = FloatingBallViewModel()
        assertEquals(FloatingBallState.Collapsed, viewModel.uiStateFlow.value.ballState)

        // WHY: outcomeArrived requires an active running transition (isRunning true -> false with outcome).
        viewModel.sendIntent(FloatingBallIntent.UpdateAgentStatus("跑", true))
        advanceUntilIdle()

        val effectDeferred = async { viewModel.uiEffect.first() }
        viewModel.sendIntent(
            FloatingBallIntent.UpdateAgentStatus(
                "完事",
                isRunning = false,
                lastOutcome = TurnOutcome.Completed
            )
        )
        advanceUntilIdle()
        assertEquals(FloatingBallEffect.ExpandCard, effectDeferred.await())
    }

    @Test
    fun outcomeArrived_doesNotExpandWhenAutoExpandDisabled() = runTest {
        settings.floatingBallAutoExpand.value = false
        val viewModel = FloatingBallViewModel()

        viewModel.sendIntent(FloatingBallIntent.UpdateAgentStatus("跑", true))
        advanceUntilIdle()
        viewModel.sendIntent(
            FloatingBallIntent.UpdateAgentStatus(
                "完事",
                isRunning = false,
                lastOutcome = TurnOutcome.Failed
            )
        )
        advanceUntilIdle()

        assertEquals(TurnOutcome.Failed, viewModel.uiStateFlow.value.lastOutcome)
        assertEquals(FloatingBallState.Collapsed, viewModel.uiStateFlow.value.ballState)
    }

    @Test
    fun approvalArrived_doesNotExpandWhenAutoExpandDisabled() = runTest {
        settings.floatingBallAutoExpand.value = false
        val viewModel = FloatingBallViewModel()

        viewModel.sendIntent(
            FloatingBallIntent.UpdateApprovalRequest(
                ApprovalRequest.ToolExecution("terminal", "rm -rf /", "danger", "rm -rf")
            )
        )
        advanceUntilIdle()

        assertTrue(viewModel.uiStateFlow.value.isApprovalPending)
        assertEquals(FloatingBallState.Collapsed, viewModel.uiStateFlow.value.ballState)
    }
}
