package com.niki914.okia.mcp

import com.niki914.okia.tooling.DefaultToolRegistry
import com.niki914.okia.tooling.ToolKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpDiscoveryTest {

    private class FakeClient : McpClient {
        var tools: (name: String) -> List<McpDiscoveredTool> = { emptyList() }
        var error: (name: String) -> Throwable? = { null }
        var gate: CompletableDeferred<Unit>? = null
        val discovered = mutableListOf<String>()

        override suspend fun discoverTools(server: McpServer): List<McpDiscoveredTool> {
            discovered += server.name
            gate?.await()
            error(server.name)?.let { throw it }
            return tools(server.name)
        }

        override suspend fun callTool(
            server: McpServer,
            toolName: String,
            argumentsJson: String,
            inputSchemaJson: String?
        ): McpCallResult = McpCallResult(false, emptyList())
    }

    private fun server(name: String, enabled: Boolean = true) = McpServer(
        name = name,
        transport = McpTransport.Http("http://localhost/$name"),
        headers = emptyMap(),
        enabled = enabled
    )

    private fun tool(name: String, description: String = "desc", schema: String = "{}") =
        McpDiscoveredTool(name, description, schema)

    private fun discovery(
        client: FakeClient,
        servers: List<McpServer>,
        registry: DefaultToolRegistry = DefaultToolRegistry()
    ) = McpDiscovery(client, servers = { servers }, registry = { registry })

    @Test
    fun refreshSuccessRegistersToolsAndUpdatesState() = runTest {
        val registry = DefaultToolRegistry()
        val client = FakeClient().apply {
            tools = { listOf(tool("search", "find things", "{\"type\":\"object\"}")) }
        }
        val d = discovery(client, listOf(server("docs")), registry)

        val result = d.refresh()

        assertEquals(listOf("docs"), result.refreshedServers)
        assertTrue(result.failedServers.isEmpty())
        val state = d.current().servers.getValue("docs")
        assertEquals(McpDiscoveryState.Available, state.state)
        assertNull(state.errorMessage)
        assertNotNull(state.lastSuccessAtMillis)
        assertNotNull(state.fingerprint)
        assertEquals(1, state.discoveredToolCount)
        assertEquals("search", state.tools.single().name)
        val registered = registry.find("mcp__docs__search")
        assertNotNull(registered)
        assertEquals("search", registered!!.descriptor.name)
        assertEquals("mcp__docs__search", registered.descriptor.wireName)
        assertEquals("find things", registered.descriptor.description)
        assertEquals("{\"type\":\"object\"}", registered.descriptor.inputSchemaJson)
        assertEquals(ToolKind.Mcp("docs"), registered.descriptor.kind)
    }

    @Test
    fun refreshMissingServerRemovesVanishTool() = runTest {
        val registry = DefaultToolRegistry()
        val client = FakeClient().apply {
            tools = { listOf(tool("keep"), tool("gone")) }
        }
        val d = discovery(client, listOf(server("a")), registry)
        d.refresh()
        assertNotNull(registry.find("mcp__a__keep"))
        assertNotNull(registry.find("mcp__a__gone"))

        client.tools = { listOf(tool("keep")) }
        d.refresh()

        assertNotNull(registry.find("mcp__a__keep"))
        assertNull(registry.find("mcp__a__gone"))
    }

    @Test
    fun refreshOverwritesUpdatedToolDescription() = runTest {
        val registry = DefaultToolRegistry()
        val client = FakeClient().apply { tools = { listOf(tool("t", "old")) } }
        val d = discovery(client, listOf(server("a")), registry)
        d.refresh()

        client.tools = { listOf(tool("t", "new")) }
        d.refresh()

        assertEquals("new", registry.find("mcp__a__t")!!.descriptor.description)
        assertEquals(1, registry.snapshot().size)
    }

    @Test
    fun refreshTwiceKeepsRegistryStable() = runTest {
        val registry = DefaultToolRegistry()
        val client = FakeClient().apply { tools = { listOf(tool("t")) } }
        val d = discovery(client, listOf(server("a")), registry)
        d.refresh()
        d.refresh()
        assertEquals(1, registry.snapshot().size)
    }

    @Test
    fun fingerprintIsStableForSameToolSetAndChangesWithTools() = runTest {
        val client = FakeClient()
        val d = discovery(client, listOf(server("a")))
        client.tools = { listOf(tool("x", "d1"), tool("y")) }
        d.refresh()
        val first = d.current().servers.getValue("a").fingerprint
        client.tools = { listOf(tool("y"), tool("x", "d1")) }
        d.refresh()
        assertEquals(first, d.current().servers.getValue("a").fingerprint)
        client.tools = { listOf(tool("x", "d2")) }
        d.refresh()
        assertTrue(first != d.current().servers.getValue("a").fingerprint)
    }

    @Test
    fun refreshFailureWithoutCacheIsFailed() = runTest {
        val client = FakeClient().apply { error = { McpProtocolException("server down") } }
        val d = discovery(client, listOf(server("a")))

        val result = d.refresh()

        assertEquals(listOf("a"), result.failedServers)
        assertTrue(result.refreshedServers.isEmpty())
        val state = d.current().servers.getValue("a")
        assertEquals(McpDiscoveryState.Failed, state.state)
        assertEquals("server down", state.errorMessage)
        assertNull(state.lastSuccessAtMillis)
    }

    @Test
    fun refreshFailureWithCacheIsUsingStaleCacheAndKeepsTools() = runTest {
        val registry = DefaultToolRegistry()
        val client = FakeClient().apply { tools = { listOf(tool("t")) } }
        val d = discovery(client, listOf(server("a")), registry)
        d.refresh()

        client.error = { McpProtocolException("down again") }
        val result = d.refresh()

        assertEquals(listOf("a"), result.failedServers)
        val state = d.current().servers.getValue("a")
        assertEquals(McpDiscoveryState.UsingStaleCache, state.state)
        assertEquals("down again", state.errorMessage)
        assertNotNull(state.lastSuccessAtMillis)
        assertEquals(listOf("t"), state.tools.map { it.name })
        assertNotNull(registry.find("mcp__a__t"))
    }

    @Test
    fun refreshFailureKeepsFingerprintForComparison() = runTest {
        val client = FakeClient().apply { tools = { listOf(tool("t")) } }
        val d = discovery(client, listOf(server("a")))
        d.refresh()
        val fp = d.current().servers.getValue("a").fingerprint

        client.error = { McpProtocolException("down") }
        d.refresh()
        assertEquals(fp, d.current().servers.getValue("a").fingerprint)
    }

    @Test
    fun disabledServerIsNotDiscovered() = runTest {
        val registry = DefaultToolRegistry()
        val client = FakeClient()
        val d = discovery(client, listOf(server("a"), server("b", enabled = false)), registry)
        val result = d.refresh()

        assertEquals(listOf("a"), result.refreshedServers)
        assertTrue(client.discovered.none { it == "b" })
        assertEquals(McpDiscoveryState.Idle, d.current().servers.getValue("b").state)
    }

    @Test
    fun disabledServerToolsAreUnregisteredAndServerNotConnected() = runTest {
        val registry = DefaultToolRegistry()
        val client = FakeClient().apply { tools = { listOf(tool("t")) } }
        val servers = mutableListOf(server("a"), server("b"))
        val d = McpDiscovery(client, servers = { servers }, registry = { registry })
        d.refresh()
        assertNotNull(registry.find("mcp__a__t"))
        assertNotNull(registry.find("mcp__b__t"))

        servers[1] = server("b", enabled = false)
        client.discovered.clear()
        val result = d.refresh()

        assertNull(registry.find("mcp__b__t"))
        assertNotNull(registry.find("mcp__a__t"))
        assertTrue(client.discovered.none { it == "b" })
        assertEquals(listOf("a"), result.refreshedServers)
        val snap = d.current().servers.getValue("b")
        assertFalse(snap.enabled)
        assertNotNull(snap.fingerprint)
        assertEquals(McpDiscoveryState.Available, snap.state)
    }

    @Test
    fun reEnabledServerToolsAreReRegisteredOnRefresh() = runTest {
        val registry = DefaultToolRegistry()
        val client = FakeClient().apply { tools = { listOf(tool("t")) } }
        val servers = mutableListOf(server("a"), server("b"))
        val d = McpDiscovery(client, servers = { servers }, registry = { registry })
        d.refresh()
        assertNotNull(registry.find("mcp__b__t"))

        servers[1] = server("b", enabled = false)
        d.refresh()
        assertNull(registry.find("mcp__b__t"))

        servers[1] = server("b")
        d.refresh()
        assertNotNull(registry.find("mcp__b__t"))
        assertEquals(McpDiscoveryState.Available, d.current().servers.getValue("b").state)
    }

    @Test
    fun duplicateToolInServerKeepsFirstAndReportsConflict() = runTest {
        val registry = DefaultToolRegistry()
        val client = FakeClient().apply {
            tools = { listOf(tool("search", "first"), tool("other"), tool("search", "second")) }
        }
        val d = discovery(client, listOf(server("docs")), registry)

        d.refresh()

        assertEquals("first", registry.find("mcp__docs__search")!!.descriptor.description)
        assertEquals(2, registry.snapshot().size)
        val conflict = d.current().conflicts.single()
        assertEquals("mcp__docs__search", conflict.name)
        assertEquals(ToolConflictReason.DuplicateInServer, conflict.reason)
        assertEquals(listOf("mcp__docs__search"), conflict.candidates)
    }

    @Test
    fun noConflictOnDistinctToolNames() = runTest {
        val client = FakeClient().apply { tools = { listOf(tool("a"), tool("b")) } }
        val d = discovery(client, listOf(server("s")))
        d.refresh()
        assertTrue(d.current().conflicts.isEmpty())
    }

    @Test
    fun concurrentServersAllRefreshedAndRegistered() = runTest {
        val registry = DefaultToolRegistry()
        val client = FakeClient().apply {
            tools = { n -> listOf(tool("t_$n")) }
        }
        val d = discovery(client, listOf(server("a"), server("b"), server("c")), registry)

        val result = d.refresh()

        assertEquals(setOf("a", "b", "c"), result.refreshedServers.toSet())
        assertEquals(setOf("a", "b", "c"), client.discovered.toSet())
        assertEquals(McpDiscoveryState.Available, d.current().servers.getValue("b").state)
        assertNotNull(registry.find("mcp__a__t_a"))
        assertNotNull(registry.find("mcp__b__t_b"))
        assertNotNull(registry.find("mcp__c__t_c"))
    }

    @Test
    fun mixedSuccessAndFailureReportedSeparately() = runTest {
        val client = FakeClient().apply {
            tools = { n -> listOf(tool("t")) }
            error = { n -> if (n == "bad") McpProtocolException("nope") else null }
        }
        val d = discovery(client, listOf(server("good"), server("bad")))

        val result = d.refresh()

        assertEquals(listOf("good"), result.refreshedServers)
        assertEquals(listOf("bad"), result.failedServers)
        assertEquals(McpDiscoveryState.Available, d.current().servers.getValue("good").state)
        assertEquals(McpDiscoveryState.Failed, d.current().servers.getValue("bad").state)
    }

    @Test
    fun cancellationPropagates() = runTest {
        val client = FakeClient().apply { error = { CancellationException("cancelled") } }
        val d = discovery(client, listOf(server("a")))
        try {
            d.refresh()
            throw AssertionError("should have rethrown cancellation")
        } catch (e: CancellationException) {
            assertEquals("cancelled", e.message)
        }
    }

    @Test
    fun refreshingStateIsObservableDuringRefresh() = runTest {
        val gate = CompletableDeferred<Unit>()
        val client = FakeClient().apply {
            tools = { listOf(tool("t")) }
            this.gate = gate
        }
        val d = discovery(client, listOf(server("a")))
        val job = launch { d.refresh() }
        runCurrent()

        assertEquals(McpDiscoveryState.Discovering, d.current().servers.getValue("a").state)

        gate.complete(Unit)
        job.join()
        assertEquals(McpDiscoveryState.Available, d.current().servers.getValue("a").state)
    }

    @Test
    fun removedServerDisappearsFromSnapshot() {
        val client = FakeClient()
        val servers = mutableListOf(server("a"), server("b"))
        val d = McpDiscovery(client, servers = { servers }, registry = { DefaultToolRegistry() })
        assertEquals(setOf("a", "b"), d.current().servers.keys)

        servers.removeAt(1)
        assertEquals(setOf("a"), d.current().servers.keys)
    }

    @Test
    fun removedServerToolsAreCleanedFromRegistry() = runTest {
        // WHY: removing a server from config must unregister its tools on refresh so the model cannot invoke dead tools.
        val registry = DefaultToolRegistry()
        val client = FakeClient().apply { tools = { listOf(tool("t")) } }
        val servers = mutableListOf(server("a"))
        val d = McpDiscovery(client, servers = { servers }, registry = { registry })

        d.refresh()
        assertNotNull(registry.find("mcp__a__t"))

        servers.removeAt(0)
        d.refresh()

        assertNull("被删服务器的旧工具应从 registry 清理", registry.find("mcp__a__t"))
    }

    @Test
    fun emptyServedListReturnsEmptyRefreshResult() = runTest {
        val client = FakeClient()
        val d = discovery(client, emptyList())
        val result = d.refresh()
        assertTrue(result.refreshedServers.isEmpty())
        assertTrue(result.failedServers.isEmpty())
        assertTrue(client.discovered.isEmpty())
    }
}