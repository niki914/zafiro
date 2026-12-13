package com.niki914.zafiro.app.ui.model

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.ui.graphics.vector.ImageVector
import com.niki914.zafiro.api.util.tryOrNull
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.ui.model.ToolPresentation.inputOf
import com.niki914.zafiro.app.ui.model.ToolPresentation.previewOf
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.niki914.zafiro.remoteview.R as RemoteViewR

object ToolPresentation {
    sealed interface IconSource {
        data class Vector(val vector: ImageVector) : IconSource
        data class DrawableRes(@param:androidx.annotation.DrawableRes val resId: Int) : IconSource // githooks:ignore inline-fqn
    }

    val ThinkingSource: IconSource = IconSource.DrawableRes(R.drawable.ic_thinking)

    private val TerminalIcon = Icons.Filled.Terminal
    private val Skill = Icons.AutoMirrored.Filled.MenuBook
    private val Phone = Icons.Rounded.PhoneAndroid
    private val OpenInNew = Icons.AutoMirrored.Filled.OpenInNew
    private val ImageTool = Icons.Filled.Image
    private val Pen = Icons.Filled.Edit

    // WHY: retains historical phone-use tool IDs so persisted conversations render with the right icon and label.
    val PHONE_USE_TOOLS = setOf(
        "screen_operation",
        "screens",
        "screen_operation_accessibility",
        "screen_operation_shell",
    )

    // WHY: retains historical open tool IDs so persisted conversations render with the right icon and label.
    val OPEN_TOOLS = setOf(
        "open",
        "launch_app",
        "open_uri",
    )

    val Default = Icons.Filled.Build

    val Multi = Icons.Filled.Layers

    fun iconSourceForTool(name: String): IconSource = when {
        name in PHONE_USE_TOOLS || name == "screenshot" -> IconSource.Vector(Phone)
        name in OPEN_TOOLS -> IconSource.Vector(OpenInNew)
        name.contains("python", ignoreCase = true) -> IconSource.DrawableRes(R.drawable.python_logo)
        name == "codemode" || name.contains("shell", ignoreCase = true) || name.contains("ssh", ignoreCase = true) ->
            IconSource.Vector(TerminalIcon)
        name == "view_image" -> IconSource.Vector(ImageTool)
        name == "write" || name == "edit" -> IconSource.Vector(Pen)
        name.contains("skill", ignoreCase = true) -> IconSource.Vector(Skill)
        else -> IconSource.Vector(Default)
    }

    fun displayNameResOf(name: String): Int? = when (name) {
        "shell" -> R.string.ui_tool_display_shell
        "ssh" -> R.string.ui_tool_display_ssh
        "load_skill" -> R.string.ui_tool_display_load_skill
        "execute_python" -> R.string.ui_tool_display_execute_python
        "codemode" -> R.string.ui_tool_display_codemode
        // WHY: retained so persisted historical messages still resolve a localized tool name.
        "create_custom_tool" -> R.string.ui_tool_display_create_custom_tool
        in PHONE_USE_TOOLS -> R.string.ui_tool_display_phone_use
        in OPEN_TOOLS -> R.string.ui_tool_display_open
        "memory" -> R.string.ui_tool_display_memory
        "notify" -> R.string.ui_tool_display_notify
        "read_custom_tool" -> R.string.ui_tool_display_read_custom_tool
        "find_installed_apps" -> R.string.ui_tool_display_find_installed_apps
        "screenshot" -> R.string.ui_tool_display_screenshot
        "view_image" -> R.string.ui_tool_display_view_image
        "py_meta_tools" -> R.string.ui_tool_display_py_meta_tools
        else -> null
    }

    fun displayName(context: Context, toolName: String, label: String): String =
        displayNameResOf(toolName)?.let { context.getString(it) }
            ?: label.takeIf { it.isNotBlank() }
            ?: toolName

    // WHY: reuses remote-view's floating_ball_tool_running string so floating ball and notification share one translation.
    fun runningText(context: Context, toolName: String, label: String): String =
        context.getString(
            RemoteViewR.string.floating_ball_tool_running,
            displayName(context, toolName, label),
        )

    // WHY: ui_intent takes precedence for all tools; command-line tools intentionally return null when absent so code is not exposed in the header.
    fun subtitleOf(name: String, argumentsJson: String?): String? {
        if (argumentsJson.isNullOrBlank()) return null
        val args = tryOrNull {
            Json.parseToJsonElement(argumentsJson).jsonObject
        } ?: return null

        val explicitIntent = args["ui_intent"]
            ?.let { (it as? JsonPrimitive)?.contentOrNull }
            ?.takeIf { it.isNotBlank() }
        if (explicitIntent != null) {
            return previewOf(explicitIntent)
        }

        // WHY: retains argument keys for historical tool names so persisted messages still show subtitles.
        val fallback = when (name) {
            "load_skill" -> args["id"]
            "open" -> args["app_name"] ?: args["package_name"] ?: args["name"] ?: args["uri"] ?: args["url"] ?: args["app"]
            "open_uri" -> args["uri"] ?: args["url"]
            "launch_app" -> args["name"] ?: args["package_name"] ?: args["app"]
            "screen_operation", "screens" -> args["operation"] ?: args["action"]
            "find_installed_apps" -> args["query"] ?: args["keyword"]
            "notify" -> args["content"] ?: args["title"]
            "memory" -> args["content"] ?: args["query"]
            "view_image" -> args["path"] ?: args["uri"]
            "screenshot" -> args["screen"]
            "screen_operation_accessibility", "screen_operation_shell" -> args["action"]
            else -> null
        }?.let { (it as? JsonPrimitive)?.contentOrNull }

        return previewOf(fallback)
    }

