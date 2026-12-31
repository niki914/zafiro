package com.niki914.zafiro.util

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

internal actual val runtimeCoreIoDispatcher: CoroutineDispatcher = Dispatchers.IO
