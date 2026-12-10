package com.niki914.codemode.discovery

import com.niki914.codemode.internal.platformNormalizeNfc
import com.niki914.codemode.internal.platformSegmentWords
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.ln

data class SearchDocument(
    val name: String,
    val text: String,
    val namespaceText: String? = null,
)

object Bm25Ranker {
    private const val K1 = 1.2
    private const val B = 0.75
    private const val NAME_WEIGHT = 3.0
    private const val NAMESPACE_WEIGHT = 0.5

    private val CAMEL_LOWER_TO_UPPER = Regex("([a-z0-9])([A-Z])")
    private val CAMEL_ACRONYM = Regex("([A-Z]+)([A-Z][a-z])")
    private val NON_WORD_REGEX = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val PLAIN_ASCII_WORDS = Regex("^[a-z0-9 ]*$")
    private val ASCII_ALNUM = Regex("^[a-z0-9]+$")
    private val STEM_ES_SUFFIX = Regex("(ches|shes|sses|xes|zes)$")
    private val INVALID_NAME_CHARS = Regex("[^a-z0-9_$]")

    private val STOP_WORDS = setOf(
        "a", "an", "and", "are", "as", "at", "be", "by", "for", "from",
        "in", "is", "it", "of", "on", "or", "that", "the", "this", "to", "with",
    )

    private data class IndexedDocument(
        val name: String,
        val nameTerms: Set<String>,
        val localNameTerms: List<String>,
        val textCounts: Map<String, Int>,
        val textLength: Int,
        val namespaceTerms: Set<String>,
    )

    private data class ScoredMatch(
        val name: String,
        val score: Double,
        val covered: Int,
        val exact: Boolean,
    )

    fun rankDocuments(
        query: String,
        documents: List<SearchDocument>,
        limit: Int,
    ): List<String> {
        val queryTerms = tokenize(query).toSet()
        if (queryTerms.isEmpty() || documents.isEmpty() || limit <= 0) return emptyList()

        val indexed = documents.map(::indexDocument)
        val totalLength = indexed.sumOf { it.textLength }
        val avgLength = if (totalLength == 0) 1.0 else totalLength.toDouble() / indexed.size

        val idf = queryTerms.associateWith { term ->
            val frequency = indexed.count { doc ->
                term in doc.nameTerms || term in doc.textCounts || term in doc.namespaceTerms
            }
            ln(1.0 + (indexed.size - frequency + 0.5) / (frequency + 0.5))
        }
        val fullNameBonus = idf.values.sum()
        val exactQuery = normalizeName(query)

        val matches = mutableListOf<ScoredMatch>()
        for (doc in indexed) {
            val norm = K1 * (1.0 - B + (B * doc.textLength) / avgLength)
            var score = 0.0
            var covered = 0
            for (term in queryTerms) {
                val count = doc.textCounts[term] ?: 0
                val weight = (if (term in doc.nameTerms) NAME_WEIGHT else 0.0) +
                    (if (term in doc.namespaceTerms) NAMESPACE_WEIGHT else 0.0) +
                    (count * (K1 + 1.0)) / (count + norm)
                if (weight > 0.0) covered++
                score += (idf[term] ?: 0.0) * weight
            }
            if (score == 0.0) continue
            if (doc.localNameTerms.isNotEmpty() && doc.localNameTerms.all { it in queryTerms }) {
                score += fullNameBonus
            }
            matches.add(
                ScoredMatch(
                    name = doc.name,
                    score = score,
                    covered = covered,
                    exact = isExactNameQuery(exactQuery, doc.name),
                ),
            )
        }

        return matches
            .sortedWith(
                compareByDescending<ScoredMatch> { it.exact }
                    .thenByDescending { it.covered }
                    .thenByDescending { it.score },
            )
            .take(limit)
            .map { it.name }
    }

    fun tokenize(text: String): List<String> {
        val normalized = platformNormalizeNfc(text)
            .replace(CAMEL_LOWER_TO_UPPER, "$1 $2")
            .replace(CAMEL_ACRONYM, "$1 $2")
            .lowercase()
            .replace(NON_WORD_REGEX, " ")

        val words = if (PLAIN_ASCII_WORDS.matches(normalized)) {
            normalized.split(' ')
        } else {
            platformSegmentWords(normalized)
        }

        return words
            .asSequence()
            .filter { it.isNotEmpty() && it !in STOP_WORDS }
            .map { word -> if (ASCII_ALNUM.matches(word)) stem(word) else word }
            .toList()
    }

    fun toolSearchText(description: String?, inputSchema: JsonElement?): String {
        val parts = mutableListOf<String>()
        if (!description.isNullOrBlank()) parts.add(description)
        if (inputSchema != null) {
            val seen = hashSetOf<JsonObject>()
            (inputSchema as? JsonObject)?.let { seen.add(it) }
            collectSchemaText(inputSchema, inputSchema, parts, seen)
        }
        return parts.filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun collectSchemaText(
        schema: JsonElement?,
        root: JsonElement,
        parts: MutableList<String>,
        seen: MutableSet<JsonObject>,
    ) {
        val obj = schema as? JsonObject ?: return
        val ref = (obj["\$ref"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (ref != null) {
            val target = DeclarationsRenderer.resolveSchemaRef(ref, root) as? JsonObject
            if (target != null && seen.add(target)) {
                collectSchemaText(target, root, parts, seen)
            }
        }
        (obj["description"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { parts.add(it) }
        val properties = obj["properties"] as? JsonObject
        if (properties != null) {
            for ((name, property) in properties) {
                parts.add(name)
                collectSchemaText(property, root, parts, seen)
            }
        }
        collectSchemaText(obj["items"], root, parts, seen)
        for (key in listOf("anyOf", "oneOf", "allOf")) {
            val variants = obj[key] as? JsonArray ?: continue
            for (variant in variants) {
                collectSchemaText(variant, root, parts, seen)
            }
        }
    }

    private fun indexDocument(document: SearchDocument): IndexedDocument {
        val textCounts = hashMapOf<String, Int>()
        for (term in tokenize(document.text)) {
            textCounts[term] = (textCounts[term] ?: 0) + 1
        }
        val segments = document.name.split("__")
        return IndexedDocument(
            name = document.name,
            nameTerms = tokenize(document.name).toSet(),
            localNameTerms = tokenize(segments.last()).distinct(),
            textCounts = textCounts,
            textLength = textCounts.values.sum(),
            namespaceTerms = tokenize(document.namespaceText.orEmpty()).toSet(),
        )
    }

    private fun stem(term: String): String {
        if (term.length > 4 && term.endsWith("ies")) return "${term.dropLast(3)}y"
        if (term.length > 4 && STEM_ES_SUFFIX.containsMatchIn(term)) return term.dropLast(2)
        if (term.length > 3 && term.endsWith('s') && !term.endsWith("ss")) return term.dropLast(1)
        return term
    }

    private fun normalizeName(name: String): String {
        return name.trim().lowercase().replace(INVALID_NAME_CHARS, "_")
    }

    private fun isExactNameQuery(query: String, name: String): Boolean {
        val normalized = normalizeName(name)
        return normalized == query || normalized.endsWith("__$query")
    }
}
