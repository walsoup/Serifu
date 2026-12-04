package app.walsoup.serifu.book

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Ingests manga/comic sources (SAF image selection, folder tree, CBZ/ZIP, PDF)
 * into `filesDir/books/<id>/in/` and creates a [BookJob].
 */
object BookIngestor {
    const val MAX_LONG_SIDE_PX = 2400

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
        val id = UUID.randomUUID().toString().take(8)
        val inDir = store.inDir(id).apply { mkdirs() }
        val named = uris.mapIndexed { idx, uri ->
            val rawName = queryDisplayName(context, uri) ?: "page_%04d.jpg".format(idx + 1)
            rawName to uri
        }.sortedWith(compareBy(NaturalSort) { it.first })

        val pageNames = mutableListOf<String>()
        named.forEachIndexed { idx, (name, uri) ->
            val safeName = "%04d_%s".format(idx + 1, sanitizeFileName(name))
            val outFile = File(inDir, safeName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
                pageNames.add(safeName)
            }
        }
        if (pageNames.isEmpty()) {
            store.delete(id)
            return null
        }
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

        val id = UUID.randomUUID().toString().take(8)
        val inDir = store.inDir(id).apply { mkdirs() }
        val pageNames = mutableListOf<String>()
        for ((rawName, docUri) in sorted) {
            val name = sanitizeFileName(rawName)
            val outFile = File(inDir, name)
            context.contentResolver.openInputStream(docUri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
                pageNames.add(name)
            }
        }
        if (pageNames.isEmpty()) {
            store.delete(id)
            return null
        }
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
        val id = UUID.randomUUID().toString().take(8)
        val inDir = store.inDir(id).apply { mkdirs() }
        val pageNames = context.contentResolver.openInputStream(uri)?.use { input ->
            CbzCodec.extractImages(input, inDir)
        }.orEmpty()
        if (pageNames.isEmpty()) {
            store.delete(id)
            return null
        }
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
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
        val id = UUID.randomUUID().toString().take(8)
        val inDir = store.inDir(id).apply { mkdirs() }
        val pageNames = mutableListOf<String>()
        pfd.use { fd ->
            PdfRenderer(fd).use { renderer ->
                val count = renderer.pageCount
                for (i in 0 until count) {
                    renderer.openPage(i).use { page ->
                        val longSide = max(page.width, page.height).coerceAtLeast(1)
                        val scale = minOf(2f, MAX_LONG_SIDE_PX.toFloat() / longSide.toFloat())
                        val w = (page.width * scale).roundToInt().coerceAtLeast(1)
                        val h = (page.height * scale).roundToInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        try {
                            Canvas(bmp).drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val name = "%04d.jpg".format(i + 1)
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
        if (pageNames.isEmpty()) {
            store.delete(id)
            return null
        }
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
     * Decodes [file] with `inSampleSize` so the long side does not exceed [maxLongSidePx].
     */
    fun decodeSampledBitmap(file: File, maxLongSidePx: Int = MAX_LONG_SIDE_PX): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        var sampleSize = 1
        var longSide = max(w, h)
        while (longSide / 2 >= maxLongSidePx) {
            sampleSize *= 2
            longSide /= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    private fun sanitizeFileName(name: String): String =
        name.replace(Regex("[^A-Za-z0-9._-]"), "_")
}
