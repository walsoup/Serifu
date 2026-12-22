package app.walsoup.serifu.book

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.util.UUID
import java.util.zip.ZipException
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Ingests manga/comic sources (SAF image selection, folder tree, CBZ/ZIP, PDF)
 * into `filesDir/books/<id>/in/` and creates a [BookJob].
 */
object BookIngestor {
    const val MAX_LONG_SIDE_PX = 2400

    /**
     * Webtoon strips are read by their width, so the long-side cap does not apply to
     * them: at 2400 px an 800x10000 strip would shrink to 192 px wide. They are bounded
     * by width, by total pixels (memory), and by the tallest page WebP can store.
     */
    private const val STRIP_WIDTH_FRACTION = 0.7f
    private const val STRIP_PIXELS_PER_CAP_PX = 5_000L
    private const val STRIP_MAX_HEIGHT_PX = 16_383

    /**
     * Runs one import and turns any failure (corrupt or locked file, full disk, revoked
     * permission) into null after removing the half-written book.
     */
    private fun guarded(store: BookJobStore, id: String, block: () -> BookJob?): BookJob? {
        val job = try {
            block()
        } catch (t: Throwable) {
            Log.w(TAG, "Import failed", t)
            null
        }
        if (job == null) store.delete(id)
        return job
    }

    private fun newId(): String = UUID.randomUUID().toString().take(8)

    fun isCbzUri(context: Context, uri: Uri): Boolean {
        val mime = context.contentResolver.getType(uri)?.lowercase().orEmpty()
        if (mime in setOf("application/zip", "application/vnd.comicbook+zip", "application/x-cbz")) {
            return true
        }
        val name = queryDisplayName(context, uri)?.lowercase().orEmpty()
        return name.endsWith(".cbz") || name.endsWith(".zip")
    }

    fun isPdfUri(context: Context, uri: Uri): Boolean {
        val mime = context.contentResolver.getType(uri)?.lowercase().orEmpty()
        if (mime == "application/pdf") return true
        val name = queryDisplayName(context, uri)?.lowercase().orEmpty()
        return name.endsWith(".pdf")
    }

    fun ingestImages(
        context: Context,
        uris: List<Uri>,
        store: BookJobStore,
        title: String? = null,
    ): BookJob? {
        if (uris.isEmpty()) return null
        val id = newId()
        return guarded(store, id) { importImages(context, uris, store, title, id) }
    }

    private fun importImages(
        context: Context,
        uris: List<Uri>,
        store: BookJobStore,
        title: String?,
        id: String,
    ): BookJob? {
        val inDir = store.inDir(id).apply { mkdirs() }
        val named = uris.mapIndexed { idx, uri ->
            val rawName = queryDisplayName(context, uri) ?: CbzCodec.pageFileName(idx, "")
            rawName to uri
        }.sortedWith(compareBy(NaturalSort) { it.first })

        val pageNames = mutableListOf<String>()
        named.forEachIndexed { idx, (name, uri) ->
            val safeName = CbzCodec.pageFileName(idx, name)
            val outFile = File(inDir, safeName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
                pageNames.add(safeName)
            }
        }
        if (pageNames.isEmpty()) return null
        val resolvedTitle = title?.takeIf { it.isNotBlank() }
            ?: named.first().first.substringBeforeLast('.').ifBlank { "Book" }
        val now = System.currentTimeMillis()
        val job = BookJob(
            id = id,
            title = resolvedTitle,
            sourceKind = BookSourceKind.IMAGES,
            sourceUri = if (uris.size == 1) uris.first().toString() else "multi",
            pageNames = pageNames,
            createdAtMs = now,
            updatedAtMs = now,
        )
        store.save(job)
        return job
    }

    fun ingestFolder(
        context: Context,
        treeUri: Uri,
        store: BookJobStore,
    ): BookJob? {
        val id = newId()
        return guarded(store, id) { importFolder(context, treeUri, store, id) }
    }

