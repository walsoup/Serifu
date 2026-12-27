package app.serifu.core.vision

import app.serifu.core.geometry.IntRect
import app.serifu.core.image.LumaImage
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VerticalRetileMathTest {
    private val solid = LumaImage(200, 400, ByteArray(200 * 400))

    @Test
    fun aLoneGlyphIsNotCutInTwo() {
        val box = IntRect(50, 50, 70, 76)
        assertEquals(listOf(box), VerticalRetileMath.blankCells(solid, box, 20f, 255))
    }

    @Test
    fun aLongerColumnIsCutIntoEvenCells() {
        val box = IntRect(50, 50, 70, 153)
        val cells = VerticalRetileMath.blankCells(solid, box, 20f, 255)
        assertEquals(5, cells.size)
        assertEquals(box.top, cells.first().top)
        assertEquals(box.bottom, cells.last().bottom)
        cells.zipWithNext { a, b -> assertEquals(a.bottom, b.top) }
        assertTrue(cells.all { it.height in 20..21 })
    }

    @Test
    fun mosaicsStayWithinTheOcrLimitAndKeepEveryStripInOrder() {
        val heights = List(40) { 60 + it % 5 * 30 }
        val batches = VerticalRetileMath.mosaicBatches(List(40) { 500 }, heights, 2400)
        assertTrue(batches.size > 1)
        assertEquals(heights.indices.toList(), batches.flatten())
        for (batch in batches) {
            val gap = VerticalRetileMath.mosaicGap(batch.fold(0) { tallest, i -> max(tallest, heights[i]) })
            assertTrue(batch.sumOf { heights[it] } + gap * (batch.size - 1) <= 2400)
        }
    }

    @Test
    fun anOversizedStripDoesNotShrinkTheOthers() {
        assertEquals(
            listOf(listOf(0), listOf(1), listOf(2, 3)),
            VerticalRetileMath.mosaicBatches(listOf(500, 3000, 500, 500), List(4) { 80 }, 2400),
        )
    }
}
