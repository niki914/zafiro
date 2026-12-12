package com.niki914.zafiro.chat.agentic.buildin.impl

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import com.niki914.xposed.api.util.ContextProvider
import com.niki914.zafiro.business.notification.AppNotificationChannel
import com.niki914.zafiro.business.notification.NotificationChannelManager
import com.niki914.zafiro.chat.agentic.buildin.BuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolResult
import com.niki914.zafiro.service.requireService
import com.niki914.zafiro.api.util.runCatchingCancellable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Duration.Companion.seconds

class NotifyBuiltin : BuiltinTool() {
    override val name: String = "notify"

    override val description: String =
        "Send an Android notification with title and content. " +
                "The optional uri must be a known-valid Android uri that the system can handle; " +
                "keep it only when certain."

    override val defaultEnabled: Boolean = true

    override val inputSchemaJson: String? get() = NOTIFY_SCHEMA

    override suspend fun invoke(request: BuiltinToolRequest): BuiltinToolResult {
        val args = runCatchingCancellable {
            parseArguments(request.argumentsJson)
        }.getOrElse { throwable ->
            return BuiltinToolResult.failure(
                code = "INVALID_ARGUMENTS_JSON",
                message = "notify arguments must be a JSON object with title, content, and optional uri fields.",
                hint = """Example: {"title":"Reminder","content":"Call Alice at 5 PM","uri":"tel:10086"}""",
                fieldErrors = mapOf(
                    "argumentsJson" to (throwable.message ?: "Invalid JSON object.")
                ),
            )
        }

        val fieldErrors = mutableMapOf<String, String>()
        if (args.title.isBlank()) {
            fieldErrors["title"] = "Field 'title' must not be blank."
        }
        if (args.content.isBlank()) {
            fieldErrors["content"] = "Field 'content' must not be blank."
        }
        if (fieldErrors.isNotEmpty()) {
            return BuiltinToolResult.failure(
                code = "MISSING_REQUIRED_FIELD",
                message = "notify requires non-blank title and content.",
                hint = "Provide title and content. Omit uri unless it is a known-valid Android uri that is certain to work.",
                fieldErrors = fieldErrors,
            )
        }

        val data = buildPayload(args)
        val notificationChannelManager = requireService<NotificationChannelManager>()
        val context = ContextProvider.awaitOrNull(2.seconds)?.applicationContext
            ?: return BuiltinToolResult.failure(
                code = "CONTEXT_UNAVAILABLE",
                message = "notify is not available because the app context is unavailable.",
            )
        val id = notificationId(args.title, args.content, args.uri)

        val posted = notificationChannelManager.post(AppNotificationChannel.Alerts, id) {
            val icon = context.applicationInfo.icon.takeIf { it != 0 }
                ?: android.R.drawable.ic_dialog_info
            setSmallIcon(icon)
            setContentTitle(args.title)
            setContentText(args.content)
            setStyle(NotificationCompat.BigTextStyle().bigText(args.content))
            setPriority(NotificationCompat.PRIORITY_MAX)
            setDefaults(NotificationCompat.DEFAULT_ALL)
            setAutoCancel(true)
            createContentIntent(context, args.uri)?.let { setContentIntent(it) }
        }

        return if (posted) {
            BuiltinToolResult.success(
                message = "Notification posted.",
                hint = "The Android notification bridge accepted the request.",
                data = data,
            )
        } else {
            BuiltinToolResult.failure(
                code = "NOTIFICATION_POST_FAILED",
                message = "Failed to post notification.",
                hint = "Check notification permissions, IPC bridge state, and whether the optional uri can be handled by Android.",
                data = data,
            )
        }
    }

    private fun createContentIntent(context: Context, uri: String?): PendingIntent? {
        if (uri.isNullOrBlank()) {
            return null
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val resolved = context.packageManager.resolveActivity(intent, 0) ?: return null
        val pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(
            context,
            resolved.activityInfo.packageName.hashCode(),
            intent,
            pendingIntentFlags
        )
    }

    private fun notificationId(title: String, content: String, uri: String?): Int {
        var result = title.hashCode()
        result = 31 * result + content.hashCode()
        result = 31 * result + (uri?.hashCode() ?: 0)
        return result
    }

    private fun parseArguments(argumentsJson: String): NotifyArguments {
        val element = try {
            Json.parseToJsonElement(argumentsJson)
        } catch (throwable: SerializationException) {
            throw IllegalArgumentException("argumentsJson is not valid JSON.", throwable)
        } catch (throwable: IllegalArgumentException) {
            throw IllegalArgumentException("argumentsJson is not valid JSON.", throwable)
        }
        val obj = element as? JsonObject
            ?: throw IllegalArgumentException("argumentsJson must be a JSON object.")
        return NotifyArguments(
            title = obj.string("title").trim(),
            content = obj.string("content").trim(),
            uri = obj.string("uri").trim().ifBlank { null },
        )
    }

    private fun buildPayload(args: NotifyArguments): JsonObject {
        val payload = linkedMapOf<String, JsonElement>(
            "title" to JsonPrimitive(args.title),
            "content" to JsonPrimitive(args.content),
        )
        args.uri?.let { payload["uri"] = JsonPrimitive(it) }
        return JsonObject(payload)
    }

    private fun JsonObject.string(key: String): String {
        return this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
    }

    private data class NotifyArguments(
        val title: String,
        val content: String,
        val uri: String?,
    )

    companion object {
        private const val NOTIFY_SCHEMA = """
            {
              "type": "object",
              "properties": {
                "title": {
                  "type": "string",
                  "description": "Notification title. Must be a non-blank string."
                },
                "content": {
                  "type": "string",
                  "description": "Notification body text. Must be a non-blank string."
                },
                "uri": {
                  "type": "string",
                  "description": "Optional Android uri opened from the notification. Only provide this when you already know it is valid and usable; never invent or guess a uri."
                }
              },
              "required": ["title", "content"]
            }
        """
    }
}
