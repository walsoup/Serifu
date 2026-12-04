package app.serifu.core.vision

import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.image.RgbSampler
import app.serifu.core.image.RowSpans
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Bubble paper sampling (plan.md 10.10).
 *
 * Uses dominant modal luma clustering + per-channel median so BOTH light
 * bubbles with dark glyphs AND dark/inverted bubbles with white glyphs (plus
 * tinted/colored webtoon bubbles) sample the true interior background without
 * flipping to glyph ink or exterior art.
 */
object ColorSampler {
    data class RingStats(
        val fillColor: Int,
        val lumaStddev: Float,
    ) {
        val isUniform: Boolean get() = lumaStddev < Tuning.FREE_TEXT_UNIFORM_STDDEV_MAX
    }

    fun sampleFill(
        mask: RowSpans,
        rgb: RgbSampler,
        excludeRect: IntRect? = null,
    ): Int {
        val rows = ArrayList<Int>(mask.height)
        for (row in 0 until mask.height) {
            if (!mask.isEmptyRow(row)) rows.add(row)
        }
        if (rows.isEmpty()) return Tuning.PAPER_ARGB

        val targetSamples = max(Tuning.FILL_SAMPLE_COUNT, 96)
        val rowStride = max(1, rows.size / 24)
        val outsideGlyphs = ArrayList<Int>(targetSamples)
        val allSamples = ArrayList<Int>(targetSamples)

        var rIdx = 0
        while (rIdx < rows.size) {
            val row = rows[rIdx]
            rIdx += rowStride
            val y = (mask.y0 + row) * mask.scale + mask.scale / 2
            if (y !in 0 until rgb.height) continue
            val segs = mask.segmentsOf(row)
            var s = 0
            while (s + 1 < segs.size) {
                val lo = segs[s] * mask.scale
                val hi = (segs[s + 1] + 1) * mask.scale - 1
                val clampedLo = lo.coerceAtLeast(0)
                val clampedHi = hi.coerceAtMost(rgb.width - 1)
                if (clampedLo <= clampedHi) {
                    val segW = clampedHi - clampedLo + 1
                    val cols = min(5, max(1, segW / 4))
                    for (c in 0 until cols) {
                        val x = if (cols == 1) {
                            (clampedLo + clampedHi) / 2
                        } else {
                            (clampedLo + (segW - 1) * (c + 0.5f) / cols).toInt()
                                .coerceIn(clampedLo, clampedHi)
                        }
                        val argb = rgb.argb(x, y)
                        allSamples.add(argb)
                        if (excludeRect == null || !excludeRect.contains(x, y)) {
                            outsideGlyphs.add(argb)
                        }
                    }
                }
                s += 2
            }
        }
        val pool = if (outsideGlyphs.size >= 12) outsideGlyphs else allSamples
        if (pool.isEmpty()) return Tuning.PAPER_ARGB
        return modalMedianArgb(pool)
    }

    fun sampleRing(unionRect: IntRect, padPx: Int, rgb: RgbSampler): Int =
        sampleRingStats(unionRect, padPx, rgb).fillColor

    /**
     * Samples a balanced ring band around [unionRect] (expanded by [padPx]) across
     * all four sides and returns both the dominant modal background color and the
     * normalized luma standard deviation (0–1).
     */
    fun sampleRingStats(unionRect: IntRect, padPx: Int, rgb: RgbSampler): RingStats {
        val padded = IntRect(
            unionRect.left - padPx,
            unionRect.top - padPx,
            unionRect.right + padPx,
            unionRect.bottom + padPx,
        )
        val ring = Tuning.SAMPLE_RING_PX.coerceAtLeast(1)
        val top = padded.top - ring
        val bottom = padded.bottom + ring
        val left = padded.left - ring
        val right = padded.right + ring

        val samples = ArrayList<Int>(Tuning.RING_SAMPLE_COUNT * 2)
        val perSide = (Tuning.RING_SAMPLE_COUNT / 4).coerceAtLeast(8)

        // Top & bottom horizontal strips (sample across offsets 1..ring).
        val hLen = (right - left).coerceAtLeast(1)
        val hStep = max(1, hLen / perSide)
        for (offset in 1..ring) {
            val yt = padded.top - offset
            val yb = padded.bottom - 1 + offset
            var x = left
            while (x < right) {
                if (x in 0 until rgb.width) {
                    if (yt in 0 until rgb.height) samples.add(rgb.argb(x, yt))
                    if (yb in 0 until rgb.height) samples.add(rgb.argb(x, yb))
                }
                x += hStep
            }
        }
        // Left & right vertical strips (excluding already-sampled corners).
        val vLen = (padded.bottom - padded.top).coerceAtLeast(1)
        val vStep = max(1, vLen / perSide)
        for (offset in 1..ring) {
            val xl = padded.left - offset
            val xr = padded.right - 1 + offset
            var y = padded.top
            while (y < padded.bottom) {
                if (y in 0 until rgb.height) {
                    if (xl in 0 until rgb.width) samples.add(rgb.argb(xl, y))
                    if (xr in 0 until rgb.width) samples.add(rgb.argb(xr, y))
                }
                y += vStep
            }
        }
        if (samples.isEmpty()) return RingStats(Tuning.PAPER_ARGB, 0f)

        var sum = 0.0
        for (argb in samples) sum += luma255(argb) / 255.0
        val mean = sum / samples.size
        var variance = 0.0
        for (argb in samples) {
            val d = luma255(argb) / 255.0 - mean
            variance += d * d
        }
        val stddev = sqrt(variance / samples.size).toFloat()
        return RingStats(modalMedianArgb(samples), stddev)
    }

