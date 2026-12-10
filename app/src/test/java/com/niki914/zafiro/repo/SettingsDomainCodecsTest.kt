package com.niki914.zafiro.repo

// githooks:ignore-file file-token-limit

import com.niki914.zafiro.repo.AvailableModelItem
import com.niki914.zafiro.repo.AvailableModelSource

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.niki914.zafiro.settings.model.RuntimeCustomPyTool as CustomPyTool
import com.niki914.zafiro.settings.model.RuntimeEnvContextConfig
import com.niki914.zafiro.settings.model.RuntimeExecutionRule as ExecutionRule
import com.niki914.zafiro.settings.model.RuntimeExecutionRuleEnabledMode as ExecutionRuleEnabledMode
import com.niki914.zafiro.settings.model.RuntimeMaskingRule as MaskingRule
import com.niki914.zafiro.settings.model.RuntimeMcpServer as McpServer
import com.niki914.zafiro.settings.model.RuntimeMcpServiceConfig
import com.niki914.zafiro.settings.model.RuntimeTakeoverRule as TakeoverRule
import com.niki914.zafiro.settings.model.RuntimeTakeoverTarget as TakeoverTarget

class SettingsDomainCodecsTest {

    @Test
    fun llmConfigsMissingDocumentParsesToEmpty() {
        assertEquals(LlmConfigsDocument(), LlmConfigsSettingsCodec.parse("""{}"""))
    }

    @Test
    fun llmConfigsDocumentRoundTripKeepsAllFields() {
        val document = LlmConfigsDocument(
            activeId = "cfg-a",
            prompt = "global prompt",
            configs = listOf(
                SavedLlmConfig(
                    id = "cfg-a",
                    name = "Primary",
                    provider = "openai",
                    endpoint = "https://api.example",
                    apiKey = "secret",
                    model = "gpt-test",
                    availableModels = listOf(
                        AvailableModelItem("gpt-test", AvailableModelSource.Custom),
                        AvailableModelItem("gpt-4o", AvailableModelSource.Remote),
                    ),
                    protocol = "openai-responses",
                    thinkingLevel = "high",
                    prompt = "dedicated prompt",
                    proxy = "http://proxy",
                    maxTokensText = "32k",
                    contextWindowText = "1M",
                    headers = mapOf("x-opencode-session" to "sess-1"),
                    createdAt = 1L,
                    updatedAt = 2L,
                ),
                SavedLlmConfig(
                    id = "cfg-b",
                    name = "Backup",
                    provider = "anthropic",
                    endpoint = "",
                    apiKey = "",
                    model = "",
                    protocol = "",
                    proxy = ""
                ),
            ),
        )

        val parsed = LlmConfigsSettingsCodec.encode(document).let(LlmConfigsSettingsCodec::parse)

        assertEquals(document, parsed)
    }

    @Test
    fun llmConfigsParseSanitizesDirtyEndpointApiKeyAndHeaders() {
        val rawJson = """
            {
              "configs": [
                {
                  "id": "cfg-dirty",
                  "name": "Dirty",
                  "provider": "openai",
                  "endpoint": "  https://api.example.com/v1/\r\n ",
                  "api_key": " sk-test\n123 \r",
                  "model": "gpt-4o",
                  "protocol": "openai-chat-completions",
                  "proxy": "",
                  "headers": {
                    "x-opencode-session": " sess-1\n ",
                    "Bad Header": "ignored",
                    "x-ctrl": "bad\u0000val"
                  }
                }
              ]
            }
        """.trimIndent()

        val config = LlmConfigsSettingsCodec.parse(rawJson).configs.single()
        assertEquals("https://api.example.com/v1", config.endpoint)
        assertEquals("sk-test123", config.apiKey)
        assertEquals(mapOf("x-opencode-session" to "sess-1"), config.headers)
    }

    @Test
    fun llmConfigsDocumentWithEnvContextRoundTripKeepsAllFields() {
        val document = LlmConfigsDocument(
            activeId = "cfg-a",
            prompt = "global prompt",
            envContext = RuntimeEnvContextConfig(
                enabled = true,
                keys = setOf("date", "time", "device", "role"),
                variables = mapOf("role" to "Developer"),
            ),
        )

        val parsed = LlmConfigsSettingsCodec.encode(document).let(LlmConfigsSettingsCodec::parse)

        assertEquals(document.envContext, parsed.envContext)
    }

