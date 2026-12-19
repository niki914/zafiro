package com.niki914.okia

import com.niki914.okia.error.RetryPolicy
import com.niki914.okia.hooks.Hooks
import com.niki914.okia.loop.RepetitionConfig
import com.niki914.okia.loop.RequestLogger
import com.niki914.okia.mcp.McpServer
import com.niki914.okia.message.ThinkingLevel
import com.niki914.okia.tooling.ToolExposure
import com.niki914.okia.tooling.ToolRegistry
import com.niki914.okia.transport.HttpEngine
import com.niki914.okia.transport.redactHeaders

data class OkiaConfig(
    val endpoint: String,
    val apiKey: String,
    val model: String,
    val temperature: Float,
    val maxTokens: Int,
    val connectTimeoutSeconds: Long,
    val readTimeoutSeconds: Long,
    val writeTimeoutSeconds: Long,
    val idleTimeoutSeconds: Long?,
    val headers: Map<String, String>,
    val retryPolicy: RetryPolicy,
    val mcpServers: List<McpServer>,
    val hooks: List<Hooks>,
    val toolRegistry: ToolRegistry?,
    val httpEngine: HttpEngine?,
    val imageLoader: ImageLoader? = null,
    val imageSaver: ImageSaver? = null,
    val supportsImages: Boolean = false,
    // WHY: null omits the thinking field and falls back to provider default.
    val thinkingLevel: ThinkingLevel? = null,
    // WHY: empty string means direct connection; applied dynamically via transport ProxySelector.
    val proxy: String = "",
    val requestLogger: RequestLogger? = null,
    // WHY: null uses library defaults; disabling detection requires host to pass unreachable thresholds.
    val repetitionConfig: RepetitionConfig? = null,
    val mcpToolExposure: ToolExposure = ToolExposure.Direct
) {

    override fun toString(): String =
        "OkiaConfig(endpoint=$endpoint, apiKey=██, model=$model, temperature=$temperature, " +
                "maxTokens=$maxTokens, connectTimeoutSeconds=$connectTimeoutSeconds, " +
                "readTimeoutSeconds=$readTimeoutSeconds, writeTimeoutSeconds=$writeTimeoutSeconds, " +
                "idleTimeoutSeconds=$idleTimeoutSeconds, headers=${redactHeaders(headers)}, " +
                "retryPolicy=$retryPolicy, mcpServers=$mcpServers, hooks=$hooks, " +
                "toolRegistry=$toolRegistry, httpEngine=$httpEngine, proxy=$proxy)"

    class Builder {
        var endpoint: String = ""
        var apiKey: String = ""
        var model: String = ""
        var temperature: Float = 1.0f
        var maxTokens: Int = 4096
        var connectTimeoutSeconds: Long = 30
        var readTimeoutSeconds: Long = 60
        var writeTimeoutSeconds: Long = 30
        var idleTimeoutSeconds: Long? = null
        var headers: Map<String, String> = emptyMap()
        var retryPolicy: RetryPolicy = RetryPolicy()
        var mcpServers: List<McpServer> = emptyList()
        var hooks: List<Hooks> = emptyList()
        var toolRegistry: ToolRegistry? = null
        var httpEngine: HttpEngine? = null
        var imageLoader: ImageLoader? = null
        var imageSaver: ImageSaver? = null
        var supportsImages: Boolean = false
        var thinkingLevel: ThinkingLevel? = null
        var proxy: String = ""
        var requestLogger: RequestLogger? = null
        var repetitionConfig: RepetitionConfig? = null
        var mcpToolExposure: ToolExposure = ToolExposure.Direct

        fun build(): OkiaConfig = OkiaConfig(
            endpoint = endpoint,
            apiKey = apiKey,
            model = model,
            temperature = temperature,
            maxTokens = maxTokens,
            connectTimeoutSeconds = connectTimeoutSeconds,
            readTimeoutSeconds = readTimeoutSeconds,
            writeTimeoutSeconds = writeTimeoutSeconds,
            idleTimeoutSeconds = idleTimeoutSeconds,
            headers = headers,
            retryPolicy = retryPolicy,
            mcpServers = mcpServers,
            hooks = hooks,
            toolRegistry = toolRegistry,
            httpEngine = httpEngine,
            imageLoader = imageLoader,
            imageSaver = imageSaver,
            supportsImages = supportsImages,
            thinkingLevel = thinkingLevel,
            proxy = proxy,
            requestLogger = requestLogger,
            repetitionConfig = repetitionConfig,
            mcpToolExposure = mcpToolExposure
        )
        internal fun copyFrom(other: OkiaConfig): Builder {
            endpoint = other.endpoint
            apiKey = other.apiKey
            model = other.model
            temperature = other.temperature
            maxTokens = other.maxTokens
            connectTimeoutSeconds = other.connectTimeoutSeconds
            readTimeoutSeconds = other.readTimeoutSeconds
            writeTimeoutSeconds = other.writeTimeoutSeconds
            idleTimeoutSeconds = other.idleTimeoutSeconds
            headers = other.headers
            retryPolicy = other.retryPolicy
            mcpServers = other.mcpServers
            hooks = other.hooks
            toolRegistry = other.toolRegistry
            httpEngine = other.httpEngine
            imageLoader = other.imageLoader
            imageSaver = other.imageSaver
            supportsImages = other.supportsImages
            thinkingLevel = other.thinkingLevel
            proxy = other.proxy
            requestLogger = other.requestLogger
            repetitionConfig = other.repetitionConfig
            mcpToolExposure = other.mcpToolExposure
            return this
        }
    }
}
