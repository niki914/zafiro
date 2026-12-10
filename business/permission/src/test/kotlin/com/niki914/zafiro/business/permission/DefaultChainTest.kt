package com.niki914.zafiro.business.permission

import kotlin.test.Test
import kotlin.test.assertEquals

class DefaultChainTest {

    @Test
    fun `overlay and accessibility default to root-shizuku-jump`() {
        val expected = listOf(Channel.ROOT_SHELL, Channel.SHIZUKU, Channel.JUMP_SETTINGS)
        assertEquals(expected, PermissionManagerImpl.defaultChain(Permission.OVERLAY))
        assertEquals(expected, PermissionManagerImpl.defaultChain(Permission.ACCESSIBILITY))
    }

    @Test
    fun `notification tries shell channels before dialog-jump`() {
        assertEquals(
            listOf(
                Channel.ROOT_SHELL,
                Channel.SHIZUKU,
                Channel.SYSTEM_DIALOG,
                Channel.JUMP_SETTINGS
            ),
            PermissionManagerImpl.defaultChain(Permission.NOTIFICATION),
        )
    }

    @Test
    fun `storage tries shell channels before dialog-jump`() {
        assertEquals(
            listOf(
                Channel.ROOT_SHELL,
                Channel.SHIZUKU,
                Channel.SYSTEM_DIALOG,
                Channel.JUMP_SETTINGS
            ),
            PermissionManagerImpl.defaultChain(Permission.STORAGE),
        )
    }

    @Test
    fun `battery optimization defaults to root-shizuku-jump`() {
        val expected = listOf(Channel.ROOT_SHELL, Channel.SHIZUKU, Channel.JUMP_SETTINGS)
        assertEquals(expected, PermissionManagerImpl.defaultChain(Permission.BATTERY_OPTIMIZATION))
    }

    @Test
    fun `capability permissions default to own channel`() {
        assertEquals(
            listOf(Channel.ROOT_SHELL),
            PermissionManagerImpl.defaultChain(Permission.ROOT)
        )
        assertEquals(
            listOf(Channel.SHIZUKU),
            PermissionManagerImpl.defaultChain(Permission.SHIZUKU)
        )
    }
}
