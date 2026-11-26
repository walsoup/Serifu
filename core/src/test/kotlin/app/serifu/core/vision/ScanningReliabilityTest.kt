package app.serifu.core.vision

import app.serifu.core.change.FrameFingerprint
import app.serifu.core.change.PageCache
import app.serifu.core.change.ScrollEstimator
import app.serifu.core.coordinator.CaptureFailure
import app.serifu.core.coordinator.CoordinatorState
import app.serifu.core.coordinator.Effect
import app.serifu.core.coordinator.ErrorKind
import app.serifu.core.coordinator.Event
import app.serifu.core.coordinator.Phase
import app.serifu.core.coordinator.Reducer
import app.serifu.core.coordinator.ReducerConfig
import app.serifu.core.geometry.IntRect
import app.serifu.core.image.LumaImage
import app.serifu.core.model.SourceLanguage
import app.serifu.core.model.TriggerMode
import app.serifu.core.translate.EngineId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanningReliabilityTest {

    // --- 1. Missed bubbles: LineFilter ---

    @Test
    fun `line filter keeps zero-confidence CJK lines and drops punctuation`() {
        val lines = listOf(
            OcrLine(
                text = "こんにちは",
                box = IntRect(100, 100, 140, 300),
                confidence = 0f,
                angleDeg = 0f,
                language = "ja",
                symbolBoxes = emptyList(),
            ),
            OcrLine(
                text = "。。。",
                box = IntRect(200, 100, 240, 200),
                confidence = 0.9f,
                angleDeg = 0f,
                language = "ja",
                symbolBoxes = emptyList(),
            ),
        )
        val kept = LineFilter.keep(lines, frameWidth = 1080, frameHeight = 1920, skipLatin = true, pill = null)
        assertEquals(1, kept.size)
        assertEquals("こんにちは", kept.first().line.text)
    }

    @Test
    fun `line filter keeps short expressive CJK bubbles with punctuation or prolonged marks`() {
        val lines = listOf(
            OcrLine("何……!?", IntRect(100, 100, 140, 300), 0.9f, 0f, "ja", emptyList()),
            OcrLine("えーーーー", IntRect(200, 100, 240, 300), 0.9f, 0f, "ja", emptyList()),
            OcrLine("うーーーーー!", IntRect(300, 100, 340, 340), 0.9f, 0f, "ja", emptyList()),
            OcrLine("MangaDex.org 読", IntRect(400, 100, 700, 140), 0.9f, 0f, "ja", emptyList()),
        )
        val kept = LineFilter.keep(lines, frameWidth = 1080, frameHeight = 1920, skipLatin = true, pill = null)
            .map { it.line.text }
        assertEquals(listOf("何……!?", "えーーーー", "うーーーーー!"), kept)
    }

    // --- 2. Missed bubbles: FuriganaFilter ---

    @Test
    fun `furigana filter drops small kana beside main kanji column but keeps standalone kana`() {
        val main = FilteredLine(
            line = OcrLine("漢字", IntRect(100, 100, 160, 300), confidence = 0.9f, angleDeg = 0f, language = "ja", symbolBoxes = emptyList()),
            orientation = Orientation.VERTICAL,
            charSize = 60f,
            rotated = false,
        )
        val furigana = FilteredLine(
            line = OcrLine("かんじ", IntRect(170, 110, 194, 290), confidence = 0.9f, angleDeg = 0f, language = "ja", symbolBoxes = emptyList()),
            orientation = Orientation.VERTICAL,
            charSize = 24f,
            rotated = false,
        )
        val standalone = FilteredLine(
            line = OcrLine("すごい", IntRect(400, 100, 460, 280), confidence = 0.9f, angleDeg = 0f, language = "ja", symbolBoxes = emptyList()),
            orientation = Orientation.VERTICAL,
            charSize = 60f,
            rotated = false,
        )
        val result = FuriganaFilter.filter(listOf(main, furigana, standalone))
        assertEquals(2, result.kept.size)
        assertEquals(1, result.dropped.size)
        assertEquals("かんじ", result.dropped.first().line.text)
    }

    @Test
    fun `furigana filter does not eat normal kana dialogue beside large kana shout or rotated SFX`() {
        val largeKanaShout = FilteredLine(
            line = OcrLine("うわあああ", IntRect(100, 100, 200, 500), 0.95f, 0f, "ja", emptyList()),
            orientation = Orientation.VERTICAL,
            charSize = 100f,
            rotated = false,
        )
        val dialogueBesideShout = FilteredLine(
            line = OcrLine("たすけて", IntRect(220, 150, 265, 380), 0.92f, 0f, "ja", emptyList()),
            orientation = Orientation.VERTICAL,
            charSize = 45f,
            rotated = false,
        )
        val rotatedSfx = FilteredLine(
            line = OcrLine("轟", IntRect(500, 100, 620, 400), 0.95f, 25f, "ja", emptyList()),
            orientation = Orientation.VERTICAL,
            charSize = 120f,
            rotated = true,
        )
        val dialogueBesideSfx = FilteredLine(
            line = OcrLine("やめて", IntRect(640, 140, 685, 320), 0.92f, 0f, "ja", emptyList()),
            orientation = Orientation.VERTICAL,
            charSize = 45f,
            rotated = false,
        )
        val result = FuriganaFilter.filter(
            listOf(largeKanaShout, dialogueBesideShout, rotatedSfx, dialogueBesideSfx),
        )
        assertEquals(4, result.kept.size)
        assertTrue(result.dropped.isEmpty())
    }

    // --- 3. Garbled OCR / VerticalRetileMath ---

    @Test
    fun `vertical retile math only enables JA and ZH and catches tall single-char misreads`() {
        assertTrue(VerticalRetileMath.isEligibleLanguage(SourceLanguage.JA))
        assertTrue(VerticalRetileMath.isEligibleLanguage(SourceLanguage.ZH))
        assertFalse(VerticalRetileMath.isEligibleLanguage(SourceLanguage.KO))
        assertFalse(VerticalRetileMath.isEligibleLanguage(SourceLanguage.FR))
        assertFalse(VerticalRetileMath.isEligibleLanguage(SourceLanguage.EN))

        // Tall 40x240 vertical column that ML Kit misread as 1 glyph ("あ") with high confidence.
        val misreadSingle = OcrLine("あ", IntRect(100, 100, 140, 340), 0.85f, 0f, "ja", emptyList())
        assertEquals(Orientation.UNKNOWN, orientationOf(misreadSingle))
        assertTrue(VerticalRetileMath.needsRetile(misreadSingle))
    }

    @Test
    fun `vertical retile accepts count-mismatch fix even when original reading was overconfident`() {
        // 40x240 column => expected ~6 chars; original garbled it as 2 chars at 0.92 confidence.
        val original = OcrLine("あ漢", IntRect(100, 100, 140, 340), 0.92f, 0f, "ja", emptyList())
        assertTrue(VerticalRetileMath.needsRetile(original))
        // Retiled horizontal strip reads all 6 chars at 0.90 confidence (cannot beat 0.92 + 0.10 = 1.02).
        assertTrue(VerticalRetileMath.shouldAccept(original, "おはようございます".take(6), 0.90f))
        // Empty or low-confidence garbage is still rejected.
        assertFalse(VerticalRetileMath.shouldAccept(original, "", 0.99f))
        assertFalse(VerticalRetileMath.shouldAccept(original, "おはようございます".take(6), 0.20f))
    }

    @Test
    fun `vertical retile projection splits glyphs on both light and dark bubbles`() {
        val w = 80
        val h = 240
        val box = IntRect(20, 20, 60, 220) // 40x200 vertical column (4 glyphs)

        fun buildColumn(bg: Int, ink: Int): LumaImage {
            val bytes = ByteArray(w * h) { bg.toByte() }
            // Draw 4 distinct glyphs at y = 30..65, 80..115, 130..165, 180..215
            for (g in 0 until 4) {
                val y0 = 30 + g * 50
                for (y in y0 until y0 + 35) {
                    for (x in 26 until 54) {
                        bytes[y * w + x] = ink.toByte()
                    }
                }
            }
            return LumaImage(w, h, bytes)
        }

        val lightBubble = buildColumn(bg = 245, ink = 15)
        val lightBg = VerticalRetileMath.backgroundLevel(lightBubble, box)
        assertTrue("expected bright bg, got $lightBg", lightBg >= 200)
        val lightCells = VerticalRetileMath.projectionCells(lightBubble, box, charSize = 40f, bgLuma = lightBg)
        assertNotNull(lightCells)
        assertEquals(4, lightCells!!.size)

        val darkBubble = buildColumn(bg = 20, ink = 240)
        val darkBg = VerticalRetileMath.backgroundLevel(darkBubble, box)
        assertTrue("expected dark bg, got $darkBg", darkBg <= 50)
        val darkCells = VerticalRetileMath.projectionCells(darkBubble, box, charSize = 40f, bgLuma = darkBg)
        assertNotNull(darkCells)
        assertEquals(4, darkCells!!.size)
    }

    // --- 4. Drift after scroll: FrameFingerprint, ScrollEstimator, Reducer ---

    @Test
    fun `sparse page scrolled vertically is not falsely treated as same page in PageCache`() {
        val wT = 68
        val hT = 120
        val frameW = 1080
        val frameH = 1920

        fun sparsePageWithBubbleAt(topRow: Int): LumaImage {
            val bytes = ByteArray(wT * hT) { 255.toByte() }
            // Single small speech bubble (~2% of page area, box-averaged luma ~215).
            for (y in topRow until topRow + 14) {
                for (x in 24 until 36) {
                    bytes[y * wT + x] = 215.toByte()
                }
            }
            return LumaImage(wT, hT, bytes)
        }

        val fpBefore = FrameFingerprint.of(sparsePageWithBubbleAt(50), frameW, frameH, 0, 0)
        val fpScrolled = FrameFingerprint.of(sparsePageWithBubbleAt(30), frameW, frameH, 0, 0)
        // Whole-frame MAD is tiny (< 2.0), but localized cells moved significantly.
        assertTrue("expected low whole-frame MAD to prove regression case", fpBefore.distance(fpScrolled) < 2.0f)
        assertFalse("scrolled sparse page must not match cached page", fpBefore.isSamePage(fpScrolled))

        val cache = PageCache<String>()
        cache.put(fpBefore, 0, SourceLanguage.JA, "en", EngineId.MLKIT, "old-page")
        assertNull(cache.get(fpScrolled, 0, SourceLanguage.JA, "en", EngineId.MLKIT))
    }

    @Test
    fun `scroll estimator tracks vertical shift on textured luma and rejects flat or repetitive gutters`() {
        val wQ = 270
        val hQ = 480
        val wT = 68
        val hT = 120
        val frameH = 1920
        val shiftQ = 40 // 160px in full-res
        val prevQ = ByteArray(wQ * hQ) { 255.toByte() }
        val currQ = ByteArray(wQ * hQ) { 255.toByte() }
        // Draw a distinct textured panel band at yQ = 160..240 in prevQ, shifted up by shiftQ in currQ.
        for (y in 160 until 240) {
            for (x in 40 until 230) {
                val v = ((x * 3 + y * 5 + (y / 7) * 29) and 0x7F).toByte()
                prevQ[y * wQ + x] = v
                currQ[(y - shiftQ) * wQ + x] = v
            }
        }
        val prevT = ByteArray(wT * hT) { 255.toByte() }
        val currT = ByteArray(wT * hT) { 255.toByte() }
        for (y in 0 until hT) {
            for (x in 0 until wT) {
                prevT[y * wT + x] = prevQ[(y * 4) * wQ + (x * 4)]
                currT[y * wT + x] = currQ[(y * 4) * wQ + (x * 4)]
            }
        }
        val estimate = ScrollEstimator.estimate(
            LumaImage(wT, hT, prevT),
            LumaImage(wT, hT, currT),
            LumaImage(wQ, hQ, prevQ),
            LumaImage(wQ, hQ, currQ),
            frameH,
            topInsetPx = 0,
            bottomInsetPx = 0,
        )
        assertNotNull(estimate)
        assertTrue(kotlin.math.abs(estimate!!.dyPx - 160) <= 4)

        // Blank/flat white gutter must be rejected (never emit a bogus shift).
        val blankQ = LumaImage(wQ, hQ, ByteArray(wQ * hQ) { 250.toByte() })
        val blankT = LumaImage(wT, hT, ByteArray(wT * hT) { 250.toByte() })
        assertNull(ScrollEstimator.estimate(blankT, blankT, blankQ, blankQ, frameH, 0, 0))

        // Vertically repetitive horizontal stripes must be rejected (ambiguous offset).
        val stripesQ = LumaImage(wQ, hQ, ByteArray(wQ * hQ) { i -> (if (((i / wQ) / 8) % 2 == 0) 40 else 220).toByte() })
        val stripesT = LumaImage(wT, hT, ByteArray(wT * hT) { i -> (if (((i / wT) / 2) % 2 == 0) 40 else 220).toByte() })
        assertNull(ScrollEstimator.estimate(stripesT, stripesT, stripesQ, stripesQ, frameH, 0, 0))
    }

    @Test
    fun `capture failure after shift preview hides stale preview instead of staying stuck`() {
        val showingPreview = CoordinatorState(phase = Phase.Showing(pageId = 7), generation = 3)
        val config = ReducerConfig(
            mode = TriggerMode.AUTO,
            paused = false,
            obscured = false,
            readerForeground = true,
            screenOn = true,
            hudVisible = false,
            settleDelayMs = 450,
            minIntervalMs = 350,
            lastScreenshotUptimeMs = 0,
        )
        val failed = Reducer.reduce(
            showingPreview,
            Event.CaptureFailed(generation = 3, failure = CaptureFailure.OTHER),
            now = 1_000,
            config = config,
        )
        assertEquals(Phase.Error(ErrorKind.CAPTURE_FAILED), failed.state.phase)
        assertTrue(failed.effects.contains(Effect.HideCanvas))
    }

    @Test
    fun `speech bubble clusterer merges adjacent vertical columns`() {
        val lines = listOf(
            OcrLine("今日は", IntRect(300, 100, 350, 280), 0.9f, 0f, "ja", emptyList()),
            OcrLine("いい天気", IntRect(235, 100, 285, 300), 0.9f, 0f, "ja", emptyList()),
        )
        val clusters = SpeechBubbleClusterer.cluster(
            lines,
            ClusterConfig(
                source = SourceLanguage.JA,
                frameWidth = 1080,
                frameHeight = 1920,
                patchPadPx = 12,
                skipLatin = true,
                pill = null,
            ),
        )
        assertEquals(1, clusters.size)
        assertEquals("今日はいい天気", clusters.first().sourceText)
    }
}