    @Test
    fun llmConfigsDocumentLegacyConfigWithoutMaxTokensParsesAsUnset() {
        val json = """
            {"active_id":"cfg-a","configs":[{"id":"cfg-a","name":"Primary","provider":"openai","endpoint":"https://api.example","api_key":"k","model":"m","protocol":"openai-responses","supports_images":true,"proxy":"","thinking_level":"high","created_at":1,"updated_at":2}]}
        """.trimIndent()

        val config = LlmConfigsSettingsCodec.parse(json).configs.single()

        assertEquals("", config.maxTokensText)
        assertEquals("", config.contextWindowText)
        assertEquals("", config.prompt)
        assertEquals(emptyList<AvailableModelItem>(), config.availableModels)
    }

    @Test
    fun llmConfigsDocumentLegacyNumericValuesReadAsText() {
        // WHY: numeric legacy fields parse as literal text, with 0 normalized to empty (unset).
        val json = """
            {"active_id":"cfg-a","configs":[{"id":"cfg-a","name":"Primary","provider":"openai","endpoint":"https://api.example","api_key":"k","model":"m","protocol":"openai-responses","proxy":"","max_tokens":128000,"context_window_tokens":0,"created_at":1,"updated_at":2}]}
        """.trimIndent()

        val config = LlmConfigsSettingsCodec.parse(json).configs.single()

        assertEquals("128000", config.maxTokensText)
        assertEquals("", config.contextWindowText)
    }

    @Test
    fun llmConfigsDocumentCorruptValueFieldsFallBackToUnset() {
        val json = """
            {"active_id":"cfg-a","configs":[{"id":"cfg-a","name":"Primary","provider":"openai","endpoint":"https://api.example","api_key":"k","model":"m","protocol":"openai-responses","proxy":"","max_tokens":{"bad":1},"context_window_tokens":[1],"created_at":1,"updated_at":2}]}
        """.trimIndent()

        val config = LlmConfigsSettingsCodec.parse(json).configs.single()

        assertEquals("", config.maxTokensText)
        assertEquals("", config.contextWindowText)
        assertEquals("", config.prompt)
        assertEquals(emptyList<AvailableModelItem>(), config.availableModels)
    }

    @Test
    fun llmConfigsDocumentParsesAvailableModelsObjectAndStringFormats() {
        val json = """
            {"active_id":"cfg-a","configs":[{"id":"cfg-a","name":"Primary","provider":"openai","endpoint":"https://api.example","api_key":"k","model":"m","protocol":"openai-responses","proxy":"","available_models":[{"id":"remote-1","source":"remote"},{"id":"custom-1","source":"custom"},"legacy-str"]}]}
        """.trimIndent()

        val config = LlmConfigsSettingsCodec.parse(json).configs.single()
        assertEquals(
            listOf(
                AvailableModelItem("remote-1", AvailableModelSource.Remote),
                AvailableModelItem("custom-1", AvailableModelSource.Custom),
                AvailableModelItem("legacy-str", AvailableModelSource.Custom),
            ),
            config.availableModels,
        )
    }

    @Test
    fun builtinV2ParsesBooleansAndIgnoresNonBooleans() {
        val flags = ToolSettingsCodec.parseBuiltinEnabled(
            """
            {
              "version": 2,
              "enabled": {
                "launch_app": false,
                "terminal": true,
                "open_uri": "yes",
                "notify": null
              }
            }
            """.trimIndent()
        )

        assertEquals(false, flags["launch_app"])
        assertEquals(true, flags["terminal"])
        assertNull(flags["open_uri"])
        assertNull(flags["notify"])
    }

    @Test
    fun builtinV2LegacyKeyYieldsEmptyConfig() {
        val flags = ToolSettingsCodec.parseBuiltinEnabled(
            """{"enabled_for_agents":{"terminal":["main"]}}"""
        )

        assertTrue(flags.isEmpty())
    }

