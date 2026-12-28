package app.serifu.core.vision

import app.serifu.core.geometry.IntRect
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SelfDetectionTest {
    private val box = IntRect(0, 0, 10, 10)

    @Test
    fun twoLatinLinesMatchingShownLetteringLeak() {
        val lines = listOf(
            line("Hello there friend"),
            line("GOOD MORNING EVERYONE"),
        )
        val shown = listOf("Hello there friend, extra", "good morning everyone else")
        assertTrue(SelfDetection.leaked(lines, shown))
    }

    @Test
    fun accentsCurlyQuotesAndEllipsesAreStillOurLettering() {
        val lines = listOf(line("Ça ne m’étonne pas"), line("Où étais-tu passé…"))
        assertTrue(SelfDetection.leaked(lines, listOf("Ça ne m’étonne pas du tout", "Où étais-tu passé…")))
    }

    @Test
    fun untranslatedSourceTextOnScreenIsNotALeak() {
        // A bubble the engine could not translate keeps its Japanese text. Reading the same
        // Japanese off the real page must not cost a second screenshot every time.
        val page = listOf("お前はもう死んでいる", "なんだと、貴様")
        assertFalse(SelfDetection.leaked(page.map { line(it) }, page))
    }

    @Test
    fun twoCharacterLinesNeverCountAsHits() {
        val lines = listOf(line("OK"), line("GO"))
        val shown = listOf("OK Computer says hi", "GO away now please")
        assertFalse(SelfDetection.leaked(lines, shown))
    }

    @Test
    fun oneMatchOrJapaneseDoesNotLeak() {
        assertFalse(SelfDetection.leaked(listOf(line("Hello there friend")), listOf("Hello there friend")))
        assertFalse(
            SelfDetection.leaked(
                listOf(line("おはよう"), line("待って")),
                listOf("Hello there", "Good morning"),
            ),
        )
        assertFalse(SelfDetection.leaked(listOf(line("Hello"), line("There")), emptyList()))
    }

    private fun line(text: String) = OcrLine(text, box, confidence = 0.9f, angleDeg = 0f, language = "en", symbolBoxes = emptyList())
}
