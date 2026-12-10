package com.niki914.codemode.discovery

import com.niki914.codemode.CodeModeTool
import com.niki914.codemode.toCodemodeIdentifier
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.max
import kotlin.math.min

object DeclarationsRenderer {
    const val DEFAULT_INPUT_SCHEMA_MAX_CHARS = 16_000
    private const val MAX_REF_EXPANSIONS = 32
    private const val MAX_TAG_CHARS = 80
    private const val INDENT = "  "

    private val IDENTIFIER_REGEX = Regex("^[A-Za-z_$][A-Za-z0-9_$]*$")
    private val LINE_TERMINATORS = Regex("[\\r\\n\\u2028\\u2029]")
    private val TAG_KEYWORDS = listOf(
        "minimum",
        "exclusiveMinimum",
        "maximum",
        "exclusiveMaximum",
        "multipleOf",
        "minLength",
        "maxLength",
        "pattern",
        "format",
        "minItems",
        "maxItems",
    )
    private val LOWER_BOUNDS = setOf("minimum", "exclusiveMinimum", "minLength", "minItems")
    private val UPPER_BOUNDS = setOf("maximum", "exclusiveMaximum", "maxLength", "maxItems")
    private val compactJson = Json { encodeDefaults = false }

    private data class SchemaContext(
        val root: JsonElement,
        val resolving: MutableSet<String> = hashSetOf(),
        var expansions: Int = 0,
        val tags: Boolean = true,
    )

    fun renderDeclarations(
        tools: List<CodeModeTool> = emptyList(),
        globals: List<CodeModeTool> = emptyList(),
    ): String {
        val sections = mutableListOf<String>()
        if (tools.isNotEmpty()) {
            val members = tools.map { tool ->
                val sig = renderToolSignature(tool.name, tool.inputSchema, tool.outputSchema)
                "${docComment(tool.description, INDENT)}$INDENT$sig"
            }
            sections.add("declare const tools: {\n${members.joinToString("\n")}\n};")
        }
        val namespaces = linkedMapOf<String, MutableList<String>>()
        for (global in globals) {
            val dot = global.name.indexOf('.')
            if (dot == -1) {
                sections.add(renderGlobal("declare function ${global.name}", global, ""))
                continue
            }
            val namespace = global.name.substring(0, dot)
            val members = namespaces.getOrPut(namespace) { mutableListOf() }
            members.add(renderGlobal(global.name.substring(dot + 1), global, INDENT))
        }
        for ((namespace, members) in namespaces) {
            sections.add("declare const $namespace: {\n${members.joinToString("\n")}\n};")
        }
        return sections.joinToString("\n\n")
    }

    fun renderToolSignature(
        name: String,
        inputSchema: JsonElement? = null,
        outputSchema: JsonElement? = null,
        inputMaxChars: Int = DEFAULT_INPUT_SCHEMA_MAX_CHARS,
    ): String {
        val input = if (inputSchema == null) {
            "unknown"
        } else {
            schemaToType(inputSchema, maxChars = inputMaxChars)
        }
        return "${toCodemodeIdentifier(name)}(args: $input): Promise<${renderToolOutputType(outputSchema)}>;"
    }

    fun renderToolSample(
        name: String,
        description: String? = null,
        inputSchema: JsonElement? = null,
        outputSchema: JsonElement? = null,
        inputMaxChars: Int = DEFAULT_INPUT_SCHEMA_MAX_CHARS,
    ): String {
        val sig = renderToolSignature(name, inputSchema, outputSchema, inputMaxChars)
        val declaration = "declare const tools: { $sig };"
        val desc = description?.trim().orEmpty()
        return "$desc\n\ncodemode tool declaration:\n```ts\n$declaration\n```"
    }

    fun renderToolOutputType(schema: JsonElement?): String {
        return if (schema == null) "unknown" else schemaToType(schema)
    }

    fun describeToolOutput(name: String, schema: JsonElement?): String? {
        val type = renderToolOutputType(schema)
        if (type == "string") return null
        val fields = if (schema == null) {
            null
        } else {
            describeFields(schema, schema, 1) ?: describeUnionFields(schema, schema)
        }
        if (fields != null) return "`$fields`"
        if (!type.contains('\n')) return "`$type`"
        return "a value; `await api(${encodeJsonString(name)})` shows its type"
    }