    /**
     * Picks whichever of [Tuning.INK_ARGB] or [Tuning.PAPER_ARGB] gives the
     * higher WCAG 2.1 contrast ratio against [fillArgb]. On exact mid-tone
     * greys where soft ink/paper would dip near 4:1, strengthens to pure
     * black/white so text always clears WCAG AA (>= 4.5:1).
     */
    fun textColorFor(fillArgb: Int): Int {
        val inkContrast = contrastRatio(fillArgb, Tuning.INK_ARGB)
        val paperContrast = contrastRatio(fillArgb, Tuning.PAPER_ARGB)
        val base = if (inkContrast >= paperContrast) Tuning.INK_ARGB else Tuning.PAPER_ARGB
        val bestContrast = max(inkContrast, paperContrast)
        if (bestContrast >= 4.6f) return base
        val pureBlack = 0xFF000000.toInt()
        val pureWhite = 0xFFFFFFFF.toInt()
        return if (contrastRatio(fillArgb, pureBlack) >= contrastRatio(fillArgb, pureWhite)) {
            pureBlack
        } else {
            pureWhite
        }
    }

    fun contrastRatio(argbA: Int, argbB: Int): Float {
        val la = relativeLuminance(argbA)
        val lb = relativeLuminance(argbB)
        val hi = max(la, lb)
        val lo = min(la, lb)
        return (hi + 0.05f) / (lo + 0.05f)
    }

    fun relativeLuminance(argb: Int): Float {
        fun channel(c: Int): Float {
            val s = c / 255f
            return if (s <= 0.03928f) s / 12.92f else ((s + 0.055f) / 1.055f).pow(2.4f)
        }
        return 0.2126f * channel((argb shr 16) and 0xFF) +
            0.7152f * channel((argb shr 8) and 0xFF) +
            0.0722f * channel(argb and 0xFF)
    }

    /**
     * Finds the dominant luma cluster (16 bins with 3-bin smoothing window) and
     * returns the per-channel median of samples belonging to that modal peak.
     * Immune to both dark-glyph contamination on white paper AND white-glyph
     * contamination on dark bubbles.
     */
    internal fun modalMedianArgb(samples: List<Int>): Int {
        if (samples.isEmpty()) return Tuning.PAPER_ARGB
        val bins = IntArray(16)
        val lumas = IntArray(samples.size) { luma255(samples[it]) }
        for (l in lumas) {
            bins[(l shr 4).coerceIn(0, 15)]++
        }
        var bestBin = 0
        var bestWeight = -1
        for (b in 0 until 16) {
            var w = bins[b] * 2
            if (b > 0) w += bins[b - 1]
            if (b < 15) w += bins[b + 1]
            if (w > bestWeight) {
                bestWeight = w
                bestBin = b
            }
        }
        val loBin = (bestBin - 1).coerceAtLeast(0)
        val hiBin = (bestBin + 1).coerceAtMost(15)
        val inliers = ArrayList<Int>(samples.size)
        for (i in samples.indices) {
            val bin = (lumas[i] shr 4).coerceIn(0, 15)
            if (bin in loBin..hiBin) inliers.add(samples[i])
        }
        val pool = if (inliers.isNotEmpty()) inliers else samples
        return medianArgb(pool)
    }

    private fun medianArgb(samples: List<Int>): Int {
        fun channel(shift: Int): Int {
            val values = IntArray(samples.size) { (samples[it] shr shift) and 0xFF }
            values.sort()
            val mid = values.size / 2
            return if (values.size % 2 == 1) values[mid] else (values[mid - 1] + values[mid]) / 2
        }
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    internal fun luma255(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (Tuning.LUMA_R * r + Tuning.LUMA_G * g + Tuning.LUMA_B * b) shr 8
    }
}
