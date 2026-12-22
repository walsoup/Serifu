package app.walsoup.serifu.book

import app.serifu.core.geometry.IntRect
import app.serifu.core.vision.OcrLine
import kotlin.math.max
import kotlin.math.min

data class StripSlice(
    val yOffset: Int,
    val height: Int,
)

/**
 * Slices tall webtoon strips (`height > width * maxAspectRatio`) into overlapping
 * vertical segments for OCR and stitches the resulting [OcrLine]s back into
 * full-page coordinates.
 */
object StripSlicer {
    const val DEFAULT_MAX_ASPECT_RATIO = 3
    const val DEFAULT_OVERLAP_PX = 160

    /** True when a page is a long vertical strip rather than a normal page. */
    fun isStrip(width: Int, height: Int): Boolean =
        height.toLong() > width.toLong() * DEFAULT_MAX_ASPECT_RATIO

    fun computeSlices(
        width: Int,
        height: Int,
        maxAspectRatio: Int = DEFAULT_MAX_ASPECT_RATIO,
        overlapPx: Int = DEFAULT_OVERLAP_PX,
    ): List<StripSlice> {
        if (width <= 0 || height <= 0) return emptyList()
        if (height <= width * maxAspectRatio) {
            return listOf(StripSlice(yOffset = 0, height = height))
        }
        val segmentHeight = (width * 2).coerceAtMost(height)
        val effectiveOverlap = overlapPx.coerceIn(0, segmentHeight / 2)
        val step = (segmentHeight - effectiveOverlap).coerceAtLeast(1)

        val slices = mutableListOf<StripSlice>()
        var y = 0
        while (y < height) {
            val remaining = height - y
            if (remaining <= segmentHeight) {
                slices.add(StripSlice(yOffset = y, height = remaining))
                break
            }
            slices.add(StripSlice(yOffset = y, height = segmentHeight))
            y += step
        }
        return slices
    }

    fun stitchOcrLines(slicesWithLines: List<Pair<StripSlice, List<OcrLine>>>): List<OcrLine> {
        if (slicesWithLines.isEmpty()) return emptyList()
        if (slicesWithLines.size == 1) {
            val (slice, lines) = slicesWithLines.first()
            if (slice.yOffset == 0) return lines
            return lines.map { offsetLine(it, slice.yOffset) }
        }
        data class Entry(
            val line: OcrLine,
            val edgeMargin: Int,
        )
        val stitched = mutableListOf<Entry>()
        for ((slice, lines) in slicesWithLines) {
            for (line in lines) {
                val shifted = offsetLine(line, slice.yOffset)
                // Distance from the nearer horizontal slice edge: lines well inside a
                // slice are far less likely to be seam-clipped than edge-touching lines.
                val edgeMargin = min(line.box.top, slice.height - line.box.bottom).coerceAtLeast(0)
                val dupIdx = stitched.indexOfFirst { (existing, _) ->
                    isSeamDuplicate(existing, shifted)
                }
                if (dupIdx < 0) {
                    stitched.add(Entry(shifted, edgeMargin))
                } else {
                    val prev = stitched[dupIdx]
                    if (isBetter(shifted, edgeMargin, prev.line, prev.edgeMargin)) {
                        stitched[dupIdx] = Entry(shifted, edgeMargin)
                    }
                }
            }
        }
        return stitched.map { it.line }
    }

    private fun isSeamDuplicate(a: OcrLine, b: OcrLine): Boolean {
        val overlap = iou(a.box, b.box)
        if (overlap >= 0.65f) return true
        val containment = containmentRatio(a.box, b.box)
        if (overlap < 0.35f && containment < 0.70f) return false
        val ta = a.text.trim()
        val tb = b.text.trim()
        if (ta == tb) return true
        if (ta.isEmpty() || tb.isEmpty()) return false
        val lenRatio = min(ta.length, tb.length).toFloat() / max(ta.length, tb.length).toFloat()
        if ((ta.contains(tb) || tb.contains(ta)) && (overlap >= 0.50f || lenRatio >= 0.75f)) return true
        return textSimilarity(ta, tb) >= 0.65f
    }

    private fun isBetter(
        cand: OcrLine,
        candMargin: Int,
        prev: OcrLine,
        prevMargin: Int,
    ): Boolean {
        val candLen = cand.text.trim().length
        val prevLen = prev.text.trim().length
        if (candLen != prevLen) return candLen > prevLen
        if (candMargin != prevMargin) return candMargin > prevMargin
        return cand.confidence > prev.confidence
    }

    private fun textSimilarity(a: String, b: String): Float {
        val maxLen = max(a.length, b.length)
        if (maxLen == 0) return 1f
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            System.arraycopy(curr, 0, prev, 0, prev.size)
        }
        return 1f - prev[b.length].toFloat() / maxLen.toFloat()
    }

    private fun containmentRatio(a: IntRect, b: IntRect): Float {
        val interLeft = max(a.left, b.left)
        val interTop = max(a.top, b.top)
        val interRight = min(a.right, b.right)
        val interBottom = min(a.bottom, b.bottom)
        if (interRight <= interLeft || interBottom <= interTop) return 0f
        val interArea = (interRight - interLeft).toFloat() * (interBottom - interTop).toFloat()
        val areaA = (a.right - a.left).coerceAtLeast(0).toFloat() * (a.bottom - a.top).coerceAtLeast(0).toFloat()
        val areaB = (b.right - b.left).coerceAtLeast(0).toFloat() * (b.bottom - b.top).coerceAtLeast(0).toFloat()
        val smaller = min(areaA, areaB)
        return if (smaller <= 0f) 0f else interArea / smaller
    }

    private fun offsetLine(line: OcrLine, yOffset: Int): OcrLine {
        if (yOffset == 0) return line
        return line.copy(
            box = offsetRect(line.box, yOffset),
            symbolBoxes = line.symbolBoxes.map { offsetRect(it, yOffset) },
        )
    }

    private fun offsetRect(rect: IntRect, dy: Int): IntRect =
        IntRect(rect.left, rect.top + dy, rect.right, rect.bottom + dy)

    private fun iou(a: IntRect, b: IntRect): Float {
        val interLeft = max(a.left, b.left)
        val interTop = max(a.top, b.top)
        val interRight = min(a.right, b.right)
        val interBottom = min(a.bottom, b.bottom)
        if (interRight <= interLeft || interBottom <= interTop) return 0f
        val interArea = (interRight - interLeft).toFloat() * (interBottom - interTop).toFloat()
        val areaA = (a.right - a.left).coerceAtLeast(0).toFloat() * (a.bottom - a.top).coerceAtLeast(0).toFloat()
        val areaB = (b.right - b.left).coerceAtLeast(0).toFloat() * (b.bottom - b.top).coerceAtLeast(0).toFloat()
        val union = areaA + areaB - interArea
        return if (union <= 0f) 0f else interArea / union
    }
}
