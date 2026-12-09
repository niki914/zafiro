package com.niki914.zafiro.business.permission

internal class FakeChannelHandler(
    override val channel: Channel,
    override val minSdk: MinSdk = MinSdk(26),
    private val fixedStatus: PermissionState = PermissionState.UNAVAILABLE,
    private val requestStatus: PermissionState = PermissionState.UNAVAILABLE,
) : ChannelHandler {
    override fun status(permission: Permission): PermissionState = fixedStatus
    override suspend fun request(permission: Permission): PermissionState = requestStatus
}
