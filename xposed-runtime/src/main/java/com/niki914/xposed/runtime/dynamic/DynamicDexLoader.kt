// githooks:ignore-file bare-catch 宿主防御：动态 DEX 加载与执行异常不得影响目标 App 启动
package com.niki914.xposed.runtime.dynamic

import android.content.Context
import android.content.pm.PackageInfo
import android.os.Build
import android.os.Process
import com.niki914.logging.Logger
import com.niki914.xposed.api.dynamic.DynamicHook
import dalvik.system.InMemoryDexClassLoader
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

object DynamicDexLoader {

    private const val LOG_TAG = "niki914_zafiro_DynamicDexLoader"
    private val generationCounter = AtomicLong(0L)

    fun load(
        context: Context,
        lpparam: XC_LoadPackage.LoadPackageParam,
        modulePackage: String
    ) {
        val transport = ContentProviderHookTransport(modulePackage)
        loadWithTransport(context, lpparam, transport, transport)
    }

    fun loadWithTransport(
        context: Context,
        lpparam: XC_LoadPackage.LoadPackageParam,
        dexTransport: HookDexTransport,
        eventTransport: HookEventTransport
    ) {
        if (Process.myUid() < HookTransportContract.SYSTEM_UID_BOUNDARY) {
            Logger.w(
                LOG_TAG,
                "skip dynamic dex load for system uid pkg=${lpparam.packageName} process=${lpparam.processName}"
            )
            return
        }
        val localTransport = FileHookDexTransport(
            File(context.filesDir, HookTransportContract.LOCAL_HOOKS_ROOT_DIR)
        )
        val localBundles = try {
            localTransport.pullActiveBundles(context, lpparam.packageName, lpparam.processName)
        } catch (t: Throwable) {
            Logger.w(LOG_TAG, "local pull failed for ${lpparam.packageName}", t)
            emptyList()
        }
        val bundles = if (localBundles.isNotEmpty()) {
            localBundles
        } else {
            try {
                dexTransport.pullActiveBundles(context, lpparam.packageName, lpparam.processName)
            } catch (t: Throwable) {
                Logger.w(LOG_TAG, "pullActiveBundles failed for ${lpparam.packageName}", t)
                emptyList()
            }
        }
        if (bundles.isEmpty()) return

        val versionCode = resolveVersionCode(context, lpparam.packageName)
        val parentLoader = DynamicDexLoader::class.java.classLoader
        for (bundle in bundles) {
            val generation = generationCounter.incrementAndGet()
            val api = DynamicHookApiImpl(
                bundleId = bundle.bundleId,
                generation = generation,
                context = context,
                lpparam = lpparam,
                eventTransport = eventTransport
            )
            val source = if (bundle.fromLocalFile) "local_file" else "content_provider"
            try {
                // WHY: 构造补丁自身的 InMemoryDexClassLoader 时屏蔽延迟补挂监听，避免自触发扫类
                val dexLoader = DeferredHookManager.shared.runWithSuppressedClassLoaderCreation {
                    InMemoryDexClassLoader(
                        ByteBuffer.wrap(bundle.dexBytes),
                        parentLoader
                    )
                }
                val entryClazz = dexLoader.loadClass(bundle.entryClass)
                val instance = entryClazz.getDeclaredConstructor().newInstance() as DynamicHook
                instance.onLoad(api)
                api.emitBoot(versionCode, source)
                if (bundle.fromLocalFile) {
                    localTransport.onBundleLoaded(bundle.bundleId)
                }
                Logger.i(
                    LOG_TAG,
                    "loaded bundle=${bundle.bundleId} entry=${bundle.entryClass} pkg=${lpparam.packageName} source=$source"
                )
            } catch (t: Throwable) {
                Logger.e(
                    LOG_TAG,
                    "failed loading bundle=${bundle.bundleId} pkg=${lpparam.packageName} source=$source",
                    t
                )
                api.emitLoadError("onLoad:${bundle.entryClass}", t, source)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveVersionCode(context: Context, packageName: String): Long {
        return try {
            val info: PackageInfo = context.packageManager.getPackageInfo(packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                info.versionCode.toLong()
            }
        } catch (_: Throwable) {
            -1L
        }
    }
}
