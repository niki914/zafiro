package com.niki914.zafiro.chat.agentic.buildin.impl

import com.niki914.zafiro.api.AppPatchService
import com.niki914.zafiro.api.PatchBuildResult
import com.niki914.zafiro.api.PatchOpResult
import com.niki914.zafiro.api.PatchSuiteSummary
import com.niki914.zafiro.api.PatchTarget
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.TextResultBuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import com.niki914.zafiro.service.findService
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

class AppPatchBuiltin : TextResultBuiltinTool() {
    override val name: String = "app_patch"
    override val defaultEnabled: Boolean = true
    override val description: String =
        "Manage and build dynamic Java app patch suites (each directory under hooks_dir with hook.json " +
            "and src/ is one suite). Operations: 'list' (list suites with paths and status), " +
            "'create' (scaffold a suite directory and hook.json; edit Java files under src/ with Python), " +
            "'build' (compile src/**/*.java to build/classes.dex with SHA-256 cache), " +
            "'move' (rename a suite), 'delete' (remove a suite), 'set_enabled' (toggle a suite), " +
            "'set_stage' (label a suite 'draft' or 'installed'; loading depends on enabled, not stage), " +
            "'reset_trip' (clear crash-loop trip state). " +
            "Suites are created enabled by default: once built, they load on the target app's next cold start."
    override val inputSchemaJson: String? = SCHEMA

    override suspend fun invokeText(request: BuiltinToolRequest): TextToolResult {
        val args = parseObject(request.argumentsJson)
            ?: return TextToolResult.failure(
                code = CODE_INVALID_JSON,
                message = "arguments must be a JSON object.",
            )
        val operation = args.string("operation")
            ?: return invalidArg("operation is required.")
        val service = findService<AppPatchService>()
            ?: return TextToolResult.failure(
                code = CODE_SERVICE_UNAVAILABLE,
                message = "AppPatchService is not installed.",
            )

        return when (operation) {
            "list" -> handleList(service)
            "create" -> handleCreate(service, args)
            "build" -> handleBuild(service, args)
            "move" -> handleMove(service, args)
            "delete" -> handleDelete(service, args)
            "set_enabled" -> handleSetEnabled(service, args)
            "set_stage" -> handleSetStage(service, args)
            "reset_trip" -> handleResetTrip(service, args)
            else -> TextToolResult.failure(
                code = CODE_INVALID_OPERATION,
                message = "Unknown operation '$operation'.",
            )
        }
    }

    private fun handleList(service: AppPatchService): TextToolResult {
        val paths = service.paths()
        val suites = service.listSuites()
        val header = "hooks_dir=${paths.hooksDir}\nevents_dir=${paths.eventsDir}"
        if (suites.isEmpty()) {
            return TextToolResult.success("$header\nsuites=0")
        }
        val body = suites.joinToString("\n") { it.formatLine() }
        return TextToolResult.success("$header\nsuites=${suites.size}\n$body")
    }

    private suspend fun handleCreate(service: AppPatchService, args: JsonObject): TextToolResult {
        val name = args.string("name") ?: return invalidArg("name is required.")
        val targets = parseTargets(args)
            ?: return invalidArg(
                "targets must be a non-empty array of package names or {package_name, include_sub_processes} objects. " +
                    "Example: {\"operation\":\"create\",\"name\":\"example-patch\",\"targets\":[\"com.example.app\"]}"
            )
        val description = args.string("description").orEmpty()
        val enabled = args.bool("enabled") ?: true
        return opToText(service.createSuite(name, targets, description, enabled))
    }

