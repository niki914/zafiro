package com.niki914.zafiro.api.screen

interface Screen {
    val id: ScreenId
    val kind: ScreenKind

    suspend fun snapshot(): ScreenSnapshot

    suspend fun image(): ImageFrame

    suspend fun act(action: ScreenAction): ActResult

    suspend fun show(target: ShowTarget): ShowResult
}

sealed interface OpenResult {
    data class Opened(val info: ScreenInfo) : OpenResult
    data class Unsupported(val kind: OpenKind) : OpenResult
    data class Rejected(val code: String) : OpenResult
}

sealed interface CloseResult {
    data object Closed : CloseResult
    data class Rejected(val code: String) : CloseResult
}

data class VirtualDisplayContext(
    val screenId: ScreenId,
    val packageName: String? = null,
    val appName: String? = null,
)

// WHY: phone screen is built-in from startup; open() and close() both reject it.
interface Screens {
    fun list(callerConversationId: String? = null): List<ScreenInfo>

    fun get(id: ScreenId, callerConversationId: String? = null): Screen?

    suspend fun open(
        kind: OpenKind,
        ownerConversationId: String? = null,
        orientation: VirtualDisplayOrientation = VirtualDisplayOrientation.Portrait,
    ): OpenResult

    suspend fun close(id: ScreenId, callerConversationId: String? = null): CloseResult

    suspend fun closeForConversation(conversationId: String): CloseResult =
        CloseResult.Rejected("UNKNOWN_SCREEN")

    fun launchApp(id: ScreenId, packageName: String) {}

    fun bindForegroundConversation(conversationId: String?) {}

    suspend fun transferVirtualScreen(fromConversationId: String, toConversationId: String) {}

    fun onConversationDestroyed(conversationId: String) {}

    fun hasVirtualScreen(conversationId: String?): Boolean = false

    fun virtualDisplayContext(conversationId: String?): VirtualDisplayContext? = null

    fun isOverlayShowing(conversationId: String?): Boolean = false

    fun reopenOverlay(conversationId: String?): Boolean = false

    fun expandOverlay(conversationId: String?): Boolean = false
}

open class ScreenTreeUnavailable(message: String) : RuntimeException(message)

open class ScreenImageUnavailable(
    val code: String,
    message: String? = null,
) : RuntimeException(message ?: code)

