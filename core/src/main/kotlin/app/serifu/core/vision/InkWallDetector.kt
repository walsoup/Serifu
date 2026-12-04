package app.serifu.core.vision

import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.geometry.RectMath
import app.serifu.core.image.LumaImage
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Ink-wall test C4 (plan.md 10.5): two adjacent bubbles are separated by a
 * contrasting border (dark ink on light bubbles, OR bright border on dark/inverted
 * bubbles). Sampling steps 1 pixel at a time along 3 parallel rays so a thin
 * 1–2 px border is never stepped over even on 2160p/4K pages.
 */
object InkWallDetector {
    fun hasWall(
        a: IntRect,
        b: IntRect,
        orientation: Orientation,
        luma: LumaImage,
        refUnit: Float,
    ): Boolean {
        if (RectMath.gapX(a, b) <= 0 && RectMath.gapY(a, b) <= 0) return false
        return when (orientation) {
            Orientation.VERTICAL -> verticalWall(a, b, luma, refUnit)
            Orientation.HORIZONTAL -> horizontalWall(a, b, luma, refUnit)
            Orientation.UNKNOWN -> {
                // Single glyphs: check along whichever axis separates them.
                if (RectMath.gapX(a, b) > 0 && RectMath.gapY(a, b) == 0) {
                    verticalWall(a, b, luma, refUnit)
                } else if (RectMath.gapY(a, b) > 0 && RectMath.gapX(a, b) == 0) {
                    horizontalWall(a, b, luma, refUnit)
                } else {
                    false
                }
            }
        }
    }

    private fun verticalWall(a: IntRect, b: IntRect, luma: LumaImage, refUnit: Float): Boolean {
        if (RectMath.gapX(a, b) <= 0) return false
        val top = max(a.top, b.top)
        val bottom = min(a.bottom, b.bottom)
        if (bottom - top <= 0) return false
        val leftEdge: Int
        val rightEdge: Int
        if (a.right <= b.left) {
            leftEdge = a.right
            rightEdge = b.left
        } else {
            leftEdge = b.right
            rightEdge = a.left
        }
        if (rightEdge - leftEdge <= 0) return false
        val bg = backgroundLevel(luma, listOf(a, b))
        val height = (bottom - top).toFloat()
        var hits = 0
        for (fraction in rayFractions()) {
            val y = (top + height * fraction).toInt().coerceIn(0, luma.height - 1)
            if (rayHitsWall(luma, bg, refUnit, x0 = leftEdge, y0 = y, dx = 1, dy = 0, end = rightEdge)) hits++
        }
        return hits >= Tuning.INK_WALL_RAY_HITS_REQUIRED
    }

    private fun horizontalWall(a: IntRect, b: IntRect, luma: LumaImage, refUnit: Float): Boolean {
        if (RectMath.gapY(a, b) <= 0) return false
        val left = max(a.left, b.left)
        val right = min(a.right, b.right)
        if (right - left <= 0) return false
        val topEdge: Int
        val bottomEdge: Int
        if (a.bottom <= b.top) {
            topEdge = a.bottom
            bottomEdge = b.top
        } else {
            topEdge = b.bottom
            bottomEdge = a.top
        }
        if (bottomEdge - topEdge <= 0) return false
        val bg = backgroundLevel(luma, listOf(a, b))
        val width = (right - left).toFloat()
        var hits = 0
        for (fraction in rayFractions()) {
            val x = (left + width * fraction).toInt().coerceIn(0, luma.width - 1)
            if (rayHitsWall(luma, bg, refUnit, x0 = x, y0 = topEdge, dx = 0, dy = 1, end = bottomEdge)) hits++
        }
        return hits >= Tuning.INK_WALL_RAY_HITS_REQUIRED
    }

    private fun rayFractions(): FloatArray =
        floatArrayOf(Tuning.INK_WALL_RAY_LOW, Tuning.INK_WALL_RAY_MID, Tuning.INK_WALL_RAY_HIGH)

