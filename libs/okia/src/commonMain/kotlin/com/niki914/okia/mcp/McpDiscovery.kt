package com.niki914.okia.mcp

import com.niki914.okia.ImageSaver
import com.niki914.okia.tooling.ToolDescriptor
import com.niki914.okia.tooling.ToolExposure
import com.niki914.okia.tooling.ToolKind
import com.niki914.okia.tooling.ToolRegistry
import com.niki914.okia.tooling.ToolWireName
import com.niki914.okia.util.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
internal class McpDiscovery(
    private val client: McpClient,
    private val servers: () -> List<McpServer>,
    private val registry: () -> ToolRegistry,
    private val imageSaver: ImageSaver? = null,
    private val exposure: () -> ToolExposure = { ToolExposure.Direct }
) {

    private val executor = McpExecutor(client, { name ->
        servers().firstOrNull { it.name == name }
    }, imageSaver)

    // WHY: @Volatile immutable map swap allows lock-free reads from current().
    @Volatile
    private var snapshot: McpDiscoverySnapshot = McpDiscoverySnapshot(emptyMap(), emptyList())

    private val registeredNames = HashMap<String, Set<String>>()

    private val mutex = Mutex()

    // WHY: merges current enabled flag from servers() into cached snapshot entries.
    fun current(): McpDiscoverySnapshot {
        val configured = servers()
        if (configured.isEmpty()) return snapshot
        val byName = configured.associate { server ->
            val snap = snapshot.servers[server.name] ?: initialState(server)
            server.name to snap.copy(enabled = server.enabled)
        }
        return snapshot.copy(servers = byName)
    }

    suspend fun refresh(): McpRefreshResult {
        return mutex.withLock {
            // WHY: unregister tools of removed or disabled servers while preserving their discovery snapshot metadata.
            val activeNames = servers().filter { it.enabled }.map { it.name }.toSet()
            registeredNames.keys.toList().forEach { name ->
                if (name !in activeNames) {
                    registeredNames.remove(name)?.forEach { registry().remove(it) }
                }
            }

            val enabledServers = servers().filter { it.enabled }
            val working = current().servers.toMutableMap()

            for (server in enabledServers) {
                working[server.name] = (working[server.name] ?: initialState(server))
                    .copy(state = McpDiscoveryState.Discovering)
            }
            snapshot = snapshot.copy(servers = working.toMap(), conflicts = emptyList())

            if (enabledServers.isEmpty()) {
                return@withLock McpRefreshResult(emptyList(), emptyList())
            }

            // WHY: network discovery runs concurrently; state merging and registry writes run sequentially afterward without locks.
            val outcomes = coroutineScope {
                enabledServers.map { server ->
                    async {
                        runCatchingCancellable {
                            RefreshOutcome.Ok(server, client.discoverTools(server))
                        }.getOrElse { e ->
                            RefreshOutcome.Err(server, e as? Exception ?: Exception(e))
                        }
                    }
                }.awaitAll()
            }

            val refreshed = mutableListOf<String>()
            val failed = mutableListOf<String>()
            val conflicts = mutableListOf<ToolConflict>()
            for (outcome in outcomes) {
                when (outcome) {
                    is RefreshOutcome.Ok -> {
                        val (deduped, conflict) = dedupe(outcome.server.name, outcome.tools)
                        registerAll(outcome.server, deduped)
                        working[outcome.server.name] = successState(outcome.server, deduped)
                        conflict?.let { conflicts += it }
                        refreshed += outcome.server.name
                    }

                    is RefreshOutcome.Err -> {
                        val old = working[outcome.server.name]
                        val hasCache = registeredNames[outcome.server.name]?.isNotEmpty() == true
                        working[outcome.server.name] = McpServerDiscoverySnapshot(
                            serverName = outcome.server.name,
                            enabled = old?.enabled ?: true,
                            fingerprint = old?.fingerprint,
                            state = if (hasCache) McpDiscoveryState.UsingStaleCache else McpDiscoveryState.Failed,
                            errorMessage = outcome.error.message ?: outcome.error::class.simpleName,
                            lastSuccessAtMillis = old?.lastSuccessAtMillis,
                            discoveredToolCount = old?.discoveredToolCount ?: 0,
                            tools = old?.tools ?: emptyList()
                        )
                        failed += outcome.server.name
                    }
                }
            }
            snapshot = snapshot.copy(servers = working.toMap(), conflicts = conflicts)
            McpRefreshResult(refreshed, failed)
        }
    }

    // WHY: remove prior registrations before sorting by raw name and re-registering so hash-disambiguated wire names stay deterministic.
    private fun registerAll(server: McpServer, tools: List<McpDiscoveredTool>) {
        registeredNames[server.name]?.forEach { registry().remove(it) }
        val used = registry().snapshot().map { it.descriptor.wireName }.toMutableSet()
        val sorted = tools.sortedBy { it.name }
        val newNames = LinkedHashSet<String>()
        for (tool in sorted) {
            val rawIdentity = "${server.name}\u0000${tool.name}"
            val wireName = ToolWireName.disambiguate(
                base = ToolWireName.forMcp(server.name, tool.name),
                rawIdentity = rawIdentity,
                used = used
            )
            used.add(wireName)
            registry().register(
                ToolDescriptor(
                    name = tool.name,
                    description = tool.description ?: "",
                    inputSchemaJson = tool.inputSchemaJson,
                    kind = ToolKind.Mcp(server.name),
                    wireName = wireName,
                    exposure = exposure()
                ),
                executor
            )
            newNames += wireName
        }
        registeredNames[server.name] = newNames
    }

    private fun successState(server: McpServer, tools: List<McpDiscoveredTool>) =
        McpServerDiscoverySnapshot(
            serverName = server.name,
            enabled = true,
            fingerprint = fingerprintOf(tools),
            state = McpDiscoveryState.Available,
            errorMessage = null,
            lastSuccessAtMillis = Clock.System.now().toEpochMilliseconds(),
            discoveredToolCount = tools.size,
            tools = tools
        )

    private fun initialState(server: McpServer) = McpServerDiscoverySnapshot(
        serverName = server.name,
        enabled = server.enabled,
        fingerprint = null,
        state = McpDiscoveryState.Idle,
        errorMessage = null,
        lastSuccessAtMillis = null,
        discoveredToolCount = 0,
        tools = emptyList()
    )

    // WHY: keep the first tool on duplicate names within the same server and report DuplicateInServer; cross-server names are already namespaced by ToolWireName.
    private fun dedupe(
        serverName: String,
        tools: List<McpDiscoveredTool>
    ): Pair<List<McpDiscoveredTool>, ToolConflict?> {
        val seenNames = HashSet<String>()
        val kept = ArrayList<McpDiscoveredTool>(tools.size)
        var duplicatedRegisteredName: String? = null
        for (tool in tools) {
            if (!seenNames.add(tool.name)) {
                duplicatedRegisteredName = ToolWireName.forMcp(serverName, tool.name)
            } else {
                kept += tool
            }
        }
        val conflict = duplicatedRegisteredName?.let { name ->
            ToolConflict(
                name = name,
                reason = ToolConflictReason.DuplicateInServer,
                candidates = listOf(name)
            )
        }
        return kept to conflict
    }

    // WHY: polynomial hash over sorted tool descriptors for reporting only; collisions do not affect registration.
    private fun fingerprintOf(tools: List<McpDiscoveredTool>): String {
        if (tools.isEmpty()) return ""
        val canonical = tools
            .map { "${it.name}\u0000${it.description.orEmpty()}\u0000${it.inputSchemaJson.orEmpty()}" }
            .sorted()
            .joinToString("\u0001")
        var h = 0
        for (c in canonical) h = h * 31 + c.code
        return h.toString(16)
    }
}

private sealed interface RefreshOutcome {
    data class Ok(val server: McpServer, val tools: List<McpDiscoveredTool>) : RefreshOutcome
    data class Err(val server: McpServer, val error: Exception) : RefreshOutcome
}