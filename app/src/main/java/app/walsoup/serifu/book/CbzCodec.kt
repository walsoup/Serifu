package app.walsoup.serifu.book

import java.io.File
import java.io.InputStream
import java.io.OutputStream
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
     * Extracts all image entries from [input] into [destDir], returning the sorted
     * list of written filenames (normalized to flat `0001_name.ext` or original basename).
     */
    fun extractImages(input: InputStream, destDir: File): List<String> {
        if (!destDir.exists()) destDir.mkdirs()
        val extracted = mutableListOf<String>()
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && isImageName(entry.name) && !entry.name.contains("__MACOSX")) {
                    val safeName = entry.name.replace('/', '_').replace('\\', '_')
                    val outFile = File(destDir, safeName)
                    outFile.outputStream().use { out ->
                        zis.copyTo(out)
                    }
                    extracted.add(safeName)
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return extracted.sortedWith(NaturalSort)
    }

    /**
     * Writes [files] (in the given order) into a CBZ archive on [output].
     */
    fun writeCbz(files: List<File>, output: OutputStream) {
        ZipOutputStream(output).use { zos ->
            files.forEachIndexed { index, file ->
                if (!file.exists()) return@forEachIndexed
                val ext = file.extension.ifBlank { "jpg" }
                val entryName = "%04d.%s".format(index + 1, ext)
                zos.putNextEntry(ZipEntry(entryName))
                file.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }
}