    private fun rayHitsWall(
        luma: LumaImage,
        bg: Float,
        refUnit: Float,
        x0: Int,
        y0: Int,
        dx: Int,
        dy: Int,
        end: Int,
    ): Boolean {
        // Always step 1 px at a time so thin 1–2 px outlines are never skipped
        // even on 2160p/high-res pages. On lower-res scans (refUnit < 1.0), a
        // 1 px crisp black panel border has 1 core ink pixel + antialiased edges,
        // so allow core contrast (>= 0.45) to register a 1 px run.
        val minInkRunPx = (Tuning.INK_RUN_REF_UNITS * refUnit).coerceIn(1.5f, 2.0f)
        var inkRuns = 0
        var inkLenPx = 0
        var maxRunContrast = 0f
        var inInk = false
        var runHadPriorBg = false
        var seenBg = false
        var otherStreak = 0
        var otherRunFound = false
        var x = x0
        var y = y0
        fun countsAsWallRun(): Boolean {
            if (!runHadPriorBg) return false
            if (inkLenPx >= minInkRunPx) return true
            return refUnit < 1.0f && inkLenPx >= 1 && maxRunContrast >= 0.45f
        }
        // Walk the gap only: glyph ink touching the ray ends is not a border
        // run unless background was seen before it.
        while (x in 0 until luma.width && y in 0 until luma.height) {
            if (dx != 0 && x >= end) break
            if (dy != 0 && y >= end) break
            val sample = luma[x, y] / 255f
            val contrast = abs(sample - bg)
            // Polarity-symmetric: dark border on light/mid interior OR bright border on dark interior.
            val isInk = contrast >= Tuning.INK_DELTA
            val isBg = !isInk && contrast <= Tuning.BG_TOLERANCE
            if (isInk) {
                if (!inInk) {
                    inInk = true
                    inkLenPx = 0
                    maxRunContrast = 0f
                    runHadPriorBg = seenBg
                }
                inkLenPx++
                if (contrast > maxRunContrast) maxRunContrast = contrast
            } else {
                if (inInk) {
                    if (countsAsWallRun()) inkRuns++
                    inInk = false
                    inkLenPx = 0
                    maxRunContrast = 0f
                }
                if (!isBg) {
                    otherStreak++
                    if (otherStreak >= Tuning.OTHER_RUN_MIN) otherRunFound = true
                } else {
                    otherStreak = 0
                    seenBg = true
                }
            }
            x += dx
            y += dy
        }
        if (inInk && countsAsWallRun()) inkRuns++
        if (inkRuns == 0) return false
        return inkRuns >= 2 || otherRunFound
    }

    /**
     * Dominant modal background luma on a 3 px ring around [boxes].
     * Uses O(N) histogram-bin accumulation (zero sorting/boxing) so dense pages
     * with 100+ OCR lines stay sub-millisecond. Works symmetrically for both
     * dark/inverted bubbles and light bubbles.
     */
    internal fun backgroundLevel(luma: LumaImage, boxes: List<IntRect>): Float {
        val ring = Tuning.SAMPLE_RING_PX
        val bins = IntArray(32)
        val sums = LongArray(32)
        var total = 0
        for (box in boxes) {
            val top = box.top - ring
            val bottom = box.bottom + ring
            val left = box.left - ring
            val right = box.right + ring
            for (y in top until bottom) {
                if (y !in 0 until luma.height) continue
                val interiorY = y in box.top until box.bottom
                for (x in left until right) {
                    if (x !in 0 until luma.width) continue
                    if (interiorY && x in box.left until box.right) continue
                    val v = luma[x, y]
                    val b = (v shr 3).coerceIn(0, 31)
                    bins[b]++
                    sums[b] += v
                    total++
                }
            }
        }
        if (total == 0) return 1f
        return modalLumaFromBins(bins, sums)
    }

    internal fun modalLuma(samples: List<Int>): Float {
        if (samples.isEmpty()) return 1f
        val bins = IntArray(32)
        val sums = LongArray(32)
        for (v in samples) {
            val b = (v shr 3).coerceIn(0, 31)
            bins[b]++
            sums[b] += v
        }
        return modalLumaFromBins(bins, sums)
    }

    private fun modalLumaFromBins(bins: IntArray, sums: LongArray): Float {
        var bestBin = 0
        var bestWeight = -1
        for (b in 0 until 32) {
            var w = bins[b] * 2
            if (b > 0) w += bins[b - 1]
            if (b < 31) w += bins[b + 1]
            if (w > bestWeight) {
                bestWeight = w
                bestBin = b
            }
        }
        val loBin = (bestBin - 1).coerceAtLeast(0)
        val hiBin = (bestBin + 1).coerceAtMost(31)
        var sum = 0L
        var count = 0
        for (b in loBin..hiBin) {
            sum += sums[b]
            count += bins[b]
        }
        if (count == 0) return 1f
        return (sum.toFloat() / count.toFloat()) / 255f
    }
}
