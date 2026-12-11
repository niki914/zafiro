package com.niki914.xposed.runtime.runtime

import com.niki914.logging.Logger
import com.niki914.xposed.runtime.util.hookCatching
import de.robv.android.xposed.callbacks.XC_LoadPackage

class Runtime(
    private val hooks: List<Hook>
) {
    companion object {
        private const val LOG_TAG = "niki914_zafiro_Runtime"
    }

    fun attach(params: XC_LoadPackage.LoadPackageParam) {
        Logger.i(
            LOG_TAG,
            "attach package=${params.packageName} hooks=${hooks.size}"
        )

        hooks.forEach { hook ->
            val startedAtMs = System.currentTimeMillis()
            val ok = hookCatching("Runtime#attach:${hook.name}") { hook.onHook(params) }
            Logger.i(
                LOG_TAG,
                "sync hook ${hook.name} ok=${ok != null} " +
                        "elapsedMs=${System.currentTimeMillis() - startedAtMs}"
            )
        }
    }
}