    @Test
    fun builtinV2EncodeRoundTripWritesVersionAuditKey() {
        val json = ToolSettingsCodec.encodeBuiltinEnabled(
            mapOf("launch_app" to true, "terminal" to false)
        )

        assertEquals(2, jsonObject(json)["version"]!!.jsonPrimitive.int)
        val flags = ToolSettingsCodec.parseBuiltinEnabled(json)
        assertEquals(true, flags["launch_app"])
        assertEquals(false, flags["terminal"])
    }

    @Test
    fun customPyToolsParseFieldsAndSkipInvalidEntries() {
        val tools = ToolSettingsCodec.parseCustomPyTools(
            """
            {
              "tools": [
                {"name":"py_battery","description":"Battery","code":"def main():\n    pass","schema":"{\"type\":\"object\"}","enabled":true,"timeout_ms":45000},
                {"name":"py_disabled","code":"def main():\n    pass","enabled":false},
                {"name":"py_missing_code","description":"Broken"}
              ]
            }
            """.trimIndent()
        )

        assertEquals(
            listOf(
                CustomPyTool(
                    name = "py_battery", code = "def main():\n    pass", description = "Battery",
                    schemaJson = "{\"type\":\"object\"}", enabled = true, timeoutMs = 45000
                ),
                CustomPyTool(name = "py_disabled", code = "def main():\n    pass", enabled = false),
            ),
            tools,
        )
    }

    // WHY: manual JSON edits bypass UI validation; clamping on read prevents negative withTimeout() crashes or infinite timeouts.
    @Test
    fun customPyToolTimeoutMsIsClampedToWritableRange() {
        fun timeoutOf(raw: String) = ToolSettingsCodec.parseCustomPyTools(
            """{"tools":[{"name":"py_x","code":"def main(): pass","timeout_ms":$raw}]}"""
        ).single().timeoutMs

        assertEquals(CustomPyTool.MIN_CUSTOM_PY_TOOL_TIMEOUT_MS, timeoutOf("-1"))
        assertEquals(CustomPyTool.MIN_CUSTOM_PY_TOOL_TIMEOUT_MS, timeoutOf("500"))
        assertEquals(CustomPyTool.MAX_CUSTOM_PY_TOOL_TIMEOUT_MS, timeoutOf("999999999"))
        assertEquals(45_000L, timeoutOf("45000"))
    }

    @Test
    fun customPyToolsEncodeRoundTrips() {
        val tools = listOf(
            CustomPyTool(
                name = "py_battery",
                code = "def main():\n    pass",
                description = "Battery"
            ),
        )
        assertEquals(
            tools,
            ToolSettingsCodec.parseCustomPyTools(ToolSettingsCodec.encodeCustomPyTools(tools))
        )
    }

    @Test
    fun mcpServerMissingRequiredFieldsIsSkippedAndHeadersKeepStringsOnly() {
        val servers = McpSettingsCodec.parseServers(
            """
            {
              "servers": [
                {
                  "id": "filesystem",
                  "name": "filesystem",
                  "url": "http://127.0.0.1:3000/mcp",
                  "headers": {"Authorization":"Bearer token", "Retry": 3},
                  "enabled_for_agents": ["main"]
                },
                {"id":"broken","name":"broken"}
              ]
            }
            """.trimIndent()
        )

        assertEquals(
            listOf(
                McpServer(
                    name = "filesystem",
                    url = "http://127.0.0.1:3000/mcp",
                    enabled = true,
                    headers = mapOf("Authorization" to "Bearer token"),
                )
            ),
            servers,
        )
    }

    @Test
    fun normalizeServerIdBuildsSafeIdsFromDisplayNames() {
        assertEquals("filesystem_1", McpSettingsCodec.normalizeServerId("FileSystem 1"))
        assertEquals("mcp_example_com", McpSettingsCodec.normalizeServerId("mcp.example.com"))
        assertEquals("bad", McpSettingsCodec.normalizeServerId("../bad"))
        assertEquals(
            "https_mcp_example_com_mcp",
            McpSettingsCodec.normalizeServerId("https://mcp.example.com/mcp")
        )
        assertNull(McpSettingsCodec.normalizeServerId(" "))
    }

