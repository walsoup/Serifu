package app.walsoup.serifu.book

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class CbzCodecTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `writeCbz and extractImages round-trip preserves order and bytes`() {
        val srcDir = tmp.newFolder("src")
        val f1 = File(srcDir, "page1.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val f2 = File(srcDir, "page2.png").apply { writeBytes(byteArrayOf(4, 5, 6, 7)) }
        val f10 = File(srcDir, "page10.webp").apply { writeBytes(byteArrayOf(8, 9)) }

        val cbzBytes = ByteArrayOutputStream().use { out ->
            CbzCodec.writeCbz(listOf(f1, f2, f10), out)
            out.toByteArray()
        }

        val destDir = tmp.newFolder("dest")
        val extracted = CbzCodec.extractImages(ByteArrayInputStream(cbzBytes), destDir)

        assertEquals(listOf("0001.jpg", "0002.png", "0003.webp"), extracted)
        assertArrayEquals(byteArrayOf(1, 2, 3), File(destDir, "0001.jpg").readBytes())
        assertArrayEquals(byteArrayOf(4, 5, 6, 7), File(destDir, "0002.png").readBytes())
        assertArrayEquals(byteArrayOf(8, 9), File(destDir, "0003.webp").readBytes())
    }

    @Test
    fun `pages whose names collapse to the same text are all kept, in order`() {
        val names = listOf("第2話.jpg", "第10話.jpg", "第1話.jpg", "b/第1話.jpg")
        val zip = zipOf(names)

        val destDir = tmp.newFolder("dest")
        val extracted = CbzCodec.extractImages(ByteArrayInputStream(zip), destDir)

        assertEquals(4, extracted.toSet().size)
        assertEquals(listOf("0001.jpg", "0002.jpg", "0003.jpg", "0004.jpg"), extracted)
        val inOrder = extracted.map { File(destDir, it).readText() }
        assertEquals(listOf("第1話.jpg", "第2話.jpg", "第10話.jpg"), inOrder.filter { !it.startsWith("b/") })
        assertEquals("no .part files may be left behind", 4, destDir.listFiles()!!.size)
    }

    @Test
    fun `a very long entry name does not reach the file system`() {
        val destDir = tmp.newFolder("dest")
        val zip = zipOf(listOf("あ".repeat(300) + ".png"))
        assertEquals(listOf("0001.png"), CbzCodec.extractImages(ByteArrayInputStream(zip), destDir))
    }

    @Test
    fun `entry names in a legacy encoding can be read byte for byte`() {
        val shiftJis = java.nio.charset.Charset.forName("Shift_JIS")
        val zip = zipOf(listOf("表紙.jpg"), shiftJis)
        val destDir = tmp.newFolder("dest")
        val extracted = CbzCodec.extractImages(ByteArrayInputStream(zip), destDir, Charsets.ISO_8859_1)
        assertEquals(listOf("0001.jpg"), extracted)
    }

    @Test
    fun `formats that are re-encoded on export get a jpg name`() {
        assertEquals("png", CbzCodec.exportExtension(File("0001.png")))
        assertEquals("webp", CbzCodec.exportExtension(File("0001.WEBP")))
        assertEquals("jpg", CbzCodec.exportExtension(File("0001.gif")))
        assertEquals("jpg", CbzCodec.exportExtension(File("0001.bmp")))
    }

    private fun zipOf(names: List<String>, charset: java.nio.charset.Charset = Charsets.UTF_8): ByteArray {
        val out = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out, charset).use { zip ->
            for (name in names) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(name.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
