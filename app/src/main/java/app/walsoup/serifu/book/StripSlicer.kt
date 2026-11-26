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
        val stitched = mutableListOf<OcrLine>()
        for ((slice, lines) in slicesWithLines) {
            for (line in lines) {
                val shifted = offsetLine(line, slice.yOffset)
                val duplicate = stitched.any { existing ->
                    existing.text == shifted.text && iou(existing.box, shifted.box) >= 0.4f
                }
                if (!duplicate) {
                    stitched.add(shifted)
                }
            }
        }
        return stitched
    }

    private fun offsetLine(line: OcrLine, yOffset: Int): OcrLine {
        if (yOffset == 0) return line
        val b = line.box
        return line.copy(
            box = IntRect(b.left, b.top + yOffset, b.right, b.bottom + yOffset),
        )
    }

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
