package com.niki914.zafiro.apple

import com.niki914.logging.Logger
import com.niki914.store.ConfigStore
import com.niki914.store.platformFileSystem
import com.niki914.zafiro.api.Agent
import com.niki914.zafiro.api.AgentControl
import com.niki914.zafiro.api.AgentManager
import com.niki914.zafiro.business.agent.AgentManagerImpl
import com.niki914.zafiro.business.agent.ConversationStore
import com.niki914.zafiro.business.agent.DefaultConversationStore
import com.niki914.zafiro.chat.RuntimePlatformHooks
import com.niki914.zafiro.chat.agentic.buildin.BuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolsProvider
import com.niki914.zafiro.chat.agentic.buildin.impl.CodeModeBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.LoadSkillBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.MemoryBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.ViewImageBuiltin
import com.niki914.zafiro.conversation.ConversationDatabase
import com.niki914.zafiro.conversation.ConversationRepository
import com.niki914.zafiro.conversation.conversationIoDispatcher
import com.niki914.zafiro.conversation.createConversationDatabase
import com.niki914.zafiro.conversation.platformImageCacheDir
import com.niki914.zafiro.envcontext.DeviceStateProvider
import com.niki914.zafiro.service.ServiceRegistry
import com.niki914.zafiro.service.installService
import com.niki914.zafiro.settings.RuntimeBridge
import com.niki914.zafiro.settings.RuntimeEnvironment
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import platform.Foundation.NSFileManager
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

@OptIn(ExperimentalAtomicApi::class, ExperimentalForeignApi::class)
class ZafiroAppleRuntime private constructor(
    val paths: ZafiroApplePaths,
    val logs: AppleLogsFacade,
    val settings: AppleSettingsFacade,
    val conversations: ConversationRepository,
    val chat: AppleChatHelper,
    val agentManager: AgentManager,
    private val database: ConversationDatabase,
    private val agentScope: CoroutineScope,
    private val cleanupScope: CoroutineScope,
) {
    private val closed = AtomicBoolean(false)

    val mainAgent: Agent
        get() = agentManager.main

    fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        agentManager.main.release()
        agentScope.cancel()
        cleanupScope.cancel()
        database.close()
        logs.close()
        if (activeInstance.compareAndSet(expectedValue = this, newValue = null)) {
            RuntimeEnvironment.clearForTest()
            ServiceRegistry.clearForTest()
        }
    }

    companion object {
        private const val LOG_TAG = "niki914_zafiro_ZafiroAppleRuntime"
        private const val DEFAULT_SUBSYSTEM = "com.niki914.zafiro"
        private const val DEFAULT_LOG_MAX_BYTES = 2L * 1024L * 1024L
        private const val DEFAULT_MAX_LOG_FILES = 8

        private val activeInstance = AtomicReference<ZafiroAppleRuntime?>(null)

        internal fun appleBuiltinTools(): List<BuiltinTool> = listOf(
            CodeModeBuiltin(
                outputExporter = null,
                standaloneToolsProvider = { appleBuiltinTools() },
            ),
            MemoryBuiltin(),
            LoadSkillBuiltin(),
            ViewImageBuiltin(),
        )

        fun start(
            paths: ZafiroApplePaths = ZafiroApplePaths.defaultSandbox(),
            subsystem: String = DEFAULT_SUBSYSTEM,
            isDebug: Boolean = true,
            maxLogBytesPerFile: Long = DEFAULT_LOG_MAX_BYTES,
            maxRetainedLogFiles: Int = DEFAULT_MAX_LOG_FILES,
            seedSkills: Map<String, String> = emptyMap(),
        ): ZafiroAppleRuntime {
            activeInstance.exchange(null)?.close()

            val logs = AppleLogsFacade(
                logsDir = paths.logsDir,
                subsystem = subsystem,
                maxBytesPerFile = maxLogBytesPerFile,
                maxRetainedFiles = maxRetainedLogFiles,
            )
            Logger.setDebugProvider { isDebug }
            Logger.install(logs.backend)

            val configStore = ConfigStore(platformFileSystem(paths.dataDir))
            val skillRepository = AppleSkillRepository(paths.skillsDir)
            skillRepository.seedDefaultsSync(seedSkills)
            val builtinTools = appleBuiltinTools()
            val settings = AppleSettingsFacade(
                configStore = configStore,
                skillRepository = skillRepository,
                builtinTools = builtinTools,
            )

            val dbParent = paths.databasePath.substringBeforeLast('/', "")
            if (dbParent.isNotEmpty()) {
                NSFileManager.defaultManager.createDirectoryAtPath(dbParent, true, null, null)
            }
            val database = createConversationDatabase(paths.databasePath)
            val imageCacheDir = platformImageCacheDir(paths.imageCacheDir)
            val cleanupScope = CoroutineScope(SupervisorJob() + conversationIoDispatcher)
            val conversations = ConversationRepository(
                database = database,
                imageCacheDir = imageCacheDir,
                cleanupScope = cleanupScope,
            )
            val conversationStore = DefaultConversationStore(
                repository = conversations,
                onLastOpenedChanged = { id ->
                    settings.updateLastOpenedConversationId(id?.value)
                },
            )

            // WHY: install RuntimeEnvironment and ConversationStore before constructing AgentManagerImpl so its initial scratch mainAgent attaches persistence tracking.
            RuntimeEnvironment.install(
                RuntimeBridge(
                    settings = AppleRuntimeSettingsGateway(configStore, settings),
                    host = AppleRuntimeHostGateway(),
                )
            )
            installService<ConversationRepository>(conversations)
            installService<ConversationStore>(conversationStore)
            installService<RuntimePlatformHooks>(
                AppleRuntimePlatformHooks(imageCacheDir = paths.imageCacheDir)
            )
            installService<BuiltinToolsProvider>(BuiltinToolsProvider { builtinTools })
            installService<DeviceStateProvider>(createAppleDeviceStateProvider())

            val agentScope = CoroutineScope(
                SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, throwable ->
                    Logger.e(LOG_TAG, "Uncaught exception in Apple agent scope", throwable)
                }
            )
            val agentManager = AgentManagerImpl(scope = agentScope)
            installService<AgentManager>(agentManager)
            installService<AgentControl>(agentManager.control)

            return ZafiroAppleRuntime(
                paths = paths,
                logs = logs,
                settings = settings,
                conversations = conversations,
                chat = AppleChatHelper(conversations = conversations, settings = settings),
                agentManager = agentManager,
                database = database,
                agentScope = agentScope,
                cleanupScope = cleanupScope,
            ).also { runtime ->
                activeInstance.store(runtime)
            }
        }
    }
}
