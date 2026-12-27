package app.serifu.core.layout

import app.serifu.core.geometry.IntRect
import app.serifu.core.image.RowSpans
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BubbleCleanTest {
    @Test
    fun theCleanCoversTheGlyphsAndNotTheGutter() {
        val height = 30
        val minX = IntArray(height)
        val maxX = IntArray(height)
        for (row in 0 until height) {
            val t = (row - 15) / 15.0
            val half = (12 * sqrt(1.0 - t * t)).toInt().coerceAtLeast(2)
            minX[row] = 20 - half
            maxX[row] = 20 + half
        }
        val mask = RowSpans(0, 0, 40, height, minX, maxX, scale = 4)
        val glyphs = IntRect(72, 48, 96, 80)
        val contour = BubbleClean.contours(mask, glyphs).single()
        assertTrue(contour.contains(84f, 64f))
        assertTrue(contour.contains(glyphs.centerX.toFloat(), glyphs.centerY.toFloat()))
        assertFalse(contour.contains(4f, 4f))
    }

    @Test
    fun glyphRowsThatTheFloodMissedStayCovered() {
        val height = 30
        val minX = IntArray(height) { -1 }
        val maxX = IntArray(height) { -1 }
        for (row in 0 until height) {
            if (row in 12 until 20) continue
            val t = (row - 15) / 15.0
            val half = (12 * sqrt(1.0 - t * t)).toInt().coerceAtLeast(2)
            minX[row] = 20 - half
            maxX[row] = 20 + half
        }
        val mask = RowSpans(0, 0, 40, height, minX, maxX, scale = 4)
        val glyphs = IntRect(64, 52, 104, 76)
        val contour = BubbleClean.contours(mask, glyphs).single()
        assertTrue(contour.contains(glyphs.centerX.toFloat(), glyphs.centerY.toFloat()))
    }

    @Test
    fun separatedBandsProduceOneContourEach() {
        val height = 20
        val minX = IntArray(height) { -1 }
        val maxX = IntArray(height) { -1 }
        for (row in 0 until 8) {
            minX[row] = 10
            maxX[row] = 20
        }
        for (row in 12 until 20) {
            minX[row] = 10
            maxX[row] = 20
        }
        val mask = RowSpans(0, 0, 40, height, minX, maxX, scale = 4)
        val glyphs = IntRect(20, 0, 60, 20)
        val contours = BubbleClean.contours(mask, glyphs)
        assertEquals(2, contours.size)
    }

    @Test
    fun tracedMaskWithSplitRowsIsNotWidenedToTheCoverBox() {
        // Two segments on some rows, as beside a tail. The text box pokes out on both sides.
        val rows = Array(60) { if (it in 20 until 40) intArrayOf(20, 45, 50, 79) else intArrayOf(20, 79) }
        val mask = RowSpans(0, 0, 100, 60, IntArray(60) { 20 }, IntArray(60) { 79 }, scale = 1, rowSegments = rows)
        val contours = BubbleClean.contours(mask, IntRect(10, 10, 90, 50))
        for (y in 0 until 60) {
            for (x in listOf(12, 17, 82, 87)) {
                assertFalse(contours.any { it.contains(x + 0.5f, y + 0.5f) }, "outline at $x,$y painted over")
            }
        }
        assertTrue(contours.any { it.contains(30.5f, 30.5f) })
        assertTrue(contours.any { it.contains(65.5f, 30.5f) })
    }
}
