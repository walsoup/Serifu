package app.walsoup.serifu.book

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Reads and writes CBZ (ZIP of images) archives with natural filename ordering.
 */
object CbzCodec {
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")

    fun isImageName(name: String): Boolean {
        val base = name.substringAfterLast('/')
        if (base.startsWith(".") || base.startsWith("__MACOSX")) return false
        val ext = base.substringAfterLast('.', "").lowercase()
        return ext in IMAGE_EXTENSIONS
    }

    /**
     * Stored file name for the page at [index]. Source names are never reused: they can
     * be too long for the file system, or collapse to the same name once sanitized
     * (every Japanese character becomes `_`), and one page would overwrite another.
     */
    fun pageFileName(index: Int, sourceName: String): String {
        val ext = sourceName.substringAfterLast('.', "").lowercase()
        return "%04d.%s".format(Locale.ROOT, index + 1, if (ext in IMAGE_EXTENSIONS) ext else "jpg")
    }

    /**
     * Extracts all image entries from [input] into [destDir] as `0001.ext`, `0002.ext`, …
     * in natural order of their archive paths, and returns those names.
     */
    fun extractImages(
        input: InputStream,
        destDir: File,
        entryNames: Charset = Charsets.UTF_8,
    ): List<String> {
        if (!destDir.exists()) destDir.mkdirs()
        val extracted = mutableListOf<Pair<String, File>>()
        ZipInputStream(input, entryNames).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && isImageName(entry.name) && !entry.name.contains("__MACOSX")) {
                    val outFile = File(destDir, "entry_${extracted.size}.part")
                    outFile.outputStream().use { out ->
                        zis.copyTo(out)
                    }
                    extracted.add(entry.name to outFile)
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return extracted.sortedWith(compareBy(NaturalSort) { it.first }).mapIndexed { index, (entryName, file) ->
            val name = pageFileName(index, entryName)
            if (!file.renameTo(File(destDir, name))) throw IOException("Could not store page ${index + 1}")
            name
        }
    }

    /** Extension a finished page is exported under. Output is re-encoded, so gif and bmp pages are JPEG now. */
    fun exportExtension(file: File): String = when (val ext = file.extension.lowercase()) {
        "png", "webp", "jpeg" -> ext
        else -> "jpg"
    }

    /**
     * Writes [files] (in the given order) into a CBZ archive on [output].
     */
    fun writeCbz(files: List<File>, output: OutputStream) {
        ZipOutputStream(output).use { zos ->
            files.forEachIndexed { index, file ->
                if (!file.exists()) return@forEachIndexed
                val entryName = "%04d.%s".format(Locale.ROOT, index + 1, exportExtension(file))
                zos.putNextEntry(ZipEntry(entryName))
                file.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }
}
