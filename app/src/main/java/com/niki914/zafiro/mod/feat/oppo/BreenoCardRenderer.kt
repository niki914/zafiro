package com.niki914.zafiro.mod.feat.oppo

import com.niki914.logging.Logger
import com.niki914.zafiro.chat.ActiveTurnStore
import com.niki914.zafiro.runtime.client.AssistantFrame
import com.niki914.zafiro.runtime.ipc.ToolStatus
import de.robv.android.xposed.XposedHelpers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.lang.reflect.Method
import java.util.UUID

class BreenoCardRenderer {

    companion object {
        const val LOG_TAG = "niki914_zafiro_BreenoCardRenderer"
    }

    private var dataCenterInstance: Any? = null
    private var viewBeanClass: Class<*>? = null
    private var resolvedInsertMethod: Method? = null
    private var resolvedUpdateMethod: Method? = null

    private val renderSessionMutex = Mutex()
    private var currentRenderSession: BreenoRenderSession? = null

    private data class BreenoRenderSession(
        val turnId: Long,
        val roomId: String,
        val recordId: String,
        var bean: Any? = null,
        var isFirstInsertDone: Boolean = false,
        var isThinkingAnimInitialized: Boolean = false,
    )

    fun init(classLoader: ClassLoader) {
        val beanClassName = BreenoConfigProvider.RenderCard.viewBeanClass
        try {
            viewBeanClass = classLoader.loadClass(beanClassName)
            Logger.i(LOG_TAG, "Resolved viewBeanClass=$beanClassName")
        } catch (e: Throwable) {
            Logger.e(LOG_TAG, "Failed resolving viewBeanClass=$beanClassName: ${e.message}", e)
        }

        resolveDataCenter(classLoader)
    }

    fun setDataCenterInstance(instance: Any) {
        if (dataCenterInstance == null) {
            dataCenterInstance = instance
            Logger.i(LOG_TAG, "DataCenter instance set via hook: ${instance.javaClass.name}")
            resolveDataCenterMethods(instance.javaClass)
        }
    }

    private fun resolveDataCenter(classLoader: ClassLoader) {
        try {
            val dcClass = classLoader.loadClass("com.heytap.speechassist.aichat.AIChatDataCenter")
            val field = dcClass.getField("INSTANCE")
            val instance = field.get(null)
            if (instance != null) {
                dataCenterInstance = instance
                Logger.i(LOG_TAG, "DataCenter instance resolved via AIChatDataCenter.INSTANCE")
                resolveDataCenterMethods(dcClass)
            }
        } catch (e: Throwable) {
            Logger.w(LOG_TAG, "Could not eagerly resolve AIChatDataCenter.INSTANCE: ${e.message}")
        }
    }

    private fun resolveDataCenterMethods(dcClass: Class<*>) {
        val insertName = BreenoConfigProvider.RenderCard.dataCenterInsertMessageMethod
        val updateName = BreenoConfigProvider.RenderCard.dataCenterUpdateMessageMethod

        resolvedInsertMethod = dcClass.methods.firstOrNull {
            it.name == insertName && it.parameterTypes.size == 1
        } ?: dcClass.methods.firstOrNull {
            it.parameterTypes.size == 1 && viewBeanClass?.isAssignableFrom(it.parameterTypes[0]) == true
        }

        resolvedUpdateMethod = dcClass.methods.firstOrNull {
            it.name == updateName && it.parameterTypes.size == 2
        } ?: dcClass.methods.firstOrNull {
            it.parameterTypes.size == 2 &&
                    viewBeanClass?.isAssignableFrom(it.parameterTypes[0]) == true &&
                    it.parameterTypes[1] == Boolean::class.javaPrimitiveType
        }

        Logger.i(
            LOG_TAG,
            "Resolved DataCenter methods: insert=${resolvedInsertMethod?.name ?: "null"}, " +
                    "update=${resolvedUpdateMethod?.name ?: "null"}"
        )
    }

