package app.serifu.core.layout

import app.serifu.core.geometry.IntRect
import app.serifu.core.image.RowSpans
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LayoutEdgeCasesTest {
    private fun widthOf(text: String): Float = text.length * 10f

    @Test
    fun styledTextParsesSingleAndDoubleBoldWithoutEatingLiteralAsterisks() {
        val single = StyledText.parse("This is *very* important!", classicCaps = false)
        assertEquals("This is very important!", single.plain)
        assertEquals(listOf(8..11), single.boldRanges)

        val doubled = StyledText.parse("Say **NO!** right now", classicCaps = false)
        assertEquals("Say NO! right now", doubled.plain)
        assertEquals(listOf(4..6), doubled.boldRanges)

        val math = StyledText.parse("Compute 5 * 3 * 2 = 30", classicCaps = false)
        assertEquals("Compute 5 * 3 * 2 = 30", math.plain)
        assertTrue(math.boldRanges.isEmpty())

        val unmatched = StyledText.parse("Wait *what happened", classicCaps = false)
        assertEquals("Wait *what happened", unmatched.plain)
        assertTrue(unmatched.boldRanges.isEmpty())

        // Remapping bold across inserted line breaks preserves exact character indices.
        val multi = StyledText.parse("He said **do not move** now", classicCaps = false)
        val broken = "He said do\nnot move now"
        val remapped = multi.remapToBroken(broken)
        val boldSubstrings = remapped.map { broken.substring(it) }
        assertTrue(boldSubstrings.joinToString(" ").contains("do"))
        assertTrue(boldSubstrings.joinToString(" ").contains("not move"))
    }

    @Test
    fun balloonBreakHandlesTurkishLocaleAndTwoWordBalanceGuard() {
        val saved = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr"))
            val lines = BalloonBreak.lines("I WALK TO THE MARKET", 70f, ::widthOf)
            assertTrue(lines.none { it.equals("I", ignoreCase = true) })
        } finally {
            Locale.setDefault(saved)
        }
        // Two-word previous line starting with a function word must not strand "to" alone.
        val balanced = BalloonBreak.lines("to market now", 90f, ::widthOf)
        assertFalse(balanced.first().equals("to", ignoreCase = true), "stranded function word: $balanced")
    }

    @Test
    fun balloonBreakRespectsKinsokuSurrogatesThaiAndCompoundDelimiters() {
        // CJK kinsoku: closing punctuation '。' must not start a line.
        val jp = BalloonBreak.lines("おはよう。こんにちは。", 45f, ::widthOf, cjk = true)
        assertTrue(jp.size >= 2)
        assertTrue(jp.none { it.startsWith("。") }, "closing punctuation started line: $jp")

        // Surrogate pairs / emoji must stay intact (never split UTF-16 halves).
        val emojiText = "あ😀い😁う"
        val emojiLines = BalloonBreak.lines(emojiText, 25f, ::widthOf, cjk = true)
        assertEquals(emojiText, emojiLines.joinToString(""))
        for (line in emojiLines) {
            for (i in line.indices) {
                if (Character.isHighSurrogate(line[i])) {
                    assertTrue(i + 1 < line.length && Character.isLowSurrogate(line[i + 1]))
                }
            }
        }

        // Thai (spaceless script) wraps cleanly into multiple lines.
        val thai = "สวัสดีครับยินดีต้อนรับสู่โลกของมังงะ"
        val thaiLines = BalloonBreak.lines(thai, 80f, ::widthOf, cjk = false)
        assertTrue(thaiLines.size >= 3, "expected Thai to wrap cleanly, got $thaiLines")
        assertEquals(thai, thaiLines.joinToString(""))

        // Oversized em-dash / hyphenated compounds split cleanly at delimiters.
        val compound = BalloonBreak.lines("extraordinary—circumstances", 140f, ::widthOf)
        assertEquals(listOf("extraordinary—", "circumstances"), compound)
    }

    @Test
    fun balloonBreakLinesForWidthsShapesOvalProfiles() {
        val widths = floatArrayOf(60f, 130f, 60f)
        val lines = BalloonBreak.linesForWidths(
            "Wait right here for me okay",
            { i -> widths[i.coerceIn(0, widths.lastIndex)] },
            ::widthOf,
        )
        assertTrue(lines.size >= 3)
        assertTrue(widthOf(lines.first()) <= 60f, "top line exceeded oval tip width: $lines")
    }

    @Test
    fun bubbleCleanMultiSegmentPreservesConcaveNotchAndCoversEdgeGlyphs() {
        // Double-lobed snowman / figure-8 mask: two lobes side-by-side in rows 4..14
        // separated by an exterior concavity notch at x=14..18 (frame x=56..76).
        val h = 20
        val minX = IntArray(h) { -1 }
        val maxX = IntArray(h) { -1 }
        val segs = Array(h) { IntArray(0) }
        for (r in 2 until 18) {
            if (r in 6 until 14) {
                minX[r] = 4
                maxX[r] = 28
                segs[r] = intArrayOf(4, 12, 20, 28)
            } else {
                minX[r] = 6
                maxX[r] = 26
                segs[r] = intArrayOf(6, 26)
            }
        }
        val mask = RowSpans(0, 0, 32, h, minX, maxX, scale = 4, rowSegments = segs)
        val cover = IntRect(20, 24, 44, 52) // inside left lobe
        val contours = BubbleClean.contours(mask, cover)
        assertTrue(contours.isNotEmpty())
        // Source glyphs inside cover must be covered.
        assertTrue(contours.any { it.contains(cover.centerX.toFloat(), cover.centerY.toFloat()) })
        // Exterior concavity notch (x=64, y=40) must NOT be painted over!
        assertFalse(contours.any { it.contains(64f, 40f) }, "concave notch must stay uncovered")

        // Verify safeSpanAtY finds interior span cleanly.
        val span = BubbleClean.safeSpanAtY(contours, y = 40f, preferCenterX = 32f)
        assertNotNull(span)
        assertTrue(span.second <= 54f, "left lobe span must stop before concavity notch, got $span")
    }

    @Test
    fun bubbleCleanCoversGlyphsEvenWhenBoldInkTruncatedMaskMoreThanFourPixels() {
        // Mask shrunk on rows 8..12 because bold kanji blocked flood 12px inside coverRect.
        val h = 20
        val minX = IntArray(h) { 5 }
        val maxX = IntArray(h) { 25 }
        for (r in 8..12) {
            minX[r] = 12 // 48px, whereas cover starts at 32px (> 4px gap!)
        }
        val mask = RowSpans(0, 0, 32, h, minX, maxX, scale = 4)
        val cover = IntRect(32, 32, 88, 52)
        val contour = BubbleClean.contours(mask, cover).single()
        assertTrue(contour.contains(34f, 42f), "left edge of bold kanji must be completely covered")
        assertTrue(contour.contains(86f, 42f), "right edge of bold kanji must be completely covered")
    }
}
