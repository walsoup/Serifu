package app.walsoup.serifu.ml

import android.util.Log
import app.serifu.core.Tuning
import app.serifu.core.model.ReasoningEffort
import app.serifu.core.model.SourceLanguage
import app.serifu.core.translate.EngineAvailability
import app.serifu.core.translate.EngineId
import app.serifu.core.translate.LlmResponseParser
import app.serifu.core.translate.PageTranslationRequest
import app.serifu.core.translate.PageTranslationResult
import app.serifu.core.translate.PromptBuilder
import app.serifu.core.translate.TranslationCache
import app.serifu.core.translate.TranslationEngine
import app.walsoup.serifu.settings.Settings
import app.walsoup.serifu.settings.isGeminiEndpoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class RemoteAiTranslationEngine(
    private val settingsProvider: () -> Settings,
    private val cache: TranslationCache = TranslationCache(),
) : TranslationEngine {

    override val id: EngineId = EngineId.AI_REMOTE

    /** What this model last accepted, so a refused parameter costs one failed request, not one per page. */
    @Volatile
    private var accepted: Pair<String, CallOptions>? = null

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /** The same rule the settings screens show, so the UI and the engine cannot disagree. */
    fun isConfigured(settings: Settings = settingsProvider()): Boolean = settings.apiConfigured

    /**
     * Non-secret identity of the remote configuration, mixed into cache keys so a
     * model, endpoint or effort change cannot serve translations from the old config.
     * The endpoint is hashed so query distinctions (api versions, regions) still
     * invalidate while credentials like Gemini's ?key= never appear in keys.
     */
    internal fun cacheConfigTag(settings: Settings = settingsProvider()): String =
        "${settings.aiModel.trim()}|${endpointFingerprint(settings.aiEndpoint)}|${settings.reasoningEffort.name}"

    private fun endpointFingerprint(endpoint: String): String {
        val normalized = endpoint.trim()
        if (normalized.isEmpty()) return ""
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    override suspend fun availability(
        source: SourceLanguage,
        target: String,
    ): EngineAvailability {
        return if (isConfigured()) {
            EngineAvailability.Ready
        } else {
            EngineAvailability.Unsupported("API endpoint or key not configured")
        }
    }

    override suspend fun translatePage(request: PageTranslationRequest): PageTranslationResult =
        withContext(Dispatchers.IO) {
            val settings = settingsProvider()
            if (!isConfigured(settings)) {
                throw IllegalStateException("API not configured")
            }
            val configTag = cacheConfigTag(settings)

            val translated = HashMap<Int, String>()
            val pending = ArrayList<app.serifu.core.translate.BubbleText>()
            for (bubble in request.bubbles) {
                if (bubble.text.isBlank()) continue
                val cached = cache.get(cacheKey(configTag, request, bubble.text))
                if (cached != null) {
                    translated[bubble.id] = cached
                } else {
                    pending.add(bubble)
                }
            }

            if (pending.isEmpty()) {
                return@withContext PageTranslationResult(id, translated)
            }

            // Bounded prompts: OCR garbage on a busy spread must not scale one
            // request's token cost and latency without limit.
            val budgets = pending.associate { it.id to it.charBudget }
            for (chunk in pending.chunked(Tuning.PROMPT_MAX_BUBBLES_PER_REQUEST)) {
                val prompt = PromptBuilder.buildStructured(request.copy(bubbles = chunk))
                val fallback = chunk.associate { it.id to it.text }
                val rawContent = withTimeout(Tuning.AI_REMOTE_TIMEOUT_MS) {
                    callApiWithFallback(settings, prompt.system, prompt.user)
                }
                val parsed = LlmResponseParser.parse(rawContent, fallback, budgets)
                // Kept as each chunk lands: if a later one fails, the retry only pays for the rest.
                for (bubble in chunk) {
                    val text = parsed[bubble.id] ?: bubble.text
                    translated[bubble.id] = text
                    if (text != bubble.text) cache.put(cacheKey(configTag, request, bubble.text), text)
                }
            }
            Log.i(TAG, "Translated ${pending.size} bubbles via AI")

            PageTranslationResult(id, translated)
        }

    /** The prompt mentions honorifics for Japanese only, so only there do they split the cache. */
    private fun cacheKey(configTag: String, request: PageTranslationRequest, text: String): String {
        val style = if (request.source == SourceLanguage.JA && !request.keepHonorifics) "|no-honorifics" else ""
        return cache.key(id, request.target, "$configTag$style|${request.source.tag}|$text")
    }

    private suspend fun callApiWithFallback(settings: Settings, system: String, user: String): String {
        val configTag = cacheConfigTag(settings)
        var options = accepted?.takeIf { it.first == configTag }?.second ?: CallOptions(
            effort = when (settings.reasoningEffort) {
                ReasoningEffort.AUTO -> null
                ReasoningEffort.NONE -> "none"
                ReasoningEffort.LOW -> "low"
                ReasoningEffort.MEDIUM -> "medium"
                ReasoningEffort.HIGH -> "high"
            },
        )
        while (true) {
            try {
                return callApi(settings, system, user, options).also { accepted = configTag to options }
            } catch (e: ApiException) {
                options = options.withoutRejected(e.statusCode, e.errorBody) ?: throw e
                Log.i(TAG, "Model rejected an optional parameter; retrying with $options")
            }
        }
    }

    private suspend fun callApi(settings: Settings, system: String, user: String, options: CallOptions): String {
        val apiKey = settings.aiApiKey.trim()
        val model = settings.aiModel.trim().ifEmpty { "gpt-4o-mini" }
        val rawEndpoint = settings.aiEndpoint.trim()

        val isGemini = isGeminiEndpoint(rawEndpoint)
        Log.i(
            TAG,
            if (isGemini) {
                "Calling Gemini (model comes from the endpoint URL), $options"
            } else {
                "Calling AI: model=$model, $options"
            },
        )

        val targetUrl = buildRemoteRequestUrl(rawEndpoint, apiKey)

        val requestBody = if (isGemini) {
            buildJsonObject {
                putJsonObject("systemInstruction") {
                    putJsonArray("parts") {
                        add(buildJsonObject { put("text", system) })
                    }
                }
                putJsonArray("contents") {
                    add(
                        buildJsonObject {
                            putJsonArray("parts") {
                                add(buildJsonObject { put("text", user) })
                            }
                        },
                    )
                }
                putJsonObject("generationConfig") {
                    if (options.temperature) put("temperature", 0.2)
                    if (options.jsonMode) put("responseMimeType", "application/json")
                    if (options.effort != null) {
                        putJsonObject("thinkingConfig") {
                            val budget = when (options.effort) {
                                "none" -> 0
                                "low" -> 1024
                                "medium" -> 4096
                                "high" -> 16384
                                else -> 0
                            }
                            put("thinkingBudget", budget)
                        }
                    }
                }
            }.toString()
        } else {
            // OpenAI-compatible format
            buildJsonObject {
                put("model", model)
                putJsonArray("messages") {
                    add(
                        buildJsonObject {
                            put("role", "system")
                            put("content", system)
                        },
                    )
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("content", user)
                        },
                    )
                }
                if (options.temperature) put("temperature", 0.2)
                if (options.jsonMode) {
                    putJsonObject("response_format") {
                        put("type", "json_object")
                    }
                }
                if (options.effort != null) {
                    put("reasoning_effort", options.effort)
                }
            }.toString()
        }

        val connection = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = Tuning.AI_REMOTE_TIMEOUT_MS.toInt()
            readTimeout = Tuning.AI_REMOTE_TIMEOUT_MS.toInt()
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (apiKey.isNotBlank()) {
                if (isGemini) {
                    // Header auth: a ?key= query parameter lands in server/proxy/CDN access logs.
                    setRequestProperty("x-goog-api-key", apiKey)
                } else {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
            }
        }

        return connection.useCancellable {
            connection.outputStream.use { os ->
                os.write(requestBody.toByteArray(Charsets.UTF_8))
                os.flush()
            }

            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                val errorStream = connection.errorStream ?: connection.inputStream
                val errorBody = errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                Log.w(TAG, "API call failed with status $responseCode: ${redactedErrorBody(errorBody)}")
                throw ApiException(responseCode, errorBody)
            }

            val responseBody = connection.inputStream.bufferedReader().use { it.readText() }
            extractTextContent(responseBody, isGemini)
        }
    }

    private fun extractTextContent(responseBody: String, isGemini: Boolean): String {
        val root = json.parseToJsonElement(responseBody).jsonObject
        return if (isGemini) {
            val candidates = root["candidates"]?.jsonArray
                ?: throw RuntimeException("No candidates in Gemini response")
            val firstCandidate = candidates.firstOrNull()?.jsonObject
                ?: throw RuntimeException("Empty candidates in Gemini response")
            val content = firstCandidate["content"]?.jsonObject
                ?: throw RuntimeException("Missing content in candidate")
            val parts = content["parts"]?.jsonArray
                ?: throw RuntimeException("Missing parts in content")
            // Thinking models put their reasoning in separate parts, and a long
            // answer can be split across several.
            parts.map { it.jsonObject }
                .filter { it["thought"]?.jsonPrimitive?.booleanOrNull != true }
                .mapNotNull { it["text"]?.jsonPrimitive?.contentOrNull }
                .joinToString("")
                .ifEmpty { throw RuntimeException("Missing text in part") }
        } else {
            val choices = root["choices"]?.jsonArray
                ?: throw RuntimeException("No choices in OpenAI response")
            val firstChoice = choices.firstOrNull()?.jsonObject
                ?: throw RuntimeException("Empty choices in response")
            val message = firstChoice["message"]?.jsonObject
                ?: throw RuntimeException("Missing message in choice")
            message["content"]?.jsonPrimitive?.contentOrNull
                ?: throw RuntimeException("Missing content in message")
        }
    }

    override fun close() {
        // No persistent resources to close
    }

    private companion object {
        const val TAG = "RemoteAiTranslate"
    }
}

