package com.niki914.codemode.discovery

import com.niki914.codemode.toCodemodeIdentifier
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class DiscoveryAnswer(
    private val catalog: DiscoveryCatalog,
) {
    companion object {
        private const val FULL_SEARCH_HITS = 2
        private const val NAMESPACE_BUDGET = 6000
        private const val INSTRUCTIONS_CHARS = 400
        private const val HIT_DESCRIPTION_CHARS = 600
        private val WHITESPACE_RUN = Regex("\\s+")
        private val LINE_SPLIT = Regex("\\r?\\n")
        private val FIRST_SENTENCE = Regex("^(?:[^.\\n]|\\.(?=\\S))*\\.?")
    }

    private val blocks = mutableListOf<String>()
    private val headers = hashSetOf<String>()
    private val types = DiscoveryTypeWriter()

    fun line(text: String) {
        blocks.add(text)
    }

    fun namespace(name: String) {
        val namespaces = DiscoveryEngine.findNamespaces(catalog, name)
        if (namespaces.isEmpty()) line("// no namespace named \"$name\"")
        for (ns in namespaces) namespaceView(ns)
    }

    fun namespaceView(namespace: DiscoveryNamespace) {
        if (fitting(namespace, DetailLevel.FULL) || fitting(namespace, DetailLevel.SUMMARY)) return
        val tools = DiscoveryEngine.toolsOf(catalog, namespace)
        val header = header(namespace.name)
        val prefix = "${namespace.name}__"
        val names = tools.map { tool ->
            if (tool.name.startsWith(prefix)) tool.name.substring(prefix.length) else tool.name
        }
        val called = if (tools.all { it.name.startsWith(prefix) }) {
            ", called as tools.${toCodemodeIdentifier(prefix)}<name>(args)"
        } else {
            ""
        }
        val examples = names.take(2).joinToString(", ") { DeclarationsRenderer.encodeJsonString(it) }
        val parts = listOf(
            header,
            "// ${tools.size} tools$called. Signatures, several names at once: api($examples); " +
                "search: api({ query: \"what you want to do\", namespace: \"${namespace.name}\" }).",
            names.joinToString(", "),
        ).filter { it.isNotEmpty() }
        blocks.add(parts.joinToString("\n"))
    }

    fun tools(tools: List<DiscoveryTool>) {
        val rendered = tools.joinToString("\n") { tool ->
            listOf(header(tool.namespace), signature(tool, DetailLevel.FULL, types))
                .filter { it.isNotEmpty() }
                .joinToString("\n")
        }
        blocks.add(rendered)
    }

    fun search(query: String, namespace: String?, limit: Int) {
        val within = namespace?.let { DiscoveryEngine.findNamespaces(catalog, it) }
        if (within != null && within.isNotEmpty()) {
            val probe = DiscoveryAnswer(catalog)
            if (within.all { probe.fitting(it, DetailLevel.FULL) }) {
                for (candidate in within) fitting(candidate, DetailLevel.FULL)
                return
            }
        }
        val where = if (namespace == null) "" else " in $namespace"
        val found = if ((within != null && within.isEmpty()) || query.isEmpty()) {
            emptyList()
        } else {
            DiscoveryEngine.searchCatalog(catalog, query, limit, within)
        }
        if (found.isEmpty()) {
            line(
                if (within != null && within.isEmpty()) {
                    "// no namespace named \"$namespace\""
                } else {
                    "// nothing matches \"$query\"$where"
                },
            )
            return
        }
        val lines = mutableListOf("// best matches for \"$query\"$where")
        for ((index, tool) in found.withIndex()) {
            val hdr = if (index < FULL_SEARCH_HITS) header(tool.namespace) else ""
            if (hdr.isNotEmpty()) lines.add(hdr)
            lines.add(
                if (index < FULL_SEARCH_HITS) signature(tool, DetailLevel.HIT, types) else brief(tool),
            )
        }
        if (found.size > FULL_SEARCH_HITS) lines.add("// full signatures: api(\"<name>\")")
        blocks.add(lines.joinToString("\n"))
    }

    fun text(): String {
        return (types.declarations() + blocks).joinToString("\n\n")
    }

    private fun fitting(namespace: DiscoveryNamespace, detail: DetailLevel): Boolean {
        val forkedTypes = types.fork()
        val alreadyShown = namespace.name in headers
        val toolLines = DiscoveryEngine.toolsOf(catalog, namespace).map { signature(it, detail, forkedTypes) }
        val parts = (listOf(header(namespace.name)) + toolLines).filter { it.isNotEmpty() }
        val text = parts.joinToString("\n")
        if (text.length > NAMESPACE_BUDGET) {
            if (!alreadyShown) headers.remove(namespace.name)
            return false
        }
        types.adopt(forkedTypes)
        blocks.add(text)
        return true
    }

    private fun header(name: String?): String {
        if (name == null || !headers.add(name)) return ""
        val instructions = catalog.namespaces.firstOrNull { it.name == name }?.instructions
        val text = instructions?.replace(WHITESPACE_RUN, " ")?.trim().orEmpty()
        if (text.isEmpty()) return "// $name"
        if (text.length > INSTRUCTIONS_CHARS) return "// $name (instructions: describeNamespace(\"$name\"))"
        return "// $name\n// ${comment(text)}"
    }

    private fun signature(tool: DiscoveryTool, detail: DetailLevel, types: DiscoveryTypeWriter): String {
        val description = tool.description?.trim().orEmpty()
        val first = firstSentence(description)
        val whole = detail == DetailLevel.FULL ||
            (detail == DetailLevel.HIT && description.length <= HIT_DESCRIPTION_CHARS)
        val descLines = if (whole) {
            description.split(LINE_SPLIT)
        } else {
            listOf(if (first.length < description.length) "$first …" else first)
        }
        val typeDetail = if (detail == DetailLevel.FULL) "full" else "summary"
        val input = types.render(tool.inputSchema, typeDetail, "input")
        val output = types.render(tool.outputSchema, typeDetail, "output")
        val commentLines = descLines.filter { it.isNotBlank() }.map { "// ${comment(it)}" }
        return (commentLines + "tools.${toCodemodeIdentifier(tool.name)}(args: $input): Promise<$output>;")
            .joinToString("\n")
    }

    private fun brief(tool: DiscoveryTool): String {
        val schema = tool.inputSchema as? JsonObject
        val required = (schema?.get("required") as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            ?.toSet()
            ?: emptySet()
        val props = (schema?.get("properties") as? JsonObject)?.keys ?: emptySet()
        val params = props.map { name -> if (name in required) name else "$name?" }
        return "${toCodemodeIdentifier(tool.name)}(${params.joinToString(", ")}) — ${firstSentence(tool.description?.trim().orEmpty())}"
    }

    private fun firstSentence(text: String): String {
        val match = FIRST_SENTENCE.find(text)?.value ?: text
        return match.trim()
    }

    private fun comment(text: String): String {
        return text.replace("*/", "*\\/")
    }
}
