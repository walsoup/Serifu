package app.serifu.core.vision

import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.image.LumaImage
import app.serifu.core.image.LumaMath
import app.serifu.core.image.RgbSampler
import app.serifu.core.model.BubbleKind
import app.serifu.core.model.SourceLanguage
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VisionEdgeCasesTest {
    private class ArrayRgb(
        val pixels: IntArray,
        override val width: Int,
        override val height: Int,
    ) : RgbSampler {
        override fun argb(x: Int, y: Int): Int = pixels[y * width + x]
    }

    private fun pyramid(pixels: IntArray, w: Int, h: Int): Pair<LumaImage, LumaImage> {
        val full = LumaMath.boxDownsample(pixels, w, h, 1)
        val quarter = LumaMath.boxDownsample(pixels, w, h, Tuning.LUMA_PYRAMID_QUARTER)
        return full to quarter
    }

    @Test
    fun darkInvertedBubbleWithDenseWhiteGlyphsFloodsAndSamplesDarkFillWithWhiteText() {
        val w = 320
        val h = 320
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() } // White page outside
        // Black oval bubble centered at (160, 160), rx=90, ry=100, with 4px white inner border / outside white
        val cx = 160
        val cy = 160
        val rx = 90
        val ry = 100
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = (x - cx).toDouble() / rx
                val dy = (y - cy).toDouble() / ry
                if (dx * dx + dy * dy <= 1.0) {
                    pixels[y * w + x] = 0xFF141414.toInt()
                }
            }
        }
        // Dense white glyphs covering ~40% of unionRect (130..190, 90..230)
        val union = IntRect(130, 90, 190, 230)
        for (y in union.top until union.bottom) {
            for (x in union.left until union.right) {
                if ((x % 3 != 0) && ((y / 8) % 2 == 0)) {
                    pixels[y * w + x] = 0xFFF8F8F8.toInt()
                }
            }
        }
        val (full, quarter) = pyramid(pixels, w, h)
        val rgb = ArrayRgb(pixels, w, h)
        val region = BubbleRegionEstimator.estimate(quarter, union, charSizePx = 36f, padPx = 8, full = full, rgb = rgb)
        assertNotNull(region.mask, "dark bubble with dense white glyphs must flood cleanly")
        assertFalse(region.leaked)

        val fill = ColorSampler.sampleFill(region.mask, rgb, excludeRect = union)
        val fillLum = ColorSampler.relativeLuminance(fill)
        assertTrue(fillLum < 0.05f, "expected dark bubble fill, got lum=$fillLum color=${Integer.toHexString(fill)}")
        assertEquals(Tuning.PAPER_ARGB, ColorSampler.textColorFor(fill))
        assertTrue(ColorSampler.contrastRatio(fill, Tuning.PAPER_ARGB) >= 12f)

        // Fallback ring sampler on dark bubble with white glyphs must also return dark, not white.
        val ringFill = ColorSampler.sampleRing(union, padPx = 8, rgb = rgb)
        assertTrue(
            ColorSampler.relativeLuminance(ringFill) < 0.05f,
            "sampleRing on dark bubble must pick dark interior, got ${Integer.toHexString(ringFill)}",
        )
    }

    @Test
    fun thinTwoPixelOutlineHoldsWithFullResReinforcement() {
        val w = 320
        val h = 320
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        // Draw a 1-2 px black ellipse outline (rx=80, ry=96) that gets heavily diluted at 1/4 scale.
        val cx = 160
        val cy = 160
        val rx = 80
        val ry = 96
        for (deg in 0 until 720) {
            val rad = Math.toRadians(deg * 0.5)
            val x = (cx + rx * cos(rad)).toInt()
            val y = (cy + ry * sin(rad)).toInt()
            for (dy in 0..1) {
                for (dx in 0..1) {
                    val px = x + dx
                    val py = y + dy
                    if (px in 0 until w && py in 0 until h) {
                        pixels[py * w + px] = 0xFF000000.toInt()
                    }
                }
            }
        }
        val (full, quarter) = pyramid(pixels, w, h)
        val union = IntRect(140, 100, 180, 220)
        val region = BubbleRegionEstimator.estimate(quarter, union, charSizePx = 32f, padPx = 8, full = full)
        assertNotNull(region.mask, "1-2px outline must not leak when full-res reinforcement is active")
        assertFalse(region.leaked)
        assertTrue(region.letteringRect.width > union.width * 2)
    }

    @Test
    fun equalLumaTintedWebtoonBubbleStopsAtHueBoundary() {
        val w = 320
        val h = 320
        // Light cyan exterior (#BBE8E8 -> luma ~219) vs light pink bubble (#FFD0DC -> luma ~219)
        val exterior = 0xFFBBE8E8.toInt()
        val bubblePink = 0xFFFFD0DC.toInt()
        val pixels = IntArray(w * h) { exterior }
        val cx = 160
        val cy = 160
        val rx = 80
        val ry = 90
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = (x - cx).toDouble() / rx
                val dy = (y - cy).toDouble() / ry
                if (dx * dx + dy * dy <= 1.0) pixels[y * w + x] = bubblePink
            }
        }
        val (full, quarter) = pyramid(pixels, w, h)
        val rgb = ArrayRgb(pixels, w, h)
        val union = IntRect(140, 110, 180, 210)
        val region = BubbleRegionEstimator.estimate(quarter, union, charSizePx = 32f, padPx = 8, full = full, rgb = rgb)
        assertNotNull(region.mask, "equal-luma tinted bubble must stop at hue boundary")
        assertFalse(region.leaked)
        val fill = ColorSampler.sampleFill(region.mask, rgb, excludeRect = union)
        val r = (fill shr 16) and 0xFF
        val g = (fill shr 8) and 0xFF
        val b = fill and 0xFF
        assertTrue(r > g + 20 && r > b + 15, "expected pink fill, got rgb=($r,$g,$b)")
    }

    @Test
    fun frameEdgeClippedBubbleIsNotFalselyDiscardedAsLeak() {
        val w = 320
        val h = 320
        val pixels = IntArray(w * h) { 0xFFCCCCCC.toInt() }
        // White speech bubble clipped at the right edge of the page (cx=280, rx=90, ry=90)
        val cx = 280
        val cy = 160
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = (x - cx).toDouble() / 90.0
                val dy = (y - cy).toDouble() / 90.0
                val d = dx * dx + dy * dy
                if (d <= 0.92) {
                    pixels[y * w + x] = 0xFFFFFFFF.toInt()
                } else if (d <= 1.0) {
                    pixels[y * w + x] = 0xFF000000.toInt()
                }
            }
        }
        val (full, quarter) = pyramid(pixels, w, h)
        val union = IntRect(230, 110, 300, 210)
        val region = BubbleRegionEstimator.estimate(quarter, union, charSizePx = 32f, padPx = 8, full = full)
        assertNotNull(region.mask, "frame-edge-clipped bubble must not be falsely rejected as leak")
        assertFalse(region.leaked)
    }

    @Test
    fun inkWallDetectsWhiteBordersBetweenDarkBubblesAndThinBordersAt2160p() {
        // Adjacent dark bubbles separated by white outlines.
        val dark = LumaImage(160, 80, ByteArray(160 * 80) { 18.toByte() })
        for (y in 5 until 75) {
            dark.bytes[y * 160 + 70] = 250.toByte()
            dark.bytes[y * 160 + 71] = 250.toByte()
            dark.bytes[y * 160 + 76] = 250.toByte()
            dark.bytes[y * 160 + 77] = 250.toByte()
        }
        val a = IntRect(15, 15, 55, 65)
        val b = IntRect(90, 15, 130, 65)
        assertTrue(InkWallDetector.hasWall(a, b, Orientation.VERTICAL, dark, refUnit = 1f))

        // Thin 2px dark borders at 2160p (refUnit = 2f) must never be stepped over.
        val hiRes = LumaImage(160, 80, ByteArray(160 * 80) { 255.toByte() })
        for (y in 5 until 75) {
            hiRes.bytes[y * 160 + 70] = 0
            hiRes.bytes[y * 160 + 71] = 0
            hiRes.bytes[y * 160 + 74] = 0
            hiRes.bytes[y * 160 + 75] = 0
        }
        assertTrue(InkWallDetector.hasWall(a, b, Orientation.VERTICAL, hiRes, refUnit = 2f))
    }

    @Test
    fun classifierDistinguishesVerticalCaptionVerticalFreeTextAndTightHorizontalDialogue() {
        val rectMask = app.serifu.core.image.RowSpans(
            0, 0, 20, 20,
            IntArray(20) { 2 },
            IntArray(20) { 17 },
            scale = 4,
        )
        // Vertical narration box with solid rectangular mask -> CAPTION (not forced to DIALOGUE).
        assertEquals(
            BubbleKind.CAPTION,
            BubbleClassifier.classify(
                mask = rectMask,
                ringStddev = 0.20f,
                rotated = false,
                charSizePx = 30f,
                medianCharSizePx = 30f,
                orientation = Orientation.VERTICAL,
            ),
        )
        // Vertical stray text directly over noisy screentone/artwork (no mask) -> FREE_TEXT.
        assertEquals(
            BubbleKind.FREE_TEXT,
            BubbleClassifier.classify(
                mask = null,
                ringStddev = 0.22f,
                rotated = false,
                charSizePx = 30f,
                medianCharSizePx = 30f,
                orientation = Orientation.VERTICAL,
            ),
        )
        // Horizontal tight enclosed bubble (mask present despite outline inflating ringStddev) -> DIALOGUE.
        val ovalMask = app.serifu.core.image.RowSpans(
            0, 0, 20, 20,
            IntArray(20) { row -> 2 + kotlin.math.abs(row - 10) / 3 },
            IntArray(20) { row -> 18 - kotlin.math.abs(row - 10) / 3 },
            scale = 4,
        )
        assertEquals(
            BubbleKind.DIALOGUE,
            BubbleClassifier.classify(
                mask = ovalMask,
                ringStddev = 0.22f,
                rotated = false,
                charSizePx = 30f,
                medianCharSizePx = 30f,
                orientation = Orientation.HORIZONTAL,
            ),
        )
    }

    @Test
    fun droppedFuriganaIsPreservedInClusterCoverRectForCleaning() {
        val main = OcrLine("漢字", IntRect(100, 100, 160, 300), 0.95f, 0f, "ja", emptyList())
        val furigana = OcrLine("かんじ", IntRect(168, 110, 192, 290), 0.95f, 0f, "ja", emptyList())
        val clusters = SpeechBubbleClusterer.cluster(
            listOf(main, furigana),
            ClusterConfig(
                source = SourceLanguage.JA,
                frameWidth = 1080,
                frameHeight = 1920,
                patchPadPx = 8,
                skipLatin = true,
                pill = null,
            ),
        )
        val single = clusters.single()
        assertEquals("漢字", single.sourceText)
        assertTrue(single.coverRect.right >= furigana.box.right, "coverRect must include dropped furigana")
        assertTrue(single.patchRect.right >= furigana.box.right, "patchRect must cover dropped furigana")
    }

    @Test
    fun wcagTextColorPicksInkOnMidLightGreyInsteadOfUnreadablePaper() {
        val midLightGrey = 0xFFA0A0A0.toInt()
        val chosen = ColorSampler.textColorFor(midLightGrey)
        assertEquals(Tuning.INK_ARGB, chosen)
        assertTrue(ColorSampler.contrastRatio(midLightGrey, chosen) >= 6.0f)
    }

    @Test
    fun borderlessVerticalColumnOnCleanWhiteExpandsLetteringHorizontally() {
        val w = 480
        val h = 480
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val (full, quarter) = pyramid(pixels, w, h)
        val union = IntRect(220, 100, 260, 340) // narrow 40x240 CJK column on open paper
        val region = BubbleRegionEstimator.estimate(quarter, union, charSizePx = 36f, padPx = 8, full = full)
        assertNull(region.mask)
        assertTrue(region.leaked)
        assertTrue(
            region.letteringRect.width > union.width * 2,
            "expected open-paper horizontal expansion, got ${region.letteringRect.width}",
        )
    }

    @Test
    fun backgroundInpainterReconstructsVerticalGradientWithoutCrossingPanelBorder() {
        val w = 240
        val h = 300
        // Outer white margin on x < 30, crisp black panel border at x = 30..32,
        // and a smooth vertical gray gradient inside the panel (y=0: 235 -> y=299: 115).
        val rgb = object : RgbSampler {
            override val width = w
            override val height = h
            override fun argb(x: Int, y: Int): Int {
                if (x < 30) return 0xFFFFFFFF.toInt()
                if (x in 30..32) return 0xFF101010.toInt()
                val v = (235 - (y * 120 / h)).coerceIn(0, 255)
                return (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
        val cover = IntRect(40, 40, 100, 240)
        val patch = BackgroundInpainter.estimate(rgb, cover, charSizePx = 24f, frame = IntRect(0, 0, w, h))
        assertNotNull(patch)
        assertTrue(patch.isGradient, "gradient should be flagged")
        assertTrue(patch.sourceRect.left > 32, "clean patch must stay strictly inside panel border x > 32, got left=${patch.sourceRect.left}")
        val topLuma = ColorSampler.relativeLuminance(patch.pixels[patch.width / 2])
        val botLuma = ColorSampler.relativeLuminance(patch.pixels[(patch.height - 1) * patch.width + patch.width / 2])
        assertTrue(topLuma > botLuma + 0.15f, "top of reconstructed patch ($topLuma) must be clearly brighter than bottom ($botLuma)")
    }
}