internal fun buildRemoteRequestUrl(endpoint: String, apiKey: String): String {
    val raw = endpoint.trim()
    // Gemini authenticates via the x-goog-api-key header; the key must never be in the URL.
    if (isGeminiEndpoint(raw)) return raw
    if (raw.isEmpty()) return "https://api.openai.com/v1/chat/completions"
    // Azure and some gateways need a query (?api-version=...), which has to stay behind the path.
    val path = raw.substringBefore('#').substringBefore('?')
    val suffix = raw.substring(path.length)
    val base = path.trimEnd('/')
    return (if (base.endsWith(CHAT_COMPLETIONS)) base else base + CHAT_COMPLETIONS) + suffix
}

private const val CHAT_COMPLETIONS = "/chat/completions"

/** Self-hosted gateways echo request fragments in error bodies: truncate in release. */
internal fun redactedErrorBody(body: String): String =
    if (app.walsoup.serifu.BuildConfig.DEBUG) body else body.take(200)

private class ApiException(val statusCode: Int, val errorBody: String) :
    RuntimeException("AI API error ($statusCode): ${redactedErrorBody(errorBody)}")

/** Request parameters that improve the answer but that some models refuse outright. */
internal data class CallOptions(
    val effort: String? = null,
    val temperature: Boolean = true,
    val jsonMode: Boolean = true,
) {
    /**
     * These options minus the one the server complained about, or null when the
     * error is about something else. Every step removes something, so a retry
     * loop over this always ends.
     */
    fun withoutRejected(statusCode: Int, errorBody: String): CallOptions? {
        if (statusCode != 400 && statusCode != 422) return null
        fun mentions(vararg names: String) = names.any { errorBody.contains(it, ignoreCase = true) }
        return when {
            effort != null && mentions("reasoning_effort", "reasoning effort", "thinking_budget", "thinkingBudget", "thinkingConfig") ->
                copy(effort = if (effort == "none") "low" else null)
            temperature && mentions("temperature") -> copy(temperature = false)
            jsonMode && mentions("response_format", "json_object", "responseMimeType", "response_mime_type") ->
                copy(jsonMode = false)
            else -> null
        }
    }
}
