package dev.phoneserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * AI Provider abstraction — supports OpenAI, Gemini, OpenRouter, OmniRoute, and OpenAI-compatible.
 * Each provider implements: listModels, chatCompletion, healthCheck.
 */
abstract class AiProvider(
    open val id: String,
    open val name: String,
    open val baseUrl: String,
    open val apiKey: String? = null,
    open var enabled: Boolean = true
) {
    abstract fun listModels(ctx: Context): List<AiModel>
    abstract fun chatCompletion(ctx: Context, request: ChatRequest): ChatResponse
    abstract fun healthCheck(ctx: Context): HealthResult

    data class AiModel(
        val id: String,
        val name: String,
        val provider: String,
        val contextLength: Int? = null,
        val pricing: Pricing? = null,
        val capabilities: List<String> = emptyList(),
        val healthy: Boolean = true
    )

    data class Pricing(
        val inputPer1k: Double,
        val outputPer1k: Double,
        val currency: String = "USD"
    )

    data class ChatRequest(
        val model: String,
        val messages: List<Message>,
        val temperature: Double = 0.7,
        val maxTokens: Int? = null,
        val stream: Boolean = false,
        val tools: List<Tool>? = null,
        val toolChoice: String? = null
    )

    data class Message(
        val role: String, // system, user, assistant, tool
        val content: String? = null,
        val toolCalls: List<ToolCall>? = null,
        val toolCallId: String? = null
    )

    data class ToolCall(
        val id: String,
        val type: String = "function",
        val function: Function
    )

    data class Function(
        val name: String,
        val arguments: String // JSON string
    )

    data class Tool(
        val type: String = "function",
        val function: FunctionDef
    )

    data class FunctionDef(
        val name: String,
        val description: String,
        val parameters: String // JSON string
    )

    data class ChatResponse(
        val id: String,
        val model: String,
        val choices: List<Choice>,
        val usage: Usage? = null,
        val error: String? = null
    )

    data class Choice(
        val index: Int,
        val message: Message,
        val finishReason: String
    )

    data class Usage(
        val promptTokens: Int,
        val completionTokens: Int,
        val totalTokens: Int
    )

    data class HealthResult(
        val healthy: Boolean,
        val latencyMs: Long,
        val error: String? = null,
        val modelsAvailable: Int = 0
    )

    companion object {
        /** Built-in provider presets */
        fun presets(): Map<String, AiProvider> = mapOf(
            "openai" to OpenAiProvider(
                baseUrl = "https://api.openai.com/v1",
                apiKey = null
            ),
            "gemini" to GeminiProvider(
                baseUrl = "https://generativelanguage.googleapis.com/v1beta",
                apiKey = null
            ),
            "openrouter" to OpenRouterProvider(
                baseUrl = "https://openrouter.ai/api/v1",
                apiKey = null
            ),
            "omniroute" to OmniRouteProvider(
                baseUrl = "",
                apiKey = null
            ),
            "openai_compat" to OpenAiCompatibleProvider(
                baseUrl = "",
                apiKey = null,
                name = "OpenAI Compatible"
            )
        )

        /** Get provider by ID */
        fun get(id: String): AiProvider? = presets()[id]

        /** Create custom OpenAI-compatible provider */
        fun customOpenAiCompatible(baseUrl: String, apiKey: String?, name: String = "Custom"): AiProvider {
            return OpenAiCompatibleProvider(baseUrl = baseUrl, apiKey = apiKey, name = name)
        }
    }
}

