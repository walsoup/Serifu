package app.walsoup.serifu.book

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * Exports translated book pages to a CBZ archive or to the device gallery.
 */
object BookExporter {
    fun exportCbz(
        context: Context,
        job: BookJob,
        store: BookJobStore,
        destUri: Uri,
    ): Boolean {
        val outDir = store.outDir(job.id)
        val files = job.pageNames.mapNotNull { name ->
            File(outDir, name).takeIf { it.exists() }
        }
        if (files.isEmpty()) return false
        context.contentResolver.openOutputStream(destUri)?.use { output ->
            CbzCodec.writeCbz(files, output)
            return true
        }
        return false
    }

    fun saveToGallery(
        context: Context,
        job: BookJob,
        store: BookJobStore,
    ): Int {
        val outDir = store.outDir(job.id)
        val folder = sanitizeFolderName(job.title)
        val resolver = context.contentResolver
        var saved = 0
        job.pageNames.forEachIndexed { index, name ->
            val file = File(outDir, name)
            if (!file.exists()) return@forEachIndexed
            val mime = when (file.extension.lowercase()) {
                "png" -> "image/png"
                "webp" -> "image/webp"
                else -> "image/jpeg"
            }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "%04d_%s".format(index + 1, name))
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_PICTURES}/Serifu/$folder",
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@forEachIndexed
            try {
                resolver.openOutputStream(itemUri)?.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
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

    private fun sanitizeFolderName(title: String): String =
        title.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "Book" }
}
