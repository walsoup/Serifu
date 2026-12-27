package app.serifu.core.layout

import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.image.RowSpans
import kotlin.math.max
import kotlin.math.min

/** A closed outline of a bubble interior, in frame pixels, as x,y pairs. */
class CleanContour(val xy: FloatArray) {
    fun contains(x: Float, y: Float): Boolean {
        val n = xy.size / 2
        if (n < 3) return false
        var inside = false
        var j = n - 1
        for (i in 0 until n) {
            val xi = xy[i * 2]
            val yi = xy[i * 2 + 1]
            val xj = xy[j * 2]
            val yj = xy[j * 2 + 1]
            val crosses = (yi > y) != (yj > y)
            if (crosses && yj != yi) {
                val atX = (xj - xi) * (y - yi) / (yj - yi) + xi
                if (x < atX) inside = !inside
            }
            j = i
        }
        return inside
    }

    /**
     * Returns the widest horizontal interior interval `[left, right]` at vertical
     * coordinate [y], or `null` if [y] does not intersect this contour.
     */
    fun spanAtY(y: Float): Pair<Float, Float>? {
        val n = xy.size / 2
        if (n < 3) return null
        val xs = ArrayList<Float>(4)
        var j = n - 1
        for (i in 0 until n) {
            val xi = xy[i * 2]
            val yi = xy[i * 2 + 1]
            val xj = xy[j * 2]
            val yj = xy[j * 2 + 1]
            val crosses = (yi > y) != (yj > y)
            if (crosses && yj != yi) {
                xs.add((xj - xi) * (y - yi) / (yj - yi) + xi)
            }
            j = i
        }
        if (xs.size < 2) return null
        xs.sort()
        var bestL = xs[0]
        var bestR = xs[1]
        var bestW = bestR - bestL
        var idx = 2
        while (idx + 1 < xs.size) {
            val w = xs[idx + 1] - xs[idx]
            if (w > bestW) {
                bestW = w
                bestL = xs[idx]
                bestR = xs[idx + 1]
            }
            idx += 2
        }
        return if (bestW > 0f) bestL to bestR else null
    }
}

/**
 * The shape that replaces the original lettering. It follows the balloon
 * (preserving concavities/double lobes when multi-segment row data is present),
 * completely covers every source glyph & furigana in [cover], and stops short
 * of the ink outline so balloon borders survive cleanly.
 */
object BubbleClean {
    /**
     * A full-resolution mask is the balloon itself, so the clean follows it. A
     * coarse one can miss strokes, and the source box is always covered as well.
     */
    fun isExact(mask: RowSpans): Boolean = mask.scale == 1

    fun contours(mask: RowSpans, cover: IntRect): List<CleanContour> {
        val coverBox = cover.expand(Tuning.CLEAN_COVER_PAD_PX)
        val hasMultiSegments = mask.rowSegments?.any { it.size > 2 } == true
        if (hasMultiSegments) {
            val multi = multiSegmentContours(mask, coverBox)
            if (multi.isNotEmpty()) return multi
        }
        return singleSpanContours(mask, coverBox)
    }

    /**
     * Widest horizontal interior span `[left, right]` across [contours] at [y]
     * that contains (or is closest to) [preferCenterX], inset by [insetPx].
     */
    fun safeSpanAtY(
        contours: List<CleanContour>,
        y: Float,
        preferCenterX: Float? = null,
        insetPx: Float = 0f,
    ): Pair<Float, Float>? {
        var best: Pair<Float, Float>? = null
        var bestScore = Float.NEGATIVE_INFINITY
        for (c in contours) {
            val span = c.spanAtY(y) ?: continue
            val l = span.first + insetPx
            val r = span.second - insetPx
            if (r <= l) continue
            val w = r - l
            val score = if (preferCenterX != null) {
                val dist = when {
                    preferCenterX < l -> l - preferCenterX
                    preferCenterX > r -> preferCenterX - r
                    else -> 0f
                }
                w - dist * 4f
            } else {
                w
            }
            if (score > bestScore) {
                bestScore = score
                best = l to r
            }
        }
        return best
    }

