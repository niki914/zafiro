package com.niki914.zafiro.apple

import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.envcontext.DeviceStateProvider
import com.niki914.zafiro.envcontext.DeviceStateSnapshot
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.Foundation.NSProcessInfo
import platform.darwin.sysctlbyname
import platform.posix.size_tVar

internal actual fun createAppleDeviceStateProvider(): DeviceStateProvider =
    MacosDeviceStateProvider()

@OptIn(ExperimentalForeignApi::class)
private class MacosDeviceStateProvider : DeviceStateProvider {
    override fun getDeviceState(): DeviceStateSnapshot {
        val model = resolveModel()
        return DeviceStateSnapshot(
            model = model,
            battery = "",
            networkType = "",
        )
    }

    private fun resolveModel(): String = runCatchingCancellable {
        val hwModel = readSysctlString("hw.model")
        val osVersion = NSProcessInfo.processInfo.operatingSystemVersionString
        when {
            !hwModel.isNullOrBlank() && osVersion.isNotBlank() -> "$hwModel ($osVersion)"
            !hwModel.isNullOrBlank() -> hwModel
            osVersion.isNotBlank() -> "Mac ($osVersion)"
            else -> "Mac"
        }
    }.getOrDefault("")

    private fun readSysctlString(name: String): String? = memScoped {
        val sizeVar = alloc<size_tVar>()
        if (sysctlbyname(name, null, sizeVar.ptr, null, 0u) != 0) return null
        val len = sizeVar.value.toInt()
        if (len <= 0) return null
        val buffer = allocArray<ByteVar>(len)
        if (sysctlbyname(name, buffer, sizeVar.ptr, null, 0u) != 0) return null
        buffer.toKString().trim().takeIf(String::isNotBlank)
    }
}
