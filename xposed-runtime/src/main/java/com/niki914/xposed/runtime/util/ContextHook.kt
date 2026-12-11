package com.niki914.xposed.runtime.util

import android.app.Application
import android.content.Context
import com.niki914.xposed.api.util.ContextProvider
import com.niki914.xposed.runtime.runtime.Hook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage

class ContextHook(
    private val onAttached: (Context, XC_LoadPackage.LoadPackageParam) -> Unit
) : Hook {
    override val name: String = "ContextHook"

    override fun onHook(lpparam: XC_LoadPackage.LoadPackageParam) {
        // WHY: attachBaseContext 声明在 ContextWrapper，用 Application 精确查找会静默失效整条链
        lpparam.hookMethod(
            "android.content.ContextWrapper",
            "attachBaseContext",
            Context::class.java,
            after = { param ->
                val appContext = param.thisObject as Application
                val isFirstProvide = ContextProvider.provide(appContext)
                if (isFirstProvide) {
                    XposedBridge.log("[$name] Context successfully provided: ${appContext.packageName}")
                }
                onAttached(appContext, lpparam)
            }
        )
    }
}
