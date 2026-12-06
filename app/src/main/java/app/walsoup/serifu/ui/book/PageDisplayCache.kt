package app.walsoup.serifu.ui.book

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.Stable
import app.walsoup.serifu.book.BookIngestor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Long side of bitmaps drawn in the reader. Decoding enforces this cap exactly
 * (see [BookIngestor.scaledSize]). Ingest still uses [BookIngestor.MAX_LONG_SIDE_PX].
 */
internal const val PAGE_DISPLAY_MAX_LONG_SIDE_PX = 1440

/**
 * Byte budget for [PageDisplayCache], in KiB: 32 MiB, roughly five portrait
 * pages at the display cap (1440 px long side, ARGB_8888), so scrolling back
 * a few pages hits the cache without holding the whole book in memory.
 */
internal const val PAGE_DISPLAY_CACHE_MAX_SIZE_KB = 32 * 1024

/** Size of one cache entry in KiB, as budgeted by [PageDisplayCache]. */
internal fun bitmapSizeKb(allocationByteCount: Int): Int =
    (allocationByteCount / 1024).coerceAtLeast(1)

/**
 * Decoded page bitmaps keyed by absolute file path, budgeted by bytes.
 *
 * Evicted bitmaps are never manually recycled: Compose may still hold an
 * evicted bitmap in a frame's display list, and recycling a bitmap the
 * RenderThread is about to sample crashes. Dropping the cache's
 * reference is enough — once Compose also drops its reference, Android's
 * native bitmap GC reclaims the memory safely.
 */
@Stable
internal class PageDisplayCache(
    maxSizeKb: Int = PAGE_DISPLAY_CACHE_MAX_SIZE_KB,
) {
    init {
        require(maxSizeKb > 0) { "maxSizeKb must be positive" }
    }

    private val pages = object : LruCache<String, Bitmap>(maxSizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = bitmapSizeKb(value.allocationByteCount)
    }

    fun get(path: String): Bitmap? = pages.get(path)

    fun put(path: String, bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        pages.put(path, bitmap)
    }

    fun evictAll() {
        pages.evictAll()
    }

    /** Current entry bytes in KiB (an O(1) field read). */
    internal fun currentSizeKb(): Int = pages.size()
}

/**
 * Pure path choice for [pageName]: translated output when the reader is
 * showing translations and the job reports this page translated, otherwise
 * the original. This performs no disk I/O; existence is checked by the
 * loader on [Dispatchers.IO] (see [loadPageDisplayBitmap]).
 */
internal fun pageDisplayFile(
    inDirPath: String,
    outDirPath: String,
    pageName: String,
    showingOriginal: Boolean,
    translatedAvailable: Boolean,
): File {
    val preferTranslated = !showingOriginal && translatedAvailable
    return if (preferTranslated) File(outDirPath, pageName) else File(inDirPath, pageName)
}

/**
 * Loads the display bitmap for [pageName], resolving translated-vs-original
 * and doing all disk I/O (existence checks, decode) on [Dispatchers.IO] —
 * never during composition. [translatedAvailable] is the job's in-memory
 * live translation state (`completedPages`), so when a translation finishes
 * while the reader is open, the caller's key changes and this reloads the
 * translated page automatically.
 *
 * Decodes immutable bitmaps at [PAGE_DISPLAY_MAX_LONG_SIDE_PX] (Compose only
 * reads them) and caches by absolute path. A bitmap that loses a concurrent
 * decode race is simply dropped for the GC — never recycled.
 */
internal suspend fun loadPageDisplayBitmap(
    inDirPath: String,
    outDirPath: String,
    pageName: String,
    showingOriginal: Boolean,
    translatedAvailable: Boolean,
    cache: PageDisplayCache,
): Bitmap? = withContext(Dispatchers.IO) {
    val preferred = pageDisplayFile(inDirPath, outDirPath, pageName, showingOriginal, translatedAvailable)
    cache.get(preferred.absolutePath)?.let { return@withContext it }

    // Disk I/O lives here, off the main thread. If the job says the page is
    // translated but the output file is not (yet) on disk, fall back to the
    // original rather than showing nothing.
    val file = if (!showingOriginal && translatedAvailable && !preferred.exists()) {
        File(inDirPath, pageName)
    } else {
        preferred
    }
    val path = file.absolutePath
    cache.get(path)?.let { return@withContext it }
    if (!file.exists()) return@withContext null

    val decoded = BookIngestor.decodeSampledBitmap(file, PAGE_DISPLAY_MAX_LONG_SIDE_PX, mutable = false)
        ?: return@withContext null
    cache.get(path)?.let { return@withContext it }
    cache.put(path, decoded)
    decoded
}