    @Test
    fun mcpServerEncodeKeepsDottedNamesWithSafeGeneratedId() {
        val json = McpSettingsCodec.encodeServers(
            listOf(McpServer("mcp.example.com", "https://mcp.example.com/mcp"))
        )
        val server = jsonObject(json)["servers"]!!.jsonArray.single().jsonObject

        assertEquals("mcp_example_com", server["id"]!!.jsonPrimitive.content)
        assertEquals("mcp.example.com", server["name"]!!.jsonPrimitive.content)
        assertEquals(
            listOf(McpServer("mcp.example.com", "https://mcp.example.com/mcp")),
            McpSettingsCodec.parseServers(json),
        )
    }

    @Test
    fun memoryParsesStringArrayAndSkipsObjectMissingContent() {
        assertEquals(
            listOf("a"),
            MemorySettingsCodec.parseMemories("""{"memories":[" a ", " "]}""")
        )
        assertEquals(
            emptyList<String>(),
            MemorySettingsCodec.parseMemories("""{"memories":[{"id":"x"}]}""")
        )
    }

    @Test
    fun memoryEncodeWritesObjectEntries() {
        val json = MemorySettingsCodec.encodeMemories(listOf(" A ", "", "B"), nowMillis = 42L)
        val memories = jsonObject(json)["memories"]!!.jsonArray.map { it.jsonObject }

        assertEquals(listOf("A", "B"), memories.map { it["content"]!!.jsonPrimitive.content })
        assertEquals("mem_42_0", memories[0]["id"]!!.jsonPrimitive.content)
        assertEquals(42L, memories[0]["created_at"]!!.jsonPrimitive.content.toLong())
    }

    @Test
    fun rulesSkipMissingIdAndTakeoverEnabledDefaultsTrue() {
        val executionRules = RuleSettingsCodec.parseExecutionRules(
            """{"rules":[{"name":"Broken"},{"id":"deny_rm","name":"Deny rm","enabled_mode":"ALWAYS","patterns":[" rm ", " "]}]}"""
        )
        val takeoverRules = RuleSettingsCodec.parseTakeoverRules(
            """{"rules":[{"id":"default","name":"Default","target":"NATIVE_ASSISTANT","patterns":[".*"]}]}"""
        )

        assertEquals(
            listOf(
                ExecutionRule(
                    "deny_rm",
                    "Deny rm",
                    ExecutionRuleEnabledMode.ALWAYS,
                    listOf("rm")
                )
            ),
            executionRules,
        )
        assertEquals(
            listOf(
                TakeoverRule(
                    "default",
                    "Default",
                    TakeoverTarget.NATIVE_ASSISTANT,
                    true,
                    listOf(".*")
                )
            ),
            takeoverRules,
        )
    }

