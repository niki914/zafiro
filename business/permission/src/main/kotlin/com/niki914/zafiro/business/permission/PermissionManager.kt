package com.niki914.zafiro.business.permission

import android.content.ComponentName
import android.content.Context
import android.os.Build
import com.niki914.zafiro.business.application.ApplicationService
import com.niki914.zafiro.service.requireService

interface PermissionManager {

    fun status(permission: Permission): PermissionState

    suspend fun request(permission: Permission): PermissionResult

    suspend fun request(permission: Permission, vararg channels: Channel): PermissionResult

    fun applyScope(vararg channels: Channel): PermissionScope

    suspend fun exec(command: String): ShellOutcome = ShellOutcome(exitCode = null)
}

private fun chainOf(permission: Permission, channels: List<Channel>): List<Channel> =
    channels.ifEmpty { PermissionManagerImpl.defaultChain(permission) }

interface PermissionScope {
    suspend fun request(permission: Permission): PermissionResult
}

// WHY: main-process only (ApplicationService is main-process scoped, and host packageName would misroute ComponentName/shell commands); accessibilityService must come from app module because its class name ignores debug applicationId suffix.
class PermissionManagerImpl(
    private val accessibilityService: ComponentName,
) : PermissionManager {

    private val appService: ApplicationService get() = requireService()
    private val app: Context get() = appService.getApplication()

    private val rootShellHandler by lazy { RootShellHandler(app, accessibilityService) }

    private val engine by lazy { PermissionEngine(
        currentApi = Build.VERSION.SDK_INT,
        handlers = mapOf(
            Channel.ROOT_SHELL to rootShellHandler,
            Channel.SHIZUKU to ShizukuHandler(app, accessibilityService),
            Channel.SYSTEM_DIALOG to SystemDialogHandler(appService),
            Channel.JUMP_SETTINGS to JumpSettingsHandler(app, appService, accessibilityService),
        ),
    ) }

    override fun status(permission: Permission): PermissionState =
        engine.status(permission, defaultChain(permission))

    override suspend fun request(permission: Permission): PermissionResult =
        engine.request(permission, defaultChain(permission))

    override suspend fun request(
        permission: Permission,
        vararg channels: Channel
    ): PermissionResult =
        engine.request(permission, chainOf(permission, channels.toList()))

    override fun applyScope(vararg channels: Channel): PermissionScope =
        Scope(engine, channels.toList())

    override suspend fun exec(command: String): ShellOutcome =
        rootShellHandler.exec(command)

    private class Scope(
        private val engine: PermissionEngine,
        private val channels: List<Channel>,
    ) : PermissionScope {
        override suspend fun request(permission: Permission): PermissionResult =
            engine.request(permission, chainOf(permission, channels))
    }

    companion object {
        internal fun defaultChain(permission: Permission): List<Channel> = when (permission) {
            Permission.OVERLAY, Permission.ACCESSIBILITY,
            Permission.BATTERY_OPTIMIZATION ->
                listOf(Channel.ROOT_SHELL, Channel.SHIZUKU, Channel.JUMP_SETTINGS)

            Permission.NOTIFICATION ->
                listOf(
                    Channel.ROOT_SHELL,
                    Channel.SHIZUKU,
                    Channel.SYSTEM_DIALOG,
                    Channel.JUMP_SETTINGS
                )

            Permission.STORAGE ->
                // WHY: SYSTEM_DIALOG only handles runtime storage on API < 30; on API 30+ it returns UNAVAILABLE so the chain falls through to JUMP_SETTINGS.
                listOf(
                    Channel.ROOT_SHELL,
                    Channel.SHIZUKU,
                    Channel.SYSTEM_DIALOG,
                    Channel.JUMP_SETTINGS
                )

            Permission.ROOT -> listOf(Channel.ROOT_SHELL)
            Permission.SHIZUKU -> listOf(Channel.SHIZUKU)
        }
    }
}
