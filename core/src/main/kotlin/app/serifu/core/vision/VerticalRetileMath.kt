package app.serifu.core.vision

import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.image.LumaImage
import app.serifu.core.model.SourceLanguage
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure JVM-testable math for vertical re-tiling (plan.md 10.4.1):
 * eligibility, polarity-independent glyph projection, and acceptance scoring.
 */
object VerticalRetileMath {
    fun isEligibleLanguage(source: SourceLanguage): Boolean =
        source == SourceLanguage.JA || source == SourceLanguage.ZH

    /**
     * True when [line] is geometrically a vertical column that either has low
     * confidence or a character-count mismatch against its aspect ratio.
     *
     * Uses box geometry rather than [orientationOf] so a tall multi-glyph
     * vertical column misread as a single character is still retiled.
     */
    fun needsRetile(line: OcrLine): Boolean {
        if (!isGeometricallyVertical(line.box)) return false
        if (line.confidence < Tuning.VERTICAL_RETILE_CONFIDENCE) return true
        val mismatch = countMismatch(line.box, line.text)
        return mismatch > Tuning.VERTICAL_RETILE_COUNT_MISMATCH
    }

    fun isGeometricallyVertical(box: IntRect): Boolean =
        box.width > 0 && box.height > box.width * Tuning.VERTICAL_ASPECT

    fun verticalCharSize(box: IntRect): Float = box.width.toFloat()

    fun countMismatch(box: IntRect, text: String): Float {
        val charSize = verticalCharSize(box)
        if (charSize <= 0f) return 0f
        val expected = box.height / charSize
        if (expected <= 0f) return 0f
        val trimmed = text.trim()
        val actual = trimmed.codePointCount(0, trimmed.length).toFloat()
        return abs(expected - actual) / expected
    }

    /**
     * Accepts a retiled reading if it improves confidence by at least
     * [Tuning.VERTICAL_RETILE_CONFIDENCE_GAIN], OR if the original reading
     * suffered a character-count mismatch that the retiled reading fixes
     * without dropping below [Tuning.LINE_MIN_CONFIDENCE].
     */
    fun shouldAccept(
        original: OcrLine,
        candidateText: String,
        candidateConfidence: Float,
    ): Boolean {
        val trimmed = candidateText.trim()
        if (trimmed.isEmpty()) return false
        if (candidateConfidence >= original.confidence + Tuning.VERTICAL_RETILE_CONFIDENCE_GAIN) {
            return true
        }
        val origMismatch = countMismatch(original.box, original.text)
        if (origMismatch > Tuning.VERTICAL_RETILE_COUNT_MISMATCH) {
            val newMismatch = countMismatch(original.box, trimmed)
            val confidenceOk = candidateConfidence == 0f || candidateConfidence >= Tuning.LINE_MIN_CONFIDENCE
            if (confidenceOk &&
                newMismatch <= Tuning.VERTICAL_RETILE_COUNT_MISMATCH &&
                newMismatch < origMismatch * 0.5f
            ) {
                return true
            }
        }
        return false
    }

    /**
     * Accepts a new reading of a column that grew past what OCR first reported:
     * it has to add characters, fit the taller box, and still contain most of
     * the original reading.
     */
    fun shouldAcceptExtension(
        original: OcrLine,
        candidateText: String,
        candidateConfidence: Float,
    ): Boolean {
        val before = original.text.trim()
        val after = candidateText.trim()
        if (after.length <= before.length) return false
        if (candidateConfidence > 0f && candidateConfidence < Tuning.LINE_MIN_CONFIDENCE) return false
        if (countMismatch(original.box, after) > Tuning.VERTICAL_RETILE_COUNT_MISMATCH) return false
        val pool = after.toMutableList()
        val shared = before.count { pool.remove(it) }
        return shared >= before.length * 0.6f
    }

    /**
     * Median luma on a 3 px outer ring around [box] (falling back to the box
     * interior if the ring is out of bounds). Works symmetrically for both
     * dark-on-light and light-on-dark bubbles, even on dense kanji boxes.
     */
    fun backgroundLevel(full: LumaImage, box: IntRect): Int {
        val ring = Tuning.SAMPLE_RING_PX
        val samples = ArrayList<Int>(128)
        val top = box.top - ring
        val bottom = box.bottom + ring
        val left = box.left - ring
        val right = box.right + ring
        for (y in top until bottom) {
            if (y !in 0 until full.height) continue
            val interiorY = y in box.top until box.bottom
            for (x in left until right) {
                if (x !in 0 until full.width) continue
                if (interiorY && x in box.left until box.right) continue
                samples.add(full[x, y])
            }
        }
        if (samples.isEmpty()) {
            for (y in box.top until box.bottom step 2) {
                if (y !in 0 until full.height) continue
                for (x in box.left until box.right step 2) {
                    if (x !in 0 until full.width) continue
                    samples.add(full[x, y])
                }
            }
        }
        if (samples.isEmpty()) return 255
        samples.sort()
        return samples[samples.size / 2]
    }

    /**
     * Splits a vertical column into glyph cells by projecting ink contrast
     * relative to [bgLuma], supporting both dark-on-light and light-on-dark text.
     */
    fun projectionCells(
        full: LumaImage,
        box: IntRect,
        charSize: Float,
        bgLuma: Int,
    ): List<IntRect>? {
        val w = box.width
        val h = box.height
        if (w <= 0 || h <= 0) return null
        val cells = ArrayList<IntRect>()
        var runTop = -1
        for (relY in 0 until h) {
            val y = box.top + relY
            var ink = 0
            if (y in 0 until full.height) {
                for (relX in 0 until w) {
                    val x = box.left + relX
                    if (x !in 0 until full.width) continue
                    if (abs(full[x, y] - bgLuma) >= Tuning.VERTICAL_RETILE_INK_DELTA) ink++
                }
            }
            val gap = ink.toFloat() / w.toFloat() < Tuning.VERTICAL_RETILE_GAP_FRACTION
            if (!gap) {
                if (runTop < 0) runTop = relY
            } else if (runTop >= 0) {
                cells.add(IntRect(box.left, box.top + runTop, box.right, box.top + relY))
                runTop = -1
            }
        }
        if (runTop >= 0) cells.add(IntRect(box.left, box.top + runTop, box.right, box.bottom))
        val minH = (charSize * 0.3f).roundToInt().coerceAtLeast(1)
        val kept = cells.filter { it.height >= minH }
        return if (kept.size >= 2) kept else null
    }

    fun fixedCells(box: IntRect, charSize: Float): List<IntRect> {
        val step = charSize.roundToInt().coerceAtLeast(1)
        val cells = ArrayList<IntRect>()
        var top = box.top
        while (top < box.bottom) {
            val bottom = min(top + step, box.bottom)
            cells.add(IntRect(box.left, top, box.right, bottom))
            top = bottom
        }
        return cells
    }
}
