package app.serifu.core.vision

import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import kotlin.math.abs
import kotlin.math.min

data class FilteredLine(
    val line: OcrLine,
    val orientation: Orientation,
    val charSize: Float,
    val rotated: Boolean,
)

object LineFilter {
    // \p{P} (all Unicode punctuation), not ASCII-only \p{Punct}: lines of 。。。/！！！/、、、
    // must not survive to the translator. Runs on raw OCR text (NFKC happens later).
    private val punctuationOnly = Regex("^[\\p{P}\\s·・—–-]+$")
    private val latinOnly = Regex("^[A-Za-z0-9\\p{P}\\s·・—–-]+$")
    private val hasCjk = Regex("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]")
    private val hasLatinAlnum = Regex("[A-Za-z0-9]")

    fun keep(
        lines: List<OcrLine>,
        frameWidth: Int,
        frameHeight: Int,
        skipLatin: Boolean,
        pill: IntRect?,
    ): List<FilteredLine> {
        val minSize = Tuning.LINE_MIN_SIZE_REF_UNITS * Tuning.refUnit(frameWidth, frameHeight)
        return lines.mapNotNull { line ->
            val box = line.box
            if (min(box.width, box.height).toFloat() < minSize) return@mapNotNull null
            val text = line.text.trim()
            if (!isLettering(text, skipLatin) || !isConfident(line)) return@mapNotNull null
            if (pill != null && !pill.isEmpty && overlapsPill(box, pill)) return@mapNotNull null
            val orientation = orientationOf(line)
            FilteredLine(
                line = line,
                orientation = orientation,
                charSize = charSizeOf(line, orientation),
                rotated = isOffAxis(line.angleDeg),
            )
        }
    }

    /** False for blank and punctuation-only text and, with [skipLatin], for text without CJK in it. */
    fun isLettering(raw: String, skipLatin: Boolean): Boolean {
        val text = raw.trim()
        if (text.isEmpty() || punctuationOnly.matches(text)) return false
        if (!skipLatin) return true
        val cjkCount = hasCjk.findAll(text).count()
        val folded = foldFullwidth(text)
        val latinCount = hasLatinAlnum.findAll(folded).count()
        val letterCount = cjkCount + latinCount
        // Compare CJK share against actual letters/digits rather than total length so
        // punctuation and prolonged-sound marks (e.g. "何……!?", "えーーーー") are never dropped.
        return !latinOnly.matches(folded) && cjkCount > 0 &&
            (letterCount < 4 || cjkCount.toFloat() / letterCount >= 0.25f)
    }

    /** A recognizer with no confidence score reports 0 for every line. Dropping those would erase the page. */
    fun isConfident(line: OcrLine): Boolean =
        line.confidence <= 0f || line.confidence >= Tuning.LINE_MIN_CONFIDENCE

    /**
     * Drops text that sits in the status or navigation bar: the clock and icons
     * are read as stray characters and would be lettered over. A taller line
     * that merely starts under a bar is page content and stays.
     */
    fun outsideBars(lines: List<OcrLine>, topBar: Int, bottomBar: Int, frameHeight: Int): List<OcrLine> =
        lines.filterNot { line ->
            val y = line.box.centerY
            (y < topBar && line.box.height <= topBar) ||
                (y >= frameHeight - bottomBar && line.box.height <= bottomBar)
        }

    private fun overlapsPill(box: IntRect, pill: IntRect): Boolean {
        if (pill.contains(box)) return true
        val inter = pill.intersect(box)
        if (inter.isEmpty) return false
        val boxArea = box.width.toLong() * box.height.toLong()
        if (boxArea <= 0L) return false
        val interArea = inter.width.toLong() * inter.height.toLong()
        return interArea.toFloat() / boxArea.toFloat() >= Tuning.PILL_OVERLAP_DROP_FRACTION
    }

    /**
     * Folds fullwidth ASCII (U+FF01-U+FF5E) and the ideographic space to ASCII
     * before the Latin test. The filter sees raw OCR text; NFKC normalization
     * happens later for rendering.
     */
    private fun foldFullwidth(text: String): String {
        var folded: StringBuilder? = null
        for (i in text.indices) {
            val c = text[i]
            val code = c.code
            val mapped = when {
                code in 0xFF01..0xFF5E -> (code - 0xFEE0).toChar()
                code == 0x3000 -> ' '
                else -> c
            }
            if (mapped != c && folded == null) {
                folded = StringBuilder(text.length).append(text, 0, i)
            }
            folded?.append(mapped)
        }
        return folded?.toString() ?: text
    }

    /**
     * True only for off-axis rotation (neither horizontal nor vertical).
     * A ~90° text angle is normal upright tategaki for Japanese/Chinese,
     * not rotated sound-effect lettering, so it must not route to SFX.
     */
    fun isOffAxis(angleDeg: Float): Boolean {
        val axis = abs(angleDeg) % 180f
        return axis > Tuning.ROTATED_ANGLE_DEG && abs(axis - 90f) > Tuning.ROTATED_ANGLE_DEG
    }
}
