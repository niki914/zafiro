// githooks:ignore-file bare-catch 宿主防御：ClassLoader 构造补挂流程必须兜底所有异常以防影响目标进程
package com.niki914.xposed.runtime.dynamic

import dalvik.system.BaseDexClassLoader
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal class DeferredHookManager(
    private val installListener: ((ClassLoader) -> Unit) -> Runnable? = ::installBaseDexClassLoaderHook
) {
    private val lock = ReentrantLock()
    private val pending = LinkedHashSet<PendingEntry>()
    private val suppressDepth = ThreadLocal.withInitial { 0 }
    private var listenerActive = false
    private var listenerUnhook: Runnable? = null

    fun <T> runWithSuppressedClassLoaderCreation(block: () -> T): T {
        val prev = suppressDepth.get() ?: 0
        suppressDepth.set(prev + 1)
        return try {
            block()
        } finally {
            if (prev == 0) {
                suppressDepth.remove()
            } else {
                suppressDepth.set(prev)
            }
        }
    }

    fun register(attempt: (ClassLoader) -> Runnable?): Runnable {
        val entry = PendingEntry(attempt)
        var shouldInstall = false
        lock.withLock {
            pending.add(entry)
            if (!listenerActive) {
                listenerActive = true
                shouldInstall = true
            }
        }
        if (shouldInstall) {
            installListenerAsyncSafe()
        }
        return Runnable { cancelEntry(entry) }
    }

    fun onClassLoaderCreated(loader: ClassLoader) {
        if ((suppressDepth.get() ?: 0) > 0) return
        val snapshot = lock.withLock {
            if (pending.isEmpty()) {
                return
            }
            pending.toList()
        }
        for (entry in snapshot) {
            resolveEntry(entry, loader)
        }
    }

    internal fun pendingCount(): Int = lock.withLock { pending.size }

    internal fun isListenerActive(): Boolean = lock.withLock { listenerActive }

    private fun installListenerAsyncSafe() {
        val unhook = try {
            installListener(::onClassLoaderCreated)
        } catch (_: Throwable) {
            null
        }
        var toUninstall: Runnable? = null
        lock.withLock {
            if (unhook == null) {
                listenerActive = false
            } else if (pending.isEmpty()) {
                listenerActive = false
                toUninstall = unhook
            } else {
                listenerUnhook = unhook
            }
        }
        runQuietly(toUninstall)
    }

    private fun resolveEntry(entry: PendingEntry, loader: ClassLoader) {
        if (!entry.state.compareAndSet(EntryState.Waiting, EntryState.Resolving)) {
            return
        }
        val unhook = try {
            entry.attempt(loader)
        } catch (_: Throwable) {
            null
        }
        if (unhook == null) {
            entry.state.compareAndSet(EntryState.Resolving, EntryState.Waiting)
            return
        }
        if (entry.state.compareAndSet(EntryState.Resolving, EntryState.Hooked(unhook))) {
            removeEntryAndMaybeUninstall(entry)
        } else {
            // WHY: 补挂执行期间已被外部取消，必须立即释放刚挂上的钩子
            runQuietly(unhook)
        }
    }

    private fun cancelEntry(entry: PendingEntry) {
        while (true) {
            when (val current = entry.state.get()) {
                EntryState.Waiting -> {
                    if (entry.state.compareAndSet(EntryState.Waiting, EntryState.Cancelled)) {
                        removeEntryAndMaybeUninstall(entry)
                        return
                    }
                }
                EntryState.Resolving -> {
                    if (entry.state.compareAndSet(EntryState.Resolving, EntryState.Cancelled)) {
                        removeEntryAndMaybeUninstall(entry)
                        return
                    }
                }
                is EntryState.Hooked -> {
                    if (entry.state.compareAndSet(current, EntryState.Cancelled)) {
                        runQuietly(current.unhook)
                        return
                    }
                }
                EntryState.Cancelled -> return
            }
        }
    }

    private fun removeEntryAndMaybeUninstall(entry: PendingEntry) {
        val toUninstall = lock.withLock {
            pending.remove(entry)
            if (pending.isEmpty() && listenerUnhook != null) {
                val handle = listenerUnhook
                listenerUnhook = null
                listenerActive = false
                handle
            } else {
                null
            }
        }
        runQuietly(toUninstall)
    }

    private fun runQuietly(action: Runnable?) {
        if (action == null) return
        try {
            action.run()
        } catch (_: Throwable) {
        }
    }

    private class PendingEntry(
        val attempt: (ClassLoader) -> Runnable?
    ) {
        val state = AtomicReference<EntryState>(EntryState.Waiting)
    }

    private sealed interface EntryState {
        data object Waiting : EntryState
        data object Resolving : EntryState
        data class Hooked(val unhook: Runnable) : EntryState
        data object Cancelled : EntryState
    }

    companion object {
        val shared = DeferredHookManager()

        private fun installBaseDexClassLoaderHook(onCreated: (ClassLoader) -> Unit): Runnable? {
            val unhooks = XposedBridge.hookAllConstructors(
                BaseDexClassLoader::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val loader = param.thisObject as? ClassLoader ?: return
                        try {
                            onCreated(loader)
                        } catch (_: Throwable) {
                        }
                    }
                }
            )
            if (unhooks.isEmpty()) return null
            return Runnable {
                unhooks.forEach { handle ->
                    try {
                        handle.unhook()
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }
}
