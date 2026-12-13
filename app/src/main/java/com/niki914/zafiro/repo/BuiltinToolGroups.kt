package com.niki914.zafiro.repo

import androidx.annotation.StringRes
import com.niki914.zafiro.app.R
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRegistry

enum class BuiltinToolGroupMode {
    WHOLE,

    PER_TOOL,
}

data class BuiltinToolGroup(
    val id: String,
    @StringRes val titleRes: Int,
    @StringRes val summaryRes: Int,
    val mode: BuiltinToolGroupMode,
    val members: List<String>,
)

// WHY: group IDs are UI-only metadata and never persisted; storage only records per-tool booleans.
object BuiltinToolGroups {
    private val registry = BuiltinToolRegistry.default()

    val all: List<BuiltinToolGroup> = listOf(
        BuiltinToolGroup(
            id = "dev_tools",
            titleRes = R.string.tool_group_dev_tools,
            summaryRes = R.string.tool_group_dev_tools_summary,
            mode = BuiltinToolGroupMode.PER_TOOL,
            members = listOf("shell", "ssh", "execute_python", "py_meta_tools", "write", "edit"),
        ),
        BuiltinToolGroup(
            id = "android_native",
            titleRes = R.string.tool_group_android_native,
            summaryRes = R.string.tool_group_android_native_summary,
            mode = BuiltinToolGroupMode.PER_TOOL,
            members = listOf("find_installed_apps", "notify", "view_image"),
        ),
        BuiltinToolGroup(
            id = "screen_operation",
            titleRes = R.string.tool_group_screen_operation,
            summaryRes = R.string.tool_group_screen_operation_summary,
            mode = BuiltinToolGroupMode.WHOLE,
            members = listOf(
                "screen_operation",
                "screenshot",
                "open",
                "screens",
            ),
        ),
    )

    init {
        require(all.map { it.id }.toSet().size == all.size) { "Duplicate builtin tool group id." }
        val groupedNames = all.flatMap { it.members }
        require(groupedNames.toSet().size == groupedNames.size) {
            "Builtin tool assigned to multiple groups."
        }
        all.forEach { group ->
            require(group.members.isNotEmpty()) { "Empty builtin tool group ${group.id}." }
            group.members.forEach { member ->
                require(registry.find(member) != null) {
                    "Builtin tool group ${group.id} references unknown tool $member."
                }
            }
        }
    }

    fun find(id: String): BuiltinToolGroup? = all.firstOrNull { it.id == id }

    fun isGrouped(toolName: String): Boolean =
        all.any { it.members.contains(toolName) }
}
