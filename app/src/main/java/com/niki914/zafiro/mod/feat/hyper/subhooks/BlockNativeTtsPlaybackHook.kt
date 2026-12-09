package com.niki914.zafiro.mod.feat.hyper.subhooks

import com.niki914.logging.Logger
import com.niki914.zafiro.chat.ActiveTurnStore
import com.niki914.zafiro.chat.TurnMode
import com.niki914.zafiro.mod.feat.HookTarget
import com.niki914.zafiro.mod.feat.SubHook
import com.niki914.zafiro.mod.feat.hyper.XiaoaiConfigProvider
import de.robv.android.xposed.XC_MethodHook

class BlockNativeTtsPlaybackHook : SubHook() {

    private companion object {
        const val LOG_TAG = "niki914_zafiro_BlockNativeTts"
    }

    override val hookTarget: HookTarget?
        get() = XiaoaiConfigProvider.BlockNativeTtsPlayback.hookTarget

    override fun beforeHook(param: XC_MethodHook.MethodHookParam) {
        val activeTurn = ActiveTurnStore.getCurrent()
        when (activeTurn?.mode) {
            TurnMode.InjectedLLM -> {
                param.result = true
                Logger.i(
                    LOG_TAG,
                    "native response blocked host=xiaoai source=$name kind=tts reason=tts_blocked"
                )
            }

            TurnMode.NativeTakeover, null -> {
                Logger.d(
                    LOG_TAG,
                    "native tts pass host=xiaoai source=$name reason=takeover_${activeTurn?.mode}"
                )
            }
        }
    }
}
