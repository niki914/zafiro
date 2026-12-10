package com.niki914.zafiro.business.permission

import android.content.ComponentName
import com.niki914.logging.Logger
import com.niki914.zafiro.business.permission.ShellGrants.grant

// WHY: shell exit code does not reflect actual system grant state, so every grant must verify via TargetStatus.
internal object ShellGrants {

    suspend fun grant(
        mechanism: GrantMechanism,
        run: suspend (String) -> ShellOutcome?,
        packageName: String,
        accessibilityService: ComponentName?,
        verify: () -> PermissionState,
    ): PermissionState = when (mechanism) {
        GrantMechanism.None -> PermissionState.GRANTED
        is GrantMechanism.Runtime -> grantRuntime(mechanism, run, packageName, verify)
        is GrantMechanism.AppOp -> grantAppOp(mechanism.op, run, packageName, verify)
        GrantMechanism.Accessibility -> grantAccessibility(run, accessibilityService)
        GrantMechanism.BatteryOptimization -> grantBattery(run, packageName, verify)
    }

    // WHY: OEM ROMs vary in honoring pm grant vs appops set for runtime permissions, so try both.
    private suspend fun grantRuntime(
        mechanism: GrantMechanism.Runtime,
        run: suspend (String) -> ShellOutcome?,
        packageName: String,
        verify: () -> PermissionState,
    ): PermissionState {
        val commands = mechanism.names.map { "pm grant $packageName $it" } +
                mechanism.appOps.map { "appops set $packageName $it allow" }
        var anyAccepted = false
        for (command in commands) {
            val outcome = run(command) ?: continue
            anyAccepted = anyAccepted || outcome.isSuccess
            Logger.d(
                TAG,
                "exec [$command] exit=${outcome.exitCode} stdoutLines=${outcome.stdout.size}"
            )
            if (verify() == PermissionState.GRANTED) return PermissionState.GRANTED
        }
        return if (anyAccepted) PermissionState.DENIED_BY_USER else PermissionState.FAILED
    }

    private suspend fun grantAppOp(
        op: String,
        run: suspend (String) -> ShellOutcome?,
        packageName: String,
        verify: () -> PermissionState,
    ): PermissionState {
        val command = "appops set $packageName $op allow"
        val outcome = run(command)
        Logger.d(
            TAG,
            "exec [$command] exit=${outcome?.exitCode} stdoutLines=${outcome?.stdout?.size}"
        )
        if (verify() == PermissionState.GRANTED) return PermissionState.GRANTED
        return if (outcome?.isSuccess == true) PermissionState.DENIED_BY_USER else PermissionState.FAILED
    }

    private suspend fun grantBattery(
        run: suspend (String) -> ShellOutcome?,
        packageName: String,
        verify: () -> PermissionState,
    ): PermissionState {
        val commands = listOf(
            "dumpsys deviceidle whitelist +$packageName",
            "appops set --uid $packageName RUN_ANY_IN_BACKGROUND allow",
        )
        var anyAccepted = false
        for (command in commands) {
            val outcome = run(command) ?: continue
            anyAccepted = anyAccepted || outcome.isSuccess
            Logger.d(
                TAG,
                "exec [$command] exit=${outcome.exitCode} stdoutLines=${outcome.stdout.size}"
            )
            if (verify() == PermissionState.GRANTED) return PermissionState.GRANTED
        }
        return if (anyAccepted) PermissionState.DENIED_BY_USER else PermissionState.FAILED
    }

    private suspend fun grantAccessibility(
        run: suspend (String) -> ShellOutcome?,
        service: ComponentName?,
    ): PermissionState {
        val svc = requireNotNull(service) {
            "accessibilityService is required for Permission.ACCESSIBILITY"
        }
        val get = run("settings get secure enabled_accessibility_services")
            ?: return PermissionState.FAILED
        val merged = mergeServices(get.stdout, svc)
        val put1 = run("settings put secure enabled_accessibility_services $merged")
            ?: return PermissionState.FAILED
        if (!put1.isSuccess) return PermissionState.FAILED
        val put2 = run("settings put secure accessibility_enabled 1")
            ?: return PermissionState.FAILED
        return if (put2.isSuccess) PermissionState.GRANTED else PermissionState.FAILED
    }

    private fun mergeServices(stdout: List<String>, service: ComponentName): String =
        stdout.joinToString("").trim()
            .takeUnless { it.isBlank() || it == "null" }
            ?.split(":")
            .orEmpty()
            .filter { it.isNotBlank() }
            .plus(service.flattenToShortString())
            .distinct()
            .joinToString(":")

    private const val TAG = "niki914_zafiro_ShellGrants"
}
