package com.niki914.zafiro.mod.dynamic

import android.content.Context

class HookRunner(
    private val manager: HookManager
) {
    constructor(context: Context) : this(HookManager(context))

    suspend fun run(
        packageName: String,
        sources: Map<String, String>,
        bundleId: String = MOCK_BUNDLE_ID,
        includeSubProcesses: Boolean = false
    ): CompileAndSaveResult = manager.compileAndSave(
        bundleId = bundleId,
        sources = sources,
        targets = listOf(
            TargetRule(packageName = packageName, includeSubProcesses = includeSubProcesses)
        ),
        name = "mock:$packageName"
    )

    fun readEvents(packageName: String, limit: Int = 200) = manager.readEvents(packageName, limit)

    fun release() = manager.release()

    private companion object {
        const val MOCK_BUNDLE_ID = "mock_hook"
    }
}