    private fun singleSpanContours(mask: RowSpans, coverBox: IntRect): List<CleanContour> {
        val cap = mask.scale.toFloat()
        val inset = Tuning.CLEAN_WALL_INSET_PX
        val half = mask.scale / 2f
        val runs = ArrayList<ArrayList<RowEdge>>()
        var current = ArrayList<RowEdge>()
        var pendingGap = 0
        for (row in 0 until mask.height) {
            val yTop = (mask.y0 + row) * mask.scale.toFloat()
            val overlaps = !isExact(mask) && yTop + mask.scale >= coverBox.top && yTop <= coverBox.bottom
            // Bold CJK fills its rows with ink, so the flood never marks them.
            // Keep those rows in the balloon or the source shows through the translation.
            if (mask.isEmptyRow(row) && !overlaps) {
                pendingGap++
                if (pendingGap > 1 && current.isNotEmpty()) {
                    runs.add(current)
                    current = ArrayList()
                }
                continue
            }
            pendingGap = 0
            val rawLeft = if (mask.isEmptyRow(row)) coverBox.left.toFloat() else mask.minX[row] * mask.scale.toFloat()
            val rawRight = if (mask.isEmptyRow(row)) coverBox.right.toFloat() else (mask.maxX[row] + 1) * mask.scale.toFloat()
            val edged = edge(rawLeft, rawRight, overlaps, coverBox, cap, inset)
            if (edged.second - edged.first < 1f) continue
            current.add(
                RowEdge(
                    left = edged.first,
                    right = edged.second,
                    rawLeft = rawLeft,
                    rawRight = rawRight,
                    y = yTop + half,
                    overlaps = overlaps,
                ),
            )
        }
        if (current.isNotEmpty()) runs.add(current)
        return runs.mapNotNull { contourOf(it, coverBox, cap, half, inset) }
    }

    /**
     * Decomposes multi-segment rows (e.g. double-lobed / concave bubbles) into
     * vertically tracked non-bridging ribbons so exterior concavities are NOT
     * painted over.
     */
    private fun multiSegmentContours(mask: RowSpans, coverBox: IntRect): List<CleanContour> {
        val cap = mask.scale.toFloat()
        val inset = Tuning.CLEAN_WALL_INSET_PX
        val half = mask.scale / 2f

        class ActiveTrack(
            var lastRow: Int,
            var lastLo: Float,
            var lastHi: Float,
            val edges: ArrayList<RowEdge>,
        )

        val active = ArrayList<ActiveTrack>()
        val finished = ArrayList<ArrayList<RowEdge>>()

        for (row in 0 until mask.height) {
            val yTop = (mask.y0 + row) * mask.scale.toFloat()
            val overlapsY = !isExact(mask) && yTop + mask.scale >= coverBox.top && yTop <= coverBox.bottom
            val segs = mask.segmentsOf(row)
            val rowSpans = ArrayList<Pair<Float, Float>>(max(1, segs.size / 2))
            var s = 0
            while (s + 1 < segs.size) {
                rowSpans.add(segs[s] * mask.scale.toFloat() to (segs[s + 1] + 1) * mask.scale.toFloat())
                s += 2
            }
            if (rowSpans.isEmpty() && overlapsY) {
                rowSpans.add(coverBox.left.toFloat() to coverBox.right.toFloat())
            }

            // Close tracks that skipped more than 1 row.
            val iter = active.iterator()
            while (iter.hasNext()) {
                val track = iter.next()
                if (row - track.lastRow > 2) {
                    finished.add(track.edges)
                    iter.remove()
                }
            }

            val usedTrack = BooleanArray(active.size)
            val nextActive = ArrayList<ActiveTrack>()

            for ((rawLeft, rawRight) in rowSpans) {
                val overlapsCover = overlapsY && rawRight >= coverBox.left - cap && rawLeft <= coverBox.right + cap
                val edged = edge(rawLeft, rawRight, overlapsCover, coverBox, cap, inset)
                if (edged.second - edged.first < 1f) continue
                val edgeObj = RowEdge(
                    left = edged.first,
                    right = edged.second,
                    rawLeft = rawLeft,
                    rawRight = rawRight,
                    y = yTop + half,
                    overlaps = overlapsCover,
                )
                // Match to the best overlapping active track.
                var bestIdx = -1
                var bestOverlap = 0f
                for (tIdx in active.indices) {
                    if (usedTrack[tIdx]) continue
                    val t = active[tIdx]
                    val ov = min(rawRight, t.lastHi) - max(rawLeft, t.lastLo)
                    if (ov > bestOverlap) {
                        bestOverlap = ov
                        bestIdx = tIdx
                    }
                }
                if (bestIdx >= 0) {
                    usedTrack[bestIdx] = true
                    val t = active[bestIdx]
                    t.edges.add(edgeObj)
                    t.lastRow = row
                    t.lastLo = rawLeft
                    t.lastHi = rawRight
                } else {
                    nextActive.add(
                        ActiveTrack(
                            lastRow = row,
                            lastLo = rawLeft,
                            lastHi = rawRight,
                            edges = arrayListOf(edgeObj),
                        ),
                    )
                }
            }
            active.addAll(nextActive)
        }
        for (t in active) finished.add(t.edges)

        val result = finished.mapNotNull { contourOf(it, coverBox, cap, half, inset) }.toMutableList()
        // Guarantee the source coverBox itself is always covered even if bold ink
        // split the flood around it.
        if (!isExact(mask) && !coverBox.isEmpty && result.none { it.contains(coverBox.centerX.toFloat(), coverBox.centerY.toFloat()) }) {
            val l = coverBox.left.toFloat()
            val t = coverBox.top.toFloat()
            val r = coverBox.right.toFloat()
            val b = coverBox.bottom.toFloat()
            result.add(CleanContour(floatArrayOf(l, t, l, b, r, b, r, t)))
        }
        return result
    }

