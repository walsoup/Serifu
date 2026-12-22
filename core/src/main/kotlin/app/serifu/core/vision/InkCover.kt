package app.serifu.core.vision

import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.image.LumaImage
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Makes OCR boxes cover the ink they stand for.
 *
 * ML Kit boxes often cut through the outer strokes of a glyph, and a vertical
 * column can lose its first or last characters altogether. Either way the
 * leftover strokes stay visible next to the translation. [grow] snaps every box
 * out to the glyphs it cuts through and, for vertical columns, walks along the
 * column to pick up glyphs the recognizer dropped.
 *
 * Only separate, glyph-sized blobs are absorbed: anything larger, or connected
 * to something outside the search window, is a balloon outline or artwork.
 */
object InkCover {
    /** [extended] holds the lines (by identity) that gained glyphs and need re-reading. */
    class Grown(val lines: List<OcrLine>, val extended: List<OcrLine>)

    fun grow(lines: List<OcrLine>, full: LumaImage, extendColumns: Boolean): Grown {
        if (lines.isEmpty()) return Grown(lines, emptyList())
        val frame = IntRect(0, 0, full.width, full.height)
        val boxes = lines.map { it.box }.toMutableList()
        val extended = ArrayList<OcrLine>()
        val out = lines.mapIndexed { index, line ->
            val box = line.box.intersect(frame)
            val glyph = glyphSize(box, line.text)
            if (glyph < Tuning.INK_COVER_MIN_GLYPH_PX || LineFilter.isOffAxis(line.angleDeg)) return@mapIndexed line
            val contrast = contrastOf(full, box) ?: return@mapIndexed line
            val others = boxes.filterIndexed { other, _ -> other != index }
            val snapped = snap(full, box, glyph, contrast, others, frame)
            var result = snapped
            if (extendColumns && VerticalRetileMath.isGeometricallyVertical(box) &&
                line.text.trim().length >= 2 && box.width <= glyph * 1.5f
            ) {
                result = extend(full, result, glyph, contrast, others, frame, down = true)
                result = extend(full, result, glyph, contrast, others, frame, down = false)
            }
            if (result == line.box) return@mapIndexed line
            boxes[index] = result
            val grown = line.copy(box = result)
            if (result.top != snapped.top || result.bottom != snapped.bottom) extended.add(grown)
            grown
        }
        return Grown(out, extended)
    }

    /**
     * Size of one character in [box]. A box holding several columns is wider
     * than that; the length of its text gives it away.
     */
    fun glyphSize(box: IntRect, text: String): Int {
        val perGlyph = max(box.width, box.height) * 1.4f / text.trim().length.coerceAtLeast(1)
        return min(min(box.width, box.height), perGlyph.roundToInt())
    }

    /** What separates lettering from its background around one line. */
    internal class Contrast(val background: Int, val ink: Int, val threshold: Int) {
        private val darkInk = ink < background

        fun isInk(luma: Int): Boolean =
            if (darkInk) background - luma >= threshold else luma - background >= threshold
    }

    internal fun contrastOf(full: LumaImage, box: IntRect): Contrast? {
        // Wider than the box, because a tight box can have strokes all along its edge.
        val background = median(full, box.expand((min(box.width, box.height) * 0.35f).roundToInt().coerceAtLeast(3)))
            ?: return null
        val histogram = IntArray(256)
        var total = 0
        for (y in max(0, box.top) until min(full.height, box.bottom)) {
            for (x in max(0, box.left) until min(full.width, box.right)) {
                histogram[full[x, y]]++
                total++
            }
        }
        if (total == 0) return null
        val tail = max(1, total / 20)
        var low = 0
        var seen = 0
        while (low < 255 && seen + histogram[low] < tail) seen += histogram[low++]
        var high = 255
        seen = 0
        while (high > 0 && seen + histogram[high] < tail) seen += histogram[high--]
        val dark = background - low
        val light = high - background
        val span = max(dark, light)
        if (span < Tuning.INK_COVER_MIN_CONTRAST) return null
        return Contrast(background, if (dark >= light) low else high, (span * 0.45f).roundToInt())
    }

    private fun median(full: LumaImage, area: IntRect): Int? {
        val r = area.intersect(IntRect(0, 0, full.width, full.height))
        if (r.isEmpty) return null
        val histogram = IntArray(256)
        for (y in r.top until r.bottom) for (x in r.left until r.right) histogram[full[x, y]]++
        val half = (r.width * r.height + 1) / 2
        var seen = 0
        for (v in 0..255) {
            seen += histogram[v]
            if (seen >= half) return v
        }
        return 255
    }

    /** The same lettering on whatever tone the page has around [area]. */
    private fun Contrast.on(full: LumaImage, area: IntRect): Contrast? {
        val local = median(full, area) ?: return null
        val span = abs(local - ink)
        if ((ink < local) != (ink < background) || span < Tuning.INK_COVER_MIN_CONTRAST) return null
        return Contrast(local, ink, (span * 0.5f).roundToInt())
    }

