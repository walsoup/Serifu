package app.serifu.core.vision

import app.serifu.core.geometry.IntRect
import app.serifu.core.image.RgbSampler
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-JVM 2D harmonic (Laplace) background reconstructor for borderless / FREE_TEXT
 * regions over vertical/horizontal gradients, screentone, and shaded manga panels.
 *
 * Steps outward from the tight glyph-cover box along each of the 4 edges while
 * stopping before hard panel-border ink lines (so outer white page margins never
 * bleed across a panel border into a shaded panel), then solves a compact
 * Laplace grid in ~0.1 ms.
 */
object BackgroundInpainter {
    private const val MAX_GRID_SIDE = 36
    private const val MIN_GRID_SIDE = 10
    private const val RELAX_ITERS = 72
    private const val RAY_MIN_DIST = 2
    private const val RAY_MAX_DIST = 16
    private const val RAY_SAMPLES_PER_CELL = 5

    fun estimate(
        rgb: RgbSampler,
        coverRect: IntRect,
        charSizePx: Float,
        frame: IntRect,
    ): BackgroundPatch? {
        if (coverRect.isEmpty || frame.isEmpty) return null

        val rawPad = (charSizePx * 0.24f).roundToInt().coerceIn(7, 14)
        val clean = tightenInsidePanelBorders(rgb, coverRect, rawPad, frame)
        if (clean.width < 4 || clean.height < 4) return null

        // Determine coarse panel polarity from a wide outer ring so border-stopping works
        // symmetrically on both light/mid-gray panels AND dark/noir panels.
        val panelBg = estimatePanelPolarity(rgb, clean, frame)
        val isDarkPanel = panelBg < 0.38f

        val aspect = clean.width.toFloat() / clean.height.toFloat()
        val gw: Int
        val gh: Int
        if (aspect >= 1f) {
            gw = min(MAX_GRID_SIDE, max(MIN_GRID_SIDE, clean.width / 4))
            gh = (gw / aspect).roundToInt().coerceIn(MIN_GRID_SIDE, MAX_GRID_SIDE)
        } else {
            gh = min(MAX_GRID_SIDE, max(MIN_GRID_SIDE, clean.height / 4))
            gw = (gh * aspect).roundToInt().coerceIn(MIN_GRID_SIDE, MAX_GRID_SIDE)
        }

        val rGrid = FloatArray(gw * gh)
        val gGrid = FloatArray(gw * gh)
        val bGrid = FloatArray(gw * gh)
        val fixed = BooleanArray(gw * gh)
        val outRgb = FloatArray(3)

        // Top & bottom boundary rows
        for (gx in 0 until gw) {
            val x0 = clean.left + clean.width.toFloat() * gx / gw
            val x1 = clean.left + clean.width.toFloat() * (gx + 1) / gw
            if (sampleEdgeBand(rgb, x0, clean.top.toFloat(), x1, clean.top.toFloat(), 0, -1, panelBg, isDarkPanel, outRgb)) {
                rGrid[gx] = outRgb[0]; gGrid[gx] = outRgb[1]; bGrid[gx] = outRgb[2]; fixed[gx] = true
            }
            val botOff = (gh - 1) * gw + gx
            if (sampleEdgeBand(rgb, x0, clean.bottom.toFloat(), x1, clean.bottom.toFloat(), 0, 1, panelBg, isDarkPanel, outRgb)) {
                rGrid[botOff] = outRgb[0]; gGrid[botOff] = outRgb[1]; bGrid[botOff] = outRgb[2]; fixed[botOff] = true
            }
        }

        // Left & right boundary columns
        for (gy in 0 until gh) {
            val y0 = clean.top + clean.height.toFloat() * gy / gh
            val y1 = clean.top + clean.height.toFloat() * (gy + 1) / gh
            val leftOff = gy * gw
            if (sampleEdgeBand(rgb, clean.left.toFloat(), y0, clean.left.toFloat(), y1, -1, 0, panelBg, isDarkPanel, outRgb)) {
                rGrid[leftOff] = outRgb[0]; gGrid[leftOff] = outRgb[1]; bGrid[leftOff] = outRgb[2]; fixed[leftOff] = true
            }
            val rightOff = gy * gw + (gw - 1)
            if (sampleEdgeBand(rgb, clean.right.toFloat(), y0, clean.right.toFloat(), y1, 1, 0, panelBg, isDarkPanel, outRgb)) {
                rGrid[rightOff] = outRgb[0]; gGrid[rightOff] = outRgb[1]; bGrid[rightOff] = outRgb[2]; fixed[rightOff] = true
            }
        }

        // Initialize unfixed cells to the mean of fixed boundary cells.
        var fixedCount = 0
        var sumR = 0f
        var sumG = 0f
        var sumB = 0f
        for (i in fixed.indices) {
            if (fixed[i]) {
                sumR += rGrid[i]; sumG += gGrid[i]; sumB += bGrid[i]; fixedCount++
            }
        }
        if (fixedCount == 0) return null
        val meanR = sumR / fixedCount
        val meanG = sumG / fixedCount
        val meanB = sumB / fixedCount
        for (i in fixed.indices) {
            if (!fixed[i]) {
                rGrid[i] = meanR; gGrid[i] = meanG; bGrid[i] = meanB
            }
        }

        // Harmonic (Laplace) relaxation with Neumann (mirror) conditions on unfixed boundary cells.
        val nextR = FloatArray(gw * gh)
        val nextG = FloatArray(gw * gh)
        val nextB = FloatArray(gw * gh)
        var curR = rGrid
        var curG = gGrid
        var curB = bGrid
        var dstR = nextR
        var dstG = nextG
        var dstB = nextB
        for (iter in 0 until RELAX_ITERS) {
            for (y in 0 until gh) {
                val rowOff = y * gw
                val upOff = (if (y > 0) y - 1 else 0) * gw
                val dnOff = (if (y + 1 < gh) y + 1 else gh - 1) * gw
                for (x in 0 until gw) {
                    val idx = rowOff + x
                    if (fixed[idx]) {
                        dstR[idx] = curR[idx]
                        dstG[idx] = curG[idx]
                        dstB[idx] = curB[idx]
                    } else {
                        val lx = if (x > 0) x - 1 else 0
                        val rx = if (x + 1 < gw) x + 1 else gw - 1
                        dstR[idx] = 0.25f * (curR[upOff + x] + curR[dnOff + x] + curR[rowOff + lx] + curR[rowOff + rx])
                        dstG[idx] = 0.25f * (curG[upOff + x] + curG[dnOff + x] + curG[rowOff + lx] + curG[rowOff + rx])
                        dstB[idx] = 0.25f * (curB[upOff + x] + curB[dnOff + x] + curB[rowOff + lx] + curB[rowOff + rx])
                    }
                }
            }
            val tmpR = curR; curR = dstR; dstR = tmpR
            val tmpG = curG; curG = dstG; dstG = tmpG
            val tmpB = curB; curB = dstB; dstB = tmpB
        }

        var minR = 255; var maxR = 0
        var minG = 255; var maxG = 0
        var minB = 255; var maxB = 0
        val pixels = IntArray(gw * gh)
        for (i in pixels.indices) {
            val r = curR[i].roundToInt().coerceIn(0, 255)
            val g = curG[i].roundToInt().coerceIn(0, 255)
            val b = curB[i].roundToInt().coerceIn(0, 255)
            if (r < minR) minR = r; if (r > maxR) maxR = r
            if (g < minG) minG = g; if (g > maxG) maxG = g
            if (b < minB) minB = b; if (b > maxB) maxB = b
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        val spread = max(maxR - minR, max(maxG - minG, maxB - minB))
        // Representative center color (average of center 50% band) for contrast selection.
        var cSumR = 0L; var cSumG = 0L; var cSumB = 0L; var cCount = 0
        for (y in gh / 4 until (gh * 3 / 4).coerceAtLeast(gh / 4 + 1)) {
            for (x in gw / 4 until (gw * 3 / 4).coerceAtLeast(gw / 4 + 1)) {
                val p = pixels[y * gw + x]
                cSumR += (p shr 16) and 0xFF
                cSumG += (p shr 8) and 0xFF
                cSumB += p and 0xFF
                cCount++
            }
        }
        val cr = if (cCount > 0) (cSumR / cCount).toInt() else meanR.roundToInt().coerceIn(0, 255)
        val cg = if (cCount > 0) (cSumG / cCount).toInt() else meanG.roundToInt().coerceIn(0, 255)
        val cb = if (cCount > 0) (cSumB / cCount).toInt() else meanB.roundToInt().coerceIn(0, 255)
        val centerColor = (0xFF shl 24) or (cr shl 16) or (cg shl 8) or cb
        val centerLum = ColorSampler.relativeLuminance(centerColor)
        val isGradient = spread >= 14 || centerLum in 0.08f..0.92f

        return BackgroundPatch(
            width = gw,
            height = gh,
            pixels = pixels,
            sourceRect = clean,
            isGradient = isGradient,
            centerColor = centerColor,
        )
    }

    /**
     * Expands [coverRect] by up to [pad] on each side while stopping strictly BEFORE
     * any continuous dark panel border line (e.g. a 2-3px frame border immediately
     * beside marginal narration) so the clean patch never erases panel borders.
     */
    private fun tightenInsidePanelBorders(
        rgb: RgbSampler,
        coverRect: IntRect,
        pad: Int,
        frame: IntRect,
    ): IntRect {
        fun safeExpandSide(start: Int, dir: Int, maxPad: Int, isHorizontal: Boolean): Int {
            val fixedStart = if (isHorizontal) coverRect.top else coverRect.left
            val fixedEnd = if (isHorizontal) coverRect.bottom else coverRect.right
            val span = (fixedEnd - fixedStart).coerceAtLeast(1)
            val samples = 9
            var allowed = 0
            for (d in 1..maxPad) {
                val pos = start + dir * d
                val limit = if (isHorizontal) frame.right else frame.bottom
                val lo = if (isHorizontal) frame.left else frame.top
                if (pos < lo || pos >= limit) break
                var darkCount = 0
                for (s in 0 until samples) {
                    val along = fixedStart + (span * (s + 1) / (samples + 1))
                    val px = if (isHorizontal) pos else along.coerceIn(0, rgb.width - 1)
                    val py = if (isHorizontal) along.coerceIn(0, rgb.height - 1) else pos
                    if (luma255(rgb.argb(px, py)) < 70) darkCount++
                }
                // A straight continuous black panel border hits >= 65% of sample points along the edge.
                if (darkCount >= 6) {
                    return (allowed - 2).coerceAtLeast(0)
                }
                allowed = d
            }
            return allowed
        }

        val addL = safeExpandSide(coverRect.left, -1, pad, isHorizontal = true)
        val addR = safeExpandSide(coverRect.right - 1, 1, pad, isHorizontal = true)
        val addT = safeExpandSide(coverRect.top, -1, pad, isHorizontal = false)
        val addB = safeExpandSide(coverRect.bottom - 1, 1, pad, isHorizontal = false)
        return IntRect(
            (coverRect.left - addL).coerceAtLeast(frame.left),
            (coverRect.top - addT).coerceAtLeast(frame.top),
            (coverRect.right + addR).coerceAtMost(frame.right),
            (coverRect.bottom + addB).coerceAtMost(frame.bottom),
        )
    }

    private fun estimatePanelPolarity(rgb: RgbSampler, rect: IntRect, frame: IntRect): Float {
        val lumas = ArrayList<Int>(64)
        val d = 8
        for (i in 0 until 16) {
            val x = (rect.left + rect.width * i / 15).coerceIn(frame.left, frame.right - 1)
            val y = (rect.top + rect.height * i / 15).coerceIn(frame.top, frame.bottom - 1)
            if (rect.top - d >= frame.top) lumas.add(luma255(rgb.argb(x, rect.top - d)))
            if (rect.bottom + d < frame.bottom) lumas.add(luma255(rgb.argb(x, rect.bottom + d)))
            if (rect.left - d >= frame.left) lumas.add(luma255(rgb.argb(rect.left - d, y)))
            if (rect.right + d < frame.right) lumas.add(luma255(rgb.argb(rect.right + d, y)))
        }
        if (lumas.isEmpty()) return 1f
        return InkWallDetector.modalLuma(lumas)
    }

    /**
     * Casts [RAY_SAMPLES_PER_CELL] short outward rays along `(dx, dy)` from segment
     * `(x0,y0)..(x1,y1)`, stopping each ray before any hard border/ink wall.
     * If most rays hit a border within 5 px, returns false so Laplace smoothly
     * extends the in-panel gradient from the unblocked edges.
     */
    private fun sampleEdgeBand(
        rgb: RgbSampler,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        dx: Int,
        dy: Int,
        panelBg: Float,
        isDarkPanel: Boolean,
        outRgb: FloatArray,
    ): Boolean {
        val rs = ArrayList<Int>(48)
        val gs = ArrayList<Int>(48)
        val bs = ArrayList<Int>(48)
        var blockedRays = 0

        for (s in 0 until RAY_SAMPLES_PER_CELL) {
            val t = (s + 0.5f) / RAY_SAMPLES_PER_CELL
            val bx = x0 + (x1 - x0) * t
            val by = y0 + (y1 - y0) * t
            var hitWall = false
            var rayCount = 0
            val rayR = IntArray(RAY_MAX_DIST)
            val rayG = IntArray(RAY_MAX_DIST)
            val rayB = IntArray(RAY_MAX_DIST)

            for (d in 1..RAY_MAX_DIST) {
                val px = (bx + dx * d).roundToInt()
                val py = (by + dy * d).roundToInt()
                if (px !in 0 until rgb.width || py !in 0 until rgb.height) {
                    hitWall = true
                    break
                }
                val p = rgb.argb(px, py)
                val lum = luma255(p)
                val isBorder = if (!isDarkPanel) {
                    lum < 75 && (panelBg - lum / 255f) >= 0.22f
                } else {
                    lum > 205 && (lum / 255f - panelBg) >= 0.35f
                }
                if (isBorder) {
                    hitWall = true
                    break
                }
                if (d >= RAY_MIN_DIST) {
                    rayR[rayCount] = (p shr 16) and 0xFF
                    rayG[rayCount] = (p shr 8) and 0xFF
                    rayB[rayCount] = p and 0xFF
                    rayCount++
                }
            }

            if (hitWall && rayCount < 5) {
                blockedRays++
            } else if (rayCount > 0) {
                for (k in 0 until rayCount) {
                    rs.add(rayR[k])
                    gs.add(rayG[k])
                    bs.add(rayB[k])
                }
            }
        }

        if (blockedRays > RAY_SAMPLES_PER_CELL / 2 || rs.size < 6) return false
        rs.sort(); gs.sort(); bs.sort()
        val mid = rs.size / 2
        outRgb[0] = rs[mid].toFloat()
        outRgb[1] = gs[mid].toFloat()
        outRgb[2] = bs[mid].toFloat()
        return true
    }

    private fun luma255(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (54 * r + 183 * g + 19 * b) shr 8
    }
}
