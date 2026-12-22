package app.walsoup.serifu.ui.settings

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineConnectionProbeTest {

    @Test
    fun blankEndpointProbesOpenAiDefault() {
        val request = buildProbeRequest("", "sk-test", "gpt-4o-mini")
        assertEquals("https://api.openai.com/v1/chat/completions", request.url)
        assertEquals("Bearer sk-test", request.headers["Authorization"])
        assertTrue(request.body.contains("\"model\":\"gpt-4o-mini\""))
    }

    @Test
    fun endpointPathIsCompletedToChatCompletions() {
        val request = buildProbeRequest("http://127.0.0.1:11434/v1", "", "qwen2.5:7b")
        assertEquals("http://127.0.0.1:11434/v1/chat/completions", request.url)
        assertFalse(request.headers.containsKey("Authorization"))
    }

    @Test
    fun modelNameIsJsonEscaped() {
        val request = buildProbeRequest("", "", "evil\"model\\x")
        assertTrue(request.body.contains("\"model\":\"evil\\\"model\\\\x\""))
    }

    @Test
    fun geminiKeepsItsUrlAndUsesHeaderAuth() {
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"
        val request = buildProbeRequest(endpoint, "key", "ignored")
        assertEquals(endpoint, request.url)
        assertEquals("key", request.headers["x-goog-api-key"])
        assertFalse(request.headers.containsKey("Authorization"))
        assertFalse(request.url.contains("key="))
    }

    @Test
    fun baseHostShowsDefaultForBlankEndpoint() {
        assertEquals("api.openai.com", probeBaseHost(""))
        assertEquals("api.openai.com", probeBaseHost("https://api.openai.com/v1/chat/completions"))
        assertEquals("127.0.0.1", probeBaseHost("http://127.0.0.1:11434/v1/chat/completions"))
        assertEquals("my-host.internal", probeBaseHost("my-host.internal:8080/v1"))
    }

    @Test
    fun successReportsMeasuredLatency() = runBlocking {
        val times = mutableListOf(1000L, 1450L)
        val result = probeEngineConnection(
            endpoint = "",
            apiKey = "sk-test",
            model = "gpt-4o-mini",
            transport = { _, _, _ -> ProbeHttpResponse(200) },
            clockMs = { times.removeAt(0) },
        )
        assertEquals(EngineProbeResult.Ok(450L), result)
    }

    @Test
    fun httpFailureReportsStatusCode() = runBlocking {
        val result = probeEngineConnection(
            endpoint = "",
            apiKey = "sk-bad",
            model = "gpt-4o-mini",
            transport = { _, _, _ -> ProbeHttpResponse(401) },
        )
        assertEquals(EngineProbeResult.HttpError(401), result)
    }

    @Test
    fun transportThrowReportsFailed() = runBlocking {
        val result = probeEngineConnection(
            endpoint = "",
            apiKey = "",
            model = "gpt-4o-mini",
            transport = { _, _, _ -> throw java.net.UnknownHostException("no dns") },
        )
        assertEquals(EngineProbeResult.Failed, result)
    }

    @Test
    fun modelsThatRefuseMaxTokensStillPass() = runBlocking {
        val bodies = mutableListOf<String>()
        val result = probeEngineConnection(
            endpoint = "",
            apiKey = "sk-test",
            model = "o4-mini",
            transport = { _, _, body ->
                bodies += body
                ProbeHttpResponse(if ("max_tokens" in body) 400 else 200)
            },
        )
        assertTrue(result is EngineProbeResult.Ok)
        assertEquals(2, bodies.size)
    }

    @Test
    fun leavingTheScreenIsNotReportedAsAFailedConnection() {
        try {
            runBlocking {
                probeEngineConnection(
                    endpoint = "",
                    apiKey = "",
                    model = "gpt-4o-mini",
                    transport = { _, _, _ -> throw kotlinx.coroutines.CancellationException("left") },
                )
            }
            org.junit.Assert.fail("expected cancellation")
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            assertEquals("left", cancelled.message)
        }
    }
}
