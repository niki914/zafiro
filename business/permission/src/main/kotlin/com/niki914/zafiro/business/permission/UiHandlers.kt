package com.niki914.zafiro.business.permission

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.niki914.logging.Logger
import com.niki914.zafiro.business.application.ApplicationService
import com.niki914.zafiro.business.application.RuntimeDialogResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class SystemDialogHandler(
    private val appService: ApplicationService,
) : ChannelHandler {

    private val app: Context = appService.getApplication()

    override val channel = Channel.SYSTEM_DIALOG
    override val minSdk = MinSdk(26)

    override fun status(permission: Permission): PermissionState =
        if (PermissionSpec.appLevelMechanism(
                permission,
                Build.VERSION.SDK_INT
            ) is GrantMechanism.Runtime
        ) {
            PermissionState.UNKNOWN
        } else {
            PermissionState.UNAVAILABLE
        }

    override suspend fun request(permission: Permission): PermissionState {
        val mechanism = PermissionSpec.appLevelMechanism(permission, Build.VERSION.SDK_INT)
            ?: return PermissionState.UNAVAILABLE
        return when (mechanism) {
            GrantMechanism.None -> PermissionState.GRANTED
            is GrantMechanism.Runtime -> requestRuntimePermissions(permission, mechanism)
            is GrantMechanism.AppOp,
            GrantMechanism.Accessibility,
            GrantMechanism.BatteryOptimization,
            -> PermissionState.UNAVAILABLE
        }
    }

    private suspend fun requestRuntimePermissions(
        permission: Permission,
        mechanism: GrantMechanism.Runtime,
    ): PermissionState {
        // WHY: awaitForeground handles the brief delay in resume callback after su/Shizuku prompt dismissal.
        if (appService.awaitForeground(FOREGROUND_WAIT_MILLIS) == null) {
            Logger.d(TAG, "request($permission): no foreground -> UNAVAILABLE")
            return PermissionState.UNAVAILABLE
        }
        // WHY: single-slot permission launcher requires serializing concurrent dialog requests.
        return mutex.withLock {
            try {
                var dialogShown = false
                for (name in mechanism.names) {
                    val result = requestRuntimePermissionWithRetry(name)
                    dialogShown = dialogShown || result != RuntimeDialogResult.NOT_SHOWN
                    if (result != RuntimeDialogResult.GRANTED) break
                }
                // WHY: dialog result only detects NOT_SHOWN; final state is queried from system via TargetStatus.
                val state = if (dialogShown) {
                    TargetStatus.query(app, permission, accessibilityService = null)
                } else {
                    PermissionState.UNKNOWN
                }
                Logger.d(TAG, "request($permission): dialogShown=$dialogShown -> $state")
                state
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Logger.d(TAG, "request($permission): threw ${e.javaClass.simpleName} -> UNKNOWN")
                PermissionState.UNKNOWN
            }
        }
    }

    // WHY: retry once after awaiting foreground to handle the brief race window where Activity is not yet resumed.
    private suspend fun requestRuntimePermissionWithRetry(name: String): RuntimeDialogResult {
        val first = appService.requestRuntimePermission(name)
        if (first != RuntimeDialogResult.NOT_SHOWN) return first
        appService.awaitForeground(FOREGROUND_WAIT_MILLIS)
        return appService.requestRuntimePermission(name)
    }

    private companion object {
        const val TAG = "niki914_zafiro_SystemDialogHandler"

        const val FOREGROUND_WAIT_MILLIS = 2_000L

        val mutex = Mutex()
    }
}

internal class JumpSettingsHandler(
    private val context: Context,
    private val appService: ApplicationService,
    private val accessibilityService: ComponentName?,
) : ChannelHandler {

    private val packageName: String = context.packageName

    override val channel = Channel.JUMP_SETTINGS
    override val minSdk = MinSdk(26)

    override fun status(permission: Permission): PermissionState =
        if (appService.getActivity() != null) PermissionState.UNKNOWN else PermissionState.UNAVAILABLE

    override suspend fun request(permission: Permission): PermissionState {
        var activity = appService.getActivity()
        if (activity == null) {
            activity = appService.awaitForeground(FOREGROUND_WAIT_MILLIS)
            if (activity == null) {
                Logger.d(TAG, "request($permission): app in background, skip jump -> UNKNOWN")
                return PermissionState.UNKNOWN
            }
        }
        if (!startFirstAvailable(activity, permission)) {
            Logger.d(TAG, "request($permission): startActivity threw -> FAILED")
            return PermissionState.FAILED
        }
        appService.awaitNextResume(SETTINGS_RETURN_TIMEOUT_MILLIS)
        return when (val s = TargetStatus.query(context, permission, accessibilityService)) {
            PermissionState.GRANTED -> {
                Logger.d(TAG, "request($permission): recheck=GRANTED")
                PermissionState.GRANTED
            }

            PermissionState.UNKNOWN -> {
                Logger.d(TAG, "request($permission): recheck=UNKNOWN")
                PermissionState.UNKNOWN
            }

            else -> {
                Logger.d(TAG, "request($permission): recheck=$s -> DENIED_BY_USER")
                PermissionState.DENIED_BY_USER
            }
        }
    }

    private companion object {
        const val TAG = "niki914_zafiro_JumpSettingsHandler"
        const val SETTINGS_RETURN_TIMEOUT_MILLIS = 60_000L
        const val FOREGROUND_WAIT_MILLIS = 2_000L
    }

    // WHY: battery optimization needs a fallback chain (system confirmation dialog -> optimization list -> app details) across OEM ROMs.
    private fun startFirstAvailable(activity: Activity, permission: Permission): Boolean {
        for (intent in intentsFor(permission)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                activity.startActivity(intent)
                return true
            } catch (e: ActivityNotFoundException) {
                Logger.d(TAG, "request($permission): ${intent.action} not found, try next")
            } catch (e: SecurityException) {
                Logger.d(TAG, "request($permission): ${intent.action} rejected, try next")
            }
        }
        return false
    }

    private fun intentsFor(permission: Permission): List<Intent> =
        when (PermissionSpec.appLevelMechanism(permission, Build.VERSION.SDK_INT)) {
            is GrantMechanism.Runtime -> when (permission) {
                Permission.NOTIFICATION -> listOf(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
                )

                else -> listOf(appDetails())
            }

            null -> listOf(appDetails())
            is GrantMechanism.AppOp -> when (permission) {
                Permission.STORAGE -> listOf(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:$packageName"),
                    ),
                )

                Permission.OVERLAY -> listOf(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName"),
                    ),
                )

                else -> listOf(appDetails())
            }

            GrantMechanism.Accessibility -> listOf(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            GrantMechanism.None -> listOf(appDetails())
            GrantMechanism.BatteryOptimization -> listOf(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName"),
                ),
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                appDetails(),
            )
        }

    private fun appDetails(): Intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:$packageName"),
    )
}
