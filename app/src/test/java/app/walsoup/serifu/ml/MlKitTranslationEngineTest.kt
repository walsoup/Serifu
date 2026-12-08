package app.walsoup.serifu.ml

import app.serifu.core.model.BubbleKind
import app.serifu.core.model.SourceLanguage
import app.serifu.core.translate.BubbleText
import app.serifu.core.translate.PageTranslationRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class MlKitTranslationEngineTest {
    @Test
    fun verifiedSlotSkipsDownloadOnTheNextPage() = runBlocking {
        val session = FakeTranslateSession()
        val engine = engine(session)
        try {
            val first = engine.translatePage(page("一"))
            val second = engine.translatePage(page("二"))
            assertEquals("tr:一", first.byId[1])
            assertEquals("tr:二", second.byId[1])
            assertEquals(listOf(true), session.downloads)
            assertEquals(listOf("一", "二"), session.requests)
        } finally {
            engine.close()
        }
    }

    @Test
    fun missingModelClearsVerifiedFlagAndRetranslates() = runBlocking {
        val session = FakeTranslateSession()
        val engine = engine(session)
        try {
            engine.translatePage(page("一"))
            assertEquals(1, session.downloads.size)
            session.failTimes = 1
            val recovered = engine.translatePage(page("二"))
            assertEquals("tr:二", recovered.byId[1])
            assertEquals(listOf(true, true), session.downloads)
            assertEquals(listOf("一", "二", "二"), session.requests)
            engine.translatePage(page("三"))
            assertEquals(listOf(true, true), session.downloads)
            assertEquals(listOf("一", "二", "二", "三"), session.requests)
        } finally {
            engine.close()
        }
    }

    @Test
    fun repeatedTranslationFailureDegradesToSourceText() = runBlocking {
        val session = FakeTranslateSession()
        val engine = engine(session)
        try {
            engine.translatePage(page("一"))
            session.failTimes = 8
            val degraded = engine.translatePage(page("二"))
            assertEquals("二", degraded.byId[1])
            assertEquals(listOf(true, true), session.downloads)
            assertEquals(listOf("一", "二", "二"), session.requests)
            // cacheable = false: the source line is not cached, so the next page re-requests it
            session.failTimes = 0
            val retried = engine.translatePage(page("二"))
            assertEquals("tr:二", retried.byId[1])
            // the slot lost modelVerified on the second failure, so the pack is rechecked
            assertEquals(listOf(true, true, true), session.downloads)
            assertEquals(listOf("一", "二", "二", "二"), session.requests)
        } finally {
            engine.close()
        }
    }

    @Test
    fun pageStartPackFailureStillSurfacesTranslationUnavailable() = runBlocking {
        val session = FakeTranslateSession()
        session.downloadFails = true
        val engine = engine(session)
        try {
            engine.translatePage(page("一"))
            fail("expected TranslationUnavailable")
        } catch (unavailable: TranslationUnavailable) {
            assertEquals("Japanese", unavailable.languageName)
            assertEquals(UnavailableReason.MISSING_PACK, unavailable.reason)
        }
        assertEquals(listOf(true), session.downloads)
        assertTrue(session.requests.isEmpty())
    }

    @Test
    fun oneBubbleFailingTwiceDegradesWithoutLosingThePage() = runBlocking {
        val session = FakeTranslateSession()
        session.failFor = "二"
        session.failForTimes = 2
        val engine = engine(session)
        try {
            val first = engine.translatePage(pageOf("一", "二", "三"))
            assertEquals("tr:一", first.byId[1])
            assertEquals("二", first.byId[2])
            assertEquals("tr:三", first.byId[3])
            // page-start pack check plus the one recovery recheck, then the retry
            assertEquals(listOf(true, true), session.downloads)
            assertEquals(listOf("一", "二", "二", "三"), session.requests)

            // cacheable = false: the degraded bubble is re-requested instead of served from cache
            session.failForTimes = 0
            val second = engine.translatePage(pageOf("一", "二", "三"))
            assertEquals("tr:一", second.byId[1])
            assertEquals("tr:二", second.byId[2])
            assertEquals("tr:三", second.byId[3])
            assertEquals(listOf(true, true), session.downloads)
            assertEquals(listOf("一", "二", "二", "三", "二"), session.requests)
        } finally {
            engine.close()
        }
    }

    @Test
    fun cancellationIsNotTreatedAsAMissingModel() = runBlocking {
        val session = FakeTranslateSession()
        session.resultOf = { throw CancellationException("stop") }
        val engine = engine(session)
        try {
            engine.translatePage(page("一"))
            fail("expected cancellation")
        } catch (cancelled: CancellationException) {
            assertEquals("stop", cancelled.message)
            assertEquals(listOf(true), session.downloads)
        } finally {
            engine.close()
        }
    }

    private fun engine(session: FakeTranslateSession) = MlKitTranslationEngine(
        clock = { 0L },
        sessions = { _, _ -> session },
    )

    private fun page(text: String) = pageOf(text)

    private fun pageOf(vararg texts: String) = PageTranslationRequest(
        source = SourceLanguage.JA,
        target = "en",
        bubbles = texts.mapIndexed { index, text ->
            BubbleText(id = index + 1, kind = BubbleKind.DIALOGUE, text = text, charBudget = 32)
        },
        previousPageLines = emptyList(),
        keepHonorifics = false,
    )

    private class FakeTranslateSession : TranslateSession {
        val downloads = ArrayList<Boolean>()
        val requests = ArrayList<String>()
        var failTimes = 0
        var failFor: String? = null
        var failForTimes = 0
        var downloadFails = false
        var resultOf: (String) -> String = { "tr:$it" }

        override suspend fun downloadModelIfNeeded(requireWifi: Boolean) {
            downloads += requireWifi
            if (downloadFails) throw IllegalStateException("model pack unavailable")
        }

        override suspend fun translate(text: String): String {
            requests += text
            if (failTimes > 0) {
                failTimes--
                throw IllegalStateException("model pack missing")
            }
            val scripted = failFor
            if (scripted != null && scripted == text && failForTimes > 0) {
                failForTimes--
                throw IllegalStateException("translate failed for $text")
            }
            return resultOf(text)
        }

        override fun close() = Unit
    }
}