    private fun edge(
        rawLeft: Float,
        rawRight: Float,
        overlaps: Boolean,
        cover: IntRect,
        cap: Float,
        inset: Float,
    ): Pair<Float, Float> {
        var left = rawLeft
        var right = rawRight
        if (overlaps) {
            // Source glyphs/furigana inside the bubble MUST be completely covered even
            // when bold ink truncated this row's flood span inside the bubble.
            left = min(rawLeft, cover.left.toFloat())
            right = max(rawRight, cover.right.toFloat())
        }
        val effectiveInset = if (right - left <= inset * 2f + 2f) {
            ((right - left) * 0.15f).coerceAtLeast(0f)
        } else {
            inset
        }
        val insetLeft = left + effectiveInset
        val insetRight = right - effectiveInset
        return if (overlaps) {
            // Keep coverBox guaranteed covered while never pushing outward past wall
            // except where needed to cover actual source glyph box.
            min(insetLeft, cover.left.toFloat()) to max(insetRight, cover.right.toFloat())
        } else {
            insetLeft to insetRight
        }
    }

    private fun contourOf(
        rows: List<RowEdge>,
        cover: IntRect,
        cap: Float,
        half: Float,
        inset: Float,
    ): CleanContour? {
        if (rows.size < 3) return null
        val radius = when {
            rows.size >= 14 -> 2
            rows.size >= 7 -> 1
            else -> 0
        }
        val left = smooth(FloatArray(rows.size) { rows[it].left }, radius)
        val right = smooth(FloatArray(rows.size) { rows[it].right }, radius)
        val xsL = FloatArray(rows.size)
        val xsR = FloatArray(rows.size)
        for (i in rows.indices) {
            val row = rows[i]
            // Gentle symmetric smoothing within [rawLeft + inset*0.5 .. rawRight - inset*0.5]
            // on non-overlapping rows reduces quarter-scale stair teeth without chewing walls.
            var l = left[i].coerceIn(row.rawLeft + inset * 0.25f, row.rawRight - inset)
            var r = right[i].coerceIn(row.rawLeft + inset, row.rawRight - inset * 0.25f)
            if (row.overlaps) {
                l = min(l, cover.left.toFloat())
                r = max(r, cover.right.toFloat())
            }
            if (r - l < 1f) {
                l = row.left
                r = row.right
            }
            xsL[i] = l
            xsR[i] = r
        }
        // The painter feathers the edge outwards, so a flat tip needs more room than a
        // sloped side or it shaves the top and bottom of the outline.
        val tipExtend = (half - inset * 1.5f).coerceAtLeast(0.5f)
        val topY = if (rows[0].overlaps) min(rows[0].y - half, cover.top.toFloat()) else rows[0].y - tipExtend
        val bottomY = if (rows.last().overlaps) max(rows.last().y + half, cover.bottom.toFloat()) else rows.last().y + tipExtend
        val xy = FloatArray((rows.size + 2) * 4)
        var p = 0
        fun put(x: Float, y: Float) {
            xy[p++] = x
            xy[p++] = y
        }
        put(xsL[0], topY)
        for (i in rows.indices) put(xsL[i], rows[i].y)
        put(xsL[rows.lastIndex], bottomY)
        put(xsR[rows.lastIndex], bottomY)
        for (i in rows.indices.reversed()) put(xsR[i], rows[i].y)
        put(xsR[0], topY)
        return CleanContour(xy.copyOf(p))
    }

    private fun smooth(values: FloatArray, radius: Int): FloatArray {
        if (radius <= 0) return values
        return FloatArray(values.size) { index ->
            var sum = 0f
            var count = 0
            for (k in (index - radius)..(index + radius)) {
                if (k in values.indices) {
                    sum += values[k]
                    count++
                }
            }
            sum / count
        }
    }

    private class RowEdge(
        val left: Float,
        val right: Float,
        val rawLeft: Float,
        val rawRight: Float,
        val y: Float,
        val overlaps: Boolean,
    )
}
