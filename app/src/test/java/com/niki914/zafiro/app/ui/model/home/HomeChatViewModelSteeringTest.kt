// WHY: 保护：生成中插话入槽追加、Undo/Close 取消回填、失败中断自动退回草稿与转正 TurnId 追踪的状态机契约。
package com.niki914.zafiro.app.ui.model.home

import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.api.model.Attachment
import com.niki914.zafiro.api.model.Conversation
import com.niki914.zafiro.api.model.ConversationId
import com.niki914.zafiro.api.model.ConversationTurn
import com.niki914.zafiro.api.model.DraftImage
import com.niki914.zafiro.api.model.FileRef
import com.niki914.zafiro.api.model.SteeringMessage
import com.niki914.zafiro.api.model.TurnOutcome
import com.niki914.zafiro.app.ui.model.MainDispatcherRule
import com.niki914.zafiro.business.agent.turnIdAt
import com.niki914.zafiro.service.ServiceRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class HomeChatViewModelSteeringTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @After
    fun tearDown() {
        ServiceRegistry.clearForTest()
    }

    @Test
    fun sendWhileGeneratingEnqueuesAndAppendsSteeringWithoutStartingNewStream() = runTest {
        val f = fixture()
        f.agent.mutableStatus.value = AgentState.Generating("working")
        advanceUntilIdle()

        f.vm.sendIntent(HomeChatIntent.InputChanged("first steer"))
        f.vm.sendIntent(HomeChatIntent.Send)
        advanceUntilIdle()

        f.vm.sendIntent(HomeChatIntent.InputChanged("second steer"))
        f.vm.sendIntent(HomeChatIntent.Send)
        advanceUntilIdle()

        assertEquals("first steer\n\nsecond steer", f.vm.uiStateFlow.value.pendingSteering?.text)
        assertEquals("", f.vm.uiStateFlow.value.input)
        assertEquals(0, f.agent.mutableConversation.value.turns.size)
    }

    @Test
    fun undoRestoresTextAndAttachmentsMergedWithInputAndDismissClearsWithoutRestoring() = runTest {
        val f = fixture()
        f.agent.mutableStatus.value = AgentState.Generating("working")
        advanceUntilIdle()

        f.agent.mutableDraft.value = f.agent.mutableDraft.value.copy(
            images = listOf(DraftImage.Ready(Attachment("/img/a.jpg"))),
            files = listOf(FileRef("/doc/a.txt")),
        )
        f.vm.sendIntent(HomeChatIntent.InputChanged("queued"))
        f.vm.sendIntent(HomeChatIntent.Send)
        advanceUntilIdle()

        f.vm.sendIntent(HomeChatIntent.InputChanged("extra"))
        f.vm.sendIntent(HomeChatIntent.UndoSteering)
        advanceUntilIdle()

        assertNull(f.vm.uiStateFlow.value.pendingSteering)
        assertEquals("queued\n\nextra", f.vm.uiStateFlow.value.input)
        assertEquals(listOf("/img/a.jpg"), f.vm.uiStateFlow.value.pendingImages.map { it.path })
        assertEquals(listOf("/doc/a.txt"), f.vm.uiStateFlow.value.pendingFiles.map { it.path })

        f.vm.sendIntent(HomeChatIntent.Send)
        advanceUntilIdle()
        f.vm.sendIntent(HomeChatIntent.DismissSteering)
        advanceUntilIdle()

        assertNull(f.vm.uiStateFlow.value.pendingSteering)
        assertEquals("", f.vm.uiStateFlow.value.input)
    }

    @Test
    fun interruptedRoundRestoresStrandedSteeringToInputDraft() = runTest {
        val f = fixture()
        f.agent.mutableStatus.value = AgentState.Generating("working")
        advanceUntilIdle()

        f.vm.sendIntent(HomeChatIntent.InputChanged("saved note"))
        f.vm.sendIntent(HomeChatIntent.Send)
        advanceUntilIdle()
        assertEquals("saved note", f.vm.uiStateFlow.value.pendingSteering?.text)

        f.agent.mutableStatus.value = AgentState.Idle(lastOutcome = TurnOutcome.Interrupted)
        advanceUntilIdle()

        assertNull(f.vm.uiStateFlow.value.pendingSteering)
        assertEquals("saved note", f.vm.uiStateFlow.value.input)
    }

    @Test
    fun promotedSteeringMarksLastPromotedTurnIdAndNormalSendClearsIt() = runTest {
        val f = fixture()
        val convId = ConversationId("c-1")
        val turn0 = ConversationTurn(id = turnIdAt(0), userText = "initial")
        f.agent.mutableConversation.value = Conversation(id = convId, turns = listOf(turn0))
        f.agent.mutableStatus.value = AgentState.Generating("working")
        advanceUntilIdle()

        f.vm.sendIntent(HomeChatIntent.InputChanged("steer"))
        f.vm.sendIntent(HomeChatIntent.Send)
        advanceUntilIdle()

        f.agent.mutableSteering.value = null
        val turn1 = ConversationTurn(id = turnIdAt(1), userText = "steer")
        f.agent.mutableConversation.value = Conversation(id = convId, turns = listOf(turn0, turn1))
        advanceUntilIdle()

        assertEquals(1L, f.vm.uiStateFlow.value.lastPromotedSteeringTurnId)

        f.agent.mutableStatus.value = AgentState.Idle(lastOutcome = TurnOutcome.Completed)
        advanceUntilIdle()
        f.vm.sendIntent(HomeChatIntent.InputChanged("normal next"))
        f.vm.sendIntent(HomeChatIntent.Send)
        advanceUntilIdle()

        assertNull(f.vm.uiStateFlow.value.lastPromotedSteeringTurnId)
    }

    @Test
    fun compactCommandWhileGeneratingEmitsAgentBusyWithoutEnqueueingSteering() = runTest {
        val f = fixture()
        val effects = mutableListOf<HomeChatEffect>()
        val collectJob = launch { f.vm.uiEffect.collect { effects += it } }
        val turn0 = ConversationTurn(id = turnIdAt(0), userText = "hello")
        f.agent.mutableConversation.value = Conversation(id = ConversationId("c-1"), turns = listOf(turn0))
        f.agent.mutableStatus.value = AgentState.Generating("working")
        advanceUntilIdle()

        f.vm.sendIntent(HomeChatIntent.InputChanged("/compact"))
        f.vm.sendIntent(HomeChatIntent.Send)
        advanceUntilIdle()

        assertNull(f.vm.uiStateFlow.value.pendingSteering)
        assertEquals("/compact", f.vm.uiStateFlow.value.input)
        assertEquals(listOf(HomeChatEffect.AgentBusy), effects)
        collectJob.cancel()
    }

    @Test
    fun loadConversationKeepsPendingSteeringVisibleWhenSwitchingBackToRunningAgent() = runTest {
        val f = fixture()
        f.store.createRecord(id = "c-live", title = "Live")
        f.agent.preserveLiveStateOnLoad = true
        f.agent.mutableStatus.value = AgentState.Generating("working")
        f.agent.mutableSteering.value = SteeringMessage(text = "still queued")
        advanceUntilIdle()

        f.vm.sendIntent(HomeChatIntent.LoadConversation("c-live"))
        advanceUntilIdle()

        assertEquals("still queued", f.vm.uiStateFlow.value.pendingSteering?.text)
    }
}
