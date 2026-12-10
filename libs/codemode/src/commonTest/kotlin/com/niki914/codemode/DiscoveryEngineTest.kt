// WHY: 保护：渐进式 API 发现（api()/searchTools/describeTool）、JSON Schema→TS 签名渲染与 BM25 排序
package com.niki914.codemode

import com.niki914.codemode.discovery.Bm25Ranker
import com.niki914.codemode.discovery.DeclarationsRenderer
import com.niki914.codemode.discovery.DiscoveryCatalog
import com.niki914.codemode.discovery.DiscoveryEngine
import com.niki914.codemode.discovery.DiscoveryGlobal
import com.niki914.codemode.discovery.DiscoveryNamespace
import com.niki914.codemode.discovery.DiscoveryTool
import com.niki914.codemode.discovery.SearchDocument
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DiscoveryEngineTest {
    @Test
    fun rendersSchemasWithLocalRefsConstraintsAndCycles() {
        val schema = buildJsonObject {
            put("type", "object")
            put("required", buildJsonArray { add(JsonPrimitive("count")) })
            put(
                "properties",
                buildJsonObject {
                    put(
                        "count",
                        buildJsonObject {
                            put("type", "integer")
                            put("minimum", 1)
                            put("default", 10)
                            put("description", "Page size")
                        },
                    )
                    put("range", buildJsonObject { put("\$ref", "#/\$defs/date~1range") })
                    put("node", buildJsonObject { put("\$ref", "#/\$defs/node") })
                },
            )
            put(
                "\$defs",
                buildJsonObject {
                    put(
                        "date/range",
                        buildJsonObject {
                            put("type", "object")
                            put("properties", buildJsonObject { put("from", buildJsonObject { put("type", "string") }) })
                        },
                    )
                    put(
                        "node",
                        buildJsonObject {
                            put("type", "object")
                            put("properties", buildJsonObject { put("next", buildJsonObject { put("\$ref", "#/\$defs/node") }) })
                        },
                    )
                },
            )
        }
        val rendered = DeclarationsRenderer.schemaToType(schema)
            assertTrue(rendered.contains("// @integer @minimum 1 @default 10"), "Rendered was:\n$rendered")
        assertTrue(rendered.contains("range?: { from?: string; };"), "Rendered was:\n$rendered")
        assertTrue(rendered.contains("node?: { next?: unknown; };"), "Rendered was:\n$rendered")

        assertEquals("unknown", DeclarationsRenderer.schemaToType(schema, maxChars = 10))
    }

    @Test
    fun apiDiscoveryHandlesEmptySmallLargeAndFuzzyLookups() {
        val largeTools = (0 until 200).map { index ->
            DiscoveryTool(
                name = "big__tool_$index",
                namespace = "big",
                description = "Tool $index performs an operation with a moderately long description for budget testing.",
                inputSchema = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject { put("id", buildJsonObject { put("type", "string") }) })
                },
            )
        }
        val catalog = DiscoveryCatalog(
            namespaces = listOf(
                DiscoveryNamespace(name = "mcp__github", description = "GitHub"),
                DiscoveryNamespace(name = "billing", description = "Invoices", aliases = listOf("money")),
                DiscoveryNamespace(name = "big", description = "Large namespace"),
            ),
            tools = listOf(
                DiscoveryTool(
                    name = "mcp__github__get_release",
                    namespace = "mcp__github",
                    description = "Get latest release.",
                ),
                DiscoveryTool(
                    name = "list_invoices",
                    namespace = "billing",
                    description = "List invoices of an account.",
                ),
                DiscoveryTool(name = "notes__list", namespace = "notes", description = "Notes list."),
                DiscoveryTool(name = "list", description = "Bare list."),
            ) + largeTools,
        )

        val overview = (DiscoveryEngine.discover(catalog, DiscoveryGlobal.API, emptyList()) as JsonPrimitive).content
        assertTrue(overview.contains("- mcp__github: GitHub"))
        assertTrue(overview.contains("- billing: Invoices"))

        val aliasRes = (DiscoveryEngine.discover(catalog, DiscoveryGlobal.API, listOf(JsonPrimitive("money"))) as JsonPrimitive).content
        assertTrue(aliasRes.contains("tools.list_invoices("))

        val bigRes = (DiscoveryEngine.discover(catalog, DiscoveryGlobal.API, listOf(JsonPrimitive("big"))) as JsonPrimitive).content
        assertTrue(bigRes.contains("200 tools, called as tools.big__<name>(args)"))
        assertTrue(bigRes.contains("tool_0, tool_1"))

        val disambiguated = (DiscoveryEngine.discover(catalog, DiscoveryGlobal.API, listOf(JsonPrimitive("notes.list"))) as JsonPrimitive).content
        assertTrue(disambiguated.contains("tools.notes__list("))
    }

    @Test
    fun bm25RanksExactAndMultiTermMatchesAboveSingleMentions() {
        val docs = listOf(
            SearchDocument("mcp__peekaboo__app", "Launch, quit, or focus applications."),
            SearchDocument("mcp__peekaboo__window", "Move or resize a window."),
            SearchDocument("mcp__peekaboo__image", "Take a screenshot of the screen or a window."),
            SearchDocument("mcp__zh__orders", "搜索历史订单与物流详情"),
        )
        assertEquals(listOf("mcp__peekaboo__image"), Bm25Ranker.rankDocuments("screenshot window", docs, 1))
        assertEquals(listOf("mcp__peekaboo__window"), Bm25Ranker.rankDocuments("window", docs, 1))
        assertEquals(listOf("mcp__zh__orders"), Bm25Ranker.rankDocuments("订单", docs, 1), "Tokens: ${Bm25Ranker.tokenize("订单")} vs ${Bm25Ranker.tokenize("搜索历史订单与物流详情")}")
    }

    @Test
    fun discoveryGlobalsWorkEndToEndInsideQuickJsSandbox() = runTest {
        val catalog = DiscoveryCatalog(
            namespaces = listOf(DiscoveryNamespace(name = "billing", description = "Billing tools")),
            tools = listOf(
                DiscoveryTool(
                    name = "billing__list_invoices",
                    namespace = "billing",
                    description = "List invoices for an account.",
                    inputSchema = buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject { put("account", buildJsonObject { put("type", "string") }) })
                        put("required", buildJsonArray { add(JsonPrimitive("account")) })
                    },
                ),
            ),
        )
        val sandbox = CodeModeSandbox(
            tools = listOf(
                CodeModeTool(
                    name = "billing__list_invoices",
                    namespace = "billing",
                    description = "List invoices for an account.",
                ) { args, _ ->
                    val account = args!!.jsonObject["account"]!!.jsonPrimitive.content
                    buildJsonArray { add(JsonPrimitive("$account-inv-1")) }
                },
            ),
            globals = DiscoveryEngine.asDiscoveryGlobals(catalog),
        )
        try {
            val result = sandbox.execute(
                """
                const overview = await api();
                const doc = await api("billing");
                const hits = await searchTools("invoices", { limit: 3 });
                const invoices = await tools.billing.list_invoices({ account: "acme" });
                return {
                    hasBilling: overview.includes("billing"),
                    hasSig: doc.includes("tools.billing__list_invoices"),
                    hitCount: hits.length,
                    invoices
                };
                """.trimIndent(),
            )
            val success = assertIs<CodeModeResult.Success>(result, "Expected Success, got $result")
            val obj = success.value!!.jsonObject
            assertEquals("true", obj["hasBilling"]!!.jsonPrimitive.content)
            assertEquals("true", obj["hasSig"]!!.jsonPrimitive.content)
            assertEquals("1", obj["hitCount"]!!.jsonPrimitive.content)
            assertEquals("acme-inv-1", obj["invoices"]!!.toString().trim('[', ']', '"'))
        } finally {
            sandbox.close()
        }
    }
}
