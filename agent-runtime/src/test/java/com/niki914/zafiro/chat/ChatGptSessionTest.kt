// WHY: 保护：同一协议切换账号时不能复用旧认证，刷新同一账号时保留会话。
package com.niki914.zafiro.chat

import com.niki914.zafiro.chat.util.SilentLoggerRule
import com.niki914.zafiro.settings.model.ChatGptPlan
import com.niki914.zafiro.settings.model.LlmProtocol
import com.niki914.zafiro.settings.model.RuntimeLlmConfig
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ChatGptSessionTest {
    @get:Rule
    val silentLogger = SilentLoggerRule()

    @Test
    fun switchingAccountsReopensResponsesEvenIfTheWireProtocolIsUnchanged() = runTest {
        val engine = AgentSessionEngine()
        engine.resetForTest()
        try {
            val apiKeyConfig = RuntimeLlmConfig(
                provider = "openai", protocol = LlmProtocol.OpenAiResponses.wireId,
                endpoint = ChatGptPlan.ENDPOINT, model = "fixture", apiKey = "fixture",
            )
            val gateway = installRuntimeSettingsGatewayForTest(FakeRuntimeSettingsGateway(llmConfig = apiKeyConfig))
            val opened = mutableListOf<String?>()
            val factory = engine.okiaFactory
            engine.okiaFactory = AgentSessionEngine.OkiaFactory { protocol, restore, config ->
                opened += config.chatGptPlan?.configId
                factory.create(protocol, restore, config)
            }
            engine.refresh()
            for (id in listOf("a", "a", "b")) {
                gateway.llmConfig = apiKeyConfig.copy(
                    provider = ChatGptPlan.PROVIDER,
                    apiKey = "",
                    chatGptPlan = ChatGptPlan(id) { error("Refresh must not request credentials") },
                )
                engine.refresh()
            }
            gateway.llmConfig = apiKeyConfig
            engine.refresh()
            assertEquals(listOf(null, "a", "b", null), opened)
        } finally {
            engine.resetForTest()
        }
    }
}
