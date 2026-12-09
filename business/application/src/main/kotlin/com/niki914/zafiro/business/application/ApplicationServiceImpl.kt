package com.niki914.zafiro.business.application

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.activity.result.ActivityResultLauncher
import com.niki914.logging.Logger
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

class ApplicationServiceImpl(
    private val application: Application,
) : ApplicationService {

    private companion object {
        const val TAG = "niki914_zafiro_ApplicationService"
    }

    @Volatile
    private var foreground: Activity? = null

    @Volatile
    private var launcher: ActivityResultLauncher<String>? = null

    private val lock = Any()
    private var resumeGen = 0L
    private val resumeWaiters = mutableListOf<CancellableContinuation<Unit>>()
    private var permissionWaiter: CancellableContinuation<RuntimeDialogResult>? = null

    // WHY: ActivityResultLauncher must be registered before Activity STARTED.
    override fun installPermissionLauncher(launcher: ActivityResultLauncher<String>) {
        this.launcher = launcher
    }

    fun attach() {
        application.registerActivityLifecycleCallbacks(callbacks)
    }

    fun detach() {
        application.unregisterActivityLifecycleCallbacks(callbacks)
        clearForeground(CancellationException("application service detached"))
    }

    override fun onRuntimePermissionResult(granted: Boolean) {
        val w = synchronized(lock) { permissionWaiter.also { permissionWaiter = null } }
        val result = if (granted) RuntimeDialogResult.GRANTED else RuntimeDialogResult.DENIED
        if (w?.isActive == true) w.resume(result)
    }

    override suspend fun awaitNextResume(timeoutMs: Long): Boolean {
        val gen = currentGeneration()
        return withTimeoutOrNull(timeoutMs) { awaitResumeAfter(gen) } != null
    }

    override fun getApplication(): Application = application

    // WHY: CONFLATED Channel delivers each target once; Activity recreation will not replay consumed targets.
    private val _conversationSwitchRequests = Channel<String>(Channel.CONFLATED)
    override val conversationSwitchRequests: Flow<String> =
        _conversationSwitchRequests.receiveAsFlow()

    @Volatile
    private var homeChatActive: Boolean = false

    override fun isHomeChatActive(): Boolean = homeChatActive

    override fun setHomeChatActive(active: Boolean) {
        homeChatActive = active
    }

    override fun launchMainActivity(targetConversationId: String?) {
        val intent =
            application.packageManager.getLaunchIntentForPackage(application.packageName)?.apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                if (!targetConversationId.isNullOrBlank()) {
                    putExtra(ApplicationService.EXTRA_TARGET_CONVERSATION_ID, targetConversationId)
                }
            } ?: return
        application.startActivity(intent)
    }

    override fun handleNavigationIntent(targetConversationId: String?) {
        if (!targetConversationId.isNullOrBlank()) {
            val isFore = getActivity() != null
            val shouldSwitch = homeChatActive || !isFore
            if (shouldSwitch) {
                Logger.i(TAG, "navigation intent: switching to conversation $targetConversationId")
                _conversationSwitchRequests.trySend(targetConversationId)
            } else {
                Logger.i(
                    TAG,
                    "navigation intent: on secondary page, foregrounding without switching"
                )
            }
        }
    }

    override fun getActivity(): Activity? {
        val a = foreground
        return if (a != null && !a.isFinishing && !a.isDestroyed) a else null
    }

    override suspend fun awaitForeground(timeoutMs: Long): Activity? {
        getActivity()?.let { return it }
        val gen = currentGeneration()
        withTimeoutOrNull(timeoutMs) { awaitResumeAfter(gen) } ?: return getActivity()
        return getActivity()
    }

    override suspend fun requestRuntimePermission(permission: String): RuntimeDialogResult {
        val launcher = launcher ?: return RuntimeDialogResult.NOT_SHOWN
        return suspendCancellableCoroutine { cont ->
            synchronized(lock) { permissionWaiter = cont }
            cont.invokeOnCancellation {
                synchronized(lock) { if (permissionWaiter === cont) permissionWaiter = null }
            }
            // WHY: launcher.launch throws when Activity is not resumed; return NOT_SHOWN so the fallback chain continues.
            runCatching { launcher.launch(permission) }
                .onFailure {
                    synchronized(lock) { if (permissionWaiter === cont) permissionWaiter = null }
                    if (cont.isActive) cont.resume(RuntimeDialogResult.NOT_SHOWN)
                }
        }
    }

    private fun currentGeneration(): Long = synchronized(lock) { resumeGen }

    private suspend fun awaitResumeAfter(gen: Long) {
        if (synchronized(lock) { resumeGen != gen }) return
        suspendCancellableCoroutine { cont ->
            val registered = synchronized(lock) {
                if (resumeGen != gen) {
                    false
                } else {
                    resumeWaiters += cont
                    true
                }
            }
            if (!registered) {
                if (cont.isActive) cont.resume(Unit)
                return@suspendCancellableCoroutine
            }
            cont.invokeOnCancellation {
                synchronized(lock) { resumeWaiters -= cont }
            }
        }
    }

    private fun onActivityResumed(activity: Activity) {
        foreground = activity
        val waiters = synchronized(lock) {
            resumeGen++
            resumeWaiters.toList().also { resumeWaiters.clear() }
        }
        waiters.forEach { if (it.isActive) it.resume(Unit) }
    }

    private fun onActivityPaused(activity: Activity) {
        if (foreground === activity) foreground = null
    }

    private fun clearForeground(cause: CancellationException) {
        foreground = null
        val resume: List<CancellableContinuation<Unit>>
        val waiter: CancellableContinuation<RuntimeDialogResult>?
        synchronized(lock) {
            resume = resumeWaiters.toList().also { resumeWaiters.clear() }
            waiter = permissionWaiter.also { permissionWaiter = null }
        }
        resume.forEach { it.cancel(cause) }
        waiter?.cancel(cause)
    }

    private val callbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) =
            this@ApplicationServiceImpl.onActivityResumed(activity)

        override fun onActivityPaused(activity: Activity) =
            this@ApplicationServiceImpl.onActivityPaused(activity)

        override fun onActivityDestroyed(activity: Activity) {
            if (foreground === activity) {
                clearForeground(CancellationException("activity destroyed"))
            }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    }
}
