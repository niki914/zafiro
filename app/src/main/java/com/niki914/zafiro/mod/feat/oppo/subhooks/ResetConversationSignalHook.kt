package com.niki914.zafiro.mod.feat.oppo.subhooks

import com.niki914.zafiro.mod.feat.HookTarget
import com.niki914.zafiro.mod.feat.SubHook
import com.niki914.zafiro.mod.feat.oppo.BreenoConfigProvider
import de.robv.android.xposed.XC_MethodHook

class ResetConversationSignalHook(
    private val onSessionReset: () -> Unit
) : SubHook() {

    override val hookTarget: HookTarget?
        get() = BreenoConfigProvider.ResetConversationSignal.hookTarget

    override fun afterHook(param: XC_MethodHook.MethodHookParam) {
        onSessionReset()
    }
}
