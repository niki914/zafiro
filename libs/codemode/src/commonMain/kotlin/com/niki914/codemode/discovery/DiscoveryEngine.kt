package com.niki914.codemode.discovery

import com.niki914.codemode.CodeModeTool
import com.niki914.codemode.toCodemodeIdentifier
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlin.math.ceil
import kotlin.math.max

object DiscoveryEngine {
    const val CODEMODE_DESCRIPTION =
        "Run JavaScript in a sandbox: the input is the raw body of an async function (not JSON, no code fence). " +
            "Tools are `await tools.<name>(args)`: the tools you are offered, and the tools and namespaces in the `codemode` section. " +
            "Calls resolve to JSON values, or text for tools without an output type, and reject on failure, unless a tool with an output type resolves with a value reporting it (check its fields). " +
            "Only what you `return` or `text()` comes back, so filter, join and count inside the script.\n" +
            "Before first use, `return await api(...)` shows APIs: a namespace (signatures, or its tool names when it is large), tools by name (with their whole documentation), or `{ query: \"what you want to do\", namespace? }` to search. " +
            "Ask for everything you need in one call; \"…\" marks text cut short.\n" +
            "Also: `console.log()`, `image(dataUrlOrImageBlock)`, `exit()`, `store(key, value)`/`load(key)` across calls, an optional first line `// @options: {\"max_output_tokens\": 10000, \"timeout_ms\": 60000}`."

    private const val CHARS_PER_TOKEN = 4
    private const val NAMESPACE_LINES_CHARS = 4096
    private const val DEFAULT_SEARCH_LIMIT = 8
    private const val MAX_NAME_MATCHES = 5
    private const val API_SEARCH_LIMIT = 6

    private val DOT_OR_SLASH = Regex("[./]")
    private val LEADING_MCP_PREFIX = Regex("^mcp__")
    private val WHITESPACE_RUN = Regex("\\s+")

    private data class SectionEntry(
        val name: String,
        val text: String,
        val cost: Int,
    )

    fun discover(
        catalog: DiscoveryCatalog,
        global: DiscoveryGlobal,
        args: List<JsonElement?>,
    ): JsonElement? {
        return when (global) {
            DiscoveryGlobal.API -> JsonPrimitive(answerApi(catalog, flattenArgs(args)))
            DiscoveryGlobal.SEARCH_TOOLS -> searchTools(catalog, args)
            DiscoveryGlobal.DESCRIBE_TOOL -> describeTool(catalog, args.firstOrNull())?.let { JsonPrimitive(it) }
            DiscoveryGlobal.DESCRIBE_NAMESPACE -> describeNamespace(catalog, args.firstOrNull())
        }
    }

    fun asDiscoveryGlobals(catalog: DiscoveryCatalog): List<CodeModeTool> {
        return DiscoveryGlobal.entries.map { global ->
            CodeModeTool(
                name = global.jsName,
                spread = true,
                execute = { args, _ ->
                    val argList = (args as? JsonArray)?.toList() ?: emptyList()
                    discover(catalog, global, argList)
                },
            )
        }
    }

