package com.niki914.codemode.discovery

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

internal enum class NoteMode {
    WHOLE,
    SHORT,
    NONE,
}

internal enum class DetailLevel {
    SUMMARY,
    HIT,
    FULL,
}

internal class DiscoveryTypeWriter(
    private val named: LinkedHashMap<String, NamedEntry> = linkedMapOf(),
) {
    companion object {
        private const val NOTE_CHARS = 120
        private const val OUTLINE_DEPTH = 2
        private const val MAX_REF_EXPANSIONS = 32
        private val IDENTIFIER_REGEX = Regex("^[A-Za-z_$][A-Za-z0-9_$]*$")
        private val WHITESPACE_RUN = Regex("\\s+")
    }

    internal data class NamedEntry(
        val schema: JsonObject,
        val notes: NoteMode,
        val text: String,
    )

    private data class RenderContext(
        val root: JsonElement,
        val resolving: MutableSet<String> = hashSetOf(),
        var expansions: Int = 0,
        val notes: NoteMode,
        val depthLimit: Int,
    )

    fun fork(): DiscoveryTypeWriter {
        return DiscoveryTypeWriter(LinkedHashMap(named))
    }

    fun adopt(other: DiscoveryTypeWriter) {
        named.clear()
        named.putAll(other.named)
    }

    fun declarations(): List<String> {
        return named.entries.map { (name, entry) -> "type $name = ${entry.text};" }
    }

    fun render(schema: JsonElement?, detail: String, role: String): String {
        if (schema == null) return "unknown"
        val notes = when (role) {
            "input" -> if (detail == "full") NoteMode.WHOLE else NoteMode.SHORT
            else -> if (detail == "full") NoteMode.WHOLE else NoteMode.NONE
        }
        val depthLimit = if (role == "output" && detail == "summary") OUTLINE_DEPTH else Int.MAX_VALUE
        val context = RenderContext(root = schema, notes = notes, depthLimit = depthLimit)
        return type(schema, 0, context)
    }

    private fun type(schema: JsonElement?, depth: Int, context: RenderContext): String {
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
        if (ref != null) return reference(ref, depth, context)
        if ("const" in obj) {
            val constVal = obj["const"]
            return if (constVal == null || constVal is JsonNull) "null" else DeclarationsRenderer.encodeJsonLiteral(constVal)
        }
        val enumArray = obj["enum"] as? JsonArray
        if (enumArray != null) {
            return joinUnion(enumArray.map { DeclarationsRenderer.encodeJsonLiteral(it) })
        }
        val variants = (obj["anyOf"] as? JsonArray) ?: (obj["oneOf"] as? JsonArray)
        if (variants != null) {
            return joinUnion(variants.map { type(it, depth, context) })
        }
        val allOf = obj["allOf"] as? JsonArray
        if (allOf != null) {
            val parts = allOf.map { type(it, depth, context) }.filter { it != "unknown" }
            if (parts.isEmpty()) return "unknown"
            return parts.joinToString(" & ") { part -> if (part.contains(" | ")) "($part)" else part }
        }
        val typeElement = obj["type"]
        if (typeElement is JsonArray) {
            return joinUnion(
                typeElement.map { entry ->
                    val overridden = JsonObject(obj.toMutableMap().apply { put("type", entry) })
                    type(overridden, depth, context)
                },
            )
        }
        val typeName = (typeElement as? JsonPrimitive)?.takeIf { it.isString }?.content
        return when (typeName) {
            "string" -> "string"
            "number", "integer" -> "number"
            "boolean" -> "boolean"
            "null" -> "null"
            "array" -> {
                val items = obj["items"]
                val item = type(if (items is JsonArray) null else items, depth, context)
                if (isCompound(item)) "($item)[]" else "${item}[]"
            }
            "object" -> objectType(obj, depth, context)
            null -> when {
                obj["properties"] is JsonObject || "additionalProperties" in obj -> objectType(obj, depth, context)
                "items" in obj -> {
                    val overridden = JsonObject(obj.toMutableMap().apply { put("type", JsonPrimitive("array")) })
                    type(overridden, depth, context)
                }
                else -> "unknown"
            }
            else -> "unknown"
        }
    }

    private fun reference(ref: String, depth: Int, context: RenderContext): String {
        if (ref in context.resolving || context.expansions >= MAX_REF_EXPANSIONS) return "unknown"
        val target = DeclarationsRenderer.resolveSchemaRef(ref, context.root) ?: return "unknown"
        context.expansions++
        context.resolving.add(ref)
        return try {
            type(target, depth, context)
        } finally {
            context.resolving.remove(ref)
        }
    }

    private fun objectType(schema: JsonObject, depth: Int, context: RenderContext): String {
        val properties = (schema["properties"] as? JsonObject)?.entries?.toList().orEmpty()
        if (properties.isEmpty()) {
            val additional = schema["additionalProperties"]
            if (additional is JsonObject) return "Record<string, ${type(additional, depth + 1, context)}>"
            val additionalBool = (additional as? JsonPrimitive)?.booleanOrNull
            return if (schema["properties"] is JsonObject && additionalBool != true) "{}" else "object"
        }
        if (depth >= context.depthLimit) return "{…}"
        val rawTitle = (schema["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val title = if (depth > 0 && context.depthLimit == Int.MAX_VALUE && rawTitle != null && IDENTIFIER_REGEX.matches(rawTitle)) {
            rawTitle
        } else {
            null
        }
        val declared = if (title == null) null else named[title]
        // WHY: compare structural schema equality and note mode so a summary never shadows a full view.
        if (declared != null && declared.schema == schema && declared.notes == context.notes) {
            return title!!
        }
        val required = (schema["required"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            ?.toSet()
            ?: emptySet()
        val members = properties.map { (name, property) ->
            val key = if (IDENTIFIER_REGEX.matches(name)) name else DeclarationsRenderer.encodeJsonString(name)
            val optional = if (name in required) "" else "?"
            "$key$optional: ${type(property, depth + 1, context)}${note(property, context)}"
        }
        val text = "{ ${members.joinToString("; ")} }"
        if (title == null || declared != null) return text
        named[title] = NamedEntry(schema = schema, notes = context.notes, text = text)
        return title
    }

    private fun note(property: JsonElement?, context: RenderContext): String {
        if (context.notes == NoteMode.NONE) return ""
        val obj = property as? JsonObject ?: return ""
        val raw = (obj["description"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return ""
        var text = raw.replace(WHITESPACE_RUN, " ").trim().removeSuffix(".")
        if (text.isEmpty()) return ""
        if (context.notes == NoteMode.SHORT && text.length > NOTE_CHARS) {
            text = "${text.substring(0, NOTE_CHARS - 1).trimEnd()}…"
        }
        return " /* ${text.replace("*/", "*\\/")} */"
    }

    private fun isCompound(type: String): Boolean {
        var depth = 0
        var index = 0
        while (index < type.length) {
            val ch = type[index]
            if (ch == '"') {
                index++
                while (index < type.length && type[index] != '"') {
                    if (type[index] == '\\') index++
                    index++
                }
            } else if (ch in "{([<") {
                depth++
            } else if (ch in "})]>") {
                depth--
            } else if (depth == 0 && (ch == '|' || ch == '&')) {
                return true
            }
            index++
        }
        return false
    }

    private fun joinUnion(types: List<String>): String {
        val unique = types.distinct()
        if ("unknown" in unique) return "unknown"
        return if (unique.isEmpty()) "never" else unique.joinToString(" | ")
    }
}
