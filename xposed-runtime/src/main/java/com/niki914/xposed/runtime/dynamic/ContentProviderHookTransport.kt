// githooks:ignore-file bare-catch 宿主防御：跨进程传输异常不得逃逸进目标进程
package com.niki914.xposed.runtime.dynamic

import android.content.Context
import android.os.Build
import android.os.Bundle
import com.niki914.logging.Logger
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ContentProviderHookTransport(
    modulePackage: String,
    private val pullTimeoutMs: Long = 1500L,
    private val batchDelayMs: Long = 200L,
    private val fallbackTransport: HookEventTransport = LogcatHookEventTransport()
) : HookDexTransport, HookEventTransport {

    private companion object {
        const val LOG_TAG = "niki914_zafiro_ContentProviderHookTransport"
        const val MAX_BATCH_SIZE = 64
        const val MAX_BATCH_BYTES = 256 * 1024
        const val MAX_QUEUE_SIZE = 512
    }

    private val authorityUri = HookTransportContract.authorityUri(modulePackage)
    private val pendingEvents = ConcurrentLinkedQueue<HookEvent>()
    private val flushScheduled = AtomicBoolean(false)

    private val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "zafiro-hook-transport").apply { isDaemon = true }
    }

    override fun pullActiveBundles(
        context: Context,
        packageName: String,
        processName: String
    ): List<ActiveDexBundle> {
        val appContext = context.applicationContext ?: context
        val args = Bundle().apply {
            putString(HookTransportContract.KEY_PACKAGE, packageName)
            putString(HookTransportContract.KEY_PROCESS, processName)
        }
        val future = executor.submit<Bundle?> {
            try {
                appContext.contentResolver.call(
                    authorityUri,
                    HookTransportContract.METHOD_PULL_BUNDLES,
                    null,
                    args
                )
            } catch (t: Throwable) {
                Logger.w(LOG_TAG, "pullActiveBundles call failed for $packageName", t)
                null
            }
        }
        val reply = try {
            future.get(pullTimeoutMs, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            future.cancel(true)
            Logger.w(LOG_TAG, "pullActiveBundles timed out or failed for $packageName", t)
            null
        } ?: return emptyList()

        val error = reply.getString(HookTransportContract.KEY_ERROR)
        if (!error.isNullOrEmpty()) {
            Logger.w(LOG_TAG, "pullActiveBundles rejected: $error")
            return emptyList()
        }

        val bundleList = readBundleList(reply, HookTransportContract.KEY_BUNDLES) ?: return emptyList()
        return bundleList.mapNotNull { item ->
            val bundleId = item.getString(HookTransportContract.KEY_BUNDLE_ID) ?: return@mapNotNull null
            val entryClass = item.getString(HookTransportContract.KEY_ENTRY_CLASS) ?: return@mapNotNull null
            val dexBytes = item.getByteArray(HookTransportContract.KEY_DEX_BYTES) ?: return@mapNotNull null
            ActiveDexBundle(bundleId = bundleId, entryClass = entryClass, dexBytes = dexBytes)
        }
    }

    override fun emit(context: Context, event: HookEvent) {
        if (pendingEvents.size >= MAX_QUEUE_SIZE) {
            pendingEvents.poll()
        }
        pendingEvents.offer(event)
        val appContext = context.applicationContext ?: context
        val isImmediate = event.type == HookEventType.BOOT ||
            event.type == HookEventType.HOOK_ERR ||
            event.type == HookEventType.RUNTIME_ERR
        if (isImmediate) {
            executor.execute { flush(appContext) }
            return
        }
        if (flushScheduled.compareAndSet(false, true)) {
            executor.schedule(
                {
                    flushScheduled.set(false)
                    flush(appContext)
                },
                batchDelayMs,
                TimeUnit.MILLISECONDS
            )
        }
    }

    override fun flush(context: Context) {
        val appContext = context.applicationContext ?: context
        while (true) {
            val batch = ArrayList<HookEvent>(MAX_BATCH_SIZE)
            var batchBytes = 0
            while (batch.size < MAX_BATCH_SIZE) {
                val item = pendingEvents.peek() ?: break
                val itemBytes = item.message.toByteArray(Charsets.UTF_8).size +
                    item.payloadJson.toByteArray(Charsets.UTF_8).size +
                    item.tag.toByteArray(Charsets.UTF_8).size
                if (batch.isNotEmpty() && batchBytes + itemBytes > MAX_BATCH_BYTES) {
                    break
                }
                pendingEvents.poll()
                batch.add(item)
                batchBytes += itemBytes
            }
            if (batch.isEmpty()) break
            sendBatch(appContext, batch)
        }
    }

    private fun sendBatch(context: Context, batch: List<HookEvent>) {
        try {
            val args = Bundle().apply {
                putString(HookTransportContract.KEY_PACKAGE, batch.first().packageName)
                putString(HookTransportContract.KEY_EVENTS_JSON, HookEventCodec.encodeList(batch))
            }
            val reply = context.contentResolver.call(
                authorityUri,
                HookTransportContract.METHOD_REPORT_EVENTS,
                null,
                args
            )
            val ok = reply?.getBoolean(HookTransportContract.KEY_OK, false) == true
            if (!ok) {
                val err = reply?.getString(HookTransportContract.KEY_ERROR) ?: "null reply"
                Logger.w(LOG_TAG, "reportEvents failed ($err), falling back to logcat")
                batch.forEach { fallbackTransport.emit(context, it) }
            }
        } catch (t: Throwable) {
            Logger.w(LOG_TAG, "reportEvents exception, falling back to logcat", t)
            batch.forEach { fallbackTransport.emit(context, it) }
        }
    }

    @Suppress("DEPRECATION")
    private fun readBundleList(bundle: Bundle, key: String): ArrayList<Bundle>? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            bundle.getParcelableArrayList(key, Bundle::class.java)
        } else {
            bundle.getParcelableArrayList(key)
        }
    }
}
