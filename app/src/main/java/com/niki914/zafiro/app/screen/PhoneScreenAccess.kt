package com.niki914.zafiro.app.screen

import com.niki914.xsettings.XSettings
import com.niki914.zafiro.accessibility.driver.SystemAccessibilityDriver
import com.niki914.zafiro.api.AgentControl
import com.niki914.zafiro.api.model.ApprovalDecision
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.business.permission.Permission
import com.niki914.zafiro.business.permission.PermissionManager
import com.niki914.zafiro.business.permission.PermissionState
import com.niki914.zafiro.service.findService
import com.niki914.zafiro.service.requireService
import kotlinx.coroutines.delay

open class PhoneScreenAccess(
    private val permissions: () -> PermissionManager = { requireService() },
    private val settings: () -> XSettings? = { findService() },
    private val askConsent: suspend () -> ApprovalDecision = {
        findService<AgentControl>()?.decideApproval(ApprovalRequest.ScreenControlConsent)
            ?: ApprovalDecision.Deny
    },
    private val connected: () -> Boolean = { SystemAccessibilityDriver.isConnected },
    private val waitUntilConnected: suspend () -> Boolean = { waitForDriverConnected(connected) },
) {
    enum class Need { Control, Capture, OpenApp, VirtualDisplay }

    open suspend fun prepare(need: Need): PhoneScreenDenial? {
        ensureConsent()?.let { return it }
        if (need == Need.OpenApp) return null
        if (connected()) return null

        if (need == Need.Control || need == Need.VirtualDisplay) {
            ensureOne(Permission.ACCESSIBILITY)
            ensureOne(Permission.OVERLAY)
        } else {
            ensureOne(Permission.ACCESSIBILITY)
        }
        if (waitUntilConnected()) return null
        if (permissions().status(Permission.ACCESSIBILITY) != PermissionState.GRANTED) {
            return PhoneScreenDenial(
                code = "ACCESSIBILITY_UNAVAILABLE",
                message = "The Zafiro accessibility service is not available. " +
                    "Enable Zafiro in Settings > Accessibility, then retry.",
            )
        }
        return PhoneScreenDenial(
            code = "SERVICE_NOT_CONNECTED",
            message = "Accessibility is granted, but the service did not connect. Retry in a moment.",
        )
    }

    private suspend fun ensureConsent(): PhoneScreenDenial? {
        if (settings()?.phoneUseConsentGranted?.value == true) return null
        if (askConsent() != ApprovalDecision.Allow) {
            return PhoneScreenDenial(
                code = "CONSENT_DENIED",
                message = "User declined screen-control consent (accessibility + overlay). " +
                    "Tell the user these permissions are required for screen control; " +
                    "they can retry or grant them manually in Settings.",
            )
        }
        settings()?.setPhoneUseConsentGranted(true)
        return null
    }

    private suspend fun ensureOne(permission: Permission) {
        val manager = permissions()
        if (manager.status(permission) == PermissionState.GRANTED) return
        manager.request(permission)
    }
}

data class PhoneScreenDenial(
    val code: String,
    val message: String,
)

// WHY: accessibility service binding after grant is asynchronous; poll up to 10x at 300ms intervals.
internal suspend fun waitForDriverConnected(connected: () -> Boolean): Boolean {
    if (connected()) return true
    delay(300)
    repeat(9) {
        if (connected()) return true
        delay(300)
    }
    return connected()
}
