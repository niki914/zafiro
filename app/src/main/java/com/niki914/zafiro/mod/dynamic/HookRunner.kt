package com.niki914.zafiro.mod.dynamic

import android.content.Context

class HookRunner(
    private val manager: HookManager
) {
    constructor(context: Context) : this(HookManager(context))

    suspend fun run(
        packageName: String,
        sources: Map<String, String>,
        suiteName: String = MOCK_SUITE_NAME,
        includeSubProcesses: Boolean = false
    ): BuildSuiteResult {
        manager.deleteSuite(suiteName)
        manager.createSuite(
            name = suiteName,
            targets = listOf(
                TargetRule(packageName = packageName, includeSubProcesses = includeSubProcesses)
            ),
            description = "mock:$packageName"
        )
        manager.store.writeSources(suiteName, sources)
        return manager.buildSuite(suiteName)
    }

    fun readEvents(packageName: String, limit: Int = 200) = manager.readEvents(packageName, limit)

    fun release() = manager.release()

    private companion object {
        const val MOCK_SUITE_NAME = "mock_hook"
    }
}
