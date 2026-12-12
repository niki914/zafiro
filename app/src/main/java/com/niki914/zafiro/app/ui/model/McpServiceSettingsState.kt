package com.niki914.zafiro.app.ui.model

import androidx.annotation.StringRes
import androidx.lifecycle.viewModelScope
import com.niki914.logging.Logger
import com.niki914.zafiro.app.R
import com.niki914.uikit.base.ComposeMVIViewModel
import com.niki914.zafiro.api.McpService
import com.niki914.zafiro.api.McpServiceStatus
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRegistry
import com.niki914.zafiro.repo.XRepo
import com.niki914.zafiro.service.requireService
import com.niki914.zafiro.settings.model.RuntimeMcpServiceConfig
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

data class McpServiceToolItemUi(
    val name: String,
    @param:StringRes val titleRes: Int? = null,
    @param:StringRes val summaryRes: Int? = null,
    val displayName: String,
    val description: String,
    val isDangerous: Boolean = false,
)

data class McpServiceSettingsUiState(
    val isLoading: Boolean = false,
    val enabled: Boolean = false,
    val status: McpServiceStatus = McpServiceStatus.Stopped,
    val port: Int = RuntimeMcpServiceConfig.DEFAULT_PORT,
    val portInput: String = RuntimeMcpServiceConfig.DEFAULT_PORT.toString(),
    val portError: String? = null,
    val host: String = RuntimeMcpServiceConfig.DEFAULT_HOST,
    val tokenInput: String = "",
    val tokenVisible: Boolean = false,
    val exposedTools: Set<String> = RuntimeMcpServiceConfig.DEFAULT_EXPOSED_TOOLS,
    val keepScreenOn: Boolean = true,
    val tools: List<McpServiceToolItemUi> = emptyList(),
    val showCodemodeWarningDialog: Boolean = false,
)

sealed interface McpServiceSettingsIntent {
    data object Load : McpServiceSettingsIntent
    data class ToggleServer(val enabled: Boolean) : McpServiceSettingsIntent
    data class PortChanged(val portString: String) : McpServiceSettingsIntent
    data class TokenChanged(val token: String) : McpServiceSettingsIntent
    data object ToggleTokenVisibility : McpServiceSettingsIntent
    data class ToggleTool(val toolName: String, val checked: Boolean) : McpServiceSettingsIntent
    data object ConfirmEnableCodemode : McpServiceSettingsIntent
    data object DismissCodemodeWarning : McpServiceSettingsIntent
    data class ToggleKeepScreenOn(val enabled: Boolean) : McpServiceSettingsIntent
}

sealed interface McpServiceSettingsEffect

