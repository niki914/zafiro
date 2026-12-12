// githooks:ignore-file bare-catch 宿主防御：动态 Hook 运行时必须捕获所有异常防止宿主 App 崩溃
package com.niki914.xposed.runtime.dynamic

import android.content.Context
import android.os.Process
import com.niki914.xposed.api.dynamic.DynamicHookApi
import com.niki914.xposed.api.dynamic.HookCallback
import com.niki914.xposed.api.dynamic.HookContext
import com.niki914.xposed.api.util.ContextProvider
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

internal class DynamicHookApiImpl(
    private val bundleId: String,
    private val generation: Long,
    private val context: Context,
    private val lpparam: XC_LoadPackage.LoadPackageParam,
    private val eventTransport: HookEventTransport,
    private val pid: Int = Process.myPid()
) : DynamicHookApi {

    private companion object {
        const val MAX_PAYLOAD_CHARS = 8192
        val NOOP_UNHOOK = Runnable {}
    }

    private val rateLimiter = EventRateLimiter(maxEventsPerWindow = 60, windowMs = 1000L)
    private val errorRateLimiter = EventRateLimiter(maxEventsPerWindow = 60, windowMs = 1000L)

    override fun hookMethod(
        className: String,
        methodName: String,
        paramTypes: Array<out Any?>?,
        callback: HookCallback
    ): Runnable {
        val hookTag = "$className#$methodName"
        val clazz = findClassOrReport(className, hookTag) ?: return NOOP_UNHOOK
        val resolved = when (val res = DynamicHookHelpers.resolveParamTypes(paramTypes, lpparam.classLoader)) {
            is ParamTypeResolution.Success -> res.classes
            is ParamTypeResolution.Failure -> {
                emitHookErr(
                    tag = hookTag,
                    message = "Invalid paramTypes[${res.index}]='${res.rawValue}': ${res.reason}\n" +
                        "Candidates:\n${DynamicHookHelpers.describeCandidates(clazz, methodName)}"
                )
                return NOOP_UNHOOK
            }
        }

        return try {
            val xcHook = createMethodHook(hookTag, callback)
            val args = Array<Any?>(resolved.size + 1) { index ->
                if (index < resolved.size) resolved[index] else xcHook
            }
            val unhook = XposedHelpers.findAndHookMethod(clazz, methodName, *args)
            emitRaw(HookEventType.HOOK_OK, hookTag, "hooked $hookTag(${resolved.joinToString { it.name }})")
            Runnable { runSafe("unhook:$hookTag") { unhook.unhook() } }
        } catch (t: Throwable) {
            emitHookErr(
                tag = hookTag,
                message = "Failed to hook $hookTag: ${t.javaClass.simpleName}: ${t.message}\n" +
                    "Candidates:\n${DynamicHookHelpers.describeCandidates(clazz, methodName)}"
            )
            NOOP_UNHOOK
        }
    }

    override fun hookAllMethods(
        className: String,
        methodName: String,
        callback: HookCallback
    ): Runnable {
        val hookTag = "$className#$methodName(*)"
        val clazz = findClassOrReport(className, hookTag) ?: return NOOP_UNHOOK
        return try {
            val unhooks = XposedBridge.hookAllMethods(clazz, methodName, createMethodHook(hookTag, callback))
            if (unhooks.isEmpty()) {
                emitHookErr(
                    tag = hookTag,
                    message = "No methods matched $hookTag\nCandidates:\n${DynamicHookHelpers.describeCandidates(clazz, methodName)}"
                )
                return NOOP_UNHOOK
            }
            emitRaw(HookEventType.HOOK_OK, hookTag, "hooked ${unhooks.size} overloads of $hookTag")
            Runnable {
                runSafe("unhookAll:$hookTag") {
                    unhooks.forEach { it.unhook() }
                }
            }
        } catch (t: Throwable) {
            emitHookErr(
                tag = hookTag,
                message = "Failed to hookAll $hookTag: ${t.javaClass.simpleName}: ${t.message}\n" +
                    "Candidates:\n${DynamicHookHelpers.describeCandidates(clazz, methodName)}"
            )
            NOOP_UNHOOK
        }
    }

    override fun hookConstructor(
        className: String,
        paramTypes: Array<out Any?>?,
        callback: HookCallback
    ): Runnable {
        val hookTag = "$className#<init>"
        val clazz = findClassOrReport(className, hookTag) ?: return NOOP_UNHOOK
        val resolved = when (val res = DynamicHookHelpers.resolveParamTypes(paramTypes, lpparam.classLoader)) {
            is ParamTypeResolution.Success -> res.classes
            is ParamTypeResolution.Failure -> {
                emitHookErr(
                    tag = hookTag,
                    message = "Invalid constructor paramTypes[${res.index}]='${res.rawValue}': ${res.reason}\n" +
                        "Candidates:\n${DynamicHookHelpers.describeCandidates(clazz, null)}"
                )
                return NOOP_UNHOOK
            }
        }

        return try {
            val xcHook = createMethodHook(hookTag, callback)
            val args = Array<Any?>(resolved.size + 1) { index ->
                if (index < resolved.size) resolved[index] else xcHook
            }
            val unhook = XposedHelpers.findAndHookConstructor(clazz, *args)
            emitRaw(HookEventType.HOOK_OK, hookTag, "hooked $hookTag(${resolved.joinToString { it.name }})")
            Runnable { runSafe("unhook:$hookTag") { unhook.unhook() } }
        } catch (t: Throwable) {
            emitHookErr(
                tag = hookTag,
                message = "Failed to hook constructor $hookTag: ${t.javaClass.simpleName}: ${t.message}\n" +
                    "Candidates:\n${DynamicHookHelpers.describeCandidates(clazz, null)}"
            )
            NOOP_UNHOOK
        }
    }

    override fun findClass(className: String): Class<*>? {
        return try {
            XposedHelpers.findClass(className, lpparam.classLoader)
        } catch (_: Throwable) {
            null
        }
    }

    override fun callMethod(target: Any?, methodName: String, vararg args: Any?): Any? {
        if (target == null) {
            emitRuntimeErr("callMethod:$methodName", NullPointerException("target is null"))
            return null
        }
        return runSafe("callMethod:${target::class.java.name}#$methodName") {
            XposedHelpers.callMethod(target, methodName, *args)
        }
    }

    override fun callStaticMethod(className: String, methodName: String, vararg args: Any?): Any? {
        val clazz = findClass(className)
        if (clazz == null) {
            emitRuntimeErr("callStaticMethod:$className#$methodName", ClassNotFoundException(className))
            return null
        }
        return runSafe("callStaticMethod:$className#$methodName") {
            XposedHelpers.callStaticMethod(clazz, methodName, *args)
        }
    }

    override fun newInstance(className: String, vararg args: Any?): Any? {
        val clazz = findClass(className)
        if (clazz == null) {
            emitRuntimeErr("newInstance:$className", ClassNotFoundException(className))
            return null
        }
        return runSafe("newInstance:$className") {
            XposedHelpers.newInstance(clazz, *args)
        }
    }

    override fun getField(target: Any?, fieldName: String): Any? {
        if (target == null) {
            emitRuntimeErr("getField:$fieldName", NullPointerException("target is null"))
            return null
        }
        return runSafe("getField:${target::class.java.name}#$fieldName") {
            XposedHelpers.getObjectField(target, fieldName)
        }
    }

    override fun setField(target: Any?, fieldName: String, value: Any?) {
        if (target == null) {
            emitRuntimeErr("setField:$fieldName", NullPointerException("target is null"))
            return
        }
        runSafe("setField:${target::class.java.name}#$fieldName") {
            XposedHelpers.setObjectField(target, fieldName, value)
        }
    }

    override fun getStaticField(className: String, fieldName: String): Any? {
        val clazz = findClass(className)
        if (clazz == null) {
            emitRuntimeErr("getStaticField:$className#$fieldName", ClassNotFoundException(className))
            return null
        }
        return runSafe("getStaticField:$className#$fieldName") {
            XposedHelpers.getStaticObjectField(clazz, fieldName)
        }
    }

    override fun setStaticField(className: String, fieldName: String, value: Any?) {
        val clazz = findClass(className)
        if (clazz == null) {
            emitRuntimeErr("setStaticField:$className#$fieldName", ClassNotFoundException(className))
            return
        }
        runSafe("setStaticField:$className#$fieldName") {
            XposedHelpers.setStaticObjectField(clazz, fieldName, value)
        }
    }

    override fun appContext(): Context? = ContextProvider.awaitIfAvailable()

    override fun packageName(): String = lpparam.packageName

    override fun processName(): String = lpparam.processName

    override fun classLoader(): ClassLoader = lpparam.classLoader

    override fun log(message: String?) {
        emitRateLimited(HookEventType.LOG, tag = "log", message = message ?: "null", payloadJson = "")
    }

    override fun emit(tag: String?, json: String?) {
        emitRateLimited(
            HookEventType.EMIT,
            tag = tag ?: "emit",
            message = "",
            payloadJson = json ?: "{}"
        )
    }

    override fun dump(obj: Any?, maxDepth: Int): String =
        DynamicHookHelpers.renderDump(obj, maxDepth)

    fun emitBoot(versionCode: Long, source: String) {
        emitRaw(
            type = HookEventType.BOOT,
            tag = "boot",
            message = "loaded",
            payloadJson = """{"versionCode":$versionCode,"source":"$source"}"""
        )
    }

    fun emitLoadError(tag: String, throwable: Throwable, source: String = "") {
        emitRuntimeErr(tag, throwable, source)
    }

    private fun findClassOrReport(className: String, hookTag: String): Class<*>? {
        val clazz = findClass(className)
        if (clazz == null) {
            emitHookErr(hookTag, "Class not found: $className")
        }
        return clazz
    }

    private fun createMethodHook(hookTag: String, callback: HookCallback): XC_MethodHook {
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

    private inline fun <T> runSafe(tag: String, block: () -> T): T? {
        return try {
            block()
        } catch (t: Throwable) {
            emitRuntimeErr(tag, t)
            null
        }
    }

    private fun emitHookErr(tag: String, message: String) {
        emitRaw(HookEventType.HOOK_ERR, tag, DynamicHookHelpers.truncate(message, MAX_PAYLOAD_CHARS))
    }

    private fun emitRuntimeErr(tag: String, throwable: Throwable, source: String = "") {
        // WHY: 先限流再生成栈文本，省热点开销且不让异常洪水淹没 BOOT 等回执
        when (errorRateLimiter.tryAcquire()) {
            EventRateLimiter.Decision.ALLOW -> {
                val trace = DynamicHookHelpers.truncate(throwable.stackTraceToString(), MAX_PAYLOAD_CHARS)
                emitRaw(
                    HookEventType.RUNTIME_ERR,
                    tag,
                    trace,
                    payloadJson = if (source.isEmpty()) "" else """{"source":"$source"}"""
                )
            }
            EventRateLimiter.Decision.NOTIFY_THROTTLED -> {
                emitRaw(
                    type = HookEventType.LOG,
                    tag = "rate_limit",
                    message = "High-frequency runtime errors throttled (>60 events/s) for bundle=$bundleId"
                )
            }
            EventRateLimiter.Decision.DROP -> Unit
        }
    }

    private fun emitRateLimited(
        type: HookEventType,
        tag: String,
        message: String,
        payloadJson: String
    ) {
        when (rateLimiter.tryAcquire()) {
            EventRateLimiter.Decision.ALLOW -> {
                emitRaw(
                    type = type,
                    tag = tag,
                    message = DynamicHookHelpers.truncate(message, MAX_PAYLOAD_CHARS),
                    payloadJson = DynamicHookHelpers.truncate(payloadJson, MAX_PAYLOAD_CHARS)
                )
            }
            EventRateLimiter.Decision.NOTIFY_THROTTLED -> {
                emitRaw(
                    type = HookEventType.LOG,
                    tag = "rate_limit",
                    message = "High-frequency log/emit throttled (>60 events/s) for bundle=$bundleId"
                )
            }
            EventRateLimiter.Decision.DROP -> Unit
        }
    }

    private fun emitRaw(
        type: HookEventType,
        tag: String,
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
                tag = tag,
                message = message,
                payloadJson = payloadJson
            )
        )
    }

    private class HookContextImpl(
        private val param: XC_MethodHook.MethodHookParam
    ) : HookContext {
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
