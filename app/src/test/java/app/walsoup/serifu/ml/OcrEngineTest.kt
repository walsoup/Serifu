package app.walsoup.serifu.ml

import app.serifu.core.geometry.IntRect
import app.serifu.core.vision.OcrLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class OcrEngineTest {
    @Test
    fun resetIsCallableSafelyWhenEmptyOrPopulated() {
        val ocr = OcrEngine()
        // Resetting an unused engine is safe.
        ocr.reset()
        ocr.close()
        assertNotNull(ocr)
    }

    private fun line(text: String, box: IntRect) = OcrLine(
        text = text,
        box = box,
        confidence = 0.9f,
        angleDeg = 0f,
        language = "ja",
        symbolBoxes = emptyList(),
    )

    // Dialogue column ~18px glyphs; the scrub SFX column is ~40px. ML Kit misses
    // the giant glyphs at full resolution but finds them at half scale.
    private val dialogue = line("寝てねえ", IntRect(100, 100, 118, 200))
    private val goshi = line("ゴシ", IntRect(300, 100, 340, 190))

    @Test
    fun rescueKeepsGiantLineOutsidePrimaryBoxes() {
        val merged = OcrEngine.mergeRescueLines(listOf(dialogue), listOf(goshi))
        assertEquals(2, merged.size)
        assertTrue(merged.any { it.text == "ゴシ" })
    }

    @Test
    fun rescueDropsLineOverlappingPrimaryBox() {
        val dup = line("ゴシ", IntRect(104, 110, 144, 190))
        val merged = OcrEngine.mergeRescueLines(listOf(dialogue), listOf(dup))
        assertEquals(1, merged.size)
    }

    @Test
    fun rescueDropsSmallCharLineAwayFromPrimary() {
        // Background signage at dialogue size: not a missed giant, leave it out.
        val sign = line("附属病院", IntRect(300, 100, 320, 190))
        val merged = OcrEngine.mergeRescueLines(listOf(dialogue), listOf(sign))
        assertEquals(1, merged.size)
    }

    @Test
    fun rescueKeepsLinesWhenPrimaryIsEmptyButDedupesAmongThemselves() {
        val merged = OcrEngine.mergeRescueLines(emptyList(), listOf(goshi, goshi.copy()))
        assertEquals(1, merged.size)
    }

    @Test
    fun tileOriginsCoverFrameWithOverlapAndClampedLastTile() {
        assertEquals(listOf(0, 208), OcrEngine.tileOrigins(720, 512, 128))
        assertEquals(listOf(0, 384, 768, 1088), OcrEngine.tileOrigins(1600, 512, 128))
        assertEquals(listOf(0), OcrEngine.tileOrigins(400, 512, 128))
        assertEquals(listOf(0), OcrEngine.tileOrigins(512, 512, 128))
    }

    @Test
    fun tileRescueRatioGateAcceptsNativeGiantsBelowHalfScaleThreshold() {
        // Native-res tile detection of a giant column: 30px vs 18px median = 1.67x.
        val tileLine = line("ゴシ", IntRect(300, 100, 330, 190))
        val rejected = OcrEngine.mergeRescueLines(listOf(dialogue), listOf(tileLine))
        assertEquals(1, rejected.size)
        val accepted = OcrEngine.mergeRescueLines(listOf(dialogue), listOf(tileLine), minRatio = 1.5f)
        assertEquals(2, accepted.size)
    }
}