    private fun importFolder(
        context: Context,
        treeUri: Uri,
        store: BookJobStore,
        id: String,
    ): BookJob? {
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val entries = mutableListOf<Pair<String, Uri>>()
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val docId = cursor.getString(idCol)
                val name = cursor.getString(nameCol).orEmpty()
                val mime = cursor.getString(mimeCol).orEmpty()
                if (mime != DocumentsContract.Document.MIME_TYPE_DIR && CbzCodec.isImageName(name)) {
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    entries.add(name to docUri)
                }
            }
        }
        val sorted = entries.sortedWith(compareBy(NaturalSort) { it.first })
        if (sorted.isEmpty()) return null

        val inDir = store.inDir(id).apply { mkdirs() }
        val pageNames = mutableListOf<String>()
        sorted.forEachIndexed { index, (rawName, docUri) ->
            val name = CbzCodec.pageFileName(index, rawName)
            val outFile = File(inDir, name)
            context.contentResolver.openInputStream(docUri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
                pageNames.add(name)
            }
        }
        if (pageNames.isEmpty()) return null
        val title = treeDocId.substringAfterLast(':').substringAfterLast('/').ifBlank { "Book" }
        val now = System.currentTimeMillis()
        val job = BookJob(
            id = id,
            title = title,
            sourceKind = BookSourceKind.FOLDER,
            sourceUri = treeUri.toString(),
            pageNames = pageNames,
            createdAtMs = now,
            updatedAtMs = now,
        )
        store.save(job)
        return job
    }

    fun ingestCbz(
        context: Context,
        uri: Uri,
        store: BookJobStore,
    ): BookJob? {
        val id = newId()
        return guarded(store, id) { importCbz(context, uri, store, id) }
    }

    private fun importCbz(
        context: Context,
        uri: Uri,
        store: BookJobStore,
        id: String,
    ): BookJob? {
        val inDir = store.inDir(id)
        fun extract(entryNames: Charset): List<String> {
            inDir.deleteRecursively()
            return context.contentResolver.openInputStream(uri)?.use { input ->
                CbzCodec.extractImages(input, inDir, entryNames)
            }.orEmpty()
        }
        val pageNames = try {
            extract(Charsets.UTF_8)
        } catch (e: Exception) {
            // Archives made on Japanese Windows store Shift_JIS entry names, which are not
            // valid UTF-8. Names only decide page order, so read them byte for byte.
            if (e !is IllegalArgumentException && e !is ZipException) throw e
            extract(Charsets.ISO_8859_1)
        }
        if (pageNames.isEmpty()) return null
        val title = queryDisplayName(context, uri)?.substringBeforeLast('.')?.ifBlank { "Book" } ?: "Book"
        val now = System.currentTimeMillis()
        val job = BookJob(
            id = id,
            title = title,
            sourceKind = BookSourceKind.CBZ,
            sourceUri = uri.toString(),
            pageNames = pageNames,
            createdAtMs = now,
            updatedAtMs = now,
        )
        store.save(job)
        return job
    }

    fun ingestPdf(
        context: Context,
        uri: Uri,
        store: BookJobStore,
    ): BookJob? {
        val id = newId()
        return guarded(store, id) { importPdf(context, uri, store, id) }
    }

    private fun importPdf(
        context: Context,
        uri: Uri,
        store: BookJobStore,
        id: String,
    ): BookJob? {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
        val inDir = store.inDir(id).apply { mkdirs() }
        val pageNames = mutableListOf<String>()
        pfd.use { fd ->
            PdfRenderer(fd).use { renderer ->
                val count = renderer.pageCount
                for (i in 0 until count) {
                    renderer.openPage(i).use { page ->
                        // PDF units are points: render at 2x, then apply the page or strip cap.
                        val (w, h) = decodeSize(
                            page.width.coerceAtLeast(1) * 2,
                            page.height.coerceAtLeast(1) * 2,
                            MAX_LONG_SIDE_PX,
                        )
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        try {
                            Canvas(bmp).drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val name = CbzCodec.pageFileName(i, "")
                            File(inDir, name).outputStream().use { out ->
                                bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
                            }
                            pageNames.add(name)
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            }
        }
        if (pageNames.isEmpty()) return null
        val title = queryDisplayName(context, uri)?.substringBeforeLast('.')?.ifBlank { "Book" } ?: "Book"
        val now = System.currentTimeMillis()
        val job = BookJob(
            id = id,
            title = title,
            sourceKind = BookSourceKind.PDF,
            sourceUri = uri.toString(),
            pageNames = pageNames,
            createdAtMs = now,
            updatedAtMs = now,
        )
        store.save(job)
        return job
    }

    /**
     * Exact size [file] should be decoded to so its long side does not exceed
     * [maxLongSidePx]: sources at or under the cap keep their size, larger
     * sources scale down so the long side equals the cap (within 1 px rounding).
     *
     * This replaces the old power-of-two-only sampling, which left pages up to
     * just under 2x the cap completely unscaled and could also undershoot the
     * cap by almost 2x, making portrait pages look soft at full width.
     */
    internal fun scaledSize(srcW: Int, srcH: Int, maxLongSidePx: Int): Pair<Int, Int> {
        require(srcW > 0 && srcH > 0) { "source dimensions must be positive" }
        require(maxLongSidePx > 0) { "maxLongSidePx must be positive" }
        val longSide = max(srcW, srcH)
        if (longSide <= maxLongSidePx) return srcW to srcH
        val scale = maxLongSidePx.toFloat() / longSide.toFloat()
        val targetW = (srcW * scale).roundToInt().coerceIn(1, maxLongSidePx)
        val targetH = (srcH * scale).roundToInt().coerceIn(1, maxLongSidePx)
        return targetW to targetH
    }

    /** [scaledSize] for normal pages; tall strips keep a readable width instead. */
    internal fun decodeSize(srcW: Int, srcH: Int, maxLongSidePx: Int): Pair<Int, Int> {
        if (!StripSlicer.isStrip(srcW, srcH)) return scaledSize(srcW, srcH, maxLongSidePx)
        val byWidth = maxLongSidePx * STRIP_WIDTH_FRACTION / srcW
        val byPixels = sqrt(maxLongSidePx * STRIP_PIXELS_PER_CAP_PX / (srcW.toDouble() * srcH)).toFloat()
        val byHeight = STRIP_MAX_HEIGHT_PX.toFloat() / srcH
        val scale = minOf(1f, byWidth, minOf(byPixels, byHeight))
        return (srcW * scale).roundToInt().coerceAtLeast(1) to
            (srcH * scale).roundToInt().coerceIn(1, STRIP_MAX_HEIGHT_PX)
    }

    /**
     * Decodes [file] scaled so its long side does not exceed [maxLongSidePx]
     * (tall strips are bounded by width instead, see [decodeSize]).
     *
     * Scaling is exact (see [scaledSize]), via [ImageDecoder] target size
     * (API 28+; minSdk is 30). If the decoder rejects the file, this falls back
     * to a sampled [BitmapFactory] decode plus one exact [Bitmap.createScaledBitmap].
     *
     * [mutable] defaults to true because the translation pipeline draws lettering
     * onto the returned bitmap with a [Canvas]. The reader passes false: Compose
     * only reads display bitmaps, so they decode immutable.
     */
    fun decodeSampledBitmap(file: File, maxLongSidePx: Int = MAX_LONG_SIDE_PX, mutable: Boolean = true): Bitmap? {
        require(maxLongSidePx > 0) { "maxLongSidePx must be positive" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) return null
        val (targetW, targetH) = decodeSize(srcW, srcH, maxLongSidePx)
        val decoded = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = mutable
                decoder.setTargetSize(targetW, targetH)
            }
        } catch (_: IOException) {
            null
        }
        if (decoded != null) return decoded
        return decodeSampledWithBitmapFactory(file, srcW, srcH, targetW, targetH, mutable)
    }

    private fun decodeSampledWithBitmapFactory(
        file: File,
        srcW: Int,
        srcH: Int,
        targetW: Int,
        targetH: Int,
        mutable: Boolean,
    ): Bitmap? {
        val targetLongSide = max(targetW, targetH)
        var sampleSize = 1
        while (max(srcW, srcH) / (sampleSize * 2) >= targetLongSide) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = mutable
        }
        val sampled = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        if (sampled.width == targetW && sampled.height == targetH) return sampled
        // `sampled` was never shared, cached, or handed to Compose, so dropping
        // this reference and letting the GC reclaim it is the safe cleanup here.
        return Bitmap.createScaledBitmap(sampled, targetW, targetH, true)
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        // Not every provider answers this query, and a missing name must not fail the import.
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (e: Exception) {
            Log.w(TAG, "No display name", e)
            null
        }
    }

    private const val TAG = "BookIngestor"
}
