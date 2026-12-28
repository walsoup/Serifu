package app.walsoup.serifu.ml

import app.serifu.core.Tuning
import app.serifu.core.model.BubbleKind
import app.serifu.core.model.ReasoningEffort
import app.serifu.core.model.SourceLanguage
import app.serifu.core.translate.BubbleText
import app.serifu.core.translate.PageTranslationRequest
import app.walsoup.serifu.settings.Settings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Sends real requests to a one-connection-at-a-time server on the loopback address. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class RemoteAiTranslationEngineHttpTest {
    private val server = FakeServer()

    @After
    fun stop() = server.close()

    @Test
    fun refusedParameterIsDroppedOnceAndRemembered() = runBlocking {
        server.reply = { body ->
            if ("\"temperature\"" in body) {
                400 to """{"error":{"message":"Unsupported value: 'temperature' does not support 0.2"}}"""
            } else {
                200 to openAi("Morning!")
            }
        }
        val engine = engine()

        assertEquals("Morning!", engine.translatePage(page("一")).byId[1])
        assertEquals(2, server.bodies.size)

        assertEquals("Morning!", engine.translatePage(page("二")).byId[1])
        assertEquals("the second page must not repeat the refused request", 3, server.bodies.size)
        assertFalse("\"temperature\"" in server.bodies.last())
        assertTrue("other options stay", "response_format" in server.bodies.last())
    }

    @Test
    fun wrongKeyFailsWithoutRetrying() = runBlocking {
        server.reply = { 401 to """{"error":{"message":"bad key"}}""" }
        try {
            engine().translatePage(page("一"))
            fail("expected an API error")
        } catch (expected: RuntimeException) {
            assertTrue(expected.message, "401" in expected.message.orEmpty())
        }
        assertEquals(1, server.bodies.size)
    }

    @Test
    fun honorificsChoiceIsNotAnsweredFromTheOtherStylesCache() = runBlocking {
        server.reply = { body -> 200 to openAi(if ("Keep Japanese honorifics" in body) "Tanaka-san!" else "Tanaka!") }
        val engine = engine()
        val kept = page("田中さん！")
        val dropped = kept.copy(keepHonorifics = false)

        assertEquals("Tanaka-san!", engine.translatePage(kept).byId[1])
        assertEquals("Tanaka!", engine.translatePage(dropped).byId[1])
        assertEquals(2, server.bodies.size)

        assertEquals("Tanaka-san!", engine.translatePage(kept).byId[1])
        assertEquals("Tanaka!", engine.translatePage(dropped).byId[1])
        assertEquals("both answers are remembered", 2, server.bodies.size)
    }

    @Test
    fun finishedChunksSurviveALaterFailure() = runBlocking {
        val bubbles = (1..Tuning.PROMPT_MAX_BUBBLES_PER_REQUEST + 5).map {
            BubbleText(it, BubbleKind.DIALOGUE, "台詞[$it]", 20)
        }
        val request = page("").copy(bubbles = bubbles)
        // The first chunk is answered in full, the second one is refused.
        server.reply = { if (server.bodies.size == 1) 200 to openAi(1..bubbles.size) else 500 to "busy" }
        val engine = engine()
        try {
            engine.translatePage(request)
            fail("the second chunk was refused")
        } catch (expected: RuntimeException) {
            assertTrue(expected.message, "500" in expected.message.orEmpty())
        }

        server.reply = { 200 to openAi(1..bubbles.size) }
        val result = engine.translatePage(request)
        assertEquals("only the refused chunk is asked again", 3, server.bodies.size)
        assertFalse("台詞[1]" in server.bodies.last())
        assertTrue("台詞[${bubbles.size}]" in server.bodies.last())
        assertEquals("line 1", result.byId[1])
        assertEquals("line ${bubbles.size}", result.byId[bubbles.size])
    }

    private fun engine() = RemoteAiTranslationEngine(
        settingsProvider = {
            Settings(
                aiEndpoint = "http://127.0.0.1:${server.port}/v1",
                aiModel = "test-model",
                reasoningEffort = ReasoningEffort.AUTO,
            )
        },
    )

    private fun openAi(text: String) =
        """{"choices":[{"message":{"content":"{\"t\":[{\"id\":1,\"text\":\"$text\"}]}"}}]}"""

    private fun openAi(ids: IntRange): String {
        val lines = ids.joinToString(",") { "{\\\"id\\\":$it,\\\"text\\\":\\\"line $it\\\"}" }
        return "{\"choices\":[{\"message\":{\"content\":\"{\\\"t\\\":[$lines]}\"}}]}"
    }

    private fun page(text: String) = PageTranslationRequest(
        source = SourceLanguage.JA,
        target = "en",
        bubbles = listOf(BubbleText(1, BubbleKind.DIALOGUE, text, 20)),
        previousPageLines = emptyList(),
        keepHonorifics = true,
    )

    private class FakeServer {
        private val socket = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val bodies = CopyOnWriteArrayList<String>()

        @Volatile var reply: (String) -> Pair<Int, String> = { 500 to "" }

        init {
            thread(isDaemon = true) {
                try {
                    while (true) serveOne()
                } catch (_: IOException) {
                    // Closed by the test.
                }
            }
        }

        fun close() = socket.close()

        private fun serveOne() = socket.accept().use { client ->
            val input = BufferedInputStream(client.getInputStream())
            var length = 0
            while (true) {
                val line = input.readLine()
                if (line.isEmpty()) break
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    length = line.substringAfter(':').trim().toInt()
                }
            }
            val body = String(input.readNBytes(length), Charsets.UTF_8)
            bodies += body
            val (status, text) = reply(body)
            val bytes = text.toByteArray()
            client.getOutputStream().apply {
                write("HTTP/1.1 $status X\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                write(bytes)
                flush()
            }
        }

        private fun InputStream.readLine(): String {
            val line = StringBuilder()
            while (true) {
                val next = read()
                if (next < 0 || next == '\n'.code) return line.toString().trimEnd('\r')
                line.append(next.toChar())
            }
        }
    }
}
