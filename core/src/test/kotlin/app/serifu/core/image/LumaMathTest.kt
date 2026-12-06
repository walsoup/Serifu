package app.serifu.core.image

import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class LumaMathTest {
    @Test
    fun rec709Endpoints() {
        assertEquals(0, LumaMath.of(0, 0, 0))
        assertEquals(255, LumaMath.of(255, 255, 255))
    }

    @Test
    fun boxAverageQuartersTheFrame() {
        val pixels = IntArray(16) { 0xFFFFFFFF.toInt() }
        val luma = LumaMath.boxDownsample(pixels, 4, 4, 2)
        assertEquals(2, luma.width)
        assertEquals(2, luma.height)
        assertEquals(255, luma[0, 0])
        assertEquals(255, luma[1, 1])
    }

    @Test
    fun boxPyramidMatchesThreeBoxDownsamplesIncludingPartialEdges() {
        val sizes = listOf(
            1 to 1,
            3 to 5,
            13 to 7,
            15 to 31,
            16 to 16,
            17 to 19,
            67 to 50,
            100 to 70,
            1080 to 233,
        )
        for ((width, height) in sizes) {
            val pixels = IntArray(width * height) { index ->
                val x = index % width
                val y = index / width
                val alpha = (x * 13 + 1) and 0xFF
                val red = (x * 3 + y) and 0xFF
                val green = (y * 5 + 9) and 0xFF
                val blue = (x * 7 + y * 11) and 0xFF
                (alpha shl 24) or (red shl 16) or (green shl 8) or blue
            }
            val full = LumaMath.boxDownsample(pixels, width, height, 1)
            val quarter = LumaMath.boxDownsample(pixels, width, height, 4)
            val tiny = LumaMath.boxDownsample(pixels, width, height, 16)
            val fullBuf = ByteArray(full.bytes.size) { 0x5A }
            val quarterBuf = ByteArray(quarter.bytes.size) { 0x5A }
            val tinyBuf = ByteArray(tiny.bytes.size) { 0x5A }
            val quarterSums = IntArray(quarter.bytes.size) { -1 }
            val tinySums = IntArray(tiny.bytes.size) { -1 }
            val fused = LumaMath.boxPyramid(
                pixels,
                width,
                height,
                fullBuf,
                quarterBuf,
                tinyBuf,
                quarterSums,
                tinySums,
            )
            assertTrue(fused.full.bytes === fullBuf)
            assertTrue(fused.quarter.bytes === quarterBuf)
            assertTrue(fused.tiny.bytes === tinyBuf)
            assertTrue(quarterSums.any { it != -1 })
            assertTrue(tinySums.any { it != -1 })
            assertSameLuma("${width}x$height full", full, fused.full)
            assertSameLuma("${width}x$height quarter", quarter, fused.quarter)
            assertSameLuma("${width}x$height tiny", tiny, fused.tiny)
        }
        val wrong = ByteArray(3)
        val pixels = IntArray(18 * 20) { 0xFF112233.toInt() }
        val fresh = LumaMath.boxPyramid(pixels, 18, 20, wrong, wrong, wrong)
        assertTrue(fresh.full.bytes !== wrong)
        assertTrue(fresh.quarter.bytes !== wrong)
        assertTrue(fresh.tiny.bytes !== wrong)
    }

    private fun assertSameLuma(label: String, expected: LumaImage, actual: LumaImage) {
        assertEquals(expected.width, actual.width)
        assertEquals(expected.height, actual.height)
        for (i in expected.bytes.indices) {
            if (expected.bytes[i] != actual.bytes[i]) {
                fail(
                    "$label byte $i: expected ${expected.bytes[i].toInt() and 0xFF}, " +
                        "actual ${actual.bytes[i].toInt() and 0xFF}",
                )
            }
        }
    }

    @Test
    fun fusedPyramidBeatsThreePassOn1080x2400() {
        assertEquals(4, Tuning.LUMA_PYRAMID_QUARTER)
        assertEquals(16, Tuning.LUMA_PYRAMID_TINY)
        val width = 1080
        val height = 2400
        val pixels = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            val red = (x * 3 + y) and 0xFF
            val green = (y * 5 + 9) and 0xFF
            val blue = (x * 7 + y * 11) and 0xFF
            (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
        }
        val full = LumaMath.boxDownsample(pixels, width, height, 1)
        val quarter = LumaMath.boxDownsample(pixels, width, height, 4)
        val tiny = LumaMath.boxDownsample(pixels, width, height, 16)
        val fullBuf = ByteArray(full.bytes.size)
        val quarterBuf = ByteArray(quarter.bytes.size)
        val tinyBuf = ByteArray(tiny.bytes.size)
        val quarterSums = IntArray(quarter.bytes.size) { -1 }
        val tinySums = IntArray(tiny.bytes.size) { -1 }
        val fused = LumaMath.boxPyramid(
            pixels,
            width,
            height,
            fullBuf,
            quarterBuf,
            tinyBuf,
            quarterSums,
            tinySums,
        )
        assertSameLuma("1080x2400 full", full, fused.full)
        assertSameLuma("1080x2400 quarter", quarter, fused.quarter)
        assertSameLuma("1080x2400 tiny", tiny, fused.tiny)

        fun sample(block: () -> Unit): LongArray {
            repeat(2) { block() }
            return LongArray(8) {
                val started = System.nanoTime()
                block()
                System.nanoTime() - started
            }
        }
        val fusedSamples = sample {
            LumaMath.boxPyramid(pixels, width, height, fullBuf, quarterBuf, tinyBuf, quarterSums, tinySums)
        }
        val threePassSamples = sample {
            LumaMath.boxDownsample(pixels, width, height, 1, fullBuf)
            LumaMath.boxDownsample(pixels, width, height, 4, quarterBuf)
            LumaMath.boxDownsample(pixels, width, height, 16, tinyBuf)
        }
        val fusedMedian = medianNs(fusedSamples)
        val threePassMedian = medianNs(threePassSamples)
        println(
            "boxPyramid 1080x2400 fusedNs=${fusedSamples.contentToString()} median=$fusedMedian " +
                "threePassNs=${threePassSamples.contentToString()} median=$threePassMedian " +
                "speedup=${"%.3f".format(threePassMedian.toDouble() / fusedMedian)}x",
        )
        assertTrue(
            fusedMedian < threePassMedian,
            "fused median $fusedMedian ns was not faster than 3-pass median $threePassMedian ns",
        )
    }

    private fun medianNs(samples: LongArray): Long {
        val sorted = samples.copyOf()
        sorted.sort()
        return (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
    }

    @Test
    fun secureBlackNeedsADarkFlatFrame() {
        val black = LumaImage(4, 4, ByteArray(16))
        assertTrue(LumaMath.isSecureBlack(black))
        val mixed = ByteArray(16) { index -> if (index < 8) 0 else 255.toByte() }
        assertFalse(LumaMath.isSecureBlack(LumaImage(4, 4, mixed)))
    }

    @Test
    fun outOfBoundsReadsThrow() {
        val luma = LumaImage(4, 4, ByteArray(16))
        assertFailsWith<IllegalArgumentException> { luma[-1, 0] }
        assertFailsWith<IllegalArgumentException> { luma[0, -1] }
        assertFailsWith<IllegalArgumentException> { luma[4, 0] }
        assertFailsWith<IllegalArgumentException> { luma[0, 4] }
    }
}

class PillMaskTest {
    @Test
    fun medianIgnoresTheInterior() {
        val width = 5
        val height = 5
        val pixels = IntArray(width * height) { 0xFF101010.toInt() }
        val center = IntRect(2, 2, 3, 3)
        pixels[2 * width + 2] = 0xFF000000.toInt()
        val samples = PillMask.sampleRing(pixels, width, height, center, ringPx = 1)
        assertEquals(0xFF101010.toInt(), PillMask.medianArgb(samples))
        PillMask.fill(pixels, width, center, PillMask.medianArgb(samples))
        assertEquals(0xFF101010.toInt(), pixels[2 * width + 2])
    }
}
