package app.walsoup.serifu.book

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * Exports translated book pages to a CBZ archive or to the device gallery.
 */
object BookExporter {
    /** Writes the finished pages to [destUri]. Returns how many; 0 means nothing was saved. */
    fun exportCbz(
        context: Context,
        job: BookJob,
        store: BookJobStore,
        destUri: Uri,
    ): Int {
        val files = finishedPages(job, store).map { it.value }
        if (files.isEmpty()) return 0
        val output = try {
            // "wt": a plain "w" leaves the tail of a longer file when overwriting one.
            context.contentResolver.openOutputStream(destUri, "wt")
        } catch (e: Exception) {
            Log.w(TAG, "CBZ export could not open its file", e)
            null
        } ?: return 0
        return try {
            output.use { CbzCodec.writeCbz(files, it) }
            files.size
        } catch (e: Exception) {
            Log.w(TAG, "CBZ export failed", e)
            // The picker already made the file. Half an archive would look like a saved book.
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, destUri) }
            0
        }
    }

    /** Translated pages with their place in the book, leaving out one that is still being written. */
    private fun finishedPages(job: BookJob, store: BookJobStore): List<IndexedValue<File>> {
        val outDir = store.outDir(job.id)
        return job.pageNames
            .mapIndexed { index, name -> IndexedValue(index, File(outDir, name)) }
            .filter { it.index in job.completedPages && it.value.exists() }
    }

    fun saveToGallery(
        context: Context,
        job: BookJob,
        store: BookJobStore,
    ): Int {
        val folder = sanitizeFolderName(job.title)
        val resolver = context.contentResolver
        var saved = 0
        for ((index, file) in finishedPages(job, store)) {
            val ext = CbzCodec.exportExtension(file)
            val mime = when (ext) {
                "png" -> "image/png"
                "webp" -> "image/webp"
                else -> "image/jpeg"
            }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "%s_%04d.%s".format(Locale.ROOT, folder, index + 1, ext))
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_PICTURES}/Serifu/$folder",
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val itemUri = try {
                resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            } catch (e: Exception) {
                Log.w(TAG, "Gallery insert failed", e)
                null
            } ?: continue
            try {
                val out = resolver.openOutputStream(itemUri) ?: throw IOException("No stream for $itemUri")
                out.use { file.inputStream().use { input -> input.copyTo(it) } }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(itemUri, values, null, null)
                }
                saved++
            } catch (_: Throwable) {
                resolver.delete(itemUri, null, null)
            }
        }
        return saved
    }

    private const val TAG = "BookExporter"

    private fun sanitizeFolderName(title: String): String =
        title.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "Book" }
}