    fun schemaToType(schema: JsonElement, maxChars: Int? = null): String {
        val withTags = toType(schema, SchemaContext(root = schema, tags = true))
        if (maxChars == null || withTags.length <= maxChars) return withTags
        val untagged = toType(schema, SchemaContext(root = schema, tags = false))
        return if (untagged.length <= maxChars) untagged else "unknown"
    }

    fun resolveSchemaRef(ref: String, root: JsonElement?): JsonElement? {
        if (root == null) return null
        if (ref == "#") return root.takeIf { it is JsonObject || it is JsonPrimitive }
        if (!ref.startsWith("#/")) return null
        var current: JsonElement = root
        val segments = ref.substring(2).split('/').filter { it.isNotEmpty() }
        for (segment in segments) {
            val decoded = decodeUriComponent(segment) ?: return null
            val key = decoded.replace("~1", "/").replace("~0", "~")
            val obj = current as? JsonObject ?: return null
            current = obj[key] ?: return null
        }
        return when (current) {
            is JsonObject -> current
            is JsonPrimitive -> if (current.booleanOrNull != null) current else null
            else -> null
        }
    }

    internal fun encodeJsonString(value: String): String {
        return compactJson.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(value))
    }

    internal fun encodeJsonLiteral(element: JsonElement): String {
        return compactJson.encodeToString(JsonElement.serializer(), element)
    }

    private fun describeFields(schema: JsonElement?, root: JsonElement, depth: Int): String? {
        val resolved = followRef(schema, root) as? JsonObject ?: return null
        val type = (resolved["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val properties = resolved["properties"] as? JsonObject ?: return null
        if (type != "object") return null
        val requiredNames = (resolved["required"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            ?.toSet()
            ?: emptySet()
        val fields = properties.entries.map { (name, field) ->
            val resolvedField = followRef(field, root) as? JsonObject
            val constValue = resolvedField?.get("const")
            val nested = when {
                constValue != null -> encodeJsonLiteral(constValue)
                depth > 0 -> describeFields(field, root, depth - 1)
                else -> null
            }
            val optional = if (name in requiredNames) "" else "?"
            val suffix = if (nested != null) ": $nested" else ""
            "$name$optional$suffix"
        }
        return "{ ${fields.joinToString(", ")} }"
    }

    private fun describeUnionFields(schema: JsonElement?, root: JsonElement): String? {
        val resolved = followRef(schema, root) as? JsonObject ?: return null
        val variants = (resolved["anyOf"] as? JsonArray) ?: (resolved["oneOf"] as? JsonArray) ?: return null
        if (variants.isEmpty()) return null
        val described = variants.map { describeFields(it, root, 0) }
        return if (described.all { it != null }) described.filterNotNull().joinToString(" | ") else null
    }

    private fun followRef(schema: JsonElement?, root: JsonElement): JsonElement? {
        val seen = hashSetOf<JsonObject>()
        var current = schema
        while (current is JsonObject && !seen.contains(current)) {
            val ref = (current["\$ref"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: break
            val target = resolveSchemaRef(ref, root) ?: break
            seen.add(current)
            current = target
        }
        return current
    }

    private fun renderGlobal(head: String, global: CodeModeTool, indent: String): String {
        val doc = docComment(global.description, indent)
        if (global.signature != null) {
            return "$doc$indent$head${global.signature};"
        }
        val input = if (global.inputSchema == null) "unknown" else schemaToType(global.inputSchema)
        val output = if (global.outputSchema == null) "unknown" else schemaToType(global.outputSchema)
        return "$doc$indent$head(args: $input): Promise<$output>;"
    }

    private fun docComment(description: String?, indent: String): String {
        val text = description?.trim().orEmpty()
        if (text.isEmpty()) return ""
        val lines = text.replace("*/", "*\\/").split(Regex("\\r?\\n"))
        if (lines.size == 1) return "$indent/** ${lines[0]} */\n"
        val body = lines.joinToString("\n") { line -> if (line.isNotEmpty()) "$indent * $line" else "$indent *" }
        return "$indent/**\n$body\n$indent */\n"
    }

    private fun propertyKey(name: String): String {
        return if (IDENTIFIER_REGEX.matches(name)) name else encodeJsonString(name)
    }

    private fun joinUnion(types: List<String>): String {
        val unique = types.distinct()
        if ("unknown" in unique) return "unknown"
        return if (unique.isEmpty()) "never" else unique.joinToString(" | ")
    }

    private fun toType(schema: JsonElement?, context: SchemaContext): String {
        if (schema == null) return "unknown"
        if (schema is JsonPrimitive) {
            return when (schema.booleanOrNull) {
                true -> "unknown"
                false -> "never"
                null -> "unknown"
            }
        }
        val obj = schema as? JsonObject ?: return "unknown"
        val ref = (obj["\$ref"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (ref != null) {
            if (ref in context.resolving || context.expansions >= MAX_REF_EXPANSIONS) return "unknown"
            val target = resolveSchemaRef(ref, context.root) ?: return "unknown"
            context.expansions++
            context.resolving.add(ref)
            return try {
                toType(target, context)
            } finally {
                context.resolving.remove(ref)
            }
        }

        if ("const" in obj) {
            val constVal = obj["const"]
            return if (constVal == null || constVal is JsonNull) "null" else encodeJsonLiteral(constVal)
        }
        val enumArray = obj["enum"] as? JsonArray
        if (enumArray != null) {
            return joinUnion(enumArray.map { encodeJsonLiteral(it) })
        }

        val variants = (obj["anyOf"] as? JsonArray) ?: (obj["oneOf"] as? JsonArray)
        if (variants != null) {
            return joinUnion(variants.map { toType(it, context) })
        }
        val allOf = obj["allOf"] as? JsonArray
        if (allOf != null) {
            val parts = allOf.map { toType(it, context) }.filter { it != "unknown" }
            if (parts.isEmpty()) return "unknown"
            return parts.joinToString(" & ") { part -> if (part.contains(" | ")) "($part)" else part }
        }

        val typeElement = obj["type"]
        if (typeElement is JsonArray) {
            return joinUnion(
                typeElement.map { entry ->
                    val overridden = JsonObject(obj.toMutableMap().apply { put("type", entry) })
                    toType(overridden, context)
                },
            )
        }
        val type = (typeElement as? JsonPrimitive)?.takeIf { it.isString }?.content
        return when (type) {
            "string" -> "string"
            "number", "integer" -> "number"
            "boolean" -> "boolean"
            "null" -> "null"
            "array" -> arrayType(obj, context)
            "object" -> objectType(obj, context)
            null -> when {
                "properties" in obj || "additionalProperties" in obj || "required" in obj -> objectType(obj, context)
                "items" in obj || "prefixItems" in obj -> arrayType(obj, context)
                else -> "unknown"
            }
            else -> "unknown"
        }
    }

    private fun arrayType(schema: JsonObject, context: SchemaContext): String {
        val items = schema["items"]
        if (items != null && items !is JsonArray) {
            return "Array<${toType(items, context)}>"
        }
        val tuple = (schema["prefixItems"] as? JsonArray) ?: (items as? JsonArray)
        if (tuple != null && tuple.isNotEmpty()) {
            return "[${tuple.joinToString(", ") { toType(it, context) }}]"
        }
        return "unknown[]"
    }

    private fun objectType(schema: JsonObject, context: SchemaContext): String {
        val properties = schema["properties"] as? JsonObject ?: JsonObject(emptyMap())
        val required = (schema["required"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            ?.toSet()
            ?: emptySet()
        val names = properties.keys.sorted()
        val members = names.map { name ->
            val optional = if (name in required) "" else "?"
            "${propertyKey(name)}$optional: ${toType(properties[name], context)};"
        }.toMutableList()
        val additional = schema["additionalProperties"]
        val additionalBool = (additional as? JsonPrimitive)?.booleanOrNull
        if (additional != null && additionalBool != false) {
            val type = if (additionalBool == true) "unknown" else toType(additional, context)
            members.add("[key: string]: $type;")
        } else if (additional == null && names.isEmpty()) {
            members.add("[key: string]: unknown;")
        }
        if (members.isEmpty()) return "{}"

        val comments = names.map { name ->
            val prop = properties[name]
            val descLines = descriptionOf(prop)
                .split(LINE_TERMINATORS)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val tags = if (context.tags) constraintTags(prop) else ""
            if (tags.isNotEmpty()) descLines + tags else descLines
        }
        if (comments.all { it.isEmpty() }) {
            return "{ ${members.joinToString(" ")} }"
        }

        val lines = mutableListOf("{")
        for ((index, commentLines) in comments.withIndex()) {
            for (line in commentLines) lines.add("$INDENT// $line")
            lines.add("$INDENT${members[index].replace("\n", "\n$INDENT")}")
        }
        for (extra in members.drop(names.size)) {
            lines.add("$INDENT$extra")
        }
        lines.add("}")
        return lines.joinToString("\n")
    }

    private fun descriptionOf(property: JsonElement?): String {
        val obj = property as? JsonObject ?: return ""
        return (obj["description"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
    }

    private fun constraintTags(schema: JsonElement?): String {
        val property = schema as? JsonObject ?: return ""
        val variants = (property["anyOf"] as? JsonArray) ?: (property["oneOf"] as? JsonArray)
        val nonNull = variants?.filter { variant ->
            val obj = variant as? JsonObject
            (obj?.get("type") as? JsonPrimitive)?.takeIf { it.isString }?.content != "null"
        }.orEmpty()
        val branch = if (nonNull.size == 1) nonNull[0] as? JsonObject else null
        val branches = if (branch != null) listOf(property, branch) else listOf(property)

        val normalizedBranches = branches.map { raw ->
            val map = raw.toMutableMap()
            if ((raw["exclusiveMinimum"] as? JsonPrimitive)?.booleanOrNull == true) {
                map.remove("minimum")
                raw["minimum"]?.let { map["exclusiveMinimum"] = it }
            }
            if ((raw["exclusiveMaximum"] as? JsonPrimitive)?.booleanOrNull == true) {
                map.remove("maximum")
                raw["maximum"]?.let { map["exclusiveMaximum"] = it }
            }
            JsonObject(map)
        }

        val tags = mutableListOf<String>()
        val hasInteger = normalizedBranches.any { branchObj ->
            val t = branchObj["type"]
            (t as? JsonPrimitive)?.takeIf { it.isString }?.content == "integer" ||
                (t as? JsonArray)?.any { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content == "integer" } == true
        }
        if (hasInteger) tags.add("@integer")

        for (keyword in TAG_KEYWORDS) {
            val values = normalizedBranches.mapNotNull { it[keyword] as? JsonPrimitive }
            if (keyword in LOWER_BOUNDS || keyword in UPPER_BOUNDS) {
                val numbers = values.mapNotNull { if (!it.isString) it.doubleOrNull else null }
                if (numbers.isEmpty()) continue
                val chosen = if (keyword in LOWER_BOUNDS) {
                    numbers.reduce { a, b -> max(a, b) }
                } else {
                    numbers.reduce { a, b -> min(a, b) }
                }
                val formatted = if (chosen % 1.0 == 0.0 && chosen >= Long.MIN_VALUE && chosen <= Long.MAX_VALUE) {
                    chosen.toLong().toString()
                } else {
                    chosen.toString()
                }
                tags.add("@$keyword $formatted")
                continue
            }
            val seen = linkedSetOf<String>()
            for (value in values) {
                if (value.isString || value.doubleOrNull != null) {
                    seen.add(value.content)
                }
            }
            for (item in seen) {
                tags.add("@$keyword $item")
            }
        }
        if (normalizedBranches.any { (it["uniqueItems"] as? JsonPrimitive)?.booleanOrNull == true }) {
            tags.add("@uniqueItems")
        }
        val defaultVal = property["default"]
        if (defaultVal != null && defaultVal !is JsonNull) {
            tags.add("@default ${encodeJsonLiteral(defaultVal)}")
        }
        if ((property["deprecated"] as? JsonPrimitive)?.booleanOrNull == true) {
            tags.add("@deprecated")
        }
        return tags
            .filter { it.length <= MAX_TAG_CHARS }
            .joinToString(" ") { tag ->
                LINE_TERMINATORS.replace(tag) { match ->
                    val code = match.value[0].code
                    "\\u${code.toString(16).padStart(4, '0')}"
                }
            }
    }

    private fun decodeUriComponent(input: String): String? {
        if ('%' !in input) return input
        val bytes = ArrayList<Byte>(input.length)
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (c == '%') {
                if (i + 2 >= input.length) return null
                val hex = input.substring(i + 1, i + 3)
                val value = hex.toIntOrNull(16) ?: return null
                bytes.add(value.toByte())
                i += 3
            } else {
                val utf8 = c.toString().encodeToByteArray()
                for (b in utf8) bytes.add(b)
                i++
            }
        }
        return try {
            bytes.toByteArray().decodeToString(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            null
        }
    }
}
