package app.walsoup.serifu.ui.book

import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class PageDisplayCacheTest {

    private fun bitmap(width: Int = 64, height: Int = 64): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)

    @Test
    fun `bitmapSizeKb converts allocation bytes to KiB`() {
        assertEquals(1, bitmapSizeKb(0))
        assertEquals(1, bitmapSizeKb(1023))
        assertEquals(1, bitmapSizeKb(1024))
        assertEquals(2, bitmapSizeKb(2048))
        assertEquals(5120, bitmapSizeKb(5 * 1024 * 1024))
    }

    @Test
    fun `display cap is sharper and cache budget is 24 to 32 MiB`() {
        assertEquals(1440, PAGE_DISPLAY_MAX_LONG_SIDE_PX)
        assertTrue(PAGE_DISPLAY_CACHE_MAX_SIZE_KB in 24 * 1024..32 * 1024)
    }

    @Test
    fun `get returns the put bitmap and tracks its size`() {
        val bmp = bitmap()
        val cache = PageDisplayCache()
        cache.put("/in/0001.jpg", bmp)
        assertSame(bmp, cache.get("/in/0001.jpg"))
        assertEquals(bitmapSizeKb(bmp.allocationByteCount), cache.currentSizeKb())
    }

    @Test
    fun `byte budget evicts least recently used without recycling it`() {
        val a = bitmap()
        val b = bitmap()
        val c = bitmap()
        // Budget holds exactly two of these bitmaps, whatever the shadow
        // allocation size is.
        val cache = PageDisplayCache(maxSizeKb = bitmapSizeKb(a.allocationByteCount) * 2)

        cache.put("/a", a)
        cache.put("/b", b)
        cache.put("/c", c)

        assertNull(cache.get("/a"))
        assertSame(b, cache.get("/b"))
        assertSame(c, cache.get("/c"))
        // Eviction must drop the reference for the GC, never recycle: the
        // evicted bitmap may still be sampled by a Compose frame.
        assertFalse(a.isRecycled)
        assertFalse(b.isRecycled)
        assertFalse(c.isRecycled)
    }

    @Test
    fun `accessing an entry protects it from the next eviction`() {
        val a = bitmap()
        val b = bitmap()
        val c = bitmap()
        val cache = PageDisplayCache(maxSizeKb = bitmapSizeKb(a.allocationByteCount) * 2)

        cache.put("/a", a)
        cache.put("/b", b)
        assertSame(a, cache.get("/a"))
        cache.put("/c", c)

        assertSame(a, cache.get("/a"))
        assertNull(cache.get("/b"))
        assertSame(c, cache.get("/c"))
    }

    @Test
    fun `evictAll drops entries without recycling them`() {
        val bmp = bitmap()
        val cache = PageDisplayCache()
        cache.put("/a", bmp)
        cache.evictAll()
        assertNull(cache.get("/a"))
        assertEquals(0, cache.currentSizeKb())
        assertFalse(bmp.isRecycled)
    }

    @Test
    fun `put ignores an already recycled bitmap`() {
        val bmp = bitmap()
        bmp.recycle()
        val cache = PageDisplayCache()
        cache.put("/a", bmp)
        assertNull(cache.get("/a"))
    }

    @Test
    fun `pageDisplayFile prefers translated only when translated and not showing original`() {
        val inDir = File("in").absolutePath
        val outDir = File("out").absolutePath
        assertEquals(
            File(outDir, "0001.jpg").absolutePath,
            pageDisplayFile(inDir, outDir, "0001.jpg", showingOriginal = false, translatedAvailable = true).absolutePath,
        )
        assertEquals(
            File(inDir, "0001.jpg").absolutePath,
            pageDisplayFile(inDir, outDir, "0001.jpg", showingOriginal = true, translatedAvailable = true).absolutePath,
        )
        assertEquals(
            File(inDir, "0001.jpg").absolutePath,
            pageDisplayFile(inDir, outDir, "0001.jpg", showingOriginal = false, translatedAvailable = false).absolutePath,
        )
    }
}