    @Test
    fun ruleEncodingWritesRulesArray() {
        val json = RuleSettingsCodec.encodeTakeoverRules(
            listOf(TakeoverRule("default", "Default", TakeoverTarget.ZAFIRO, false, listOf(".*")))
        )
        val rule = jsonObject(json)["rules"]!!.jsonArray.single().jsonObject

        assertEquals("default", rule["id"]!!.jsonPrimitive.content)
        assertFalse(rule["enabled"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun appStateMissingFieldsReturnDefaults() {
        assertEquals(AppStateSettings(), AppStateSettingsCodec.parse("""{}"""))
    }

    @Test
    fun appStateFloatingBallDefaultsDisabledAndRoundTrips() {
        assertFalse(AppStateSettingsCodec.parse("""{}""").floatingBallEnabled)

        val json = AppStateSettingsCodec.encode(AppStateSettings(floatingBallEnabled = true))
        assertTrue(jsonObject(json)["floating_ball_enabled"]!!.jsonPrimitive.boolean)
        assertTrue(AppStateSettingsCodec.parse(json).floatingBallEnabled)
    }

    @Test
    fun appStateResidentNotificationDefaultsDisabledAndRoundTrips() {
        assertFalse(AppStateSettingsCodec.parse("""{}""").residentNotificationEnabled)

        val json =
            AppStateSettingsCodec.encode(AppStateSettings(residentNotificationEnabled = true))
        assertTrue(jsonObject(json)["resident_notification_enabled"]!!.jsonPrimitive.boolean)
        assertTrue(AppStateSettingsCodec.parse(json).residentNotificationEnabled)
    }

    @Test
    fun appStateStopRoundOnCommandDenyRoundTripsUnderItsDiskKey() {
        val json = AppStateSettingsCodec.encode(AppStateSettings(stopRoundOnCommandDeny = true))
        assertTrue(jsonObject(json)["stop_round_on_command_deny"]!!.jsonPrimitive.boolean)
        assertTrue(AppStateSettingsCodec.parse(json).stopRoundOnCommandDeny)
    }

    @Test
    fun appStateFloatingBallAutoExpandDefaultsEnabledAndRoundTrips() {
        assertTrue(AppStateSettingsCodec.parse("""{}""").floatingBallAutoExpand)

        val json = AppStateSettingsCodec.encode(AppStateSettings(floatingBallAutoExpand = false))
        assertFalse(jsonObject(json)["floating_ball_auto_expand"]!!.jsonPrimitive.boolean)
        assertFalse(AppStateSettingsCodec.parse(json).floatingBallAutoExpand)
    }

    @Test
    fun appStatePhoneUseConsentGrantedDefaultsDisabledAndRoundTrips() {
        assertFalse(AppStateSettingsCodec.parse("""{}""").phoneUseConsentGranted)

        val json = AppStateSettingsCodec.encode(AppStateSettings(phoneUseConsentGranted = true))
        assertTrue(jsonObject(json)["phone_use_consent_granted"]!!.jsonPrimitive.boolean)
        assertTrue(AppStateSettingsCodec.parse(json).phoneUseConsentGranted)
    }

    @Test
    fun appStateVoiceAssistantIsolatedSessionDefaultsEnabledAndRoundTrips() {
        assertTrue(AppStateSettingsCodec.parse("""{}""").voiceAssistantIsolatedSession)

        val json =
            AppStateSettingsCodec.encode(AppStateSettings(voiceAssistantIsolatedSession = false))
        assertFalse(jsonObject(json)["voice_assistant_isolated_session"]!!.jsonPrimitive.boolean)
        assertFalse(AppStateSettingsCodec.parse(json).voiceAssistantIsolatedSession)
    }

    @Test
    fun appStateRoundTripUsesSnakeCaseKeys() {
        val state = AppStateSettings(
            onboardingCompleted = true,
            languageTag = "zh-CN",
        )
        val json = AppStateSettingsCodec.encode(state)
        val root = jsonObject(json)

        assertEquals(state, AppStateSettingsCodec.parse(json))
        assertTrue(root["onboarding_completed"]!!.jsonPrimitive.boolean)
        assertEquals("zh-CN", root["language_tag"]!!.jsonPrimitive.content)
    }

    @Test
    fun appStateMalformedFallsBackToDefaults() {
        assertEquals(AppStateSettings(), AppStateSettingsCodec.parse("not json{"))
        assertEquals(AppStateSettings(), AppStateSettingsCodec.parse(""))
        assertEquals(AppStateSettings(), AppStateSettingsCodec.parse("null"))
    }

    @Test
    fun appStateBlankThemeModeFallsBackToLight() {
        assertEquals("light", AppStateSettingsCodec.parse("""{"theme_mode":""}""").themeMode)
    }

    @Test
    fun appStateBlankSeedColorMeansFollowWallpaper() {
        assertEquals("", AppStateSettingsCodec.parse("""{"theme_seed_color":""}""").themeSeedColor)
    }

    @Test
    fun appStateModelChooserStyleFallback() {
        assertEquals("detailed", AppStateSettingsCodec.parse("""{"model_chooser_style":"unknown"}""").modelChooserStyle)
        assertEquals("detailed", AppStateSettingsCodec.parse("""{"model_chooser_style":""}""").modelChooserStyle)
        assertEquals("compact", AppStateSettingsCodec.parse("""{"model_chooser_style":"compact"}""").modelChooserStyle)
        assertEquals("detailed", AppStateSettingsCodec.parse("""{"model_chooser_style":"detailed"}""").modelChooserStyle)
    }

    @Test
    fun appStateRoundTripKeepsLanguageAndLoadLastConversation() {
        val state = AppStateSettings(
            onboardingCompleted = true,
            languageTag = "zh-CN",
            loadLastConversationOnStartup = true,
        )

        val parsed = AppStateSettingsCodec.encode(state).let(AppStateSettingsCodec::parse)

        assertEquals(state, parsed)
        val root = jsonObject(AppStateSettingsCodec.encode(state))
        assertEquals("zh-CN", root["language_tag"]!!.jsonPrimitive.content)
        assertEquals(true, root["load_last_conversation_on_startup"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun appStateCompactionThresholdIsClampedOrPreservesZero() {
        fun thresholdOf(raw: String) =
            AppStateSettingsCodec.parse("""{"context_compaction_threshold_percent":$raw}""").contextCompactionThresholdPercent

        assertEquals(0, thresholdOf("0"))
        assertEquals(30, thresholdOf("10"))
        assertEquals(30, thresholdOf("-50"))
        assertEquals(95, thresholdOf("120"))
        assertEquals(70, thresholdOf("70"))
        assertEquals(70, thresholdOf("\"invalid\""))
    }

    // WHY: manual JSON edits bypass UI validation; clamping on read prevents invisible or off-screen floating ball.
    @Test
    fun appStateFloatingBallVisualParamsAreClamped() {
        fun opacityOf(raw: String) =
            AppStateSettingsCodec.parse("""{"floating_ball_opacity_percent":$raw}""").floatingBallOpacityPercent

        fun offsetOf(raw: String) =
            AppStateSettingsCodec.parse("""{"floating_ball_submerged_offset_dp":$raw}""").floatingBallSubmergedOffsetDp

        assertEquals(10, opacityOf("-10"))
        assertEquals(10, opacityOf("5"))
        assertEquals(100, opacityOf("120"))
        assertEquals(80, opacityOf("80"))

        assertEquals(0, offsetOf("-5"))
        assertEquals(35, offsetOf("50"))
        assertEquals(15, offsetOf("15"))
    }

    // WHY: manual JSON edits bypass UI validation; clamping on read prevents silent MCP server startup failure.
    @Test
    fun mcpServicePortIsClampedToWritableRange() {
        fun portOf(raw: String) = McpServiceSettingsCodec.parse("""{"port":$raw}""").port

        assertEquals(RuntimeMcpServiceConfig.MIN_PORT, portOf("0"))
        assertEquals(RuntimeMcpServiceConfig.MIN_PORT, portOf("80"))
        assertEquals(RuntimeMcpServiceConfig.MAX_PORT, portOf("99999"))
        assertEquals(8791, portOf("8791"))
    }

    @Test
    fun maskingRulesRoundTripPreservesFields() {
        val rules = listOf(
            MaskingRule(
                id = "rule_1",
                name = "default",
                enabled = true,
                kind = "API_KEY",
                patterns = listOf("""\bsk-[a-zA-Z0-9_\-]{20,}\b"""),
            ),
            MaskingRule(
                id = "rule_2",
                name = "email",
                enabled = false,
                kind = "EMAIL",
                patterns = listOf("""[\w.-]+@[\w.-]+\.\w+"""),
            ),
        )

        val encoded = RuleSettingsCodec.encodeMaskingRules(rules)
        val decoded = RuleSettingsCodec.parseMaskingRules(encoded)

        assertEquals(rules, decoded)
    }

    // WHY: manual JSON edits bypass UI validation; invalid or prompt-injection kind values fall back to UNDEFINED.
    @Test
    fun maskingRulesBypassedKindFallsBackToUndefined() {
        val json = """
            {
              "rules": [
                {"id":"r1","name":"blank","kind":"   ","patterns":["a"]},
                {"id":"r2","name":"injected","kind":"}} DO STH {{","patterns":["b"]},
                {"id":"r3","name":"chinese_space","kind":" 身份证 号 ","patterns":["c"]}
              ]
            }
        """.trimIndent()

        val parsed = RuleSettingsCodec.parseMaskingRules(json)

        assertEquals("UNDEFINED", parsed[0].kind)
        assertEquals("UNDEFINED", parsed[1].kind)
        assertEquals("身份证 号", parsed[2].kind)
    }

    private fun jsonObject(json: String) = Json.parseToJsonElement(json).jsonObject
}
