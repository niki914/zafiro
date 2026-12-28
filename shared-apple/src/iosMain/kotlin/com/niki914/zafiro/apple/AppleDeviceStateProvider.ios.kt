package com.niki914.zafiro.apple

import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.envcontext.DeviceStateProvider
import com.niki914.zafiro.envcontext.DeviceStateSnapshot
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSThread
import platform.UIKit.UIDevice
import platform.UIKit.UIDeviceBatteryLevelDidChangeNotification
import platform.UIKit.UIDeviceBatteryState
import platform.UIKit.UIDeviceBatteryStateDidChangeNotification
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.roundToInt

internal actual fun createAppleDeviceStateProvider(): DeviceStateProvider =
    IosDeviceStateProvider()

@OptIn(ExperimentalAtomicApi::class)
private object IosDeviceStateCache {
    private val initialized = AtomicBoolean(false)
    private val snapshot = AtomicReference(DeviceStateSnapshot())

    fun ensureStarted() {
        if (!initialized.compareAndSet(expectedValue = false, newValue = true)) return
        if (NSThread.isMainThread) {
            setupOnMain()
        } else {
            dispatch_async(dispatch_get_main_queue()) {
                setupOnMain()
            }
        }
    }

    fun current(): DeviceStateSnapshot = snapshot.load()

    private fun setupOnMain() {
        runCatchingCancellable {
            val device = UIDevice.currentDevice
            if (!device.batteryMonitoringEnabled) {
                device.batteryMonitoringEnabled = true
            }
        }
        refreshOnMain()
        val center = NSNotificationCenter.defaultCenter
        val mainQueue = NSOperationQueue.mainQueue
        center.addObserverForName(
            name = UIDeviceBatteryLevelDidChangeNotification,
            `object` = null,
            queue = mainQueue,
        ) { _ ->
            refreshOnMain()
        }
        center.addObserverForName(
            name = UIDeviceBatteryStateDidChangeNotification,
            `object` = null,
            queue = mainQueue,
        ) { _ ->
            refreshOnMain()
        }
    }

    private fun refreshOnMain() {
        val model = runCatchingCancellable {
            val device = UIDevice.currentDevice
            "${device.model} (${device.systemName} ${device.systemVersion})"
        }.getOrDefault("")
        val battery = runCatchingCancellable {
            val device = UIDevice.currentDevice
            val level = device.batteryLevel
            if (level < 0f || level > 1f) return@runCatchingCancellable ""
            val pct = (level * 100f).roundToInt().coerceIn(0, 100)
            val suffix = when (device.batteryState) {
                UIDeviceBatteryState.UIDeviceBatteryStateCharging -> " (charging)"
                UIDeviceBatteryState.UIDeviceBatteryStateFull -> " (full)"
                else -> ""
            }
            "Battery: $pct%$suffix"
        }.getOrDefault("")
        snapshot.store(
            DeviceStateSnapshot(
                model = model,
                battery = battery,
                networkType = "",
            )
        )
    }
}

private class IosDeviceStateProvider : DeviceStateProvider {
    init {
        IosDeviceStateCache.ensureStarted()
    }

    override fun getDeviceState(): DeviceStateSnapshot = IosDeviceStateCache.current()
}