class McpServiceSettingsViewModel :
    ComposeMVIViewModel<McpServiceSettingsIntent, McpServiceSettingsUiState, McpServiceSettingsEffect>() {

    private companion object {
        private const val LOG_TAG = "niki914_zafiro_McpServiceSettingsViewModel"
        private const val MIN_PORT = RuntimeMcpServiceConfig.MIN_PORT
        private const val MAX_PORT = RuntimeMcpServiceConfig.MAX_PORT

        private val SAFE_BUILTIN_TOOL_ORDER = listOf(
            "screen_operation",
            "open",
            "screens",
            "screenshot",
            "find_installed_apps",
            "load_skill",
            "notify",
            "view_image",
            "memory",
        )

        private val TOOL_DISPLAY_INFO = mapOf(
            "screen_operation" to (R.string.mcp_service_tool_screen_operation_title to R.string.mcp_service_tool_screen_operation_summary),
            "open" to (R.string.mcp_service_tool_open_title to R.string.mcp_service_tool_open_summary),
            "screens" to (R.string.mcp_service_tool_screens_title to R.string.mcp_service_tool_screens_summary),
            "screenshot" to (R.string.mcp_service_tool_screenshot_title to R.string.mcp_service_tool_screenshot_summary),
            "find_installed_apps" to (R.string.mcp_service_tool_find_installed_apps_title to R.string.mcp_service_tool_find_installed_apps_summary),
            "load_skill" to (R.string.mcp_service_tool_load_skill_title to R.string.mcp_service_tool_load_skill_summary),
            "notify" to (R.string.mcp_service_tool_notify_title to R.string.mcp_service_tool_notify_summary),
            "view_image" to (R.string.mcp_service_tool_view_image_title to R.string.mcp_service_tool_view_image_summary),
            "memory" to (R.string.mcp_service_tool_memory_title to R.string.mcp_service_tool_memory_summary),
            "shell" to (R.string.mcp_service_tool_shell_title to R.string.mcp_service_tool_shell_summary),
            "ssh" to (R.string.mcp_service_tool_ssh_title to R.string.mcp_service_tool_ssh_summary),
            "execute_python" to (R.string.mcp_service_tool_execute_python_title to R.string.mcp_service_tool_execute_python_summary),
            "py_meta_tools" to (R.string.mcp_service_tool_py_meta_tools_title to R.string.mcp_service_tool_py_meta_tools_summary),
            "codemode" to (R.string.tool_codemode_title to R.string.tool_codemode_summary),
        )
    }

    private val hostService: McpService get() = requireService()

    init {
        viewModelScope.launch {
            hostService.status.collectLatest { liveStatus ->
                updateState { copy(status = liveStatus) }
            }
        }
        viewModelScope.launch {
            XRepo.mcpService.configFlow.collectLatest { config ->
                updateState {
                    copy(
                        enabled = config.enabled,
                        port = config.port,
                        host = config.host,
                        exposedTools = config.exposedTools,
                        keepScreenOn = config.keepScreenOn,
                    )
                }
            }
        }
    }

    override fun initUiState(): McpServiceSettingsUiState = McpServiceSettingsUiState()

    override suspend fun handleIntent(intent: McpServiceSettingsIntent) {
        when (intent) {
            McpServiceSettingsIntent.Load -> load()
            is McpServiceSettingsIntent.ToggleServer -> toggleServer(intent.enabled)
            is McpServiceSettingsIntent.PortChanged -> updatePort(intent.portString)
            is McpServiceSettingsIntent.TokenChanged -> updateToken(intent.token)
            McpServiceSettingsIntent.ToggleTokenVisibility -> updateState {
                copy(tokenVisible = !tokenVisible)
            }

            is McpServiceSettingsIntent.ToggleTool -> toggleTool(intent.toolName, intent.checked)
            McpServiceSettingsIntent.ConfirmEnableCodemode -> confirmEnableCodemode()
            McpServiceSettingsIntent.DismissCodemodeWarning -> updateState {
                copy(showCodemodeWarningDialog = false)
            }
            is McpServiceSettingsIntent.ToggleKeepScreenOn -> toggleKeepScreenOn(intent.enabled)
        }
    }

    private suspend fun load() {
        val config = XRepo.mcpService.get()
        val allTools = buildSortedToolList()
        updateState {
            copy(
                enabled = config.enabled,
                port = config.port,
                portInput = config.port.toString(),
                portError = null,
                host = config.host,
                tokenInput = config.bearerToken,
                exposedTools = config.exposedTools,
                keepScreenOn = config.keepScreenOn,
                tools = allTools,
            )
        }
        // WHY: users who enabled keepScreenOn earlier will not re-toggle it, so request exemption once on page load if still missing.
        if (config.keepScreenOn) requestBatteryExemptionIfNeeded()
    }

    private suspend fun toggleKeepScreenOn(enabled: Boolean) {
        if (enabled) requestBatteryExemptionIfNeeded()
        XRepo.mcpService.setKeepScreenOnWhileRunning(enabled)
    }

    private suspend fun toggleServer(enabled: Boolean) {
        Logger.i(LOG_TAG, "user toggled MCP server enabled: $enabled")
        XRepo.mcpService.setEnabled(enabled)
    }

    private suspend fun updatePort(portString: String) {
        val parsedPort = portString.trim().toIntOrNull()
        if (parsedPort == null || parsedPort !in MIN_PORT..MAX_PORT) {
            updateState {
                copy(
                    portInput = portString,
                    portError = "Port must be between $MIN_PORT and $MAX_PORT",
                )
            }
            return
        }
        updateState {
            copy(
                portInput = portString,
                portError = null,
            )
        }
        XRepo.mcpService.setPort(parsedPort)
    }

    private suspend fun updateToken(token: String) {
        updateState { copy(tokenInput = token) }
        XRepo.mcpService.setBearerToken(token.trim())
    }

    private suspend fun toggleTool(toolName: String, checked: Boolean) {
        if (toolName == "codemode" && checked) {
            updateState { copy(showCodemodeWarningDialog = true) }
            return
        }
        val current = currentState.exposedTools
        val updated = if (checked) {
            current + toolName
        } else {
            current - toolName
        }
        XRepo.mcpService.setExposedTools(updated)
    }

    private suspend fun confirmEnableCodemode() {
        updateState { copy(showCodemodeWarningDialog = false) }
        val updated = currentState.exposedTools + "codemode"
        XRepo.mcpService.setExposedTools(updated)
    }

    private suspend fun buildSortedToolList(): List<McpServiceToolItemUi> {
        val builtinRegistry = BuiltinToolRegistry.default()
        val registeredBuiltins = builtinRegistry.all()
            .filter { !it.name.startsWith("mcp__") }
            .associateBy { it.name }

        fun builtinItem(name: String, isDangerous: Boolean): McpServiceToolItemUi? {
            val tool = registeredBuiltins[name] ?: return null
            val displayInfo = TOOL_DISPLAY_INFO[name]
            return McpServiceToolItemUi(
                name = tool.name,
                titleRes = displayInfo?.first,
                summaryRes = displayInfo?.second,
                displayName = tool.name,
                description = tool.description,
                isDangerous = isDangerous,
            )
        }

        val safeTools = SAFE_BUILTIN_TOOL_ORDER.mapNotNull { builtinItem(it, isDangerous = false) }
        val sessionTools = listOf("shell", "ssh").mapNotNull { builtinItem(it, isDangerous = true) }
        val pythonTools =
            listOf("execute_python", "py_meta_tools", "codemode").mapNotNull { builtinItem(it, isDangerous = true) }

        val customPyTools = runCatching { XRepo.customPyTools.list() }
            .getOrDefault(emptyList())
            .filter { !it.name.startsWith("mcp__") }
            .sortedBy { it.name }
            .map { custom ->
                McpServiceToolItemUi(
                    name = custom.name,
                    summaryRes = if (custom.description.isBlank()) {
                        R.string.mcp_service_custom_py_tool_fallback_summary
                    } else {
                        null
                    },
                    displayName = custom.name,
                    description = custom.description,
                    isDangerous = false,
                )
            }

        return safeTools + sessionTools + pythonTools + customPyTools
    }
}