    private suspend fun handleBuild(service: AppPatchService, args: JsonObject): TextToolResult {
        val name = args.string("name") ?: return invalidArg("name is required.")
        val force = args.bool("force") ?: false
        return when (val result = service.buildSuite(name, force = force)) {
            is PatchBuildResult.Success -> TextToolResult.success(
                "suite=${result.name}\n" +
                    "entry=${result.entryClass}\n" +
                    "cached=${result.cached}\n" +
                    "dex_bytes=${result.dexBytes}\n" +
                    "total_ms=${result.totalMs}\n" +
                    "suite_dir=${result.suiteDir}\n" +
                    "file_plant=${result.filePlantStatus ?: "unknown"}" +
                    (result.filePlantDetail?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") +
                    "\nevents_dir=${result.eventsDir}",
            )
            is PatchBuildResult.CompileFailure -> {
                val diagLines = result.diagnostics.joinToString("\n") { diag ->
                    val loc = if (diag.file != null && diag.line > 0) {
                        "${diag.file}:${diag.line}:${diag.column}: "
                    } else ""
                    "$loc${diag.message}"
                }
                TextToolResult.failure(
                    code = CODE_COMPILE_FAILED,
                    message = "Compilation failed (${result.diagnostics.size} error(s), ${result.totalMs}ms).",
                    payload = diagLines,
                )
            }
            is PatchBuildResult.Failure -> TextToolResult.failure(
                code = result.code,
                message = result.message,
            )
        }
    }

    private suspend fun handleMove(service: AppPatchService, args: JsonObject): TextToolResult {
        val name = args.string("name") ?: return invalidArg("name is required.")
        val newName = args.string("new_name") ?: return invalidArg("new_name is required.")
        return opToText(service.moveSuite(name, newName))
    }

    private suspend fun handleDelete(service: AppPatchService, args: JsonObject): TextToolResult {
        val name = args.string("name") ?: return invalidArg("name is required.")
        return opToText(service.deleteSuite(name))
    }

    private suspend fun handleSetEnabled(service: AppPatchService, args: JsonObject): TextToolResult {
        val name = args.string("name") ?: return invalidArg("name is required.")
        val enabled = args.bool("enabled") ?: return invalidArg("enabled (boolean) is required.")
        return opToText(service.setEnabled(name, enabled))
    }

    private fun handleSetStage(service: AppPatchService, args: JsonObject): TextToolResult {
        val name = args.string("name") ?: return invalidArg("name is required.")
        val stage = args.string("stage") ?: return invalidArg(
            "stage is required: 'draft' or 'installed'. Example: {\"operation\":\"set_stage\",\"name\":\"$name\",\"stage\":\"installed\"}"
        )
        return opToText(service.setStage(name, stage))
    }

    private fun handleResetTrip(service: AppPatchService, args: JsonObject): TextToolResult {
        val name = args.string("name") ?: return invalidArg("name is required.")
        val pkg = args.string("package_name")
        val process = args.string("process_name")
        return opToText(service.resetTrip(name, pkg, process))
    }

    private fun opToText(result: PatchOpResult): TextToolResult = when (result) {
        is PatchOpResult.Success -> TextToolResult.success(
            "${result.message}\n" +
                "suite=${result.name}\n" +
                "suite_dir=${result.suiteDir}\n" +
                "src_dir=${result.srcDir}\n" +
                (result.filePlantStatus?.let { status ->
                    "file_plant=$status" +
                        (result.filePlantDetail?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") +
                        "\n"
                } ?: "") +
                "events_dir=${result.eventsDir}",
        )
        is PatchOpResult.Failure -> TextToolResult.failure(
            code = result.code,
            message = result.message,
        )
    }

    private fun parseTargets(args: JsonObject): List<PatchTarget>? {
        val array = args["targets"] as? JsonArray ?: return null
        val defaultSub = args.bool("include_sub_processes") ?: false
        val parsed = array.mapNotNull { elem ->
            when (elem) {
                is JsonPrimitive -> elem.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { pkg ->
                    PatchTarget(packageName = pkg, includeSubProcesses = defaultSub)
                }
                is JsonObject -> {
                    val pkg = elem.string("package_name") ?: elem.string("packageName") ?: return@mapNotNull null
                    val sub = elem.bool("include_sub_processes") ?: elem.bool("includeSubProcesses") ?: defaultSub
                    PatchTarget(packageName = pkg, includeSubProcesses = sub)
                }
                else -> null
            }
        }
        return parsed.takeIf { it.isNotEmpty() }
    }

    private fun invalidArg(message: String): TextToolResult =
        TextToolResult.failure(code = CODE_INVALID_ARGUMENTS, message = message)

    private fun parseObject(raw: String): JsonObject? {
        val element = try {
            Json.parseToJsonElement(raw)
        } catch (_: SerializationException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        return element as? JsonObject
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun PatchSuiteSummary.formatLine(): String {
        val targetList = targets.joinToString(",") { t ->
            if (t.includeSubProcesses) "${t.packageName}(*)" else t.packageName
        }
        return "$name\tenabled=$enabled\thas_build=$hasBuild\tdirty=$dirty\ttripped=$tripped" +
            "\tstage=$stage\tentry=${entryClass ?: "-"}" +
            "\tfiles=$sourceFileCount\ttargets=$targetList\tsrc_dir=$srcDir"
    }

    private companion object {
        const val CODE_INVALID_JSON = "INVALID_ARGUMENTS_JSON"
        const val CODE_INVALID_ARGUMENTS = "INVALID_ARGUMENTS"
        const val CODE_INVALID_OPERATION = "INVALID_OPERATION"
        const val CODE_SERVICE_UNAVAILABLE = "SERVICE_UNAVAILABLE"
        const val CODE_COMPILE_FAILED = "COMPILE_FAILED"

        private val SCHEMA = """
            {
              "type": "object",
              "properties": {
                "operation": {
                  "type": "string",
                  "enum": ["list", "create", "build", "move", "delete", "set_enabled", "set_stage", "reset_trip"],
                  "description": "Operation to perform on dynamic app patch suites."
                },
                "name": {
                  "type": "string",
                  "description": "Readable patch suite name (slug matching [a-zA-Z0-9][a-zA-Z0-9_-]*). Required for all operations except 'list'."
                },
                "new_name": {
                  "type": "string",
                  "description": "Destination suite name. Required when operation is 'move'."
                },
                "targets": {
                  "type": "array",
                  "description": "Target Android package names. Each item is a string, or an object {package_name, include_sub_processes?}. Required for 'create'.",
                  "items": {
                    "anyOf": [
                      {"type": "string"},
                      {
                        "type": "object",
                        "properties": {
                          "package_name": {"type": "string"},
                          "include_sub_processes": {"type": "boolean", "description": "Also load in this package's sub-processes."}
                        },
                        "required": ["package_name"]
                      }
                    ]
                  }
                },
                "include_sub_processes": {
                  "type": "boolean",
                  "description": "Default include_sub_processes flag for string entries in targets (default false)."
                },
                "description": {
                  "type": "string",
                  "description": "Optional short description of the patch suite for 'create'."
                },
                "enabled": {
                  "type": "boolean",
                  "description": "Enable/disable suite. Required for 'set_enabled'; optional for 'create' (default true — a built suite loads on the target app's next cold start)."
                },
                "stage": {
                  "type": "string",
                  "enum": ["draft", "installed"],
                  "description": "Suite stage label. Required for 'set_stage'. Loading depends on enabled, not on stage."
                },
                "force": {
                  "type": "boolean",
                  "description": "Bypass SHA-256 build cache and force recompilation for 'build' (default false)."
                },
                "package_name": {
                  "type": "string",
                  "description": "Optional package filter for 'reset_trip'."
                },
                "process_name": {
                  "type": "string",
                  "description": "Optional process filter for 'reset_trip'."
                },
                "ui_intent": {
                  "type": "string"
                }
              },
              "required": ["operation"]
            }
        """.trimIndent()
    }
}
