package app.serifu.core.vision

import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.image.LumaImage
import app.serifu.core.image.RowSpans
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finds the inside of a balloon that closes right around its text.
 *
 * At quarter scale the gap between glyphs and outline of such a balloon is
 * under one cell, so the regular flood only sees scraps of it. This one runs on
 * full-resolution pixels, within a glyph of the text box.
 */
object SnugBalloon {
    /** @return a scale-1 mask, or null when no outline closes near [text] */
    fun trace(full: LumaImage, text: IntRect, charSizePx: Float): RowSpans? {
        val frame = IntRect(0, 0, full.width, full.height)
        val area = text.expand((charSizePx * 0.9f).roundToInt().coerceAtLeast(8)).intersect(frame)
        val w = area.width
        val h = area.height
        if (w < 12 || h < 12 || w.toLong() * h > Tuning.SNUG_MAX_PIXELS) return null
        val core = IntRect(
            text.left + text.width / 4,
            text.top + text.height / 8,
            text.right - text.width / 4,
            text.bottom - text.height / 8,
        ).intersect(area)
        if (core.isEmpty) return null
        val paper = median(full, core.union(text).intersect(area))

        fun away(i: Int): Int = abs(full[area.left + i % w, area.top + i / w] - paper)

        val inside = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var head = 0
        var tail = 0
        for (y in core.top until core.bottom) {
            for (x in core.left until core.right) {
                val i = (y - area.top) * w + x - area.left
                if (away(i) <= PAPER_DELTA) {
                    inside[i] = true
                    queue[tail++] = i
                }
            }
        }
        var plain = 0
        while (head < tail) {
            val i = queue[head++]
            val x = i % w
            val y = i / w
            // Reached open paper: nothing closes around this text.
            if (x == 0 || y == 0 || x == w - 1 || y == h - 1) return null
            if (away(i) <= PLAIN_DELTA) plain++
            for (next in intArrayOf(i - 1, i + 1, i - w, i + w)) {
                if (!inside[next] && away(next) <= PAPER_DELTA) {
                    inside[next] = true
                    queue[tail++] = next
                }
            }
        }
        if (tail == 0 || plain < tail * 0.85f) return null

        val minX = IntArray(h) { -1 }
        val maxX = IntArray(h) { -1 }
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (!inside[y * w + x]) continue
                if (minX[y] < 0) minX[y] = area.left + x
                maxX[y] = area.left + x
            }
        }
        val rows = (0 until h).filter { minX[it] >= 0 }
        if (rows.size < 8) return null
        val left = envelope(rows) { minX[it].toFloat() }
        val right = envelope(rows) { -maxX[it].toFloat() }
        val first = rows.first()
        for (row in first..rows.last()) {
            // Strokes that touch the outline bite into the flood; bridge over them.
            // The outermost pixel is the soft edge of the outline, so leave it.
            minX[row] = left[row - first].roundToInt() + 1
            maxX[row] = -right[row - first].roundToInt() - 1
        }
        // A pocket between strokes also closes, but does not span the text.
        val width = rows.maxOf { maxX[it] - minX[it] + 1 }
        if (width < text.width * 0.8f || rows.last() - first + 1 < text.height * 0.9f) return null
        return RowSpans(area.left, area.top, w, h, minX, maxX, scale = 1)
    }

    private const val PAPER_DELTA = 60
    private const val PLAIN_DELTA = 24

    private fun median(full: LumaImage, area: IntRect): Int {
        val histogram = IntArray(256)
        for (y in area.top until area.bottom) for (x in area.left until area.right) histogram[full[x, y]]++
        var seen = 0
        for (v in 0..255) {
            seen += histogram[v]
            if (seen * 2 >= area.width * area.height) return v
        }
        return 255
    }

    /**
     * Lower convex envelope of [value] over the ascending [rows], sampled at
     * every row between the first and the last of them.
     */
    internal fun envelope(rows: List<Int>, value: (Int) -> Float): FloatArray {
        val hull = ArrayList<Int>()
        for (row in rows) {
            while (hull.size >= 2) {
                val a = hull[hull.size - 2]
                val b = hull[hull.size - 1]
                val onChord = value(a) + (value(row) - value(a)) * (b - a) / (row - a)
                if (value(b) >= onChord) hull.removeAt(hull.size - 1) else break
            }
            hull.add(row)
        }
        val first = rows.first()
        val last = rows.last()
        var k = 0
        return FloatArray(last - first + 1) { offset ->
            val row = first + offset
            while (k + 1 < hull.size - 1 && hull[k + 1] < row) k++
            val a = hull[k]
            val b = hull[min(k + 1, hull.size - 1)]
            if (a == b) value(a) else value(a) + (value(b) - value(a)) * (row - a) / max(1, b - a)
        }
    }
}
