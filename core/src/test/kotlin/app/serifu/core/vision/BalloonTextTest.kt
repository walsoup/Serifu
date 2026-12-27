package app.serifu.core.vision

import app.serifu.core.geometry.IntRect
import app.serifu.core.image.LumaImage
import app.serifu.core.image.RgbSampler
import app.serifu.core.layout.BubbleClean
import app.serifu.core.model.SourceLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BalloonTextTest {
    private class Page(val w: Int, val h: Int, paper: (Int, Int) -> Int = { _, _ -> 255 }) {
        val px = IntArray(w * h) { paper(it % w, it / w) }

        /** Colour of the light pixels in [rgb]; grey when null. */
        var paperColour: ((Int, Int) -> Int)? = null

        /** Straight-edged outline around [inner]. */
        fun frame(inner: IntRect, border: Int = 3) {
            fill(IntRect(inner.left - border, inner.top - border, inner.right + border, inner.top), 20)
            fill(IntRect(inner.left - border, inner.bottom, inner.right + border, inner.bottom + border), 20)
            fill(IntRect(inner.left - border, inner.top, inner.left, inner.bottom), 20)
            fill(IntRect(inner.right, inner.top, inner.right + border, inner.bottom), 20)
        }

        fun fill(rect: IntRect, luma: Int = 0) {
            for (y in rect.top.coerceAtLeast(0) until rect.bottom.coerceAtMost(h)) {
                for (x in rect.left.coerceAtLeast(0) until rect.right.coerceAtMost(w)) {
                    px[y * w + x] = luma
                }
            }
        }

        /** Closed rectangular/oval balloon border with white interior. */
        fun oval(cx: Int, cy: Int, rx: Int, ry: Int, border: Int = 2, gap: ((Int, Int) -> Boolean)? = null) {
            for (y in (cy - ry - border).coerceAtLeast(0)..(cy + ry + border).coerceAtMost(h - 1)) {
                for (x in (cx - rx - border).coerceAtLeast(0)..(cx + rx + border).coerceAtMost(w - 1)) {
                    val dx = (x - cx).toFloat() / rx
                    val dy = (y - cy).toFloat() / ry
                    val d = dx * dx + dy * dy
                    val dxOut = (x - cx).toFloat() / (rx + border)
                    val dyOut = (y - cy).toFloat() / (ry + border)
                    val dOut = dxOut * dxOut + dyOut * dyOut
                    if (d <= 1f) {
                        px[y * w + x] = 255
                    } else if (dOut <= 1f && (gap == null || !gap(x, y))) {
                        px[y * w + x] = 20
                    }
                }
            }
        }

        /** Hollow square glyph with strokes matching kanji/kana ink density. */
        fun glyph(left: Int, top: Int, size: Int = 22, luma: Int = 20) {
            fill(IntRect(left, top, left + size, top + 3), luma)
            fill(IntRect(left, top + size - 3, left + size, top + size), luma)
            fill(IntRect(left, top, left + 3, top + size), luma)
            fill(IntRect(left + size - 3, top, left + size, top + size), luma)
        }

        fun column(left: Int, top: Int, count: Int, size: Int = 22, gap: Int = 4) {
            repeat(count) { i -> glyph(left, top + i * (size + gap), size) }
        }

        val luma get() = LumaImage(w, h, ByteArray(w * h) { px[it].toByte() })

        val quarter get(): LumaImage {
            val qw = w / 4
            val qh = h / 4
            val out = ByteArray(qw * qh)
            for (qy in 0 until qh) {
                for (qx in 0 until qw) {
                    var sum = 0
                    for (dy in 0..3) for (dx in 0..3) sum += px[(qy * 4 + dy) * w + (qx * 4 + dx)]
                    out[qy * qw + qx] = (sum / 16).toByte()
                }
            }
            return LumaImage(qw, qh, out)
        }

        val rgb = object : RgbSampler {
            override val width = w
            override val height = h
            override fun argb(x: Int, y: Int): Int {
                val luma = px[y * w + x]
                return paperColour?.takeIf { luma > 150 }?.invoke(x, y) ?: ((0xFF shl 24) or (luma * 0x010101))
            }
        }
    }

    private fun line(text: String, box: IntRect, angle: Float = 0f, lang: String = "ja") =
        OcrLine(text, box, 0.9f, angle, lang, emptyList())

    @Test
    fun sidewaysRowBoxesAcrossStaggeredColumnsAreReplacedByRealVerticalColumns() {
        val page = Page(800, 800) { _, _ -> 180 }
        page.oval(200, 200, rx = 85, ry = 120)
        // Three staggered vertical columns: right (2 glyphs), middle (6 glyphs), left (4 glyphs).
        page.column(left = 230, top = 115, count = 2, size = 20, gap = 4)
        page.column(left = 200, top = 122, count = 6, size = 20, gap = 4)
        page.column(left = 170, top = 118, count = 4, size = 20, gap = 4)

        // ML Kit misreads the top across all 3 columns as a sideways horizontal box, skipping the bottom glyphs.
        val sideways = line("ださう", IntRect(170, 115, 250, 162))
        val plan = BalloonText.plan(listOf(sideways), page.luma, SourceLanguage.JA)

        assertEquals(1, plan.balloons.size)
        assertTrue(plan.ready.isEmpty(), "sideways row should be dropped from ready")
        assertEquals(3, plan.blank.size, "expected 3 real columns, got ${plan.blank.map { it.box }}")
        // Columns must be right-to-left and cover all glyphs including the skipped bottom ones.
        val xs = plan.blank.map { it.box.centerX }
        assertTrue(xs[0] > xs[1] && xs[1] > xs[2], "expected right-to-left order, got $xs")
        assertTrue(plan.blank[1].box.bottom >= 260, "middle column must include skipped bottom glyphs: ${plan.blank[1].box}")

        // Simulate VerticalRetiler reading the 3 blank columns, then settle and cluster.
        val read = listOf(
            plan.blank[0].copy(text = "うん", confidence = 0.9f),
            plan.blank[1].copy(text = "さっきまで当直", confidence = 0.9f),
            plan.blank[2].copy(text = "だったから", confidence = 0.9f),
        )
        val settled = BalloonText.settle(plan, plan.ready, read)
        val outcome = SpeechBubbleClusterer.clusterWithVision(
            settled,
            ClusterConfig(SourceLanguage.JA, page.w, page.h, patchPadPx = 6, skipLatin = true, pill = null),
            VisionInputs(page.luma, page.quarter, page.rgb, refUnit = 1f, balloons = plan.balloons),
        )
        assertEquals(1, outcome.clusters.size)
        assertEquals("うんさっきまで当直だったから", outcome.clusters.single().sourceText)
        assertNotNull(outcome.clusters.single().bubbleMask)
        assertEquals(1, outcome.clusters.single().bubbleMask?.scale)
    }

    @Test
    fun cleanColumnIsKeptWhileSkippedNeighbourColumnIsQueuedForRetile() {
        val page = Page(800, 800) { _, _ -> 180 }
        page.oval(200, 200, rx = 70, ry = 100)
        page.column(left = 212, top = 125, count = 5, size = 20, gap = 4) // right col (read cleanly)
        page.column(left = 182, top = 125, count = 4, size = 20, gap = 4) // left col (missed by ML Kit)

        val goodRight = line("眠そうだな", IntRect(212, 125, 232, 241))
        val plan = BalloonText.plan(listOf(goodRight), page.luma, SourceLanguage.JA)

        assertEquals(1, plan.balloons.size)
        assertEquals(1, plan.ready.size, "well-read right column should stay in ready")
        assertEquals(1, plan.blank.size, "only the missed left column should be queued")
        assertTrue(plan.blank.single().box.centerX < goodRight.box.centerX)
    }

    @Test
    fun balloonWithNarrowPenLiftGapOrOpenTailIsBridgedWithoutLeaking() {
        val page = Page(400, 400) { _, _ -> 255 } // open white background outside the balloon
        // Oval with a 6px pen-lift gap at the bottom.
        page.oval(200, 200, rx = 75, ry = 95) { x, y -> y > 280 && x in 197..202 }
        page.column(left = 210, top = 135, count = 5, size = 20, gap = 4)
        page.column(left = 180, top = 135, count = 5, size = 20, gap = 4)

        val sideways = line("手教", IntRect(180, 135, 230, 155))
        val plan = BalloonText.plan(listOf(sideways), page.luma, SourceLanguage.JA)

        assertEquals(1, plan.balloons.size, "gap-bridging should seal the 6px pen-lift")
        val maskBox = assertNotNull(plan.balloons.single().mask.boundingBoxFrame())
        assertTrue(maskBox.width in 130..170 && maskBox.height in 170..210, "unexpected mask $maskBox")
        assertEquals(2, plan.blank.size)
    }

    @Test
    fun openTailInsideEnclosedPanelShrinksToTrueBalloonInsteadOfSwallowingPanel() {
        val page = Page(420, 420) { _, _ -> 180 }
        // Outer white panel box (e.g. bathroom floor) around the balloon.
        page.fill(IntRect(60, 60, 360, 360), luma = 255)
        // Small oval balloon with a 5px open tail at the top.
        page.oval(140, 210, rx = 42, ry = 80) { x, y -> y < 140 && x in 138..142 }
        page.column(left = 130, top = 155, count = 4, size = 20, gap = 5)

        val col = line("オレもさ", IntRect(130, 155, 150, 250))
        val plan = BalloonText.plan(listOf(col), page.luma, SourceLanguage.JA)

        assertEquals(1, plan.balloons.size)
        val maskBox = assertNotNull(plan.balloons.single().mask.boundingBoxFrame())
        assertTrue(maskBox.width < 110 && maskBox.height < 190, "must not swallow outer panel: $maskBox")
        assertEquals(1, plan.balloons.single().columns.size)
        assertTrue(plan.blank.isEmpty(), "well-read single column needs no retile")
    }

    @Test
    fun straySpecksAndDistantLinesAreIgnoredWhenFindingColumns() {
        val page = Page(800, 800) { _, _ -> 180 }
        page.oval(200, 200, rx = 95, ry = 130)
        page.column(left = 208, top = 110, count = 4, size = 20, gap = 4)
        page.column(left = 178, top = 110, count = 3, size = 20, gap = 4)
        // Stray 3x2 speck near the left wall and a distant shading stroke below the text.
        page.fill(IntRect(120, 115, 123, 117), luma = 20)
        page.fill(IntRect(215, 275, 245, 285), luma = 20)

        val sideways = line("勝じ", IntRect(178, 110, 228, 130))
        val plan = BalloonText.plan(listOf(sideways), page.luma, SourceLanguage.JA)

        assertEquals(1, plan.balloons.size)
        assertEquals(2, plan.blank.size, "stray speck and distant line must not create or break columns")
    }

    @Test
    fun horizontalTextInClosedBalloonIsLeftUntouched() {
        val page = Page(800, 600) { _, _ -> 180 }
        page.oval(200, 150, rx = 120, ry = 70)
        // Two horizontal rows of 5 glyphs each (row gap 12px > horizontal char gap 4px).
        repeat(5) { i -> page.glyph(125 + i * 26, 118, size = 22) }
        repeat(5) { i -> page.glyph(125 + i * 26, 152, size = 22) }

        val row1 = line("こんにちは", IntRect(125, 118, 251, 140))
        val row2 = line("元気ですか", IntRect(125, 152, 251, 174))
        val plan = BalloonText.plan(listOf(row1, row2), page.luma, SourceLanguage.JA)

        assertEquals(1, plan.balloons.size)
        assertTrue(plan.balloons.single().columns.isEmpty(), "horizontal text must not be split into vertical columns")
        assertEquals(2, plan.ready.size)
        assertTrue(plan.blank.isEmpty())
    }

    @Test
    fun rubyColumnBesideMainColumnIsExcluded() {
        val page = Page(800, 800) { _, _ -> 180 }
        page.oval(200, 200, rx = 80, ry = 110)
        // Main column (22px wide) with narrow furigana column (8px wide) immediately to its right.
        page.column(left = 190, top = 120, count = 4, size = 22, gap = 4)
        repeat(6) { i -> page.glyph(216, 122 + i * 14, size = 8) }

        val sideways = line("漢字ふ", IntRect(190, 120, 224, 142))
        val plan = BalloonText.plan(listOf(sideways), page.luma, SourceLanguage.JA)

        assertEquals(1, plan.balloons.size)
        assertEquals(1, plan.blank.size, "furigana column must be excluded")
    }

    @Test
    fun settleFallsBackToOriginalLinesWhenBlankReadsFail() {
        val page = Page(800, 800) { _, _ -> 180 }
        page.oval(200, 200, rx = 75, ry = 100)
        page.column(left = 210, top = 130, count = 4, size = 20, gap = 4)
        page.column(left = 180, top = 130, count = 4, size = 20, gap = 4)

        val original = line("元テキスト", IntRect(180, 130, 230, 150))
        val plan = BalloonText.plan(listOf(original), page.luma, SourceLanguage.JA)
        assertEquals(2, plan.blank.size)

        // Both blank columns come back empty from OCR.
        val settled = BalloonText.settle(plan, plan.ready, plan.blank)
        assertEquals(listOf(original), settled)
    }

    @Test
    fun openPageAndOffAxisSfxProduceNoBalloon() {
        val page = Page(300, 300) { _, _ -> 255 }
        page.column(left = 140, top = 80, count = 4, size = 20, gap = 4)
        val openLine = line("あいうえ", IntRect(140, 80, 160, 172))
        val rotated = line("ゴシ", IntRect(140, 80, 160, 172), angle = 35f)

        val plan = BalloonText.plan(listOf(openLine, rotated), page.luma, SourceLanguage.JA)
        assertTrue(plan.balloons.isEmpty())
        assertEquals(2, plan.ready.size)
        assertTrue(plan.blank.isEmpty())
    }

    /** Four equal columns that OCR read as one sideways row. */
    private fun fourColumns(): Pair<OcrLine, BalloonText.Plan> {
        val page = Page(800, 800) { _, _ -> 180 }
        page.oval(200, 200, rx = 90, ry = 100)
        repeat(4) { page.column(left = 145 + it * 30, top = 145, count = 4, size = 20, gap = 4) }
        val original = line("元の横読み", IntRect(145, 145, 255, 165))
        val plan = BalloonText.plan(listOf(original), page.luma, SourceLanguage.JA)
        assertEquals(4, plan.blank.size)
        return original to plan
    }

    @Test
    fun aHalfReadBalloonKeepsWhatOcrFirstSaid() {
        val (original, plan) = fourColumns()
        val read = plan.blank.mapIndexed { i, blank -> if (i < 2) blank.copy(text = "右の列だ", confidence = 0.9f) else blank }
        assertEquals(listOf(original), BalloonText.settle(plan, plan.ready, read))
    }

    @Test
    fun junkReadingsDoNotReplaceTheFirstOnes() {
        val (original, plan) = fourColumns()
        for ((text, confidence) in listOf("l" to 0.9f, "..." to 0.9f, "" to 0f, "左の列だ" to 0.05f)) {
            val read = plan.blank.map { it.copy(text = text, confidence = confidence) }
            assertEquals(listOf(original), BalloonText.settle(plan, plan.ready, read), "'$text' at $confidence")
        }
    }

    @Test
    fun aMissedStrayMarkDoesNotCostTheColumnsThatReadWell() {
        val page = Page(800, 800) { _, _ -> 180 }
        page.oval(200, 200, rx = 90, ry = 110)
        page.column(left = 220, top = 130, count = 5, size = 20, gap = 4)
        page.column(left = 190, top = 130, count = 5, size = 20, gap = 4)
        page.glyph(160, 130, size = 20)
        val plan = BalloonText.plan(listOf(line("横に読む", IntRect(160, 130, 240, 150))), page.luma, SourceLanguage.JA)
        assertEquals(3, plan.blank.size)

        val read = plan.blank.mapIndexed { i, blank ->
            if (i < 2) blank.copy(text = "きちんと読", confidence = 0.9f) else blank
        }
        assertEquals(read.take(2), BalloonText.settle(plan, plan.ready, read))
    }

    @Test
    fun horizontalRowWithALongVowelMarkStaysHorizontal() {
        val page = Page(800, 600) { _, _ -> 180 }
        page.oval(200, 150, rx = 120, ry = 70)
        for (i in listOf(0, 1, 3)) page.glyph(140 + i * 26, 118)
        page.fill(IntRect(192, 127, 214, 130), luma = 20)
        page.glyph(140, 152)
        val lines = listOf(line("すごーい", IntRect(140, 118, 240, 140)), line("ね", IntRect(140, 152, 162, 174)))
        val plan = BalloonText.plan(lines, page.luma, SourceLanguage.JA)

        assertTrue(plan.balloons.single().columns.isEmpty(), "${plan.balloons.single().columns}")
        assertEquals(lines, plan.ready)
        assertTrue(plan.blank.isEmpty())
    }

    @Test
    fun slantedDialogueIsReplacedOnceAndComesBackWhenTheRereadFails() {
        val page = Page(800, 800) { _, _ -> 180 }
        page.oval(200, 200, rx = 75, ry = 100)
        page.column(left = 210, top = 130, count = 4, size = 20, gap = 4)
        page.column(left = 180, top = 130, count = 4, size = 20, gap = 4)
        val upright = line("横に読", IntRect(180, 130, 230, 150))
        for (angle in listOf(10f, 16f, 20f)) {
            val slanted = line("斜め", IntRect(180, 178, 230, 198), angle)
            for (lines in listOf(listOf(upright, slanted), listOf(slanted, upright))) {
                val plan = BalloonText.plan(lines, page.luma, SourceLanguage.JA)
                assertTrue(plan.ready.isEmpty(), "at $angle: ${plan.ready}")
                assertEquals(lines, BalloonText.settle(plan, plan.ready, plan.blank), "at $angle")
            }
        }
    }

    @Test
    fun aLineTooSmallToTraceStillBelongsToTheBalloonFoundAfterIt() {
        val page = Page(800, 800) { _, _ -> 180 }
        page.oval(200, 200, rx = 75, ry = 100)
        page.column(left = 210, top = 130, count = 4, size = 20, gap = 4)
        page.column(left = 180, top = 130, count = 4, size = 20, gap = 4)
        val lines = listOf(line("ぉ", IntRect(212, 180, 215, 183)), line("横に読", IntRect(180, 130, 230, 150)))
        val plan = BalloonText.plan(lines, page.luma, SourceLanguage.JA)

        assertEquals(lines, plan.balloons.single().lines)
        assertTrue(plan.ready.isEmpty())
    }

    @Test
    fun steepSoundEffectInABalloonIsKept() {
        val page = Page(800, 800) { _, _ -> 180 }
        page.oval(200, 200, rx = 90, ry = 110)
        page.column(left = 220, top = 130, count = 4, size = 20, gap = 4)
        page.column(left = 190, top = 130, count = 4, size = 20, gap = 4)
        page.glyph(150, 235, size = 20)
        val effect = line("ドン", IntRect(145, 230, 175, 260), angle = 40f)
        val plan = BalloonText.plan(
            listOf(line("横に読", IntRect(190, 130, 240, 150)), effect), page.luma, SourceLanguage.JA,
        )

        assertEquals(listOf(effect), plan.ready)
        assertEquals(2, plan.blank.size)
    }

    @Test
    fun shadedAndScreentonedPanelsAreNotBalloons() {
        val panel = IntRect(118, 110, 278, 240)
        fun balloonsOn(mode: String): Int {
            val page = Page(900, 900) { x, y -> if (mode == "gradient" && panel.contains(x, y)) 250 - (y - 110) / 3 else 245 }
            if (mode == "dots") {
                for (y in 116 until 236 step 8) for (x in 124 until 274 step 8) page.fill(IntRect(x, y, x + 4, y + 4), 90)
                page.fill(IntRect(180, 126, 218, 230), 245)
            }
            page.frame(panel)
            page.column(left = 188, top = 130, count = 4, size = 20, gap = 4)
            val text = line("あいうえ", IntRect(188, 130, 208, 222), 90f)
            return BalloonText.plan(listOf(text), page.luma, SourceLanguage.JA).balloons.size
        }
        assertEquals(1, balloonsOn("flat"))
        assertEquals(0, balloonsOn("gradient"))
        assertEquals(0, balloonsOn("dots"))
    }

    @Test
    fun colourEdgeOfTheSameBrightnessEndsTheBalloon() {
        val page = Page(900, 900) { _, _ -> 225 }
        page.paperColour = { x, y ->
            val dx = (x - 200) / 60f
            val dy = (y - 200) / 80f
            if (dx * dx + dy * dy <= 1f) 0xFFC8E6FF.toInt() else 0xFFFFD2E1.toInt()
        }
        page.frame(IntRect(90, 90, 310, 310))
        page.column(left = 205, top = 150, count = 4)
        page.column(left = 175, top = 150, count = 4)
        val lines = listOf(line("あいうえ", IntRect(205, 150, 227, 250), 90f), line("かきくけ", IntRect(175, 150, 197, 250), 90f))
        val box = assertNotNull(
            BalloonText.plan(lines, page.luma, SourceLanguage.JA, page.rgb).balloons.single().mask.boundingBox(),
        )

        assertTrue(box.left in 138..142 && box.right in 258..263, "$box")
        assertTrue(box.top in 118..122 && box.bottom in 278..283, "$box")
    }

    @Test
    fun aGlyphTouchingTheOutlineIsCoveredAndTheOutlineIsNot() {
        val page = Page(800, 800) { _, _ -> 180 }
        page.fill(IntRect(140, 110, 240, 290), 255)
        page.frame(IntRect(140, 110, 240, 290))
        page.column(left = 220, top = 150, count = 4, size = 20, gap = 4)
        page.column(left = 180, top = 150, count = 4, size = 20, gap = 4)
        val lines = listOf(line("あいうえ", IntRect(220, 150, 240, 242), 90f), line("かきくけ", IntRect(180, 150, 200, 242), 90f))
        val mask = BalloonText.plan(lines, page.luma, SourceLanguage.JA).balloons.single().mask
        val contours = BubbleClean.contours(mask, IntRect(180, 150, 240, 242))
        fun covered(x: Int, y: Int) = contours.any { it.contains(x + 0.5f, y + 0.5f) }

        // The outermost pixel is the balloon's own soft edge.
        val missed = (150 until 242).sumOf { y -> (220 until 239).count { x -> page.px[y * 800 + x] < 60 && !covered(x, y) } }
        assertEquals(0, missed, "glyph ink left behind")
        val wall = (110 until 290).sumOf { y -> (241 until 243).count { x -> covered(x, y) } }
        assertEquals(0, wall, "outline painted over")
    }

    @Test
    fun aRejectedTraceDoesNotHideTheBalloonFromTheNextLine() {
        val page = Page(1200, 1200) { _, _ -> 180 }
        val inner = IntRect(100, 100, 260, 1000)
        page.fill(inner, 255)
        page.frame(inner)
        page.column(left = 200, top = 120, count = 20)
        page.column(left = 150, top = 120, count = 20)
        repeat(6) { page.glyph(226, 122 + it * 14, size = 10) }
        // By the ruby's size the main text looks like a drawing, so tracing from it fails.
        val ruby = line("かんじよみだ", IntRect(226, 122, 236, 202), 90f)
        val main = line("漢字読みを書く場所", IntRect(200, 120, 222, 636), 90f)
        assertTrue(BalloonText.find(listOf(ruby), page.luma).isEmpty())
        assertEquals(1, BalloonText.find(listOf(ruby, main), page.luma).size)
    }
}
