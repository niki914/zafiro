// WHY: 保护：DeferredHookManager 懒挂载/自动卸载、取消前后/并发解绑、防重复补挂与屏蔽自身 ClassLoader 状态机
package com.niki914.xposed.runtime.dynamic

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeferredHookManagerTest {

    private class FakeLoader(private val label: String) : ClassLoader(null) {
        override fun toString(): String = label
    }

    @Test
    fun lazilyInstallsListenerAndAutoUninstallsWhenLastEntryResolves() {
        val installs = AtomicInteger(0)
        val uninstalls = AtomicInteger(0)
        val listenerCallback = AtomicReference<((ClassLoader) -> Unit)?>(null)
        val manager = DeferredHookManager { onCreated ->
            installs.incrementAndGet()
            listenerCallback.set(onCreated)
            Runnable { uninstalls.incrementAndGet() }
        }

        assertFalse(manager.isListenerActive())
        val targetLoader = FakeLoader("plugin")
        val hooked = AtomicInteger(0)
        manager.register { loader ->
            if (loader === targetLoader) {
                hooked.incrementAndGet()
                Runnable {}
            } else {
                null
            }
        }
        assertEquals(1, installs.get())
        assertTrue(manager.isListenerActive())

        listenerCallback.get()!!.invoke(FakeLoader("other"))
        assertEquals(0, hooked.get())
        assertEquals(0, uninstalls.get())

        listenerCallback.get()!!.invoke(targetLoader)
        assertEquals(1, hooked.get())
        assertEquals(1, uninstalls.get())
        assertFalse(manager.isListenerActive())
    }

    @Test
    fun cancelsPendingBeforeMatchAndPreventsLaterHook() {
        val uninstalls = AtomicInteger(0)
        val listenerCallback = AtomicReference<((ClassLoader) -> Unit)?>(null)
        val manager = DeferredHookManager { onCreated ->
            listenerCallback.set(onCreated)
            Runnable { uninstalls.incrementAndGet() }
        }

        val attempts = AtomicInteger(0)
        val handle = manager.register {
            attempts.incrementAndGet()
            Runnable {}
        }
        handle.run()

        assertEquals(1, uninstalls.get())
        assertEquals(0, manager.pendingCount())
        listenerCallback.get()!!.invoke(FakeLoader("late"))
        assertEquals(0, attempts.get())
    }

    @Test
    fun unhooksRealHandleWhenCancelledAfterMatchAndIsIdempotent() {
        val listenerCallback = AtomicReference<((ClassLoader) -> Unit)?>(null)
        val manager = DeferredHookManager { onCreated ->
            listenerCallback.set(onCreated)
            Runnable {}
        }

        val realUnhooks = AtomicInteger(0)
        val handle = manager.register {
            Runnable { realUnhooks.incrementAndGet() }
        }
        listenerCallback.get()!!.invoke(FakeLoader("plugin"))

        handle.run()
        handle.run()
        assertEquals(1, realUnhooks.get())
    }

    @Test
    fun unhooksImmediatelyWhenCancelledWhileResolving() {
        val listenerCallback = AtomicReference<((ClassLoader) -> Unit)?>(null)
        val manager = DeferredHookManager { onCreated ->
            listenerCallback.set(onCreated)
            Runnable {}
        }

        val realUnhooks = AtomicInteger(0)
        val handleRef = AtomicReference<Runnable>()
        val handle = manager.register {
            handleRef.get().run()
            Runnable { realUnhooks.incrementAndGet() }
        }
        handleRef.set(handle)

        listenerCallback.get()!!.invoke(FakeLoader("plugin"))
        assertEquals(1, realUnhooks.get())
        assertEquals(0, manager.pendingCount())
    }

    @Test
    fun skipsSuppressedClassLoaderCreationAndRestoresAfterExit() {
        val listenerCallback = AtomicReference<((ClassLoader) -> Unit)?>(null)
        val manager = DeferredHookManager { onCreated ->
            listenerCallback.set(onCreated)
            Runnable {}
        }

        val seen = mutableListOf<ClassLoader>()
        manager.register { loader ->
            seen.add(loader)
            null
        }

        val suppressedLoader = FakeLoader("self-dex")
        manager.runWithSuppressedClassLoaderCreation {
            listenerCallback.get()!!.invoke(suppressedLoader)
        }

        val normalLoader = FakeLoader("target-plugin")
        listenerCallback.get()!!.invoke(normalLoader)

        assertEquals(listOf<ClassLoader>(normalLoader), seen)
    }

    @Test
    fun neverHooksSameEntryTwiceAcrossMultipleLoaders() {
        val listenerCallback = AtomicReference<((ClassLoader) -> Unit)?>(null)
        val manager = DeferredHookManager { onCreated ->
            listenerCallback.set(onCreated)
            Runnable {}
        }

        val hookCount = AtomicInteger(0)
        manager.register {
            hookCount.incrementAndGet()
            Runnable {}
        }
        manager.register { null }

        listenerCallback.get()!!.invoke(FakeLoader("first"))
        listenerCallback.get()!!.invoke(FakeLoader("second"))
        assertEquals(1, hookCount.get())
    }
}
