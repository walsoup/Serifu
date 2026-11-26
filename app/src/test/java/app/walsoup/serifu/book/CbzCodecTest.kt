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
}
