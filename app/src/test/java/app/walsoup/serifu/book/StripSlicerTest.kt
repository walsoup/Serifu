package app.walsoup.serifu.book

import app.serifu.core.geometry.IntRect
import app.serifu.core.vision.OcrLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StripSlicerTest {
    @Test
    fun `normal page returns single slice`() {
        val slices = StripSlicer.computeSlices(width = 800, height = 1200)
        assertEquals(listOf(StripSlice(0, 1200)), slices)
    }

    @Test
    fun `tall webtoon strip is sliced with overlap and covers full height`() {
        val slices = StripSlicer.computeSlices(width = 800, height = 5000, maxAspectRatio = 3, overlapPx = 160)
        assertTrue(slices.size > 1)
        assertEquals(0, slices.first().yOffset)
        val last = slices.last()
        assertEquals(5000, last.yOffset + last.height)
        for (i in 0 until slices.lastIndex) {
            val a = slices[i]
            val b = slices[i + 1]
            assertTrue("Slices $i and ${i + 1} should overlap", a.yOffset + a.height > b.yOffset)
        }
    }

    @Test
    fun `stitchOcrLines offsets coordinates and deduplicates overlap`() {
        val s1 = StripSlice(yOffset = 0, height = 1600)
        val s2 = StripSlice(yOffset = 1440, height = 1600)
        val lineInOverlap1 = OcrLine("Hello", IntRect(100, 1500, 200, 1540), 1f, 0f, "en", emptyList())
        val lineInOverlap2 = OcrLine("Hello", IntRect(100, 60, 200, 100), 1f, 0f, "en", emptyList()) // 1440 + 60 = 1500
        val lineBelow = OcrLine("World", IntRect(100, 500, 200, 540), 1f, 0f, "en", emptyList())

        val stitched = StripSlicer.stitchOcrLines(
            listOf(
                s1 to listOf(lineInOverlap1),
                s2 to listOf(lineInOverlap2, lineBelow),
            ),
        )
        assertEquals(2, stitched.size)
        assertEquals("Hello", stitched[0].text)
        assertEquals(1500, stitched[0].box.top)
        assertEquals("World", stitched[1].text)
        assertEquals(1940, stitched[1].box.top)
    }
}
