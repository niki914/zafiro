package com.niki914.zafiro.accessibility.port

import com.niki914.zafiro.api.screen.ActResult
import com.niki914.zafiro.api.screen.ActionStatus
import com.niki914.zafiro.api.screen.NodeAction
import com.niki914.zafiro.api.screen.NodeInfo
import com.niki914.zafiro.api.screen.PointerAction
import com.niki914.zafiro.api.screen.Rect
import com.niki914.zafiro.api.screen.ScreenAction
import com.niki914.zafiro.api.screen.ScreenId
import com.niki914.zafiro.api.screen.ScreenKind
import com.niki914.zafiro.api.screen.SemanticToken
import com.niki914.zafiro.api.screen.SemanticType
import com.niki914.zafiro.api.screen.Target

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class A11yDisplayScreenTest {

    private class FakeA11yDisplayPort(
        displayId: Int = 0,
    ) : A11yDisplayPort(displayId) {
        var capturedVersion: String? = null
        var performCalled = false
        var injectStatus: ActionStatus = ActionStatus.Done

        override suspend fun inject(action: PointerAction): ActionStatus = injectStatus

        override suspend fun settle(timeoutMs: Long) {
        }

        override suspend fun readNodes(): List<NodeInfo> = readNodes("live")

        override suspend fun readNodes(version: String): List<NodeInfo> {
            capturedVersion = version
            lastYamlSnapshot = "screen: [1080, 2400]\nversion: \"$version\""
            return listOf(
                NodeInfo(
                    index = 0,
                    semanticType = SemanticType.BUTTON,
                    text = "Submit",
                    contentDesc = "Submit button",
                    bounds = Rect(0, 0, 200, 100),
                    isClickable = true,
                    isLongClickable = true,
                    isEditable = true,
                    isScrollable = true,
                    isChecked = false,
                    children = emptyList(),
                )
            )
        }

        override suspend fun perform(token: SemanticToken, action: NodeAction, text: String?): ActionStatus {
            performCalled = true
            return ActionStatus.Done
        }
    }

    @Test
    fun snapshotVersionIsUnifiedAcrossPortTableAndSnapshot() = runBlocking {
        val port = FakeA11yDisplayPort()
        val screen = A11yDisplayScreen(ScreenId("phone"), ScreenKind.Phone, port)

        val snapshot = screen.snapshot()

        assertEquals(port.capturedVersion, snapshot.version)
        assertEquals(screen.nodes.version, snapshot.version)
        assertTrue(snapshot.yaml.contains("version: \"${snapshot.version}\""))

        val token = SemanticToken(snapshot.version, 0)
        assertEquals("Submit", screen.nodes.resolve(token)?.text)
    }

    @Test
    fun scrollAndSetTextRejectStaleTokensWithoutTouchingPort() = runBlocking {
        val port = FakeA11yDisplayPort()
        val screen = A11yDisplayScreen(ScreenId("phone"), ScreenKind.Phone, port)
        val snapshot = screen.snapshot()

        val staleToken = SemanticToken("stale_hex_123", 0)

        port.performCalled = false
        val scrollResult = screen.act(ScreenAction.Scroll(Target.Node(staleToken), forward = true))
        assertTrue(scrollResult is ActResult.Failed)
        assertEquals("NODE_STALE", (scrollResult as ActResult.Failed).code)
        assertFalse(port.performCalled)

        port.performCalled = false
        val setTextResult = screen.act(ScreenAction.SetText(Target.Node(staleToken), "input text"))
        assertTrue(setTextResult is ActResult.Failed)
        assertEquals("NODE_STALE", (setTextResult as ActResult.Failed).code)
        assertFalse(port.performCalled)

        val validToken = SemanticToken(snapshot.version, 0)
        port.performCalled = false
        val validScroll = screen.act(ScreenAction.Scroll(Target.Node(validToken), forward = true))
        assertTrue(validScroll is ActResult.Done)
        assertTrue(port.performCalled)
    }

    @Test
    fun pointTapFailureStaysFailedAndDoesNotReread() = runBlocking {
        val port = FakeA11yDisplayPort().apply {
            injectStatus = ActionStatus.Failed("ACTION_FAILED")
        }
        val screen = A11yDisplayScreen(ScreenId("phone"), ScreenKind.Phone, port)

        val result = screen.act(ScreenAction.Tap(Target.Point(10, 20)))

        assertTrue(result is ActResult.Failed)
        assertEquals("ACTION_FAILED", (result as ActResult.Failed).code)
        assertEquals(null, port.capturedVersion)
    }

    @Test
    fun pointTapSuccessStillReturnsSnapshot() = runBlocking {
        val port = FakeA11yDisplayPort()
        val screen = A11yDisplayScreen(ScreenId("phone"), ScreenKind.Phone, port)

        val result = screen.act(ScreenAction.Tap(Target.Point(10, 20)))

        assertTrue(result is ActResult.Done)
        assertEquals(port.capturedVersion, (result as ActResult.Done).snapshot.version)
    }
}
