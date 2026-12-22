package app.walsoup.serifu.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.max

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class BookIngestorScalingTest {

    @Test
    fun `sources at or under the cap are unchanged`() {
        assertEquals(800 to 1200, BookIngestor.scaledSize(800, 1200, maxLongSidePx = 1440))
        assertEquals(1440 to 1000, BookIngestor.scaledSize(1440, 1000, maxLongSidePx = 1440))
        assertEquals(100 to 100, BookIngestor.scaledSize(100, 100, maxLongSidePx = 1440))
    }

    @Test
    fun `oversized sources scale exactly to the cap`() {
        // Portrait page a power-of-two sampler would leave at 2159 px under a
        // 1440 cap (or undershoot to ~1080 px under a 1080 cap).
        assertEquals(720 to 1440, BookIngestor.scaledSize(1080, 2159, maxLongSidePx = 1440))
        assertEquals(540 to 1080, BookIngestor.scaledSize(1080, 2159, maxLongSidePx = 1080))
        assertEquals(960 to 1440, BookIngestor.scaledSize(2000, 3000, maxLongSidePx = 1440))
        assertEquals(1440 to 720, BookIngestor.scaledSize(4000, 2000, maxLongSidePx = 1440))
        assertEquals(1440 to 1440, BookIngestor.scaledSize(2400, 2400, maxLongSidePx = 1440))
    }

    @Test
    fun `thin dimensions never round to zero`() {
        assertEquals(1440 to 1, BookIngestor.scaledSize(10_000, 10, maxLongSidePx = 1440))
        assertEquals(1 to 1440, BookIngestor.scaledSize(10, 10_000, maxLongSidePx = 1440))
    }

    @Test
    fun `long side never exceeds cap and equals it when source is larger`() {
        val sources = listOf(
            1 to 1,
            17 to 4096,
            1080 to 2159,
            2159 to 1080,
            3000 to 2000,
            999 to 1001,
            12_000 to 8_000,
        )
        for ((w, h) in sources) {
            for (cap in listOf(1, 320, 1080, 1440, 2400)) {
                val (targetW, targetH) = BookIngestor.scaledSize(w, h, maxLongSidePx = cap)
                assertTrue("targetW=$targetW for ${w}x$h cap=$cap", targetW >= 1)
                assertTrue("targetH=$targetH for ${w}x$h cap=$cap", targetH >= 1)
                assertTrue("long side ${max(targetW, targetH)} exceeds cap $cap for ${w}x$h",
                    max(targetW, targetH) <= cap)
                if (max(w, h) > cap) {
                    assertEquals("long side for ${w}x$h cap=$cap", cap, max(targetW, targetH))
                }
            }
        }
    }

    @Test
    fun `normal pages decode exactly as scaledSize says`() {
        assertEquals(BookIngestor.scaledSize(1080, 2159, 1440), BookIngestor.decodeSize(1080, 2159, 1440))
        assertEquals(800 to 1200, BookIngestor.decodeSize(800, 1200, 1440))
    }

    @Test
    fun `webtoon strips keep a readable width`() {
        // Capping the long side turned an 800x12000 strip into 96x1440.
        assertEquals(96 to 1440, BookIngestor.scaledSize(800, 12_000, 1440))
        val (width, height) = BookIngestor.decodeSize(800, 12_000, 1440)
        assertTrue("width=$width", width >= 600)
        assertEquals(12_000f / 800f, height.toFloat() / width, 0.1f)
    }

    @Test
    fun `strips stay inside the memory and height limits`() {
        for ((w, h) in listOf(800 to 40_000, 4_000 to 30_000, 690 to 200_000, 100 to 16_384)) {
            val (width, height) = BookIngestor.decodeSize(w, h, 2400)
            assertTrue("${w}x$h -> ${width}x$height", width in 1..w)
            assertTrue("${w}x$h -> ${width}x$height", height in 1..16_383)
            assertTrue("${w}x$h -> ${width}x$height", width.toLong() * height <= 2400L * 5_100)
        }
    }
}
