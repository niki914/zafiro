package com.niki914.zafiro.business.agent

import kotlinx.coroutines.CoroutineDispatcher

internal expect class AgentLock() {
    fun <T> withLock(block: () -> T): T
}

internal expect val agentIoDispatcher: CoroutineDispatcher
