package app.serifu.core.vision

import app.serifu.core.geometry.IntRect
import app.serifu.core.image.LumaImage
import app.serifu.core.image.RgbSampler
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TextRemovalTest {
    private class Page(val w: Int, val h: Int, paper: (Int, Int) -> Int = { _, _ -> 255 }) {
        val px = IntArray(w * h) { paper(it % w, it / w) }

        fun fill(rect: IntRect, luma: Int = 0) {
            for (y in rect.top until rect.bottom) for (x in rect.left until rect.right) px[y * w + x] = luma
        }

        /** A box-shaped glyph: strokes with a hollow middle, like most kanji. */
        fun glyph(left: Int, top: Int, size: Int = 30, luma: Int = 0) {
            fill(IntRect(left, top, left + size, top + 4), luma)
            fill(IntRect(left, top + size - 4, left + size, top + size), luma)
            fill(IntRect(left, top, left + 4, top + size), luma)
            fill(IntRect(left + size - 4, top, left + size, top + size), luma)
        }

        val luma get() = LumaImage(w, h, ByteArray(w * h) { px[it].toByte() })
        val rgb = object : RgbSampler {
            override val width = w
            override val height = h
            override fun argb(x: Int, y: Int): Int = (0xFF shl 24) or (px[y * w + x] * 0x010101)
        }
    }

    private fun line(text: String, box: IntRect, angle: Float = 0f) =
        OcrLine(text, box, 0.9f, angle, "ja", emptyList())

    private fun column(page: Page, glyphs: Int, left: Int = 100, top: Int = 40) {
        repeat(glyphs) { page.glyph(left, top + it * 34) }
    }

    @Test
    fun boxThatCutsThroughGlyphsGrowsToCoverThem() {
        val page = Page(240, 300).also { column(it, 4) }
        val grown = InkCover.grow(listOf(line("永禄大学", IntRect(104, 44, 126, 168))), page.luma, extendColumns = true)
        assertTrue(grown.lines.single().box.contains(IntRect(100, 40, 130, 172)), "got ${grown.lines.single().box}")
        assertTrue(grown.extended.isEmpty(), "no whole glyph was missing")
    }

    @Test
    fun smallBalloonAroundTheTextIsNotAbsorbed() {
        val page = Page(240, 300).also {
            it.glyph(100, 100)
            it.glyph(100, 134)
            it.fill(IntRect(92, 92, 138, 94))
            it.fill(IntRect(92, 170, 138, 172))
            it.fill(IntRect(92, 92, 94, 172))
            it.fill(IntRect(136, 92, 138, 172))
        }
        val box = IntRect(100, 100, 130, 164)
        assertEquals(box, InkCover.grow(listOf(line("ゴシ", box)), page.luma, true).lines.single().box)
    }

    @Test
    fun balloonHuggingItsTextIsTracedAlongItsCurve() {
        val inside = { x: Int, y: Int, grow: Int ->
            val dx = (x - 120f) / (28 + grow)
            val dy = (y - 150f) / (52 + grow)
            dx * dx + dy * dy <= 1f
        }
        val page = Page(240, 300) { x, y -> if (inside(x, y, 0)) 255 else if (inside(x, y, 3)) 0 else 150 }
        page.glyph(106, 116, size = 28)
        page.glyph(106, 156, size = 28)
        val text = IntRect(105, 115, 135, 185)
        val mask = assertNotNull(SnugBalloon.trace(page.luma, text, 28f))
        assertEquals(1, mask.scale)
        val box = assertNotNull(mask.boundingBoxFrame())
        assertTrue(IntRect(92, 98, 149, 203).contains(box) && box.height > 96 && box.width > 50, "got $box")
        val tip = 102 - mask.y0
        assertTrue(mask.maxX[tip] - mask.minX[tip] < 24, "the tip follows the curve")

        val open = Page(240, 300).also { it.glyph(106, 116) }
        assertNull(SnugBalloon.trace(open.luma, IntRect(106, 116, 136, 146), 28f))
    }

    @Test
    fun columnPicksUpGlyphsTheRecognizerDropped() {
        val page = Page(240, 320).also { column(it, 6) }
        val source = line("禄大学医", IntRect(100, 74, 130, 206))
        val grown = InkCover.grow(listOf(source), page.luma, extendColumns = true)
        assertEquals(IntRect(100, 40, 130, 240), grown.lines.single().box)
        assertSame(grown.lines.single(), grown.extended.single())
        val still = InkCover.grow(listOf(source), page.luma, extendColumns = false)
        assertEquals(source.box, still.lines.single().box)
    }

    @Test
    fun columnStopsAtOutlinesNeighboursAndDistantInk() {
        val outlined = Page(240, 320).also {
            column(it, 3)
            it.fill(IntRect(40, 150, 200, 154))
        }
        val box = IntRect(100, 40, 130, 138)
        assertEquals(box, InkCover.grow(listOf(line("永禄大", box)), outlined.luma, true).lines.single().box)

        val distant = Page(240, 320).also {
            column(it, 3)
            it.glyph(100, 190)
        }
        assertEquals(box, InkCover.grow(listOf(line("永禄大", box)), distant.luma, true).lines.single().box)

        val stacked = Page(240, 320).also { column(it, 6) }
        val below = IntRect(100, 142, 130, 240)
        val both = InkCover.grow(listOf(line("永禄大", box), line("学医学", below)), stacked.luma, true)
        assertEquals(listOf(box, below), both.lines.map { it.box })
    }

    @Test
    fun eraserClearsStrokesAndLeavesTheRestOfPlainPaperAlone() {
        val page = Page(200, 200).also { it.glyph(80, 80) }
        val area = IntRect(60, 60, 140, 140)
        val out = assertNotNull(
            GlyphEraser.erase(page.rgb, page.luma, area, listOf(IntRect(80, 80, 110, 110)), 30f),
        )
        for (y in area.top until area.bottom) {
            for (x in area.left until area.right) {
                val p = out[(y - area.top) * area.width + x - area.left]
                if (page.px[y * page.w + x] == 0) assertEquals(0xFFFFFFFF.toInt(), p, "stroke left at $x,$y")
            }
        }
        assertEquals(0, out[0], "paper away from the glyph is not repainted")
        assertEquals(0, out[35 * area.width + 35], "the hollow of the glyph is not repainted")
    }

    @Test
    fun eraserKeepsScreentoneAndItsGrain() {
        // 50% checker of 3 px dots drifting from light to mid grey, black lettering on top.
        val tone = { x: Int, y: Int -> 210 - y / 4 + if ((x / 3 + y / 3) % 2 == 0) 22 else -22 }
        val page = Page(260, 260, tone).also {
            it.glyph(110, 80)
            it.glyph(110, 116)
        }
        val area = IntRect(90, 60, 160, 170)
        val out = assertNotNull(
            GlyphEraser.erase(page.rgb, page.luma, area, listOf(IntRect(110, 80, 140, 146)), 30f),
        )
        var painted = 0
        var sum = 0L
        var expected = 0L
        var rough = 0
        for (y in area.top until area.bottom) {
            for (x in area.left until area.right) {
                val p = out[(y - area.top) * area.width + x - area.left]
                if (page.px[y * page.w + x] == 0) assertTrue(p != 0, "stroke left at $x,$y")
                if (p == 0) continue
                painted++
                sum += p and 0xFF
                expected += 210 - y / 4
                if (abs((p and 0xFF) - (210 - y / 4)) > 10) rough++
            }
        }
        assertTrue(painted < area.width * area.height * 0.6f, "dots were taken for lettering: $painted")
        assertTrue(abs(sum - expected) / painted.toFloat() < 8f, "tone shifted by ${(sum - expected) / painted}")
        assertTrue(rough > painted * 0.5f, "grain was flattened: $rough of $painted")
    }

    @Test
    fun eraserDeclinesWhenThereIsNothingToLift() {
        val page = Page(120, 120)
        val area = IntRect(20, 20, 100, 100)
        assertNull(GlyphEraser.erase(page.rgb, page.luma, area, listOf(area), 30f))
        assertNull(GlyphEraser.erase(page.rgb, page.luma, IntRect.Empty, emptyList(), 30f))
    }

    @Test
    fun statusBarTextIsDroppedButPageTextUnderItStays() {
        val clock = line("5G", IntRect(800, 20, 860, 60))
        val dialogue = line("永禄大学", IntRect(400, 10, 460, 140))
        val page = line("今", IntRect(400, 900, 440, 940))
        val gesture = line("一", IntRect(400, 2370, 700, 2390))
        val kept = LineFilter.outsideBars(listOf(clock, dialogue, page, gesture), 80, 48, 2400)
        assertEquals(listOf(dialogue, page), kept)
        assertEquals(4, LineFilter.outsideBars(listOf(clock, dialogue, page, gesture), 0, 0, 2400).size)
    }

    @Test
    fun extendedColumnAcceptsOnlyALongerReadingOfTheSameText() {
        val grown = line("大学医学部", IntRect(100, 40, 130, 244))
        assertTrue(VerticalRetileMath.shouldAcceptExtension(grown, "大学医学部卒", 0.9f))
        assertFalse(VerticalRetileMath.shouldAcceptExtension(grown, "大学医学部", 0.9f))
        assertFalse(VerticalRetileMath.shouldAcceptExtension(grown, "全然違う文章", 0.9f))
    }

    @Test
    fun shadedPanelIsNotMistakenForABalloon() {
        fun region(shade: (Int, Int) -> Int): BubbleRegionEstimator.RegionResult {
            val page = Page(400, 400, shade).also { p ->
                // Closed outline, so only the tone inside tells the two cases apart.
                p.fill(IntRect(100, 80, 300, 84))
                p.fill(IntRect(100, 316, 300, 320))
                p.fill(IntRect(100, 80, 104, 320))
                p.fill(IntRect(296, 80, 300, 320))
                column(p, 4, left = 185, top = 130)
            }
            val quarter = LumaImage(
                100,
                100,
                ByteArray(100 * 100) { i ->
                    var sum = 0
                    for (dy in 0 until 4) for (dx in 0 until 4) sum += page.px[(i / 100 * 4 + dy) * 400 + i % 100 * 4 + dx]
                    (sum / 16).toByte()
                },
            )
            return BubbleRegionEstimator.estimate(
                quarter, IntRect(185, 130, 215, 262), charSizePx = 30f, padPx = 8, full = page.luma,
            )
        }
        assertNotNull(region { _, _ -> 245 }.mask)
        assertNull(region { _, y -> 250 - y / 8 }.mask)
    }
}
