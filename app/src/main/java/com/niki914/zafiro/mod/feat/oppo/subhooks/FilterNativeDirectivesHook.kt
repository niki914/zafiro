package com.niki914.zafiro.mod.feat.oppo.subhooks

import com.niki914.logging.Logger
import com.niki914.zafiro.chat.ActiveTurnStore
import com.niki914.zafiro.chat.TurnMode
import com.niki914.zafiro.mod.feat.HookTarget
import com.niki914.zafiro.mod.feat.SubHook
import com.niki914.zafiro.mod.feat.oppo.BreenoConfigProvider
import de.robv.android.xposed.XC_MethodHook
import org.json.JSONArray
import org.json.JSONObject

class FilterNativeDirectivesHook(
    private val selfInjectedFlagKey: String = BreenoConfigProvider.CaptureResponseTarget.selfInjectedFlagKey
) : SubHook() {

    private companion object {
        const val LOG_TAG = "niki914_zafiro_FilterDirectives"
    }

    override val hookTarget: HookTarget?
        get() = BreenoConfigProvider.FilterNativeDirectives.hookTarget

    override fun beforeHook(param: XC_MethodHook.MethodHookParam) {
        val activeTurn = ActiveTurnStore.getCurrent()
        when (activeTurn?.mode) {
            TurnMode.InjectedLLM -> Unit
            TurnMode.NativeTakeover, null -> {
                Logger.d(
                    LOG_TAG,
                    "native directives pass host=breeno source=$name reason=takeover_${activeTurn?.mode}"
                )
                return
            }
        }

        val contentIndex = BreenoConfigProvider.FilterNativeDirectives.messageContentArgIndex
        val rawContent = param.args.getOrNull(contentIndex) as? String
        if (rawContent.isNullOrBlank()) return

        try {
            val json = JSONObject(rawContent)
            if (json.optJSONObject("extend")?.optString(selfInjectedFlagKey) == "true") {
                Logger.d(
                    LOG_TAG,
                    "native directives pass host=breeno source=$name reason=self_injected"
                )
                return
            }

            val directives = json.optJSONArray("directives") ?: return
            if (directives.length() == 0) return

            val kept = JSONArray()
            var removed = 0

            for (i in 0 until directives.length()) {
                val directive = directives.optJSONObject(i)
                if (directive == null) {
                    kept.put(directives.opt(i))
                    continue
                }
                val header = directive.optJSONObject("header")
                val namespace = header?.optString("namespace").orEmpty()
                val name = header?.optString("name").orEmpty()

                if (shouldSuppress(namespace, name)) {
                    removed++
                    Logger.d(
                        LOG_TAG,
                        "suppressed directive host=breeno namespace=$namespace name=$name"
                    )
                } else {
                    kept.put(directive)
                }
            }

            if (removed == 0) return

            Logger.i(
                LOG_TAG,
                "native directives filtered host=breeno removed=$removed kept=${kept.length()}"
            )

            if (kept.length() == 0) {
                param.result = null
            } else {
                json.put("directives", kept)
                param.args[contentIndex] = json.toString()
            }
        } catch (e: Throwable) {
            Logger.e(LOG_TAG, "failed to filter inbound directives: ${e.message}", e)
        }
    }

    private fun shouldSuppress(namespace: String, name: String): Boolean = when (namespace) {
        "Recommend" -> true
        "SpeechSynthesizer" -> true
        "PhoneManager",
        "SystemStorage",
        "System",
        "SystemScreen",
        "App",
        "Sms",
        "PhoneCall",
        "Ocr",
        "AnalogClick" -> true

        "MyAI" -> name == "LoadingStateCard" || name == "StreamTextCard"
        "Tracking" -> name == "BreenoFeedback"
        "SpeechRecognizer" -> name == "ExpectSpeech"
        else -> false
    }
}
