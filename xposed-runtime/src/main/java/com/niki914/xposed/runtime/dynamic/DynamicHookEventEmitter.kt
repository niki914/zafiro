// githooks:ignore-file bare-catch 宿主防御：动态 Hook 事件上报与回调执行必须兜底所有异常以防目标进程崩溃
package com.niki914.xposed.runtime.dynamic

import android.content.Context
import android.os.Process
import com.niki914.xposed.api.dynamic.HookCallback
import com.niki914.xposed.api.dynamic.HookContext
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Member

internal class DynamicHookEventEmitter(
    private val bundleId: String,
    private val generation: Long,
    private val context: Context,
    private val lpparam: XC_LoadPackage.LoadPackageParam,
    private val eventTransport: HookEventTransport,
    private val pid: Int = Process.myPid()
) {
    private companion object {
        const val MAX_PAYLOAD_CHARS = 8192
    }

    private val rateLimiter = EventRateLimiter(maxEventsPerWindow = 60, windowMs = 1000L)
    private val errorRateLimiter = EventRateLimiter(maxEventsPerWindow = 60, windowMs = 1000L)

    fun emitLog(message: String?) {
        emitRateLimited(HookEventType.LOG, eventTag = "log", message = message ?: "null", payloadJson = "")
    }

    fun emitStructured(eventTag: String?, json: String?) {
        emitRateLimited(
            HookEventType.EMIT,
            eventTag = eventTag ?: "emit",
            message = "",
            payloadJson = json ?: "{}"
        )
    }

    fun emitBoot(versionCode: Long, source: String) {
        emitRaw(
            type = HookEventType.BOOT,
            eventTag = "boot",
            message = "loaded",
            payloadJson = """{"versionCode":$versionCode,"source":"$source"}"""
        )
    }

    fun emitHookOk(eventTag: String, message: String) {
        emitRaw(HookEventType.HOOK_OK, eventTag, message)
    }

    fun emitHookErr(eventTag: String, message: String) {
        emitRaw(HookEventType.HOOK_ERR, eventTag, DynamicHookHelpers.truncate(message, MAX_PAYLOAD_CHARS))
    }

    fun emitRuntimeErr(eventTag: String, throwable: Throwable, source: String = "") {
        // WHY: 先限流再生成栈文本，省热点开销且不让异常洪水淹没 BOOT 等回执
        when (errorRateLimiter.tryAcquire()) {
            EventRateLimiter.Decision.ALLOW -> {
                val trace = DynamicHookHelpers.truncate(throwable.stackTraceToString(), MAX_PAYLOAD_CHARS)
                emitRaw(
                    HookEventType.RUNTIME_ERR,
                    eventTag,
                    trace,
                    payloadJson = if (source.isEmpty()) "" else """{"source":"$source"}"""
                )
            }
            EventRateLimiter.Decision.NOTIFY_THROTTLED -> {
                emitRaw(
                    type = HookEventType.LOG,
                    eventTag = "rate_limit",
                    message = "High-frequency runtime errors throttled (>60 events/s) for bundle=$bundleId"
                )
            }
            EventRateLimiter.Decision.DROP -> Unit
        }
    }

    inline fun <T> runSafe(eventTag: String, block: () -> T): T? {
        return try {
            block()
        } catch (t: Throwable) {
            emitRuntimeErr(eventTag, t)
            null
        }
    }

    fun createMethodHook(hookTag: String, callback: HookCallback): XC_MethodHook {
        // WHY: 两阶段各自计数，另一阶段默认空实现的成功不算本阶段成功，不得清零本阶段的连续错误；任一跳闸则整 Hook 停用
        val beforeBreaker = CallbackBreaker()
        val afterBreaker = CallbackBreaker()
        return object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                runCallback(hookTag, "before", beforeBreaker, afterBreaker) {
                    callback.before(HookContextImpl(param))
                }
            }

            override fun afterHookedMethod(param: MethodHookParam) {
                runCallback(hookTag, "after", afterBreaker, beforeBreaker) {
                    callback.after(HookContextImpl(param))
                }
            }
        }
    }

    private fun runCallback(
        hookTag: String,
        phase: String,
        breaker: CallbackBreaker,
        otherBreaker: CallbackBreaker,
        block: () -> Unit
    ) {
        if (breaker.isDisabled || otherBreaker.isDisabled) {
            return
        }
        try {
            block()
            breaker.onSuccess()
        } catch (t: Throwable) {
            emitRuntimeErr("$phase:$hookTag", t)
            if (breaker.onError()) {
                emitRaw(
                    HookEventType.HOOK_ERR,
                    hookTag,
                    "callback_tripped consecutiveErrors=${CallbackBreaker.MAX_CONSECUTIVE_ERRORS} hook=$hookTag"
                )
            }
        }
    }

    private fun emitRateLimited(
        type: HookEventType,
        eventTag: String,
        message: String,
        payloadJson: String
    ) {
        when (rateLimiter.tryAcquire()) {
            EventRateLimiter.Decision.ALLOW -> {
                emitRaw(
                    type = type,
                    eventTag = eventTag,
                    message = DynamicHookHelpers.truncate(message, MAX_PAYLOAD_CHARS),
                    payloadJson = DynamicHookHelpers.truncate(payloadJson, MAX_PAYLOAD_CHARS)
                )
            }
            EventRateLimiter.Decision.NOTIFY_THROTTLED -> {
                emitRaw(
                    type = HookEventType.LOG,
                    eventTag = "rate_limit",
                    message = "High-frequency log/emit throttled (>60 events/s) for bundle=$bundleId"
                )
            }
            EventRateLimiter.Decision.DROP -> Unit
        }
    }

    private fun emitRaw(
        type: HookEventType,
        eventTag: String,
        message: String,
        payloadJson: String = ""
    ) {
        eventTransport.emit(
            context,
            HookEvent(
                bundleId = bundleId,
                packageName = lpparam.packageName,
                processName = lpparam.processName,
                pid = pid,
                generation = generation,
                timestampMs = System.currentTimeMillis(),
                type = type,
                tag = eventTag,
                message = message,
                payloadJson = payloadJson
            )
        )
    }

    private class HookContextImpl(
        private val param: XC_MethodHook.MethodHookParam
    ) : HookContext {
        override fun method(): Member? = param.method

        override fun thisObject(): Any? = param.thisObject

        override fun args(): Array<Any?> = param.args ?: emptyArray()

        override fun result(): Any? = param.result

        override fun setResult(result: Any?) {
            param.result = result
        }

        override fun throwable(): Throwable? = param.throwable

        override fun setThrowable(throwable: Throwable?) {
            param.throwable = throwable
        }
    }
}
