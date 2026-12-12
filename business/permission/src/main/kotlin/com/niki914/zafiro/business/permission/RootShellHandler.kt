package com.niki914.zafiro.business.permission

import android.content.ComponentName
import android.content.Context
import android.os.Build
import com.niki914.logging.Logger
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class RootShellHandler(
    private val context: Context,
    private val accessibilityService: ComponentName? = null,
) : ChannelHandler {

    private val packageName: String = context.packageName

    override val channel = Channel.ROOT_SHELL
    override val minSdk = MinSdk(26)

    override fun status(permission: Permission): PermissionState {
        if (!permission.isSupported) return PermissionState.UNAVAILABLE
        return when (permission) {
            Permission.ROOT -> when (Shell.isAppGrantedRoot()) {
                true -> PermissionState.GRANTED
                false -> PermissionState.DENIED_BY_USER
                null -> PermissionState.UNKNOWN
            }
            else -> TargetStatus.query(context, permission, accessibilityService)
        }
    }

    override suspend fun request(permission: Permission): PermissionState {
        if (!permission.isSupported) return PermissionState.UNAVAILABLE

        val shell = withContext(Dispatchers.IO) {
            runCatching { Shell.getShell() }
        }.getOrElse { e ->
            if (e is CancellationException) throw e
            Logger.d(
                TAG,
                "request($permission): getShell threw ${e.javaClass.simpleName} -> UNAVAILABLE"
            )
            return PermissionState.UNAVAILABLE
        }
        if (!shell.isRoot) {
            Logger.d(TAG, "request($permission): shell not root -> DENIED_BY_USER")
            return PermissionState.DENIED_BY_USER
        }

        if (permission == Permission.ROOT) return PermissionState.GRANTED
        val mechanism = PermissionSpec.appLevelMechanism(permission, Build.VERSION.SDK_INT)
            ?: return PermissionState.UNAVAILABLE
        return ShellGrants.grant(
            mechanism = mechanism,
            run = { cmd -> exec(cmd) },
            packageName = packageName,
            accessibilityService = accessibilityService,
            verify = { TargetStatus.query(context, permission, accessibilityService) },
        )
    }

    suspend fun exec(command: String): ShellOutcome = withContext(Dispatchers.IO) {
        try {
            val result = Shell.cmd(command).exec()
            if (result.err.isNotEmpty()) {
                Logger.d(TAG, "exec stderr [${command.take(200)}]: ${result.err.joinToString(" | ")}")
            }
            ShellOutcome(
                exitCode = result.code,
                stdout = result.out,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Logger.d(TAG, "root exec failed [${command.take(200)}]: ${e.javaClass.simpleName}: ${e.message}")
            ShellOutcome(exitCode = null, stdout = emptyList())
        }
    }

    private val Permission.isSupported: Boolean
        get() = this == Permission.ROOT || isAppLevelGrantable(accessibilityService != null)

    private companion object {
        const val TAG = "niki914_zafiro_RootShellHandler"
    }
}
