package com.niki914.zafiro.app

import android.app.Application
import android.content.ComponentName
import com.niki914.xsettings.XSettings
import com.niki914.zafiro.api.AgentControl
import com.niki914.zafiro.api.AgentManager
import com.niki914.zafiro.api.AppPatchService
import com.niki914.zafiro.api.McpService
import com.niki914.zafiro.api.telemetry.Telemetry
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.app.notification.TurnNotificationManager
import com.niki914.zafiro.conversation.ConversationRepository
import com.niki914.zafiro.conversation.IMAGE_CACHE_DIR_NAME
import com.niki914.zafiro.conversation.createConversationDatabase
import com.niki914.zafiro.conversation.platformImageCacheDir
import java.io.File
import com.niki914.zafiro.business.agent.AgentManagerImpl
import com.niki914.zafiro.business.agent.ConversationStore
import com.niki914.zafiro.business.agent.DefaultConversationStore
import com.niki914.zafiro.business.application.ApplicationService
import com.niki914.zafiro.business.application.ApplicationServiceImpl
import com.niki914.zafiro.business.files.FilesService
import com.niki914.zafiro.business.files.FilesServiceImpl
import com.niki914.zafiro.business.notification.NotificationChannelManager
import com.niki914.zafiro.business.notification.NotificationChannelManagerImpl
import com.niki914.zafiro.api.screen.Screens
import com.niki914.zafiro.business.permission.PermissionManager
import com.niki914.zafiro.business.permission.PermissionManagerImpl
import com.niki914.zafiro.app.screen.AppScreens
import com.niki914.zafiro.app.telemetry.TelemetryEnvSnapshot
import com.niki914.zafiro.business.remote.TelemetryImpl
import com.niki914.zafiro.app.env.AndroidDeviceStateProvider
import com.niki914.zafiro.chat.AndroidBuiltinTools
import com.niki914.zafiro.chat.AndroidRuntimePlatformHooks
import com.niki914.zafiro.chat.RuntimePlatformHooks
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolsProvider
import com.niki914.zafiro.envcontext.DeviceStateProvider
import com.niki914.zafiro.mcp.service.McpServiceImpl
import com.niki914.zafiro.mod.dynamic.AppPatchServiceImpl
import com.niki914.zafiro.mod.feat.ZafiroAccessibilityService
import com.niki914.zafiro.repo.SharedHttp
import com.niki914.zafiro.repo.XRepo
import com.niki914.zafiro.repo.XSettingsImpl
import com.niki914.zafiro.service.installService

// WHY: main-process composition root; all installService calls live here without service lookups (enforced by unit test).
object AppServices {

    fun install(application: Application) {
        val androidBuiltinTools = AndroidBuiltinTools.all()
        installService<BuiltinToolsProvider>(BuiltinToolsProvider { androidBuiltinTools })
        installService<RuntimePlatformHooks>(AndroidRuntimePlatformHooks())

        val conversationRepository = ConversationRepository(
            database = createConversationDatabase(application),
            imageCacheDir = platformImageCacheDir(File(application.filesDir, IMAGE_CACHE_DIR_NAME).absolutePath),
        )
        installService<ConversationRepository>(conversationRepository)
        installService<ConversationStore>(
            DefaultConversationStore(
                repository = conversationRepository,
                onLastOpenedChanged = { id -> XRepo.setLastOpenedConversationId(id?.value.orEmpty()) },
                onTurnBoundary = TurnNotificationManager::onTurnEvent,
            ),
        )
        val agentManager = AgentManagerImpl()
        installService<AgentManager>(agentManager)
        installService<AgentControl>(agentManager.control)

        // WHY: ApplicationService must be installed before PermissionManager, which resolves it from ServiceRegistry.
        val appService = ApplicationServiceImpl(application)
        appService.attach()
        installService<ApplicationService>(appService)

        // WHY: AccessibilityService component name must come from app module so it stays invariant across applicationId suffixes.
        val permissionManager = PermissionManagerImpl(
            ComponentName(application, ZafiroAccessibilityService::class.java),
        )
        installService<PermissionManager>(permissionManager)
        installService<Screens>(AppScreens)
        installService<AppPatchService>(AppPatchServiceImpl(application))
        installService<FilesService>(FilesServiceImpl())
        installService<NotificationChannelManager>(NotificationChannelManagerImpl(application))

        installService<XSettings>(XSettingsImpl)

        installService<DeviceStateProvider>(AndroidDeviceStateProvider(application))

        installService<McpService>(
            McpServiceImpl(
                customPyToolsProvider = { XRepo.customPyTools.list() },
                configProvider = { XRepo.mcpService.get() },
            ),
        )

        val telemetry = TelemetryImpl(
            context = application,
            http = { SharedHttp.client },
            baseUrl = BuildConfig.TELEMETRY_BASE_URL,
            onboardingCompletedProvider = {
                runCatchingCancellable { XRepo.onboardingCompleted() }.getOrDefault(false)
            },
            telemetryEnabledProvider = {
                runCatchingCancellable { XRepo.telemetryEnabled() }.getOrDefault(true)
            },
            envelopeCustomProvider = {
                val enabled = runCatchingCancellable { XRepo.telemetryEnabled() }.getOrDefault(true)
                if (!enabled) emptyMap() else TelemetryEnvSnapshot.collect(permissionManager)
            },
        )
        telemetry.attach()
        installService<Telemetry>(telemetry)
    }
}