    fun inputOf(name: String, argumentsJson: String?): String? {
        if (argumentsJson.isNullOrBlank()) return null
        val args = tryOrNull {
            Json.parseToJsonElement(argumentsJson).jsonObject
        } ?: return null
        return when (name) {
            "shell", "ssh" -> args["command"] ?: args["action"]
            "load_skill" -> args["id"]
            "execute_python", "codemode" -> args["code"]
            "open" -> args["app_name"] ?: args["package_name"] ?: args["name"] ?: args["uri"] ?: args["url"] ?: args["app"]
            "open_uri" -> args["uri"] ?: args["url"]
            "launch_app" -> args["name"] ?: args["package_name"] ?: args["app"]
            "find_installed_apps" -> args["query"] ?: args["keyword"]
            "notify" -> args["content"] ?: args["title"]
            "memory" -> args["content"] ?: args["query"]
            "view_image" -> args["path"] ?: args["uri"]
            "screenshot" -> args["screen"]
            "py_meta_tools" -> args["tool"] ?: args["action"]
            "screen_operation", "screens" -> args["operation"] ?: args["action"]
            "screen_operation_accessibility", "screen_operation_shell" -> args["action"]
            else -> null
        }?.let { (it as? JsonPrimitive)?.contentOrNull }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private val PrettyJson = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
    }

    fun prettyPrintIfJson(raw: String?, maxChars: Int = 50_000): String? {
        if (raw.isNullOrBlank()) return raw
        val trimmed = raw.trim()
        if (trimmed.length !in 2..maxChars) return raw
        val first = trimmed.first()
        val last = trimmed.last()
        val isObject = first == '{' && last == '}'
        val isArray = first == '[' && last == ']'
        if (!isObject && !isArray) return raw
        return tryOrNull {
            val element = Json.parseToJsonElement(trimmed)
            if (element is JsonPrimitive) return@tryOrNull raw
            PrettyJson.encodeToString(JsonElement.serializer(), element)
        } ?: raw
    }

    fun formatConciseOutput(name: String, rawResult: String?): String? {
        if (rawResult.isNullOrBlank()) return null
        val unwrapped = if (rawResult.startsWith("#!tool-result")) {
            if (rawResult.contains("\n\n")) {
                rawResult.substringAfter("\n\n").trim()
            } else {
                rawResult.removePrefix("#!tool-result").trim()
            }
        } else rawResult.trim()

        val json = tryOrNull { Json.parseToJsonElement(unwrapped).jsonObject }
        if (json != null) {
            val stdoutParts = listOf("stdout", "output", "stderr")
                .mapNotNull { key -> (json[key] as? JsonPrimitive)?.contentOrNull }
                .filter { it.isNotBlank() }
            if (stdoutParts.isNotEmpty()) {
                return stdoutParts.joinToString("\n")
            }

            if (name == "find_installed_apps") {
                val dataArray = tryOrNull { json["data"]?.jsonArray }
                if (dataArray != null && dataArray.isNotEmpty()) {
                    val apps = dataArray.mapNotNull { item ->
                        val obj = tryOrNull { item.jsonObject } ?: return@mapNotNull null
                        val appName = (obj["app_name"] as? JsonPrimitive)?.contentOrNull
                        val pkg = (obj["package_name"] as? JsonPrimitive)?.contentOrNull
                        if (!appName.isNullOrBlank() && !pkg.isNullOrBlank()) {
                            "$appName ($pkg)"
                        } else {
                            appName ?: pkg
                        }
                    }
                    if (apps.isNotEmpty()) return apps.joinToString("\n")
                }
            }

            val msg = (json["message"] as? JsonPrimitive)?.contentOrNull
            if (!msg.isNullOrBlank()) return msg

            val data = json["data"]
            if (data is JsonPrimitive && data.content.isNotBlank()) {
                return data.content
            }
        }

        return unwrapped
    }

    fun previewOf(input: String?): String? =
        input?.lineSequence()?.firstOrNull { it.isNotBlank() }?.collapseToSingleLine()

    private fun String.collapseToSingleLine(): String? =
        replace(Regex("\\s+"), " ").trim().takeIf { it.isNotEmpty() }
}