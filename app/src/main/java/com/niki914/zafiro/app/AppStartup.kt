package com.niki914.zafiro.app

import android.app.Application
import com.niki914.logging.Logger
import com.niki914.zafiro.api.McpService
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.conversation.ConversationRepository
import com.niki914.zafiro.app.notification.ResidentNotificationManager
import com.niki914.zafiro.app.notification.TurnNotificationManager
import com.niki914.zafiro.app.overlay.FloatingBallOverlayManager
import com.niki914.zafiro.app.screen.PhonePointer
import com.niki914.zafiro.app.wakelock.AgentWakeLockController
import com.niki914.zafiro.business.permission.Permission
import com.niki914.zafiro.business.permission.PermissionManager
import com.niki914.zafiro.business.permission.PermissionState
import com.niki914.zafiro.chat.agentic.device.AppInfoProvider
import com.niki914.zafiro.chat.agentic.python.PyRuntime
import com.niki914.zafiro.repo.UpdateCheckHolder
import com.niki914.zafiro.repo.XRepo
import com.niki914.zafiro.service.requireService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

private const val APP_LOG_TAG = "niki914_zafiro_App"

internal object AppStartup {

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start(application: Application) {
        launchWarmups()
        watchProcess(application)
    }

    private fun launchWarmups() {
        ioScope.launch(Dispatchers.IO) {
            UpdateCheckHolder.runOnce(BuildConfig.VERSION_NAME)
        }
        StartupWrites.track(
            ioScope,
            { XRepo.tryPutDefaultSettings() },
            { XRepo.skills.seedDefaults() },
            { XRepo.seedPyTools() },
        )
        ioScope.launch(Dispatchers.IO) {
            XRepo.cloudFacts.refreshOpenRouterIfStale()
        }
        ioScope.launch(Dispatchers.IO) {
            PyRuntime.warmUp()
        }
        ioScope.launch(Dispatchers.IO) {
            runCatchingCancellable {
                AppInfoProvider.warmUp()
            }.onFailure { error ->
                Logger.w(APP_LOG_TAG, "app info warmup failed: ${error.message}")
            }
        }
        ioScope.launch(Dispatchers.IO) {
            delay(2_000L.milliseconds)
            val conversationRepository = requireService<ConversationRepository>()
            runCatchingCancellable {
                conversationRepository.cleanAllOrphanImages()
            }
        }
    }

    private fun watchProcess(application: Application) {
        observeFloatingBall(application)
        observeResidentNotification(application)
        observeMcpService()
        AgentWakeLockController.start(application, ioScope)
        PhonePointer.watch(ioScope)
        TurnNotificationManager.init(application)
    }

    private fun observeMcpService() {
        ioScope.launch(Dispatchers.IO) {
            val service = requireService<McpService>()
            val initialConfig = XRepo.mcpService.get()
            if (initialConfig.enabled) {
                service.start()
            }
            var lastConfig = initialConfig
            XRepo.mcpService.configFlow.collect { config ->
                if (config != lastConfig) {
                    lastConfig = config
                    if (config.enabled) {
                        service.restart()
                    } else {
                        service.stop()
                    }
                }
            }
        }
    }

    private fun observeResidentNotification(application: Application) = launchFeatureFlagObserver(
        enabledFlow = XRepo.residentNotificationEnabledSetting,
        permission = Permission.NOTIFICATION,
        onPermissionMissing = { XRepo.setResidentNotificationEnabled(false) },
    ) { enabled ->
        if (enabled) ResidentNotificationManager.start(application)
        else ResidentNotificationManager.stop(application)
    }

    private fun observeFloatingBall(application: Application) = launchFeatureFlagObserver(
        enabledFlow = XRepo.floatingBallEnabledSetting,
        permission = Permission.OVERLAY,
        onPermissionMissing = { XRepo.setFloatingBallEnabled(false) },
    ) { enabled ->
        if (enabled) FloatingBallOverlayManager.show(application)
        else FloatingBallOverlayManager.dismiss()
    }

    private fun launchFeatureFlagObserver(
        enabledFlow: Flow<Boolean>,
        permission: Permission,
        onPermissionMissing: suspend () -> Unit,
        onChange: (Boolean) -> Unit,
    ) {
        ioScope.launch(Dispatchers.IO) {
            enabledFlow.collect { enabled ->
                if (enabled && requireService<PermissionManager>().status(permission) != PermissionState.GRANTED) {
                    onPermissionMissing()
                } else {
                    onChange(enabled)
                }
            }
        }
    }
}
