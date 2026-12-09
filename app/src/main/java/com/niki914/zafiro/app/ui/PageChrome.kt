package com.niki914.zafiro.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import com.niki914.uikit.screen.TopBarLoad
import com.niki914.zafiro.app.ui.nav.PageTitleSpec
import com.niki914.zafiro.app.ui.nav.TopBarActionSpec

data class PageChromeContribution(
    val titleSpec: PageTitleSpec? = null,
    val titleKey: Any? = null,
    // WHY: non-null titleContent overrides titleSpec and must be remembered by the caller, as the shell uses instance equality to gate title-transition animations.
    val titleContent: (@Composable () -> Unit)? = null,
    val leftAction: TopBarActionSpec? = null,
    val rightAction: TopBarActionSpec? = null,
    val menuItems: List<PageChromeMenuItem> = emptyList(),
    val backHandler: PageBackHandler? = null,
    val overlay: (@Composable () -> Unit)? = null,
    val isTitleOccluded: Boolean = false,
    val actionsVisible: Boolean = true,
    val topBarLoad: TopBarLoad = TopBarLoad.None,
) {
    companion object {
        val Empty = PageChromeContribution()
    }
}

data class PageBackHandler(
    val shouldConsumeBack: () -> Boolean,
    val onConsumeBack: () -> Unit,
)

data class PageChromeMenuItem(
    val key: String,
    val title: String,
    val onClick: () -> Unit,
)

class PageChromeHost {
    private val contributions = mutableStateMapOf<String, PageChromeContribution>()

    fun stateFor(entryId: String): PageChromeContribution {
        return contributions[entryId] ?: PageChromeContribution.Empty
    }

    fun registrarFor(entryId: String): PageChromeRegistrar {
        return PageChromeRegistrar(entryId = entryId, host = this)
    }

    internal fun setContribution(entryId: String, contribution: PageChromeContribution) {
        contributions[entryId] = contribution
    }

    internal fun clearContribution(entryId: String) {
        contributions.remove(entryId)
    }

    internal fun syncWithStack(activeEntryIds: Set<String>) {
        contributions.keys.retainAll(activeEntryIds)
    }
}

class PageChromeRegistrar internal constructor(
    private val entryId: String,
    private val host: PageChromeHost,
) {
    fun setContribution(contribution: PageChromeContribution) {
        host.setContribution(entryId, contribution)
    }

    fun clearContribution() {
        host.clearContribution(entryId)
    }
}

val LocalPageChrome = staticCompositionLocalOf<PageChromeRegistrar> {
    error("No PageChromeRegistrar provided")
}

@Composable
fun rememberPageChromeHost(): PageChromeHost {
    return remember { PageChromeHost() }
}

@Composable
fun RegisterPageChrome(contribution: PageChromeContribution) {
    val registrar = LocalPageChrome.current

    DisposableEffect(registrar, contribution) {
        registrar.setContribution(contribution)
        onDispose {
            // WHY: keep contributions on temporary disposal so back navigation renders title/actions on frame 1; popped entries are pruned by PageChromeHost.syncWithStack.
        }
    }
}
