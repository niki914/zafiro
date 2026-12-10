package com.niki914.zafiro.mod.feat.oppo.subhooks

import android.os.SystemClock
import com.niki914.logging.Logger
import com.niki914.zafiro.chat.ActiveTurnStore
import com.niki914.zafiro.chat.TurnMode
import com.niki914.zafiro.mod.feat.HookTarget
import com.niki914.zafiro.mod.feat.SubHook
import com.niki914.zafiro.mod.feat.oppo.BreenoConfigProvider
import de.robv.android.xposed.XC_MethodHook

class SuppressCleanupHook : SubHook() {

    private companion object {
        const val LOG_TAG = "niki914_zafiro_SuppressCleanup"
        const val TAIL_GRACE_WINDOW_MS = 1500L
    }

    @Volatile
    private var finishedTurnId: Long = 0L

    @Volatile
    private var finishedAtElapsedMs: Long = 0L

    fun markTurnFinished(turnId: Long) {
        finishedTurnId = turnId
        finishedAtElapsedMs = SystemClock.elapsedRealtime()
    }

    override val hookTarget: HookTarget?
        get() = BreenoConfigProvider.SuppressCleanup.hookTarget

    override fun afterHook(param: XC_MethodHook.MethodHookParam) {
        val turnState = ActiveTurnStore.getCurrent() ?: return
        when (turnState.mode) {
            TurnMode.NativeTakeover -> {
                Logger.d(LOG_TAG, "cleanup pass host=breeno source=$name reason=native_takeover")
                return
            }

            TurnMode.InjectedLLM -> Unit
        }

        // WHY: let host native cleanup resume after a tail-packet grace window without clearing ActiveTurnStore for card/TTS blocking.
        if (turnState.turnId == finishedTurnId &&
            (SystemClock.elapsedRealtime() - finishedAtElapsedMs) > TAIL_GRACE_WINDOW_MS
        ) {
            Logger.d(LOG_TAG, "cleanup pass host=breeno source=$name reason=post_turn_grace_expired")
            return
        }

        val result = param.result ?: run {
            Logger.d(LOG_TAG, "cleanup pass host=breeno source=$name reason=null_result")
            return
        }
        val cleanOperationClass = BreenoConfigProvider.SuppressCleanup.cleanOperationClass
        val doNothingOperationClass = BreenoConfigProvider.SuppressCleanup.doNothingOperationClass

        val resultClass = result.javaClass
        val isCleanOperation = resultClass.name == cleanOperationClass ||
                resultClass.simpleName == cleanOperationClass
        if (!isCleanOperation) {
            Logger.d(LOG_TAG, "cleanup pass host=breeno source=$name reason=not_clean_operation")
            return
        }

        val classLoader = resultClass.classLoader ?: javaClass.classLoader
        val replacement = Class.forName(doNothingOperationClass, false, classLoader)
            .getDeclaredConstructor()
            .newInstance()
        param.result = replacement
        Logger.i(
            LOG_TAG,
            "cleanup suppressed host=breeno source=$name " +
                    "cleanOperation=$cleanOperationClass"
        )
    }
}
