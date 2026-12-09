package com.niki914.xposed.runtime.runtime

import com.niki914.logging.Logger
import com.niki914.xposed.runtime.util.hookCatching
import de.robv.android.xposed.callbacks.XC_LoadPackage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.luckypray.dexkit.DexKitBridge
import kotlin.system.measureTimeMillis

class Runtime(
    private val scope: CoroutineScope,
    private val hooks: List<Hook>
) {
    companion object {
        private const val LOG_TAG = "niki914_zafiro_Runtime"
    }

    fun attach(params: XC_LoadPackage.LoadPackageParam) {
        val (dexkitHooks, syncHooks) = hooks.partition { it.useDexkit }
        Logger.i(
            LOG_TAG,
            "attach package=${params.packageName} sync=${syncHooks.size} dexkit=${dexkitHooks.size}"
        )

        syncHooks.forEach { hook ->
            val startedAtMs = System.currentTimeMillis()
            val ok = hookCatching("Runtime#attach:${hook.name}") { hook.onHook(params) }
            Logger.i(
                LOG_TAG,
                "sync hook ${hook.name} ok=${ok != null} " +
                        "elapsedMs=${System.currentTimeMillis() - startedAtMs}"
            )
        }

        if (dexkitHooks.isNotEmpty()) {
            scope.launch {
                hookCatching("Runtime#attach:dexkit") {
                    val ms = measureTimeMillis {
                        System.loadLibrary("dexkit")
                        DexKitBridge.create(params.appInfo.sourceDir).use { bridge ->
                            dexkitHooks.forEach { hook ->
                                val startedAtMs = System.currentTimeMillis()
                                val ok = hookCatching("Runtime#attaching:${hook.name}") {
                                    hook.onHookWithDexkit(
                                        params,
                                        bridge
                                    )
                                }
                                Logger.i(
                                    LOG_TAG,
                                    "dexkit hook ${hook.name} ok=${ok != null} " +
                                            "elapsedMs=${System.currentTimeMillis() - startedAtMs}"
                                )
                            }
                        }
                    }
                    Logger.i(LOG_TAG, "DexKit scanner finished in ${ms}ms")
                }
            }
        }
    }
}
