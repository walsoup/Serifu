package app.walsoup.serifu.ui.settings

import app.walsoup.serifu.ml.buildRemoteRequestUrl
import app.walsoup.serifu.ml.useCancellable
import app.walsoup.serifu.settings.isGeminiEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Small "Test connection" probe for the Engine screen. Nothing in the
 * translation pipeline can ping an endpoint without translating a page, so
 * this sends one tiny prompt and reports the measured latency or the HTTP
 * status. The request builder and host parser are pure and unit-tested; only
 * the default transport touches the network.
 */

data class ProbeHttpResponse(val code: Int)

/** Injectable transport so tests can fake the network. */
typealias EngineProbeTransport = suspend (url: String, headers: Map<String, String>, body: String) -> ProbeHttpResponse

sealed interface EngineProbeResult {
    /** 2xx: latency was actually measured, never claimed. */
    data class Ok(val latencyMs: Long) : EngineProbeResult

    /** Reached the server, which refused: report the status code. */
    data class HttpError(val statusCode: Int) : EngineProbeResult

    /** DNS, timeout, TLS, or anything else before a status line. */
    data object Failed : EngineProbeResult
}

data class EngineProbeRequest(
    val url: String,
    val headers: Map<String, String>,
    val body: String,
    /** Sent once if [body] gets a 400: reasoning models refuse `max_tokens`. */
    val plainBody: String? = null,
)

/** Pure request builder: a tiny "hi" prompt using the configured model. */
internal fun buildProbeRequest(endpoint: String, apiKey: String, model: String): EngineProbeRequest {
    val key = apiKey.trim()
    val trimmedEndpoint = endpoint.trim()
    return if (isGeminiEndpoint(trimmedEndpoint)) {
        EngineProbeRequest(
            url = trimmedEndpoint,
            headers = buildMap {
                put("Content-Type", "application/json; charset=utf-8")
                if (key.isNotBlank()) put("x-goog-api-key", key)
            },
            body = """{"contents":[{"parts":[{"text":"hi"}]}]}""",
        )
    } else {
        val useModel = model.trim().ifEmpty { "gpt-4o-mini" }
        EngineProbeRequest(
            url = buildRemoteRequestUrl(trimmedEndpoint, key),
            headers = buildMap {
                put("Content-Type", "application/json; charset=utf-8")
                if (key.isNotBlank()) put("Authorization", "Bearer $key")
            },
            body = """{"model":"${jsonEscape(useModel)}","messages":[{"role":"user","content":"hi"}],"max_tokens":1}""",
            plainBody = """{"model":"${jsonEscape(useModel)}","messages":[{"role":"user","content":"hi"}]}""",
        )
    }
}

internal fun jsonEscape(raw: String): String = buildString(raw.length + 2) {
    for (ch in raw) {
        when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
        }
    }
}

/** Pure host extraction for the collapsed "Custom endpoint" row. */
internal fun probeBaseHost(endpoint: String): String {
    val raw = endpoint.trim()
    if (raw.isEmpty()) return "api.openai.com"
    try {
        val withScheme = if ("://" in raw) raw else "https://$raw"
        URL(withScheme).host?.takeIf { it.isNotBlank() }?.let { return it }
    } catch (_: Exception) {
        // Fall through to the manual strip below.
    }
    return raw.substringAfter("://").substringBefore("/").substringBefore("?").ifBlank { raw }
}

suspend fun probeEngineConnection(
    endpoint: String,
    apiKey: String,
    model: String,
    transport: EngineProbeTransport = ::defaultProbeTransport,
    clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
): EngineProbeResult = try {
    val request = buildProbeRequest(endpoint, apiKey, model)
    var start = clockMs()
    var response = transport(request.url, request.headers, request.body)
    if (response.code == 400 && request.plainBody != null) {
        start = clockMs()
        response = transport(request.url, request.headers, request.plainBody)
    }
    val latency = (clockMs() - start).coerceAtLeast(0L)
    if (response.code in 200..299) EngineProbeResult.Ok(latency) else EngineProbeResult.HttpError(response.code)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    EngineProbeResult.Failed
}

private suspend fun defaultProbeTransport(
    url: String,
    headers: Map<String, String>,
    body: String,
): ProbeHttpResponse = withContext(Dispatchers.IO) {
    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = PROBE_TIMEOUT_MS
        readTimeout = PROBE_TIMEOUT_MS
        doOutput = true
        headers.forEach { (name, value) -> setRequestProperty(name, value) }
    }
    connection.useCancellable {
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        ProbeHttpResponse(connection.responseCode)
    }
}

private const val PROBE_TIMEOUT_MS = 10_000
