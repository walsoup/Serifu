package app.serifu.core.image

import app.serifu.core.Tuning
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Regression guard for the fused pyramid in cbf87ef: [LumaMath.boxPyramid] must be
 * pixel-identical to three separate [LumaMath.boxDownsample] calls at factors
 * 1, [Tuning.LUMA_PYRAMID_QUARTER] and [Tuning.LUMA_PYRAMID_TINY], including sizes
 * that are not multiples of either factor (dropped edge strips), sizes smaller
 * than a factor, and dirty pooled reuse buffers.
 */
class BoxPyramidEquivalenceTest {

    @Test
    fun boxPyramidMatchesThreeBoxDownsamplesAcrossSizeSweep() {
        // Every size 1..40 in both dimensions: covers sub-factor sides (1..15 for
        // tiny, 1..3 for quarter), exact multiples, and every remainder class
        // modulo 4 and modulo 16, in both axes independently.
        for (width in 1..40) {
            for (height in 1..40) {
                assertPyramidMatches(width, height)
            }
        }
    }

    @Test
    fun boxPyramidMatchesThreeBoxDownsamplesOnPhoneSizedFrames() {
        val sizes = listOf(
            63 to 65, 64 to 64, 65 to 63,
            100 to 99, 127 to 129, 255 to 257,
            719 to 1279, 1079 to 2399, 1080 to 2400, 1081 to 2401,
            1440 to 3199, 2400 to 1080, 1223 to 2713,
        )
        for ((width, height) in sizes) {
            assertPyramidMatches(width, height)
        }
    }

    @Test
    fun boxPyramidReusedSumsAndBuffersDoNotLeakPreviousFrame() {
        val width = 37
        val height = 53
        val first = pixelsFor(width, height, seed = 1)
        val second = pixelsFor(width, height, seed = 2)

        val fullBuf = ByteArray(width * height) { 0x5A }
        val quarterBuf = ByteArray(LumaMath.downsampledSide(width, Tuning.LUMA_PYRAMID_QUARTER) *
            LumaMath.downsampledSide(height, Tuning.LUMA_PYRAMID_QUARTER)) { 0x5A }
        val tinyBuf = ByteArray(LumaMath.downsampledSide(width, Tuning.LUMA_PYRAMID_TINY) *
            LumaMath.downsampledSide(height, Tuning.LUMA_PYRAMID_TINY)) { 0x5A }
        val quarterSums = IntArray(quarterBuf.size) { -12345 }
        val tinySums = IntArray(tinyBuf.size) { -12345 }

        // First frame populates the pooled buffers and sum accumulators.
        LumaMath.boxPyramid(first, width, height, fullBuf, quarterBuf, tinyBuf, quarterSums, tinySums)

        // Second frame reuses the same buffers/sums: stale sums must be cleared,
        // not accumulated into, and byte outputs must match a fresh three-pass.
        val fused = LumaMath.boxPyramid(second, width, height, fullBuf, quarterBuf, tinyBuf, quarterSums, tinySums)
        assertTrue(fused.full.bytes === fullBuf, "full must back onto the reused buffer")
        assertTrue(fused.quarter.bytes === quarterBuf, "quarter must back onto the reused buffer")
        assertTrue(fused.tiny.bytes === tinyBuf, "tiny must back onto the reused buffer")
        assertSameLuma("${width}x$height second-frame full", LumaMath.boxDownsample(second, width, height, 1), fused.full)
        assertSameLuma(
            "${width}x$height second-frame quarter",
            LumaMath.boxDownsample(second, width, height, Tuning.LUMA_PYRAMID_QUARTER),
            fused.quarter,
        )
        assertSameLuma(
            "${width}x$height second-frame tiny",
            LumaMath.boxDownsample(second, width, height, Tuning.LUMA_PYRAMID_TINY),
            fused.tiny,
        )
    }

    private fun assertPyramidMatches(width: Int, height: Int) {
        val pixels = pixelsFor(width, height, seed = width * 1000 + height)
        val expectedFull = LumaMath.boxDownsample(pixels, width, height, 1)
        val expectedQuarter = LumaMath.boxDownsample(pixels, width, height, Tuning.LUMA_PYRAMID_QUARTER)
        val expectedTiny = LumaMath.boxDownsample(pixels, width, height, Tuning.LUMA_PYRAMID_TINY)

        val fused = LumaMath.boxPyramid(pixels, width, height)

        assertSameLuma("${width}x$height full", expectedFull, fused.full)
        assertSameLuma("${width}x$height quarter", expectedQuarter, fused.quarter)
        assertSameLuma("${width}x$height tiny", expectedTiny, fused.tiny)
    }

    private fun pixelsFor(width: Int, height: Int, seed: Int): IntArray {
        val random = Random(0x5EED + seed)
        return IntArray(width * height) { random.nextInt() }
    }

    private fun assertSameLuma(label: String, expected: LumaImage, actual: LumaImage) {
        assertEquals(expected.width, actual.width, "$label width")
        assertEquals(expected.height, actual.height, "$label height")
        for (i in expected.bytes.indices) {
            if (expected.bytes[i] != actual.bytes[i]) {
                fail(
                    "$label byte $i (x=${i % expected.width}, y=${i / expected.width}): " +
                        "expected ${expected.bytes[i].toInt() and 0xFF}, " +
                        "actual ${actual.bytes[i].toInt() and 0xFF}",
                )
            }
        }
    }
}