    fun codemodeSection(
        catalog: DiscoveryCatalog,
        budget: Int,
        inline: Set<String> = emptySet(),
    ): String? {
        if (catalog.tools.isEmpty() && catalog.namespaces.isEmpty()) return null
        val namespaces = catalog.namespaces.sortedBy { it.name }
        val ungrouped = mutableListOf<SectionEntry>()
        val groups = namespaces.associate { it.name to mutableListOf<SectionEntry>() }
        for (tool in catalog.tools) {
            val id = toCodemodeIdentifier(tool.name)
            val heading = if (id == tool.name) "### `$id`" else "### `$id` (`${tool.name}`)"
            val sample = DeclarationsRenderer.renderToolSample(
                name = tool.name,
                description = tool.description,
                inputSchema = tool.inputSchema,
                outputSchema = tool.outputSchema,
            ).trim()
            val text = "$heading\n$sample"
            val entry = SectionEntry(
                name = tool.name,
                text = text,
                cost = (text.length + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN,
            )
            val targetGroup = tool.namespace?.let { groups[it] } ?: ungrouped
            targetGroup.add(entry)
        }

        val budgeted = (listOf(ungrouped) + groups.values).map { entries ->
            entries.filter { it.name !in inline }
        }
        val shown = selectDeclarations(budgeted, budget) + inline

        fun renderDeclarations(entries: List<SectionEntry>): List<String> {
            return entries.filter { it.name in shown }.map { "\n${it.text}\n" }
        }

        val lines = renderDeclarations(ungrouped).toMutableList()
        val unlisted = ungrouped.filter { it.name !in shown }
        if (unlisted.isNotEmpty()) {
            lines.add("Tools scripts can call: ${unlisted.joinToString(", ") { toCodemodeIdentifier(it.name) }}")
        }
        if (namespaces.isNotEmpty()) {
            lines.add(
                "Namespaces of tools scripts can call; a namespace is not a tool, api(\"<namespace>\") shows its tools:",
            )
        }
        val namesChars = namespaces.sumOf { it.name.length + 3 }
        val perLine = (NAMESPACE_LINES_CHARS - namesChars) / max(namespaces.size, 1) - 2
        for (namespace in namespaces) {
            val whole = namespace.description?.trim()?.replace(WHITESPACE_RUN, " ").orEmpty()
            val summary = when {
                whole.length <= perLine -> whole
                perLine > 1 -> "${whole.substring(0, perLine - 1).trimEnd()}…"
                else -> ""
            }
            val nsLine = if (summary.isNotEmpty()) "- ${namespace.name}: $summary" else "- ${namespace.name}"
            lines.add(nsLine)
            lines.addAll(renderDeclarations(groups.getValue(namespace.name)))
        }
        return lines.joinToString("\n")
    }

    fun offeredToolsLine(tools: List<DiscoveryTool>): String? {
        val callsByShape = linkedMapOf<String, MutableList<String>>()
        for (tool in tools) {
            val shape = DeclarationsRenderer.describeToolOutput(tool.name, tool.outputSchema) ?: continue
            val calls = callsByShape.getOrPut(shape) { mutableListOf() }
            calls.add("`tools.${toCodemodeIdentifier(tool.name)}()`")
        }
        if (callsByShape.isEmpty()) return null
        val entries = callsByShape.entries.joinToString("; ") { (shape, calls) ->
            "${calls.joinToString(", ")} to $shape"
        }
        return "In scripts, the tools you are offered resolve to text, except: $entries."
    }

    fun searchCatalog(
        catalog: DiscoveryCatalog,
        query: String,
        limit: Int,
        within: List<DiscoveryNamespace>? = null,
    ): List<DiscoveryTool> {
        val namespaces = catalog.namespaces.associateBy { it.name }
        val pool = if (within == null) {
            catalog.tools
        } else {
            val allowed = within.map { it.name }.toSet()
            catalog.tools.filter { it.namespace in allowed }
        }
        val documents = pool.map { tool ->
            val ns = if (within == null && tool.namespace != null) namespaces[tool.namespace] else null
            val nsText = ns?.let {
                listOf(it.name, it.description.orEmpty(), it.instructions.orEmpty()).joinToString(" ")
            }
            SearchDocument(
                name = tool.name,
                text = Bm25Ranker.toolSearchText(tool.description, tool.inputSchema),
                namespaceText = nsText,
            )
        }
        val rankedNames = Bm25Ranker.rankDocuments(query, documents, limit)
        val byName = pool.associateBy { it.name }
        return rankedNames.mapNotNull { byName[it] }
    }

    internal fun toolsOf(catalog: DiscoveryCatalog, namespace: DiscoveryNamespace): List<DiscoveryTool> {
        return catalog.tools.filter { it.namespace == namespace.name }
    }

    internal fun findNamespaces(catalog: DiscoveryCatalog, name: String): List<DiscoveryNamespace> {
        val wanted = looseName(name)
        return catalog.namespaces.filter { ns ->
            (listOf(ns.name) + ns.aliases).any { alias -> looseName(alias) == wanted }
        }
    }

    private fun flattenArgs(args: List<JsonElement?>): List<JsonElement?> {
        val flattened = mutableListOf<JsonElement?>()
        for (arg in args) {
            if (arg is JsonArray) flattened.addAll(arg) else flattened.add(arg)
        }
        return flattened
    }

    private fun selectDeclarations(groups: List<List<SectionEntry>>, budget: Int): Set<String> {
        val queues = groups.map { entries -> entries.sortedBy { it.cost }.toMutableList() }
        val shown = linkedSetOf<String>()
        var remaining = budget
        var active = queues.filter { it.isNotEmpty() }
        while (active.isNotEmpty()) {
            val nextActive = mutableListOf<MutableList<SectionEntry>>()
            for (queue in active) {
                val next = queue.first()
                if (next.cost > remaining) continue
                remaining -= next.cost
                shown.add(next.name)
                queue.removeAt(0)
                if (queue.isNotEmpty()) nextActive.add(queue)
            }
            active = nextActive
        }
        return shown
    }

    private fun searchTools(catalog: DiscoveryCatalog, args: List<JsonElement?>): JsonArray {
        val queryEl = args.getOrNull(0)
        val query = (queryEl as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw IllegalArgumentException("searchTools() expects a query string")
        val options = args.getOrNull(1) as? JsonObject
        val limitEl = options?.get("limit")
        val limit = if (limitEl == null || limitEl is JsonNull) {
            DEFAULT_SEARCH_LIMIT
        } else {
            val num = (limitEl as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
            if (num == null || num % 1.0 != 0.0 || num <= 0.0) {
                throw IllegalArgumentException("searchTools() limit must be a positive integer")
            }
            num.toInt()
        }
        val nsEl = options?.get("namespace")
        val namespace = when {
            nsEl == null || nsEl is JsonNull -> null
            nsEl is JsonPrimitive && nsEl.isString -> nsEl.content
            else -> throw IllegalArgumentException("searchTools() namespace must be a string")
        }
        val within = namespace?.takeIf { it.isNotEmpty() }?.let { findNamespaces(catalog, it) }
        val results = searchCatalog(catalog, query, limit, within)
        return JsonArray(
            results.map { tool ->
                buildJsonObject {
                    put("name", toCodemodeIdentifier(tool.name))
                    put(
                        "description",
                        DeclarationsRenderer.renderToolSample(
                            name = tool.name,
                            description = tool.description,
                            inputSchema = tool.inputSchema,
                            outputSchema = tool.outputSchema,
                        ),
                    )
                }
            },
        )
    }

    private fun describeTool(catalog: DiscoveryCatalog, arg: JsonElement?): String? {
        val name = (arg as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw IllegalArgumentException("describeTool() expects a tool name")
        val tool = catalog.tools.firstOrNull { candidate ->
            candidate.name == name || toCodemodeIdentifier(candidate.name) == name
        } ?: return null
        return DeclarationsRenderer.renderToolSample(
            name = tool.name,
            description = tool.description,
            inputSchema = tool.inputSchema,
            outputSchema = tool.outputSchema,
        )
    }

    private fun describeNamespace(catalog: DiscoveryCatalog, arg: JsonElement?): JsonObject? {
        val name = (arg as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw IllegalArgumentException("describeNamespace() expects a namespace name")
        val id = toCodemodeIdentifier(name)
        val namespace = catalog.namespaces.firstOrNull { candidate ->
            (listOf(candidate.name) + candidate.aliases).any { alias ->
                alias == name || toCodemodeIdentifier(alias) == id
            }
        } ?: return null
        val tools = toolsOf(catalog, namespace).map { JsonPrimitive(toCodemodeIdentifier(it.name)) }
        return buildJsonObject {
            put("name", namespace.name)
            namespace.description?.takeIf { it.isNotEmpty() }?.let { put("description", it) }
            namespace.instructions?.takeIf { it.isNotEmpty() }?.let { put("instructions", it) }
            put("tools", JsonArray(tools))
        }
    }

    private fun looseName(name: String): String {
        return toCodemodeIdentifier(name.trim().replace(DOT_OR_SLASH, "__"))
            .lowercase()
            .replace(LEADING_MCP_PREFIX, "")
    }

    private fun findTools(catalog: DiscoveryCatalog, name: String): List<DiscoveryTool> {
        val wanted = looseName(name)
        val named = catalog.tools.filter { looseName(it.name) == wanted }
        if (named.isNotEmpty()) return named
        val prefixed = catalog.tools.filter { tool ->
            tool.namespace != null && wanted == "${looseName(tool.namespace)}__${looseName(tool.name)}"
        }
        if (prefixed.isNotEmpty()) return prefixed
        return catalog.tools.filter { looseName(it.name).endsWith("__$wanted") }.take(MAX_NAME_MATCHES)
    }

    private fun answerApi(catalog: DiscoveryCatalog, args: List<JsonElement?>): String {
        if (args.isEmpty()) {
            return codemodeSection(catalog, budget = 0) ?: "// No tools or namespaces available."
        }
        val answer = DiscoveryAnswer(catalog)
        for (arg in args) {
            if (arg is JsonObject) {
                val query = (arg["query"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
                val namespace = (arg["namespace"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val rawLimit = (arg["limit"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
                val limit = if (rawLimit != null && rawLimit > 0.0) ceil(rawLimit).toInt() else API_SEARCH_LIMIT
                when {
                    query.isNotEmpty() -> answer.search(query, namespace, limit)
                    namespace != null -> answer.namespace(namespace)
                    else -> answer.line(
                        "// api() takes tool and namespace names, { query, namespace?, limit? } and { namespace }",
                    )
                }
                continue
            }
            val name = when (arg) {
                is JsonPrimitive -> arg.content
                null, is JsonNull -> "undefined"
                else -> arg.toString()
            }
            val namespaces = findNamespaces(catalog, name)
            if (namespaces.isNotEmpty()) {
                for (ns in namespaces) answer.namespaceView(ns)
                continue
            }
            val tools = findTools(catalog, name)
            if (tools.isNotEmpty()) {
                answer.tools(tools)
            } else {
                answer.line("// no namespace or tool named \"$name\"; searching instead")
                answer.search(name, null, API_SEARCH_LIMIT)
            }
        }
        return answer.text()
    }
}
