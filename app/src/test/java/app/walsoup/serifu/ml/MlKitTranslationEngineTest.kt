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
    fun repeatedTranslationFailureThrowsInsteadOfReturningSource() = runBlocking {
        val session = FakeTranslateSession()
        val engine = engine(session)
        try {
            engine.translatePage(page("一"))
            session.failTimes = 8
            try {
                engine.translatePage(page("二"))
                fail("expected TranslationUnavailable")
            } catch (unavailable: TranslationUnavailable) {
                assertEquals("Japanese", unavailable.languageName)
                assertEquals(UnavailableReason.MISSING_PACK, unavailable.reason)
            }
            assertEquals(listOf(true, true), session.downloads)
            val downloadsBeforeRetry = session.downloads.size
            try {
                engine.translatePage(page("三"))
                fail("expected TranslationUnavailable")
            } catch (unavailable: TranslationUnavailable) {
                assertEquals(UnavailableReason.MISSING_PACK, unavailable.reason)
            }
            assertTrue(session.downloads.size > downloadsBeforeRetry)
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

    private fun page(text: String) = PageTranslationRequest(
        source = SourceLanguage.JA,
        target = "en",
        bubbles = listOf(BubbleText(id = 1, kind = BubbleKind.DIALOGUE, text = text, charBudget = 32)),
        previousPageLines = emptyList(),
        keepHonorifics = false,
    )

    private class FakeTranslateSession : TranslateSession {
        val downloads = ArrayList<Boolean>()
        val requests = ArrayList<String>()
        var failTimes = 0
        var resultOf: (String) -> String = { "tr:$it" }

        override suspend fun downloadModelIfNeeded(requireWifi: Boolean) {
            downloads += requireWifi
        }

        override suspend fun translate(text: String): String {
            requests += text
            if (failTimes > 0) {
                failTimes--
                throw IllegalStateException("model pack missing")
            }
            return resultOf(text)
        }

        override fun close() = Unit
    }
}
