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

    @Test
    fun `stitchOcrLines deduplicates seam lines with 1-char OCR drift and keeps stronger reading`() {
        val s1 = StripSlice(yOffset = 0, height = 1600)
        val s2 = StripSlice(yOffset = 1440, height = 1600)
        // Edge-clipped in slice 1 (top=1540, only 20px from bottom edge, dropped punctuation)
        val seam1 = OcrLine("おはようございます", IntRect(100, 1540, 220, 1580), 0.78f, 0f, "ja", emptyList())
        // Clean interior reading in slice 2 (top=100, 100px from top edge, full text)
        val seam2 = OcrLine("おはようございます！", IntRect(102, 100, 222, 140), 0.94f, 0f, "ja", emptyList())

        val stitched = StripSlicer.stitchOcrLines(listOf(s1 to listOf(seam1), s2 to listOf(seam2)))
        assertEquals(1, stitched.size)
        assertEquals("おはようございます！", stitched.single().text)
    }

    @Test
    fun `symbol boxes move with their line`() {
        val slice = StripSlice(yOffset = 1000, height = 1600)
        val line = OcrLine("縦", IntRect(10, 20, 30, 60), 1f, 0f, "ja", listOf(IntRect(10, 20, 30, 40)))
        val stitched = StripSlicer.stitchOcrLines(listOf(slice to listOf(line))).single()
        assertEquals(IntRect(10, 1020, 30, 1060), stitched.box)
        assertEquals(listOf(IntRect(10, 1020, 30, 1040)), stitched.symbolBoxes)
    }
}
