// githooks:ignore-file bare-catch 宿主防御：动态 Hook 运行时必须捕获所有异常防止宿主 App 崩溃
package com.niki914.xposed.runtime.dynamic

import android.content.Context
import android.os.Process
import com.niki914.xposed.api.dynamic.DynamicHookApi
import com.niki914.xposed.api.dynamic.HookCallback
import com.niki914.xposed.api.util.ContextProvider
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Constructor
import java.lang.reflect.Member
import java.lang.reflect.Method

internal class DynamicHookApiImpl private constructor(
    private val lpparam: XC_LoadPackage.LoadPackageParam,
    private val emitter: DynamicHookEventEmitter,
    private val primaryLoader: ClassLoader,
    private val fallbackLoader: ClassLoader?,
    private val enableDeferredHooks: Boolean,
    private val deferredHookManager: DeferredHookManager
) : DynamicHookApi {

    constructor(
        bundleId: String,
        generation: Long,
        context: Context,
        lpparam: XC_LoadPackage.LoadPackageParam,
        eventTransport: HookEventTransport,
        pid: Int = Process.myPid(),
        deferredHookManager: DeferredHookManager = DeferredHookManager.shared
    ) : this(
        lpparam = lpparam,
        emitter = DynamicHookEventEmitter(bundleId, generation, context, lpparam, eventTransport, pid),
        primaryLoader = context.classLoader ?: lpparam.classLoader,
        fallbackLoader = lpparam.classLoader.takeIf { it !== (context.classLoader ?: lpparam.classLoader) },
        enableDeferredHooks = true,
        deferredHookManager = deferredHookManager
    )

    private companion object {
        val NOOP_UNHOOK = Runnable {}
    }

    override fun hookMethod(
        className: String,
        methodName: String,
        paramTypes: Array<out Any?>?,
        callback: HookCallback
    ): Runnable = hookTargeted(className, methodName, paramTypes, callback)

    override fun hookAllMethods(
        className: String,
        methodName: String,
        callback: HookCallback
    ): Runnable = hookAllTargeted(className, methodName, callback)

    override fun hookConstructor(
        className: String,
        paramTypes: Array<out Any?>?,
        callback: HookCallback
    ): Runnable = hookTargeted(className, methodName = null, paramTypes, callback)

    override fun hookAllConstructors(
        className: String,
        callback: HookCallback
    ): Runnable = hookAllTargeted(className, methodName = null, callback)

    override fun hookMember(member: Member?, callback: HookCallback): Runnable {
        if (member == null) {
            emitter.emitHookErr("hookMember:null", "Cannot hook null member")
            return NOOP_UNHOOK
        }
        val paramSig = when (member) {
            is Method -> member.parameterTypes.joinToString { it.name }
            is Constructor<*> -> member.parameterTypes.joinToString { it.name }
            else -> {
                val hookTag = "${member.declaringClass.name}#${member.name}"
                emitter.emitHookErr(hookTag, "Cannot hook non-executable member: ${member::class.java.name} ($member)")
                return NOOP_UNHOOK
            }
        }
        val hookTag = if (member is Constructor<*>) {
            "${member.declaringClass.name}#<init>"
        } else {
            "${member.declaringClass.name}#${member.name}"
        }
        return try {
            val unhook = XposedBridge.hookMethod(member, emitter.createMethodHook(hookTag, callback))
            emitter.emitHookOk(hookTag, "hooked $hookTag($paramSig)")
            Runnable { emitter.runSafe("unhook:$hookTag") { unhook.unhook() } }
        } catch (t: Throwable) {
            emitter.emitHookErr(
                eventTag = hookTag,
                message = "Failed to hook member $hookTag($paramSig): ${t.javaClass.simpleName}: ${t.message}"
            )
            NOOP_UNHOOK
        }
    }

    override fun findClass(className: String): Class<*>? =
        findClassIn(className, primaryLoader, fallbackLoader)

    override fun callMethod(target: Any?, methodName: String, vararg args: Any?): Any? {
        if (target == null) {
            emitter.emitRuntimeErr("callMethod:$methodName", NullPointerException("target is null"))
            return null
        }
        return emitter.runSafe("callMethod:${target::class.java.name}#$methodName") {
            XposedHelpers.callMethod(target, methodName, *args)
        }
    }

    override fun callStaticMethod(className: String, methodName: String, vararg args: Any?): Any? {
        val clazz = findClass(className) ?: run {
            emitter.emitRuntimeErr("callStaticMethod:$className#$methodName", ClassNotFoundException(className))
            return null
        }
        return emitter.runSafe("callStaticMethod:$className#$methodName") {
            XposedHelpers.callStaticMethod(clazz, methodName, *args)
        }
    }

    override fun newInstance(className: String, vararg args: Any?): Any? {
        val clazz = findClass(className) ?: run {
            emitter.emitRuntimeErr("newInstance:$className", ClassNotFoundException(className))
            return null
        }
        return emitter.runSafe("newInstance:$className") {
            XposedHelpers.newInstance(clazz, *args)
        }
    }

    override fun getField(target: Any?, fieldName: String): Any? {
        if (target == null) {
            emitter.emitRuntimeErr("getField:$fieldName", NullPointerException("target is null"))
            return null
        }
        return emitter.runSafe("getField:${target::class.java.name}#$fieldName") {
            XposedHelpers.getObjectField(target, fieldName)
        }
    }

    override fun setField(target: Any?, fieldName: String, value: Any?) {
        if (target == null) {
            emitter.emitRuntimeErr("setField:$fieldName", NullPointerException("target is null"))
            return
        }
        emitter.runSafe("setField:${target::class.java.name}#$fieldName") {
            XposedHelpers.setObjectField(target, fieldName, value)
        }
    }

    override fun getStaticField(className: String, fieldName: String): Any? {
        val clazz = findClass(className) ?: run {
            emitter.emitRuntimeErr("getStaticField:$className#$fieldName", ClassNotFoundException(className))
            return null
        }
        return emitter.runSafe("getStaticField:$className#$fieldName") {
            XposedHelpers.getStaticObjectField(clazz, fieldName)
        }
    }

    override fun setStaticField(className: String, fieldName: String, value: Any?) {
        val clazz = findClass(className) ?: run {
            emitter.emitRuntimeErr("setStaticField:$className#$fieldName", ClassNotFoundException(className))
            return
        }
        emitter.runSafe("setStaticField:$className#$fieldName") {
            XposedHelpers.setStaticObjectField(clazz, fieldName, value)
        }
    }

    override fun appContext(): Context? = ContextProvider.awaitIfAvailable()

    override fun packageName(): String = lpparam.packageName

    override fun processName(): String = lpparam.processName

    override fun classLoader(): ClassLoader = primaryLoader

    override fun withClassLoader(classLoader: ClassLoader?): DynamicHookApi {
        if (classLoader == null || (classLoader === primaryLoader && fallbackLoader == null && !enableDeferredHooks)) {
            return this
        }
        return DynamicHookApiImpl(
            lpparam = lpparam,
            emitter = emitter,
            primaryLoader = classLoader,
            fallbackLoader = null,
            enableDeferredHooks = false,
            deferredHookManager = deferredHookManager
        )
    }

    override fun log(message: String?) = emitter.emitLog(message)

    override fun emit(tag: String?, json: String?) = emitter.emitStructured(tag, json)

    override fun dump(obj: Any?, maxDepth: Int): String = DynamicHookHelpers.renderDump(obj, maxDepth)

    fun emitBoot(versionCode: Long, source: String) = emitter.emitBoot(versionCode, source)

    fun emitLoadError(eventTag: String, throwable: Throwable, source: String = "") =
        emitter.emitRuntimeErr(eventTag, throwable, source)

    private fun hookTargeted(
        className: String,
        methodName: String?,
        paramTypes: Array<out Any?>?,
        callback: HookCallback
    ): Runnable {
        val hookTag = if (methodName == null) "$className#<init>" else "$className#$methodName"
        val clazz = findClass(className)
        if (clazz == null) {
            reportClassNotFound(className, hookTag, deferred = enableDeferredHooks)
            return if (enableDeferredHooks) {
                registerDeferredTargeted(className, methodName, paramTypes, callback, hookTag)
            } else {
                NOOP_UNHOOK
            }
        }
        val resolved = when (val res = DynamicHookHelpers.resolveParamTypes(paramTypes, primaryLoader, fallbackLoader)) {
            is ParamTypeResolution.Success -> res.classes
            is ParamTypeResolution.Failure -> {
                val shouldDefer = enableDeferredHooks && res.isClassNotFound
                reportParamTypeFailure(clazz, methodName, hookTag, res, deferred = shouldDefer)
                return if (shouldDefer) {
                    registerDeferredTargeted(className, methodName, paramTypes, callback, hookTag)
                } else {
                    NOOP_UNHOOK
                }
            }
        }
        return attachSingle(clazz, methodName, resolved, hookTag, callback, deferredVia = null)
    }

    private fun hookAllTargeted(
        className: String,
        methodName: String?,
        callback: HookCallback
    ): Runnable {
        val hookTag = if (methodName == null) "$className#<init>(*)" else "$className#$methodName(*)"
        val clazz = findClass(className)
        if (clazz == null) {
            reportClassNotFound(className, hookTag, deferred = enableDeferredHooks)
            return if (enableDeferredHooks) {
                deferredHookManager.register { candidateLoader ->
                    val found = findClassIn(className, primaryLoader, fallbackLoader, candidateLoader) ?: return@register null
                    attachAll(found, methodName, hookTag, callback, deferredVia = candidateLoader)
                }
            } else {
                NOOP_UNHOOK
            }
        }
        return attachAll(clazz, methodName, hookTag, callback, deferredVia = null)
    }

    private fun registerDeferredTargeted(
        className: String,
        methodName: String?,
        paramTypes: Array<out Any?>?,
        callback: HookCallback,
        hookTag: String
    ): Runnable {
        val paramSnapshot = paramTypes?.copyOf()
        return deferredHookManager.register { candidateLoader ->
            val clazz = findClassIn(className, primaryLoader, fallbackLoader, candidateLoader) ?: return@register null
            when (val res = DynamicHookHelpers.resolveParamTypes(paramSnapshot, primaryLoader, fallbackLoader, candidateLoader)) {
                is ParamTypeResolution.Success ->
                    attachSingle(clazz, methodName, res.classes, hookTag, callback, deferredVia = candidateLoader)
                is ParamTypeResolution.Failure -> {
                    if (res.isClassNotFound) return@register null
                    reportParamTypeFailure(clazz, methodName, hookTag, res, deferred = false)
                    NOOP_UNHOOK
                }
            }
        }
    }

    private fun attachSingle(
        clazz: Class<*>,
        methodName: String?,
        resolved: Array<Class<*>>,
        hookTag: String,
        callback: HookCallback,
        deferredVia: ClassLoader?
    ): Runnable {
        return try {
            val xcHook = emitter.createMethodHook(hookTag, callback)
            val args = Array<Any?>(resolved.size + 1) { index ->
                if (index < resolved.size) resolved[index] else xcHook
            }
            val unhook = if (methodName == null) {
                XposedHelpers.findAndHookConstructor(clazz, *args)
            } else {
                XposedHelpers.findAndHookMethod(clazz, methodName, *args)
            }
            val sig = "$hookTag(${resolved.joinToString { it.name }})"
            emitter.emitHookOk(hookTag, formatHookOk(sig, deferredVia))
            Runnable { emitter.runSafe("unhook:$hookTag") { unhook.unhook() } }
        } catch (t: Throwable) {
            val label = if (methodName == null) "constructor $hookTag" else hookTag
            emitter.emitHookErr(
                eventTag = hookTag,
                message = "Failed to hook $label: ${t.javaClass.simpleName}: ${t.message}\n" +
                    "Candidates:\n${DynamicHookHelpers.describeCandidates(clazz, methodName)}"
            )
            NOOP_UNHOOK
        }
    }

    private fun attachAll(
        clazz: Class<*>,
        methodName: String?,
        hookTag: String,
        callback: HookCallback,
        deferredVia: ClassLoader?
    ): Runnable {
        return try {
            val xcHook = emitter.createMethodHook(hookTag, callback)
            val unhooks = if (methodName == null) {
                XposedBridge.hookAllConstructors(clazz, xcHook)
            } else {
                XposedBridge.hookAllMethods(clazz, methodName, xcHook)
            }
            if (unhooks.isEmpty()) {
                val emptyLabel = if (methodName == null) "No constructors matched" else "No methods matched"
                emitter.emitHookErr(
                    eventTag = hookTag,
                    message = "$emptyLabel $hookTag\nCandidates:\n${DynamicHookHelpers.describeCandidates(clazz, methodName)}"
                )
                return NOOP_UNHOOK
            }
            val unit = if (methodName == null) "constructors" else "overloads"
            emitter.emitHookOk(hookTag, formatHookOk("${unhooks.size} $unit of $hookTag", deferredVia))
            Runnable {
                emitter.runSafe("unhookAll:$hookTag") {
                    unhooks.forEach { it.unhook() }
                }
            }
        } catch (t: Throwable) {
            val op = if (methodName == null) "hookAllConstructors" else "hookAll"
            emitter.emitHookErr(
                eventTag = hookTag,
                message = "Failed to $op $hookTag: ${t.javaClass.simpleName}: ${t.message}\n" +
                    "Candidates:\n${DynamicHookHelpers.describeCandidates(clazz, methodName)}"
            )
            NOOP_UNHOOK
        }
    }

    private fun formatHookOk(detail: String, deferredVia: ClassLoader?): String =
        if (deferredVia != null) {
            "deferred-hooked $detail via ${deferredVia::class.java.simpleName}"
        } else {
            "hooked $detail"
        }

    private fun reportClassNotFound(className: String, hookTag: String, deferred: Boolean) {
        val suffix = if (deferred) " (deferred=true, waiting for future BaseDexClassLoader)" else ""
        emitter.emitHookErr(hookTag, "Class not found: $className$suffix\nClassLoader: ${describeLoaders()}")
    }

    private fun reportParamTypeFailure(
        clazz: Class<*>,
        methodName: String?,
        hookTag: String,
        res: ParamTypeResolution.Failure,
        deferred: Boolean
    ) {
        val kind = if (methodName == null) "constructor paramTypes" else "paramTypes"
        val deferSuffix = if (deferred) " (deferred=true, waiting for future BaseDexClassLoader)" else ""
        val loaderLine = if (res.isClassNotFound) "\nClassLoader: ${describeLoaders()}" else ""
        emitter.emitHookErr(
            eventTag = hookTag,
            message = "Invalid $kind[${res.index}]='${res.rawValue}': ${res.reason}$deferSuffix$loaderLine\n" +
                "Candidates:\n${DynamicHookHelpers.describeCandidates(clazz, methodName)}"
        )
    }

    private fun describeLoaders(): String =
        DynamicHookHelpers.describeClassLoaderChain(
            primary = primaryLoader,
            fallback = fallbackLoader,
            appLoader = appContext()?.classLoader
        )

    private fun findClassIn(
        className: String,
        primary: ClassLoader,
        fallback: ClassLoader? = null,
        tertiary: ClassLoader? = null
    ): Class<*>? {
        return findClassSingle(className, primary)
            ?: fallback?.takeIf { it !== primary }?.let { findClassSingle(className, it) }
            ?: tertiary?.takeIf { it !== primary && it !== fallback }?.let { findClassSingle(className, it) }
    }

    private fun findClassSingle(className: String, loader: ClassLoader): Class<*>? {
        return try {
            XposedHelpers.findClass(className, loader)
        } catch (_: Throwable) {
            null
        }
    }
}