    suspend fun renderUpdate(
        turnId: Long,
        roomId: String,
        frame: AssistantFrame.Update,
    ) {
        val startedAtMs = System.currentTimeMillis()
        if (!ActiveTurnStore.isActiveInjection(turnId)) {
            Logger.d(LOG_TAG, "renderUpdate skipped inactive turnId=$turnId")
            if (frame.isFinal) {
                clearSession(turnId)
            }
            return
        }

        val beanClass = viewBeanClass ?: run {
            Logger.w(LOG_TAG, "renderUpdate skipped: viewBeanClass not resolved")
            return
        }

        val session = obtainRenderSession(turnId, roomId)
        val isFirst = frame.isFirst || session.bean == null

        if (isFirst) {
            val bean = try {
                beanClass.getDeclaredConstructor().newInstance()
            } catch (e: Throwable) {
                Logger.e(LOG_TAG, "Failed instantiating $beanClass: ${e.message}", e)
                return
            }

            invokeCall(
                bean,
                BreenoConfigProvider.RenderCard.beanSetChatTypeMethod,
                BreenoConfigProvider.RenderCard.chatTypeAnswer
            )
            invokeCall(bean, BreenoConfigProvider.RenderCard.beanSetRoomIdMethod, roomId)
            invokeCall(
                bean,
                BreenoConfigProvider.RenderCard.beanSetRecordIdMethod,
                session.recordId
            )

            BreenoConfigProvider.RenderCard.mockBeanMethodsUnit.forEach { (methodName, value) ->
                invokeCall(bean, methodName, value)
            }

            BreenoConfigProvider.RenderCard.mockBeanLocalDataUnit.forEach { (key, value) ->
                invokeCall(
                    bean,
                    BreenoConfigProvider.RenderCard.beanAddClientLocalDataMethod,
                    key,
                    value
                )
            }

            BreenoFeedbackAssembler.attachIfNeeded(bean)
            session.bean = bean
            Logger.i(LOG_TAG, "Instantiated bean for turnId=$turnId recordId=${session.recordId}")
        }

        val bean = session.bean ?: return

        if (frame.thinking != null) {
            val thinkingText = frame.thinking.text
            val isThinkingComplete = frame.thinking.isComplete

            if (!session.isThinkingAnimInitialized) {
                invokeCall(
                    bean,
                    BreenoConfigProvider.RenderCard.beanSetHasReasoningAnimPlayedMethod,
                    false
                )
                invokeCall(
                    bean,
                    BreenoConfigProvider.RenderCard.beanAddClientLocalDataMethod,
                    BreenoConfigProvider.RenderCard.reasoningLocalDataStartKey,
                    true
                )
                invokeCall(
                    bean,
                    BreenoConfigProvider.RenderCard.beanAddClientLocalDataMethod,
                    BreenoConfigProvider.RenderCard.reasoningLocalDataExposureKey,
                    true
                )
                session.isThinkingAnimInitialized = true
                Logger.i(LOG_TAG, "Initialized thinking animation for turnId=$turnId")
            }

            invokeCall(
                bean,
                BreenoConfigProvider.RenderCard.beanSetReasoningContentMethod,
                thinkingText
            )

            val runningTool = frame.tools.lastOrNull { it.status == ToolStatus.RUNNING }
            val reasoningFinished = frame.isFinal ||
                    (isThinkingComplete && runningTool == null) ||
                    frame.content.isNotEmpty()
            val reasoningStateText = when {
                frame.isFinal -> BreenoConfigProvider.RenderCard.reasoningStateCompleteDefault
                runningTool != null -> "正在调用 [${runningTool.name}]..."
                isThinkingComplete -> BreenoConfigProvider.RenderCard.reasoningStateCompleteDefault
                else -> BreenoConfigProvider.RenderCard.reasoningStateThinkingDefault
            }
            invokeCall(
                bean,
                BreenoConfigProvider.RenderCard.beanSetReasoningStateMethod,
                reasoningStateText
            )
            // WHY: Breeno's AiChatCommonHelperKt clears the body while hasReasoningAnimPlayed is false; mark true once thinking ends, content starts, or on final frame.
            if (reasoningFinished) {
                invokeCall(
                    bean,
                    BreenoConfigProvider.RenderCard.beanSetHasReasoningAnimPlayedMethod,
                    true
                )
            }

            Logger.d(
                LOG_TAG,
                "Thinking injected turnId=$turnId len=${thinkingText.length} " +
                        "state='$reasoningStateText' isComplete=$isThinkingComplete finished=$reasoningFinished"
            )
        } else if (session.isThinkingAnimInitialized && (frame.content.isNotEmpty() || frame.isFinal)) {
            invokeCall(
                bean,
                BreenoConfigProvider.RenderCard.beanSetReasoningStateMethod,
                BreenoConfigProvider.RenderCard.reasoningStateCompleteDefault
            )
            invokeCall(
                bean,
                BreenoConfigProvider.RenderCard.beanSetHasReasoningAnimPlayedMethod,
                true
            )
        }

        invokeCall(bean, BreenoConfigProvider.RenderCard.beanSetContentMethod, frame.content)
        invokeCall(bean, BreenoConfigProvider.RenderCard.beanSetFinalMethod, frame.isFinal)
        invokeCall(bean, BreenoConfigProvider.RenderCard.beanSetFirstSliceMethod, frame.isFirst)

        // WHY: replay update-scoped bean flags (e.g. typewriter animation played) on every update.
        BreenoConfigProvider.RenderCard.mockBeanMethodsUnit
            .filter { it.first in BreenoConfigProvider.RenderCard.mockBeanMethodsReplayOnUpdate }
            .forEach { (methodName, value) ->
                invokeCall(bean, methodName, value)
            }

        if (!session.isFirstInsertDone) {
            dispatchInsert(bean)
            session.isFirstInsertDone = true
            Logger.i(
                LOG_TAG,
                "Inserted card turnId=$turnId elapsedMs=${System.currentTimeMillis() - startedAtMs}"
            )
        } else {
            dispatchUpdate(bean, false)
            Logger.d(
                LOG_TAG,
                "Updated card turnId=$turnId contentLen=${frame.content.length} " +
                        "isFinal=${frame.isFinal} elapsedMs=${System.currentTimeMillis() - startedAtMs}"
            )
        }

        if (frame.isFinal) {
            val hideKey = BreenoConfigProvider.RenderCard.hideFeedbackViewLocalDataKey
            invokeCall(
                bean,
                BreenoConfigProvider.RenderCard.beanAddClientLocalDataMethod,
                hideKey,
                false
            )
            dispatchUpdate(bean, false)
            clearSession(turnId)
            Logger.i(
                LOG_TAG,
                "Finalized card turnId=$turnId contentLen=${frame.content.length} " +
                        "totalElapsedMs=${System.currentTimeMillis() - startedAtMs}"
            )
        }
    }