/** OpenAI Provider */
class OpenAiProvider(
    override val baseUrl: String,
    override val apiKey: String?
) : AiProvider("openai", "OpenAI", baseUrl, apiKey) {

    override fun listModels(ctx: Context): List<AiModel> {
        return try {
            val url = URL("$baseUrl/models")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.setRequestProperty("Authorization", "Bearer $apiKey")
            conn.setRequestProperty("Content-Type", "application/json")
            val json = JSONObject(conn.inputStream.readBytes().decodeToString())
            val data = json.getJSONArray("data")
            mutableListOf<AiModel>().apply {
                for (i in 0 until data.length()) {
                    val m = data.getJSONObject(i)
                    add(AiModel(
                        id = m.getString("id"),
                        name = m.getString("id"),
                        provider = "openai",
                        contextLength = when {
                            m.getString("id").contains("gpt-4") -> 128000
                            m.getString("id").contains("gpt-3.5") -> 16385
                            else -> 4096
                        }
                    ))
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    override fun chatCompletion(ctx: Context, request: ChatRequest): ChatResponse {
        return try {
            val url = URL("$baseUrl/chat/completions")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Authorization", "Bearer $apiKey")
            conn.setRequestProperty("Content-Type", "application/json")
            conn.doOutput = true

            val body = JSONObject()
                .put("model", request.model)
                .put("messages", JSONArray(request.messages.map { msg ->
                    JSONObject().put("role", msg.role).put("content", msg.content)
                }))
                .put("temperature", request.temperature)
            request.maxTokens?.let { body.put("max_tokens", it) }
            request.tools?.let { tools ->
                val toolObjects = tools.map { t ->
                    JSONObject().put("type", t.type).put("function", JSONObject()
                        .put("name", t.function.name)
                        .put("description", t.function.description)
                        .put("parameters", t.function.parameters)
                    )
                }
                body.put("tools", JSONArray(toolObjects))
            }
            request.toolChoice?.let { body.put("tool_choice", it) }

            conn.outputStream.use { it.write(body.toString().toByteArray()) }

            val response = JSONObject(conn.inputStream.readBytes().decodeToString())
            val choicesArray = response.getJSONArray("choices")
            val choices = mutableListOf<Choice>()
            for (i in 0 until choicesArray.length()) {
                val c = choicesArray.getJSONObject(i)
                val msg = c.getJSONObject("message")
                val toolCalls = msg.optJSONArray("tool_calls")?.let { arr ->
                    val list = mutableListOf<ToolCall>()
                    for (j in 0 until arr.length()) {
                        val tc = arr.getJSONObject(j)
                        val fn = tc.getJSONObject("function")
                        list.add(ToolCall(
                            id = tc.getString("id"),
                            function = Function(
                                name = fn.getString("name"),
                                arguments = fn.getString("arguments")
                            )
                        ))
                    }
                    list
                }
                choices.add(Choice(
                    index = c.getInt("index"),
                    message = Message(
                        role = msg.getString("role"),
                        content = msg.optString("content"),
                        toolCalls = toolCalls
                    ),
                    finishReason = c.getString("finish_reason")
                ))
            }
            val usage = response.optJSONObject("usage")?.let { u ->
                Usage(u.getInt("prompt_tokens"), u.getInt("completion_tokens"), u.getInt("total_tokens"))
            }
            ChatResponse(
                id = response.getString("id"),
                model = response.getString("model"),
                choices = choices,
                usage = usage
            )
        } catch (e: Exception) {
            ChatResponse("", "", emptyList(), error = e.message)
        }
    }

    override fun healthCheck(ctx: Context): HealthResult {
        val start = System.currentTimeMillis()
        return try {
            val url = URL("$baseUrl/models")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.setRequestProperty("Authorization", "Bearer $apiKey")
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            val code = conn.responseCode
            val latency = System.currentTimeMillis() - start
            HealthResult(code == 200, latency, if (code != 200) "HTTP $code" else null)
        } catch (e: Exception) {
            HealthResult(false, System.currentTimeMillis() - start, e.message)
        }
    }
}

/** Google Gemini Provider */
class GeminiProvider(
    override val baseUrl: String,
    override val apiKey: String?
) : AiProvider("gemini", "Google Gemini", baseUrl, apiKey) {

    override fun listModels(ctx: Context): List<AiModel> {
        return try {
            val url = URL("$baseUrl/models?key=$apiKey")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            val json = JSONObject(conn.inputStream.readBytes().decodeToString())
            val data = json.getJSONArray("models")
            mutableListOf<AiModel>().apply {
                for (i in 0 until data.length()) {
                    val m = data.getJSONObject(i)
                    val name = m.getString("name").substringAfterLast("/")
                    add(AiModel(
                        id = name,
                        name = name,
                        provider = "gemini",
                        contextLength = m.optInt("inputTokenLimit", 32768),
                        capabilities = listOf("text", "vision", "function_calling")
                    ))
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    override fun chatCompletion(ctx: Context, request: ChatRequest): ChatResponse {
        // Gemini uses different API format - simplified implementation
        return try {
            val url = URL("$baseUrl/models/${request.model}:generateContent?key=$apiKey")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.doOutput = true

            val contents = JSONArray(request.messages.map { msg ->
                JSONObject().put("role", if (msg.role == "assistant") "model" else "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", msg.content)))
            })

            val body = JSONObject().put("contents", contents)
                .put("generationConfig", JSONObject()
                    .put("temperature", request.temperature)
                    .put("maxOutputTokens", request.maxTokens ?: 8192))

            conn.outputStream.use { it.write(body.toString().toByteArray()) }

            val response = JSONObject(conn.inputStream.readBytes().decodeToString())
            val candidate = response.getJSONArray("candidates").getJSONObject(0)
            val content = candidate.getJSONObject("content")
            val text = content.getJSONArray("parts").getJSONObject(0).getString("text")

            ChatResponse(
                id = "gemini-${System.currentTimeMillis()}",
                model = request.model,
                choices = listOf(Choice(0, Message("assistant", text), "stop")),
                usage = null
            )
        } catch (e: Exception) {
            ChatResponse("", "", emptyList(), error = e.message)
        }
    }

    override fun healthCheck(ctx: Context): HealthResult {
        val start = System.currentTimeMillis()
        return try {
            val url = URL("$baseUrl/models?key=$apiKey")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 5000
            val code = conn.responseCode
            HealthResult(code == 200, System.currentTimeMillis() - start, if (code != 200) "HTTP $code" else null)
        } catch (e: Exception) {
            HealthResult(false, System.currentTimeMillis() - start, e.message)
        }
    }
}

/** OpenRouter Provider */
class OpenRouterProvider(
    override val baseUrl: String,
    override val apiKey: String?
) : AiProvider("openrouter", "OpenRouter", baseUrl, apiKey) {

    override fun listModels(ctx: Context): List<AiModel> {
        return try {
            val url = URL("$baseUrl/models")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.setRequestProperty("Authorization", "Bearer $apiKey")
            val json = JSONObject(conn.inputStream.readBytes().decodeToString())
            val data = json.getJSONArray("data")
            mutableListOf<AiModel>().apply {
                for (i in 0 until data.length()) {
                    val m = data.getJSONObject(i)
                    val pricing = m.optJSONObject("pricing")?.let { p ->
                        AiProvider.Pricing(
                            p.getDouble("prompt"),
                            p.getDouble("completion")
                        )
                    }
                    add(AiModel(
                        id = m.getString("id"),
                        name = m.getString("name"),
                        provider = "openrouter",
                        contextLength = m.optInt("context_length", 4096),
                        pricing = pricing,
                        capabilities = m.optJSONArray("supported_parameters")?.let { arr ->
                            val list = mutableListOf<String>()
                            for (i in 0 until arr.length()) list.add(arr.getString(i))
                            list
                        } ?: emptyList()
                    ))
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    override fun chatCompletion(ctx: Context, request: ChatRequest): ChatResponse {
        // OpenRouter uses OpenAI-compatible format
        return OpenAiProvider(baseUrl, apiKey).chatCompletion(ctx, request)
    }

    override fun healthCheck(ctx: Context): HealthResult {
        val start = System.currentTimeMillis()
        return try {
            val url = URL("$baseUrl/auth/key")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.setRequestProperty("Authorization", "Bearer $apiKey")
            conn.connectTimeout = 5000
            val code = conn.responseCode
            HealthResult(code == 200, System.currentTimeMillis() - start, if (code != 200) "HTTP $code" else null, 1)
        } catch (e: Exception) {
            HealthResult(false, System.currentTimeMillis() - start, e.message)
        }
    }
}

/** OmniRoute Provider */
class OmniRouteProvider(
    override val baseUrl: String,
    override val apiKey: String?
) : AiProvider("omniroute", "OmniRoute", baseUrl, apiKey) {

    override fun listModels(ctx: Context): List<AiModel> {
        return try {
            val url = URL("$baseUrl/v1/models")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.setRequestProperty("Authorization", "Bearer $apiKey")
            val json = JSONObject(conn.inputStream.readBytes().decodeToString())
            val data = json.getJSONArray("data")
            mutableListOf<AiModel>().apply {
                for (i in 0 until data.length()) {
                    val m = data.getJSONObject(i)
                    add(AiModel(
                        id = m.getString("id"),
                        name = m.getString("id"),
                        provider = "omniroute",
                        contextLength = m.optInt("context_length", 4096)
                    ))
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    override fun chatCompletion(ctx: Context, request: ChatRequest): ChatResponse {
        return OpenAiProvider(baseUrl, apiKey).chatCompletion(ctx, request)
    }

    override fun healthCheck(ctx: Context): HealthResult {
        val start = System.currentTimeMillis()
        return try {
            val url = URL("$baseUrl/v1/health")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.setRequestProperty("Authorization", "Bearer $apiKey")
            conn.connectTimeout = 5000
            val code = conn.responseCode
            HealthResult(code == 200, System.currentTimeMillis() - start, if (code != 200) "HTTP $code" else null)
        } catch (e: Exception) {
            HealthResult(false, System.currentTimeMillis() - start, e.message)
        }
    }
}

/** Generic OpenAI-compatible Provider */
class OpenAiCompatibleProvider(
    baseUrl: String,
    apiKey: String?,
    name: String
) : AiProvider("openai_compat", name, baseUrl, apiKey) {

    override fun listModels(ctx: Context): List<AiModel> {
        return try {
            val url = URL("$baseUrl/models")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            if (apiKey != null) conn.setRequestProperty("Authorization", "Bearer $apiKey")
            val json = JSONObject(conn.inputStream.readBytes().decodeToString())
            val data = json.getJSONArray("data")
            mutableListOf<AiModel>().apply {
                for (i in 0 until data.length()) {
                    val m = data.getJSONObject(i)
                    add(AiModel(
                        id = m.getString("id"),
                        name = m.getString("id"),
                        provider = id,
                        contextLength = m.optInt("context_length", 4096)
                    ))
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    override fun chatCompletion(ctx: Context, request: ChatRequest): ChatResponse {
        return OpenAiProvider(baseUrl, apiKey).chatCompletion(ctx, request)
    }

    override fun healthCheck(ctx: Context): HealthResult {
        val start = System.currentTimeMillis()
        return try {
            val url = URL("$baseUrl/models")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            if (apiKey != null) conn.setRequestProperty("Authorization", "Bearer $apiKey")
            conn.connectTimeout = 5000
            val code = conn.responseCode
            HealthResult(code == 200, System.currentTimeMillis() - start, if (code != 200) "HTTP $code" else null)
        } catch (e: Exception) {
            HealthResult(false, System.currentTimeMillis() - start, e.message)
        }
    }
}

/** Provider Registry — manages enabled providers, API keys, health */
object AiProviderRegistry {
    private val providers = ConcurrentHashMap<String, AiProvider>()
    private val apiKeys = ConcurrentHashMap<String, String>()
    private val healthCache = ConcurrentHashMap<String, AiProvider.HealthResult>()

    init {
        AiProvider.presets().forEach { (id, provider) ->
            providers[id] = provider
        }
    }

    fun getProvider(id: String): AiProvider? = providers[id]

    fun setApiKey(providerId: String, key: String) {
        apiKeys[providerId] = key
        providers[providerId]?.let { p ->
            val newProvider = when (providerId) {
                "openai" -> OpenAiProvider(p.baseUrl, key)
                "gemini" -> GeminiProvider(p.baseUrl, key)
                "openrouter" -> OpenRouterProvider(p.baseUrl, key)
                "omniroute" -> OmniRouteProvider(p.baseUrl, key)
                "openai_compat" -> OpenAiCompatibleProvider(p.baseUrl, key, p.name)
                else -> p
            }
            providers[providerId] = newProvider
        }
    }

    fun getApiKey(providerId: String): String? = apiKeys[providerId]

    fun enabledProviders(): List<AiProvider> = providers.values.filter { it.enabled }.toList()

    fun allProviders(): List<AiProvider> = providers.values.toList()

    fun setEnabled(providerId: String, enabled: Boolean) {
        providers[providerId]?.let { p ->
            providers[providerId] = when (providerId) {
                "openai" -> OpenAiProvider(p.baseUrl, p.apiKey).apply { this.enabled = enabled }
                "gemini" -> GeminiProvider(p.baseUrl, p.apiKey).apply { this.enabled = enabled }
                "openrouter" -> OpenRouterProvider(p.baseUrl, p.apiKey).apply { this.enabled = enabled }
                "omniroute" -> OmniRouteProvider(p.baseUrl, p.apiKey).apply { this.enabled = enabled }
                "openai_compat" -> OpenAiCompatibleProvider(p.baseUrl, p.apiKey, p.name).apply { this.enabled = enabled }
                else -> p
            }
        }
    }

    /** Refresh health for all enabled providers */
    fun refreshHealth(ctx: Context): Map<String, AiProvider.HealthResult> {
        val results = mutableMapOf<String, AiProvider.HealthResult>()
        enabledProviders().forEach { provider ->
            val health = provider.healthCheck(ctx)
            healthCache[provider.id] = health
            results[provider.id] = health
        }
        return results
    }

    fun getCachedHealth(providerId: String): AiProvider.HealthResult? = healthCache[providerId]

    /** Aggregate model list from all enabled providers */
    fun allModels(ctx: Context): List<AiProvider.AiModel> {
        val models = mutableListOf<AiProvider.AiModel>()
        enabledProviders().forEach { provider ->
            try {
                models.addAll(provider.listModels(ctx))
            } catch (e: Exception) {
                // Skip failed provider
            }
        }
        return models
    }

    /** Find best model for a task */
    fun findBestModel(ctx: Context, task: String, maxCost: Double? = null): AiProvider.AiModel? {
        val models = allModels(ctx)
        return when (task) {
            "code" -> models.maxByOrNull { it.capabilities.contains("code") }
            "vision" -> models.firstOrNull { "vision" in it.capabilities }
            "function_calling" -> models.firstOrNull { "function_calling" in it.capabilities }
            "cheap" -> models.filter { it.pricing?.inputPer1k ?: Double.MAX_VALUE <= (maxCost ?: Double.MAX_VALUE) }
                .minByOrNull { it.pricing?.inputPer1k ?: Double.MAX_VALUE }
            else -> models.maxByOrNull { it.contextLength ?: 0 }
        }
    }
}

/** Routing Chain — ordered list of providers with fallbacks */
object AiRouting {
    data class RouteStep(
        val providerId: String,
        val model: String? = null,
        val tasks: List<String> = listOf("*"),
        val maxRetries: Int = 1,
        val timeoutMs: Int = 30000
    )

    private var routingChain = mutableListOf<RouteStep>()
    private var taskOverrides = mutableMapOf<String, RouteStep>()

    fun setChain(chain: List<RouteStep>) {
        routingChain = chain.toMutableList()
    }

    fun getChain(): List<RouteStep> = routingChain.toList()

    fun setTaskOverride(task: String, step: RouteStep) {
        taskOverrides[task] = step
    }

    fun getStepForTask(task: String): RouteStep? {
        return taskOverrides[task] ?: routingChain.firstOrNull { task in it.tasks || "*" in it.tasks }
    }

    /** Shipped default when nothing is configured: DeepSeek V4.1 Flash via the
     *  device-linked NVIDIA account heads default/coding/chat/brief (study s26,
     *  free-only chain s24.5), with the previous openai step retained as the
     *  wildcard fallback. Steps whose provider is not configured are skipped
     *  by execute(), so this seed can never break boot or an unconfigured phone. */
    fun defaultChain(): List<RouteStep> = listOf(
        RouteStep("nvidia", model = "deepseek-v4.1-flash", tasks = listOf("default", "coding", "chat", "brief")),
        RouteStep("openai", tasks = listOf("*"))
    )

    /** Execute request through routing chain */
    fun execute(ctx: Context, request: AiProvider.ChatRequest, task: String = "chat"): AiProvider.ChatResponse {
        val steps = taskOverrides[task]?.let { listOf(it) }
            ?: routingChain.filter { task in it.tasks || "*" in it.tasks }
        if (steps.isEmpty()) return AiProvider.ChatResponse("", "", emptyList(), error = "No route configured")
        var lastError: String? = null
        for (step in steps) {
            val provider = AiProviderRegistry.getProvider(step.providerId)
            if (provider == null) {
                lastError = "Provider not found: ${step.providerId}"
                continue
            }
            var model = step.model ?: request.model
            repeat(step.maxRetries + 1) {
                val req = request.copy(model = model)
                val response = provider.chatCompletion(ctx, req)
                if (response.error == null) return response
                lastError = response.error
                if (step.model != null) {
                    val fallback = AiProviderRegistry.findBestModel(ctx, task)
                    fallback?.let { model = it.id }
                }
            }
        }
        return AiProvider.ChatResponse("", "", emptyList(), error = "All retries failed: $lastError")
    }

    /** Load/save from Config */
    fun load(cfg: Config) {
        if (cfg.aiRoutingChain.isBlank()) {
            routingChain = defaultChain().toMutableList()
            taskOverrides.clear()
            return
        }
        try {
            val json = JSONArray(cfg.aiRoutingChain)
            routingChain.clear()
            for (i in 0 until json.length()) {
                val s = json.getJSONObject(i)
                routingChain.add(RouteStep(
                    providerId = s.getString("providerId"),
                    model = s.optString("model"),
                    tasks = s.optJSONArray("tasks")?.let { arr ->
                        val list = mutableListOf<String>()
                        for (j in 0 until arr.length()) list.add(arr.getString(j))
                        list
                    } ?: listOf("*"),
                    maxRetries = s.optInt("maxRetries", 1),
                    timeoutMs = s.optInt("timeoutMs", 30000)
                ))
            }
            val overridesJson = JSONObject(cfg.aiTaskOverrides)
            taskOverrides.clear()
            val keys = overridesJson.keys()
            while (keys.hasNext()) {
                val task = keys.next()
                val s = overridesJson.getJSONObject(task)
                taskOverrides[task] = RouteStep(
                    providerId = s.getString("providerId"),
                    model = s.optString("model"),
                    tasks = listOf(task),
                    maxRetries = s.optInt("maxRetries", 1),
                    timeoutMs = s.optInt("timeoutMs", 30000)
                )
            }
        } catch (_: Exception) {
            routingChain = defaultChain().toMutableList()
        }
    }

    fun save(cfg: Config) {
        val chainJson = JSONArray(routingChain.map { step ->
            JSONObject()
                .put("providerId", step.providerId)
                .put("model", step.model)
                .put("tasks", JSONArray(step.tasks))
                .put("maxRetries", step.maxRetries)
                .put("timeoutMs", step.timeoutMs)
        })
        cfg.aiRoutingChain = chainJson.toString()

        val overridesJson = JSONObject(taskOverrides.map { (task, step) ->
            task to JSONObject()
                .put("providerId", step.providerId)
                .put("model", step.model)
                .put("maxRetries", step.maxRetries)
                .put("timeoutMs", step.timeoutMs)
        }.toMap())
        cfg.aiTaskOverrides = overridesJson.toString()
    }
}