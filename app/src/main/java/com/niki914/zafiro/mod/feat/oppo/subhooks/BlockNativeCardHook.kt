package com.niki914.zafiro.mod.feat.oppo.subhooks

import com.niki914.logging.Logger
import com.niki914.xposed.runtime.util.call
import com.niki914.zafiro.chat.ActiveTurnStore
import com.niki914.zafiro.chat.TurnMode
import com.niki914.zafiro.mod.feat.HookTarget
import com.niki914.zafiro.mod.feat.SubHook
import com.niki914.zafiro.mod.feat.oppo.BreenoConfigProvider
import de.robv.android.xposed.XC_MethodHook

class BlockNativeCardHook(
    private val selfInjectedFlagKey: String
) : SubHook() {

    private companion object {
        const val LOG_TAG = "niki914_zafiro_BlockNativeCard"
    }

    override val hookTarget: HookTarget?
        get() = BreenoConfigProvider.CaptureResponseTarget.hookTarget

    override fun beforeHook(param: XC_MethodHook.MethodHookParam) {
        val bean = param.args[0] ?: return

        val chatType =
            bean.call<Int>(BreenoConfigProvider.CaptureResponseTarget.beanGetChatTypeMethod)
                ?: return
        val typeAnswer = BreenoConfigProvider.CaptureResponseTarget.chatTypeAnswer
        if (chatType != typeAnswer) {
            Logger.d(
                LOG_TAG,
                "native card pass host=breeno source=$name reason=not_answer chatType=$chatType"
            )
            return
        }

        val isSelfInjected = bean.call<Any>(
            BreenoConfigProvider.CaptureResponseTarget.beanGetClientLocalDataMethod,
            selfInjectedFlagKey
        ) != null
        if (isSelfInjected) {
            Logger.d(LOG_TAG, "native card pass host=breeno source=$name reason=self_injected")
            return
        }

        val activeTurn = ActiveTurnStore.getCurrent()
        when (activeTurn?.mode) {
            TurnMode.InjectedLLM -> {
                param.result = null
                Logger.i(
                    LOG_TAG,
                    "native response blocked host=breeno source=$name reason=answer_card_blocked"
                )
            }

            TurnMode.NativeTakeover, null -> {
                Logger.d(
                    LOG_TAG,
                    "native card pass host=breeno source=$name reason=takeover_${activeTurn?.mode}"
                )
            }
        }
    }
}