    suspend fun renderError(
        turnId: Long,
        roomId: String,
        message: String,
    ) {
        val beanClass = viewBeanClass ?: return
        val session = obtainRenderSession(turnId, roomId)
        val bean = session.bean ?: try {
            beanClass.getDeclaredConstructor().newInstance().also {
                invokeCall(
                    it,
                    BreenoConfigProvider.RenderCard.beanSetChatTypeMethod,
                    BreenoConfigProvider.RenderCard.chatTypeAnswer
                )
                invokeCall(it, BreenoConfigProvider.RenderCard.beanSetRoomIdMethod, roomId)
                invokeCall(
                    it,
                    BreenoConfigProvider.RenderCard.beanSetRecordIdMethod,
                    session.recordId
                )
                BreenoConfigProvider.RenderCard.mockBeanLocalDataUnit.forEach { (key, value) ->
                    invokeCall(
                        it,
                        BreenoConfigProvider.RenderCard.beanAddClientLocalDataMethod,
                        key,
                        value
                    )
                }
            }
        } catch (e: Throwable) {
            Logger.e(LOG_TAG, "Failed creating error bean: ${e.message}", e)
            return
        }

        if (session.isThinkingAnimInitialized) {
            invokeCall(
                bean,
                BreenoConfigProvider.RenderCard.beanSetReasoningStateMethod,
                BreenoConfigProvider.RenderCard.reasoningStateCompleteDefault
            )
            invokeCall(
                bean,
                BreenoConfigProvider.RenderCard.beanSetHasReasoningAnimPlayedMethod,
                true
            )
        }
        invokeCall(bean, BreenoConfigProvider.RenderCard.beanSetContentMethod, message)
        invokeCall(bean, BreenoConfigProvider.RenderCard.beanSetFinalMethod, true)

        if (!session.isFirstInsertDone) {
            dispatchInsert(bean)
        } else {
            dispatchUpdate(bean, false)
        }
        clearSession(turnId)
        Logger.e(LOG_TAG, "Rendered error card turnId=$turnId: $message")
    }

    suspend fun clearSession(turnId: Long? = null) {
        renderSessionMutex.withLock {
            if (turnId == null || currentRenderSession?.turnId == turnId) {
                currentRenderSession = null
                Logger.d(LOG_TAG, "RenderSession cleared (turnId=$turnId)")
            }
        }
    }

    private suspend fun obtainRenderSession(turnId: Long, roomId: String): BreenoRenderSession =
        renderSessionMutex.withLock {
            currentRenderSession?.takeIf { it.turnId == turnId } ?: BreenoRenderSession(
                turnId = turnId,
                roomId = roomId,
                recordId = UUID.randomUUID().toString().replace("-", ""),
            ).also { currentRenderSession = it }
        }

    private fun dispatchInsert(bean: Any) {
        val dc = dataCenterInstance
        if (dc == null) {
            Logger.w(LOG_TAG, "Cannot dispatch insert: dataCenterInstance is null")
            return
        }
        val method = resolvedInsertMethod
        if (method != null) {
            try {
                method.invoke(dc, bean)
                return
            } catch (e: Throwable) {
                Logger.e(LOG_TAG, "Failed invoking resolvedInsertMethod: ${e.message}", e)
            }
        }
        invokeCall(dc, BreenoConfigProvider.RenderCard.dataCenterInsertMessageMethod, bean)
    }

    private fun dispatchUpdate(bean: Any, notifyOnly: Boolean) {
        val dc = dataCenterInstance
        if (dc == null) {
            Logger.w(LOG_TAG, "Cannot dispatch update: dataCenterInstance is null")
            return
        }
        val method = resolvedUpdateMethod
        if (method != null) {
            try {
                method.invoke(dc, bean, notifyOnly)
                return
            } catch (e: Throwable) {
                Logger.e(LOG_TAG, "Failed invoking resolvedUpdateMethod: ${e.message}", e)
            }
        }
        invokeCall(
            dc,
            BreenoConfigProvider.RenderCard.dataCenterUpdateMessageMethod,
            bean,
            notifyOnly
        )
    }

    private fun invokeCall(target: Any, methodName: String, vararg args: Any?) {
        try {
            XposedHelpers.callMethod(target, methodName, *args)
        } catch (e: Throwable) {
            Logger.e(
                LOG_TAG,
                "invokeCall failed target=${target.javaClass.simpleName} " +
                        "method=$methodName args=[${args.joinToString()}]: ${e.message}",
                e
            )
        }
    }
}
