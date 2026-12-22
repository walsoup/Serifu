package app.walsoup.serifu.ml

import app.serifu.core.model.BubbleKind
import app.serifu.core.model.SourceLanguage
import app.serifu.core.translate.BubbleText
import app.serifu.core.translate.PageTranslationRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Drives the engine with a scripted native layer; JNI calls block and cannot be cancelled. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class BergamotTranslationEngineTest {
    private val runtime = FakeRuntime()

    @Before
    fun installModel() {
        deleteModels()
        val dir = File(RuntimeEnvironment.getApplication().filesDir, "bergamot/ja-en/base-memory")
        dir.mkdirs()
        File(dir, "model.jaen.bin").writeText("m")
        File(dir, "lex.jaen.bin").writeText("l")
        File(dir, "vocab.jaen.spm").writeText("v")
    }

    @After
    fun cleanUp() {
        runtime.gate.countDown()
        deleteModels()
    }

    private fun deleteModels() {
        File(RuntimeEnvironment.getApplication().filesDir, "bergamot").deleteRecursively()
    }

    @Test
    fun modelIsLoadedOnceAndFreedOnClose() = runBlocking {
        val engine = engine()
        assertEquals("EN:一", engine.translatePage(page("一")).byId[1])
        assertEquals("EN:二", engine.translatePage(page("二")).byId[1])
        assertEquals(1, runtime.loads)
        engine.close()
        assertTrue(runtime.freed.await(5, TimeUnit.SECONDS))
        assertEquals(listOf(1L), runtime.freedHandles)
    }

    @Test
    fun timedOutCallReturnsPromptlyAndKeepsTheModel() = runBlocking {
        val engine = engine(translateTimeoutMs = 150)
        engine.translatePage(page("温"))
        runtime.blockOn = "遅"

        withTimeout(5_000) { assertFails { engine.translatePage(page("遅")) } }
        assertEquals("the native call must still be blocked", 0L, runtime.entered.count)
        assertEquals(1L, runtime.gate.count)
        // The thread is still inside the slow call: fail at once instead of queueing behind it.
        val before = System.nanoTime()
        assertFails { engine.translatePage(page("次")) }
        assertTrue((System.nanoTime() - before) / 1_000_000 < 120)

        runtime.gate.countDown()
        withTimeout(5_000) {
            while (true) {
                val text = try {
                    engine.translatePage(page("後")).byId[1]
                } catch (_: IllegalStateException) {
                    kotlinx.coroutines.delay(10)
                    continue
                }
                assertEquals("EN:後", text)
                break
            }
        }
        assertEquals("a timeout must not cost a model reload", 1, runtime.loads)
        engine.close()
    }

    @Test
    fun cancelledPageDoesNotWaitForTheNativeCall() = runBlocking {
        val engine = engine()
        engine.translatePage(page("温"))
        runtime.blockOn = "遅"
        val job = CoroutineScope(Dispatchers.Default + Job()).launch { engine.translatePage(page("遅")) }
        assertTrue(runtime.entered.await(5, TimeUnit.SECONDS))
        withTimeout(2_000) { job.cancelAndJoin() }
        assertEquals("the native call must still be blocked", 1L, runtime.gate.count)
        runtime.gate.countDown()
        assertEquals("EN:次", engine.translatePage(page("次")).byId[1])
        engine.close()
    }

    @Test
    fun nativeFailureReachesTheCaller() = runBlocking {
        val engine = engine()
        runtime.failOn = "壊"
        try {
            engine.translatePage(page("壊"))
            fail("expected the native error")
        } catch (expected: RuntimeException) {
            assertEquals("native", expected.message)
        }
        assertEquals("EN:一", engine.translatePage(page("一")).byId[1])
        engine.close()
    }

    private suspend fun assertFails(block: suspend () -> Unit) {
        try {
            block()
        } catch (_: IllegalStateException) {
            return
        }
        fail("expected IllegalStateException")
    }

    private fun engine(translateTimeoutMs: Long = 10_000) = BergamotTranslationEngine(
        models = BergamotModelManager(RuntimeEnvironment.getApplication()),
        runtime = runtime,
        translateTimeoutMs = translateTimeoutMs,
    )

    private fun page(text: String) = PageTranslationRequest(
        source = SourceLanguage.JA,
        target = "en",
        bubbles = listOf(BubbleText(1, BubbleKind.DIALOGUE, text, 20)),
        previousPageLines = emptyList(),
        keepHonorifics = true,
    )

    private class FakeRuntime : BergamotRuntime {
        val gate = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val freed = CountDownLatch(1)
        val freedHandles = CopyOnWriteArrayList<Long>()
        @Volatile var loads = 0
        @Volatile var blockOn: String? = null
        @Volatile var failOn: String? = null

        override val available = true

        override fun load(configYaml: String): Long {
            loads += 1
            return loads.toLong()
        }

        override fun translate(handle: Long, texts: Array<String>): Array<String> {
            if (failOn in texts) throw RuntimeException("native")
            if (blockOn in texts) {
                entered.countDown()
                gate.await(10, TimeUnit.SECONDS)
            }
            return Array(texts.size) { "EN:${texts[it]}" }
        }

        override fun translatePivot(first: Long, second: Long, texts: Array<String>): Array<String> =
            translate(first, texts)

        override fun free(handle: Long) {
            freedHandles += handle
            freed.countDown()
        }
    }
}