    private fun snap(
        full: LumaImage,
        box: IntRect,
        glyph: Int,
        contrast: Contrast,
        others: List<IntRect>,
        frame: IntRect,
    ): IntRect {
        val reach = (glyph * Tuning.INK_COVER_SNAP_FACTOR).roundToInt().coerceAtLeast(3)
        val window = box.expand(reach).intersect(frame)
        var result = box
        for (blob in blobs(full, window, contrast)) {
            if (blob.touches(window, frame)) continue
            if (blob.box.intersect(box).isEmpty || box.contains(blob.box)) continue
            if (belongsToAnother(blob.box, others)) continue
            // A small balloon hugging its text fits the window too, but no character is this long.
            if (max(blob.box.width, blob.box.height) > glyph * 1.6f) continue
            result = result.union(blob.box)
        }
        return result
    }

    private fun extend(
        full: LumaImage,
        start: IntRect,
        glyph: Int,
        contrast: Contrast,
        others: List<IntRect>,
        frame: IntRect,
        down: Boolean,
    ): IntRect {
        val slack = (glyph * 0.12f).roundToInt().coerceAtLeast(2)
        var box = start
        repeat(Tuning.INK_COVER_MAX_EXTRA_GLYPHS) {
            val end = if (down) box.bottom else box.top
            val window = if (down) {
                IntRect(start.left - slack, end, start.right + slack, end + glyph * 4)
            } else {
                IntRect(start.left - slack, end - glyph * 4, start.right + slack, end)
            }.intersect(frame)
            if (window.isEmpty || window.height < glyph / 3) return box
            fun gap(r: IntRect): Int = if (down) r.top - end else end - r.bottom

            // Shaded panels change tone along a column, so judge the ink where it stands.
            val beyond = if (down) {
                IntRect(window.left - glyph / 2, end, window.right + glyph / 2, end + glyph * 3 / 2)
            } else {
                IntRect(window.left - glyph / 2, end - glyph * 3 / 2, window.right + glyph / 2, end)
            }
            val local = contrast.on(full, beyond) ?: return box
            val speck = max(4, glyph * glyph / 100)
            val near = blobs(full, window, local)
                .filter { it.count >= speck && gap(it.box) < glyph * 1.6f }
                .sortedBy { gap(it.box) }
            // Ink running out of the sides is artwork or an outline, not a column.
            if (near.any { it.box.left <= window.left || it.box.right >= window.right }) return box
            val first = near.firstOrNull() ?: return box
            if (gap(first.box) > glyph * 0.55f) return box
            var cell = IntRect.Empty
            var ink = 0
            for (blob in near) {
                if (gap(blob.box) > gap(first.box) + glyph * 0.8f) break
                cell = cell.union(blob.box)
                ink += blob.count
            }
            val bar = cell.width <= glyph * 0.25f && cell.height >= glyph * 0.8f &&
                cell.height < glyph * 4 && abs(cell.centerX - start.centerX) <= glyph * 0.2f
            val density = ink.toFloat() / (cell.width.toLong() * cell.height).coerceAtLeast(1L)
            val letter = cell.width >= glyph * 0.3f && cell.height >= glyph * 0.3f &&
                cell.height <= glyph * 1.3f && density in 0.05f..0.80f
            if (!bar && !letter) return box
            if (others.any { !it.intersect(cell).isEmpty }) return box
            box = box.union(cell)
        }
        return box
    }

    private fun belongsToAnother(blob: IntRect, others: List<IntRect>): Boolean =
        others.any { it.contains(blob.centerX, blob.centerY) }

    private class Blob(val box: IntRect, val count: Int) {
        /** True when the blob is cut off by [window] somewhere the frame itself does not end. */
        fun touches(window: IntRect, frame: IntRect): Boolean =
            (box.left <= window.left && window.left > frame.left) ||
                (box.top <= window.top && window.top > frame.top) ||
                (box.right >= window.right && window.right < frame.right) ||
                (box.bottom >= window.bottom && window.bottom < frame.bottom)
    }

    /** 8-connected ink components inside [window]. */
    private fun blobs(full: LumaImage, window: IntRect, contrast: Contrast): List<Blob> {
        val w = window.width
        val h = window.height
        if (w <= 0 || h <= 0) return emptyList()
        val ink = BooleanArray(w * h) { i -> contrast.isInk(full[window.left + i % w, window.top + i / w]) }
        val queue = IntArray(w * h)
        val found = ArrayList<Blob>()
        for (seed in ink.indices) {
            if (!ink[seed]) continue
            var head = 0
            var tail = 0
            queue[tail++] = seed
            ink[seed] = false
            var left = w
            var top = h
            var right = 0
            var bottom = 0
            while (head < tail) {
                val at = queue[head++]
                val x = at % w
                val y = at / w
                left = min(left, x)
                top = min(top, y)
                right = max(right, x + 1)
                bottom = max(bottom, y + 1)
                for (ny in max(0, y - 1)..min(h - 1, y + 1)) {
                    for (nx in max(0, x - 1)..min(w - 1, x + 1)) {
                        val next = ny * w + nx
                        if (ink[next]) {
                            ink[next] = false
                            queue[tail++] = next
                        }
                    }
                }
            }
            found.add(
                Blob(
                    IntRect(window.left + left, window.top + top, window.left + right, window.top + bottom),
                    tail,
                ),
            )
        }
        return found
    }
}
