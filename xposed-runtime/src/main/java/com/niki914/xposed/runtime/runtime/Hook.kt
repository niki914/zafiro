package com.niki914.xposed.runtime.runtime

import de.robv.android.xposed.callbacks.XC_LoadPackage
import org.luckypray.dexkit.DexKitBridge

interface Hook {
    val name: String

    val useDexkit: Boolean
        get() = false

    fun onHook(
        lpparam: XC_LoadPackage.LoadPackageParam
    ) = Unit

    fun onHookWithDexkit(
        lpparam: XC_LoadPackage.LoadPackageParam,
        bridge: DexKitBridge
    ) = Unit
}
