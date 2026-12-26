package com.niki914.zafiro.repo.chatgpt

import kotlinx.serialization.Serializable

@Serializable
internal class Credentials(
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Long,
    val scope: String,
)

@Serializable
internal data class Registration(
    val clientId: String,
    val subject: String,
    val email: String?,
    val credentials: Credentials?,
) {
    override fun toString() = "Registration(██)"
}
