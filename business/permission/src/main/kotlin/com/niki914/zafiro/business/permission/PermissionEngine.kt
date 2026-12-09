package com.niki914.zafiro.business.permission

import kotlinx.coroutines.CancellationException

internal class PermissionEngine(
    private val currentApi: Int,
    private val handlers: Map<Channel, ChannelHandler>,
) {
    fun status(
        permission: Permission,
        channels: List<Channel> = handlers.keys.toList(),
    ): PermissionState {
        var fallback: PermissionState = PermissionState.UNKNOWN
        for (channel in channels) {
            val handler = handlers[channel] ?: continue
            when (val s = handler.status(permission)) {
                PermissionState.GRANTED -> return PermissionState.GRANTED
                PermissionState.UNKNOWN -> Unit
                else -> if (fallback == PermissionState.UNKNOWN) fallback = s
            }
        }
        return fallback
    }

    suspend fun request(permission: Permission, channels: List<Channel>): PermissionResult {
        val attempts = ArrayList<Attempt>(channels.size)
        for (channel in channels) {
            val handler = handlers[channel]
            if (handler == null) {
                attempts += Attempt(
                    permission, channel, PermissionState.UNAVAILABLE,
                    detail = "handler not registered"
                )
                continue
            }
            if (currentApi < handler.minSdk.api) {
                attempts += Attempt(
                    permission, channel, PermissionState.UNAVAILABLE,
                    detail = "requires API ${handler.minSdk.api} (device: $currentApi)"
                )
                continue
            }
            val state = try {
                handler.request(permission)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                PermissionState.FAILED
            }
            attempts += Attempt(permission, channel, state)
            if (state == PermissionState.GRANTED) {
                return PermissionResult(permission, PermissionState.GRANTED, attempts)
            }
        }
        val final = attempts.lastOrNull()?.state ?: PermissionState.UNAVAILABLE
        return PermissionResult(permission, final, attempts)
    }
}
