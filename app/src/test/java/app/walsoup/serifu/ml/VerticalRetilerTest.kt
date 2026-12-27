package app.walsoup.serifu.ml

import android.graphics.Bitmap
import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.image.LumaImage
import app.serifu.core.model.SourceLanguage
import app.serifu.core.vision.OcrLine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.max

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class VerticalRetilerTest {
    private val width = 1600
    private val height = 400

    private fun blank(box: IntRect) = OcrLine("", box, 0f, 90f, "ja", emptyList())

    private fun retile(lines: List<OcrLine>, recognize: (Bitmap) -> List<OcrLine>): List<OcrLine> = runBlocking {
        VerticalRetiler().retile(
            lines = lines,
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888),
            full = LumaImage(width, height, ByteArray(width * height) { 255.toByte() }),
            source = SourceLanguage.JA,
            extended = emptyList(),
            blank = lines,
            recognize = { bitmap, _ -> recognize(bitmap) },
        )
    }

    @Test
    fun manyColumnsAreReadInSeveralMosaicsWithinTheOcrLimit() {
        val columns = List(45) { blank(IntRect(10 + it * 34, 20, 34 + it * 34, 140)) }
        val sides = ArrayList<Int>()
        val read = retile(columns) { mosaic ->
            sides.add(max(mosaic.width, mosaic.height))
            // One reading in the first strip of each mosaic, marked with the mosaic's number.
            listOf(OcrLine("読${sides.size}", IntRect(10, 10, 60, 40), 0.9f, 0f, "ja", emptyList()))
        }
        assertTrue("one mosaic only", sides.size > 1)
        assertTrue("$sides", sides.all { it <= Tuning.OCR_LONG_SIDE_MAX_PX })
        assertEquals(columns.map { it.box }, read.map { it.box })
        assertEquals(sides.indices.map { "読${it + 1}" }, read.map { it.text }.filter { it.isNotEmpty() })
    }

    @Test
    fun weakReadingKeepsItsRealConfidence() {
        val weak = Tuning.LINE_MIN_CONFIDENCE / 2
        val read = retile(listOf(blank(IntRect(50, 20, 74, 140)))) { mosaic ->
            listOf(OcrLine("縦書き", IntRect(0, 0, mosaic.width, mosaic.height), weak, 0f, "ja", emptyList()))
        }
        assertEquals("縦書き", read.single().text)
        assertEquals(weak, read.single().confidence, 0.0001f)
    }

    @Test
    fun aSingleCharacterColumnIsShownToOcrWhole() {
        val sizes = ArrayList<Pair<Int, Int>>()
        retile(listOf(blank(IntRect(50, 50, 70, 76)))) { mosaic ->
            sizes.add(mosaic.width to mosaic.height)
            emptyList()
        }
        // One cell as tall as it was on the page. Cut in two it would be wider than tall.
        val (stripWidth, stripHeight) = sizes.single()
        assertTrue("$sizes", stripHeight > stripWidth)
    }
}
