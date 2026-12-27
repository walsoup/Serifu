package app.serifu.core.vision

import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.image.LumaImage
import app.serifu.core.image.RgbSampler
import app.serifu.core.image.RowSpans
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Bubble interior estimation (plan.md 10.9): flood-fill the interior paper
 * (light, dark/inverted, or tinted) around the glyphs so translated lettering
 * can use the whole bubble instead of a narrow CJK column.
 *
 * Runs on quarter-scale luma, optionally reinforced by full-resolution luma
 * wall barriers (so 1–2 px manga outlines never vanish at 1/4 scale) and
 * full-resolution RGB chroma checks (so colored webtoon bubbles with equal
 * luma do not leak across hue boundaries).
 */
object BubbleRegionEstimator {
    data class RegionResult(
        val mask: RowSpans?,
        val letteringRect: IntRect,
        val patchRect: IntRect,
        val leaked: Boolean,
    )

    fun estimate(
        quarter: LumaImage,
        unionRect: IntRect,
        charSizePx: Float,
        padPx: Int,
        scale: Int = Tuning.LUMA_PYRAMID_QUARTER,
        full: LumaImage? = null,
        rgb: RgbSampler? = null,
        coverRect: IntRect = unionRect,
    ): RegionResult {
        val frameW = full?.width ?: (quarter.width * scale)
        val frameH = full?.height ?: (quarter.height * scale)
        val frame = IntRect(0, 0, frameW, frameH)
        val fallback = buildFallback(quarter, full, unionRect, charSizePx, padPx, scale, frame)
        // Search bound B in frame pixels, then mapped to quarter pixels.
        val expand = max(
            Tuning.REGION_EXPAND_CHAR_FACTOR * charSizePx,
            Tuning.REGION_EXPAND_UNION_FACTOR * max(unionRect.width, unionRect.height),
        ).roundToInt()
        val boundFrame = IntRect(
            unionRect.left - expand,
            unionRect.top - expand,
            unionRect.right + expand,
            unionRect.bottom + expand,
        ).intersect(frame)
        if (boundFrame.isEmpty) return fallback
        val bound = IntRect(
            boundFrame.left / scale,
            boundFrame.top / scale,
            (boundFrame.right + scale - 1) / scale,
            (boundFrame.bottom + scale - 1) / scale,
        ).intersect(IntRect(0, 0, quarter.width, quarter.height))
        if (bound.isEmpty) return fallback
        val unionQ = IntRect(
            (unionRect.left / scale).coerceIn(0, quarter.width),
            (unionRect.top / scale).coerceIn(0, quarter.height),
            ((unionRect.right + scale - 1) / scale).coerceIn(0, quarter.width),
            ((unionRect.bottom + scale - 1) / scale).coerceIn(0, quarter.height),
        )
        val coverQ = IntRect(
            (coverRect.left / scale).coerceIn(0, quarter.width),
            (coverRect.top / scale).coerceIn(0, quarter.height),
            ((coverRect.right + scale - 1) / scale).coerceIn(0, quarter.width),
            ((coverRect.bottom + scale - 1) / scale).coerceIn(0, quarter.height),
        )

        // Primary attempt: modal background inside unionQ. Seed only from the
        // central inset of the glyph box: when glyphs fill a tiny oval, the
        // box corners lie outside the oval curve and outside seeds flood the
        // surrounding paper instead of the bubble interior.
        val seedQ = IntRect(
            unionQ.left + unionQ.width / 4,
            unionQ.top + unionQ.height / 4,
            unionQ.right - unionQ.width / 4,
            unionQ.bottom - unionQ.height / 4,
        ).takeIf { !it.isEmpty } ?: unionQ
        val primaryBg = backgroundLevel(quarter, unionQ)
        var flooded = primaryBg?.let { bg ->
            flood(quarter, bound, bg, unionQ, coverQ, unionRect, charSizePx, scale, full, rgb) { x, y ->
                seedQ.contains(x, y)
            }
        }

        // Leak-suspect primary (flood escaped through a pen-lift/thin-outline
        // gap and filled surrounding paper to the search bound): retry with
        // gap bridging, which seals short wall gaps along rows/columns. Keep
        // whichever mask is smaller; legitimate bound-clipped bubbles keep
        // their primary mask because bridging cannot shrink them.
        if (flooded != null && isBoundLeakSuspect(flooded.mask, bound, unionQ)) {
            val bridged = primaryBg?.let { bg ->
                flood(quarter, bound, bg, unionQ, coverQ, unionRect, charSizePx, scale, full, rgb, bridgeGapQ = 3) { x, y ->
                    seedQ.contains(x, y)
                }
            }
            if (bridged != null && maskBoxArea(bridged.mask) < maskBoxArea(flooded.mask)) {
                flooded = bridged
            }
        }

        // Retry from a tight ring just outside the glyphs (first 2 qpx, then 3 qpx).
        // A tight CJK box (or dense white-on-black horror text) can be mostly glyph
        // strokes, so seeding from the immediate paper margin finds the true interior.
        if (flooded == null || hugsGlyphs(flooded.mask, unionRect, charSizePx, scale)) {
            for (ringRadius in intArrayOf(2, 3)) {
                val ring = unionQ.expand(ringRadius).intersect(bound)
                val paperBg = backgroundLevel(quarter, ring) { x, y -> !unionQ.contains(x, y) }
                val paper = paperBg?.let { bg ->
                    flood(quarter, bound, bg, unionQ, coverQ, unionRect, charSizePx, scale, full, rgb) { x, y ->
                        ring.contains(x, y) && !unionQ.contains(x, y)
                    }
                }
                if (paper != null && !hugsGlyphs(paper.mask, unionRect, charSizePx, scale)) {
                    flooded = paper
                    break
                }
            }
        }

        // Second-chance pen-lift / narrow-tail gap-bridging retry: hand-drawn manga
        // ovals frequently leave a 4–12 px pen-lift gap or narrow open tail against
        // white paper. Bridging 1–3 quarter-cell wall gaps strictly outside `coverQ`
        // seals those gaps without inventing walls around truly borderless narration.
        if (flooded == null || hugsGlyphs(flooded.mask, unionRect, charSizePx, scale)) {
            val bridgedPrimary = primaryBg?.let { bg ->
                flood(quarter, bound, bg, unionQ, coverQ, unionRect, charSizePx, scale, full, rgb, bridgeGapQ = 3) { x, y ->
                    seedQ.contains(x, y)
                }
            }
            if (bridgedPrimary != null && !hugsGlyphs(bridgedPrimary.mask, unionRect, charSizePx, scale)) {
                flooded = bridgedPrimary
            } else {
                val ring = unionQ.expand(2).intersect(bound)
                val paperBg = backgroundLevel(quarter, ring) { x, y -> !unionQ.contains(x, y) }
                val bridgedRing = paperBg?.let { bg ->
                    flood(quarter, bound, bg, unionQ, coverQ, unionRect, charSizePx, scale, full, rgb, bridgeGapQ = 3) { x, y ->
                        ring.contains(x, y) && !unionQ.contains(x, y)
                    }
                }
                if (bridgedRing != null && !hugsGlyphs(bridgedRing.mask, unionRect, charSizePx, scale)) {
                    flooded = bridgedRing
                }
            }
        }

        // A balloon that closes right around its text leaves the coarse flood with
        // scraps between the strokes, never reaching past the text on every side.
        val reachesPastText = flooded?.mask?.boundingBoxFrame()?.contains(unionRect) == true
        if (full != null && !reachesPastText) {
            SnugBalloon.trace(full, unionRect, charSizePx)
                ?.let { snugResult(it, unionRect, padPx, frame) }
                ?.let { return it }
        }

        val found = flooded ?: return fallback.copy(leaked = true)
        if (hugsGlyphs(found.mask, unionRect, charSizePx, scale)) return fallback.copy(leaked = true)
        val mask = found.mask
        val maskBox = mask.boundingBox() ?: return fallback

        val letterQ = computeLetteringQ(mask, bound, maskBox, unionQ, padPx, scale) ?: return fallback
        val lettering = IntRect(
            letterQ.left * scale,
            letterQ.top * scale,
            letterQ.right * scale,
            letterQ.bottom * scale,
        ).intersect(frame)
        val maskFrame = mask.boundingBoxFrame() ?: return fallback
        val patch = lettering.union(
            IntRect(
                unionRect.left - padPx,
                unionRect.top - padPx,
                unionRect.right + padPx,
                unionRect.bottom + padPx,
            ),
        ).union(maskFrame).intersect(frame)
        if (lettering.isEmpty || patch.isEmpty) return fallback
        return RegionResult(mask, lettering, patch, leaked = false)
    }

    /** The region of a balloon that was already traced at full resolution. */
    fun ofBalloon(mask: RowSpans, unionRect: IntRect, padPx: Int, frame: IntRect): RegionResult? =
        snugResult(mask, unionRect, padPx, frame)

    private fun snugResult(mask: RowSpans, unionRect: IntRect, padPx: Int, frame: IntRect): RegionResult? {
        val box = mask.boundingBox() ?: return null
        val bound = IntRect(mask.x0, mask.y0, mask.x0 + mask.width, mask.y0 + mask.height)
        val lettering = computeLetteringQ(mask, bound, box, unionRect, padPx = 0, scale = 1)
            ?.intersect(frame) ?: return null
        val patch = lettering.union(unionRect.expand(padPx)).union(box).intersect(frame)
        if (lettering.isEmpty || patch.isEmpty) return null
        return RegionResult(mask, lettering, patch, leaked = false)
    }

    /**
     * Computes the best interior lettering rectangle in quarter coordinates,
     * selecting the contiguous segment/lobe that contains the OCR union center
     * so double-lobed / figure-8 bubbles never bridge a pinched concavity and
     * vertical or horizontal tails do not collapse the column.
     */
    private fun computeLetteringQ(
        mask: RowSpans,
        bound: IntRect,
        maskBox: IntRect,
        unionQ: IntRect,
        padPx: Int,
        scale: Int,
    ): IntRect? {
        val spanTop = maskBox.top
        val spanBottom = maskBox.bottom
        val spanH = (spanBottom - spanTop).coerceAtLeast(1)
        val midTop = spanTop + (spanH * (1f - Tuning.LETTERING_MIDDLE_HEIGHT_FRACTION) / 2f).roundToInt()
        val midBottom = spanBottom - (spanH * (1f - Tuning.LETTERING_MIDDLE_HEIGHT_FRACTION) / 2f).roundToInt()

        val targetCx = unionQ.centerX
        val rowLo = ArrayList<Int>()
        val rowHi = ArrayList<Int>()
        val rowIdx = ArrayList<Int>()

        for (row in midTop until midBottom) {
            val local = row - bound.top
            if (local !in 0 until mask.height || mask.isEmptyRow(local)) continue
            val segs = mask.segmentsOf(local)
            // Pick the segment closest to (or containing) the OCR union center X.
            var bestLo = segs[0]
            var bestHi = segs[1]
            var bestDist = segDist(bestLo, bestHi, targetCx)
            var s = 2
            while (s + 1 < segs.size) {
                val lo = segs[s]
                val hi = segs[s + 1]
                val d = segDist(lo, hi, targetCx)
                if (d < bestDist || (d == bestDist && (hi - lo) > (bestHi - bestLo))) {
                    bestDist = d
                    bestLo = lo
                    bestHi = hi
                }
                s += 2
            }
            rowLo.add(bestLo)
            rowHi.add(bestHi)
            rowIdx.add(row)
        }
        if (rowLo.isEmpty()) return null

        val widths = IntArray(rowLo.size) { rowHi[it] - rowLo[it] + 1 }
        val minWidth = BubbleSpan.bodyWidth(widths)
        val threshold = BubbleSpan.bodyThreshold(widths)

        // Find the longest contiguous vertical run of body rows (or the one containing unionQ.centerY)
        // so a figure-8 waist inside the middle 70% picks the main lobe instead of spanning the pinch.
        var bestRunStart = 0
        var bestRunEnd = rowLo.lastIndex
        var runStart = -1
        var bestScore = -1
        for (i in widths.indices) {
            if (widths[i] >= threshold) {
                if (runStart < 0) runStart = i
            } else if (runStart >= 0) {
                val score = runScore(rowIdx, widths, runStart, i - 1, unionQ)
                if (score > bestScore) {
                    bestScore = score
                    bestRunStart = runStart
                    bestRunEnd = i - 1
                }
                runStart = -1
            }
        }
        if (runStart >= 0) {
            val score = runScore(rowIdx, widths, runStart, widths.lastIndex, unionQ)
            if (score > bestScore) {
                bestRunStart = runStart
                bestRunEnd = widths.lastIndex
            }
        }

        val bodyCentres = ArrayList<Int>()
        val bodyWidths = ArrayList<Int>()
        for (i in bestRunStart..bestRunEnd) {
            if (widths[i] >= threshold) {
                bodyCentres.add((rowLo[i] + rowHi[i]) / 2)
                bodyWidths.add(widths[i])
            }
        }
        val poolC = if (bodyCentres.isEmpty()) {
            IntArray(rowLo.size) { (rowLo[it] + rowHi[it]) / 2 }.apply { sort() }
        } else {
            bodyCentres.toIntArray().apply { sort() }
        }
        val centreX = poolC[poolC.size / 2]
        val lobeWidth = if (bodyWidths.isNotEmpty()) BubbleSpan.bodyWidth(bodyWidths.toIntArray()) else minWidth
        val lobeTop = if (bestScore > 0) rowIdx[bestRunStart] else midTop
        val lobeBottom = if (bestScore > 0) rowIdx[bestRunEnd] + 1 else midBottom
        val midH = (lobeBottom - lobeTop).coerceAtLeast(1)
        val shrink = Tuning.LETTERING_SHRINK_FRACTION

        val letterQ = IntRect(
            (centreX - lobeWidth / 2f * (1f - shrink)).roundToInt(),
            (lobeTop + midH * shrink / 2f).roundToInt(),
            (centreX + lobeWidth / 2f * (1f - shrink)).roundToInt(),
            (lobeBottom - midH * shrink / 2f).roundToInt(),
        )
        val padQ = (padPx + scale - 1) / scale
        val unionPaddedQ = IntRect(
            unionQ.left - padQ,
            unionQ.top - padQ,
            unionQ.right + padQ,
            unionQ.bottom + padQ,
        )
        return letterQ.union(unionPaddedQ)
    }

    private fun runScore(rowIdx: List<Int>, widths: IntArray, start: Int, end: Int, unionQ: IntRect): Int {
        var area = 0
        var overlapsUnion = false
        for (i in start..end) {
            area += widths[i]
            if (rowIdx[i] in unionQ.top until unionQ.bottom) overlapsUnion = true
        }
        return if (overlapsUnion) area * 2 + 1000 else area
    }

    private fun segDist(lo: Int, hi: Int, x: Int): Int = when {
        x < lo -> lo - x
        x > hi -> x - hi
        else -> 0
    }

    /**
     * Safe fallback when flood-fill leaks or fails (borderless/broken-outline
     * bubbles or panel margins). Keeps [patchRect] tight around [unionRect],
     * while probing open uniform paper horizontally if the OCR column is very
     * narrow so English lettering isn't crushed into a 1-character strip.
     */
    private fun buildFallback(
        quarter: LumaImage,
        full: LumaImage?,
        unionRect: IntRect,
        charSizePx: Float,
        padPx: Int,
        scale: Int,
        frame: IntRect,
    ): RegionResult {
        val padded = IntRect(
            unionRect.left - padPx,
            unionRect.top - padPx,
            unionRect.right + padPx,
            unionRect.bottom + padPx,
        ).intersect(frame)
        val safe = if (padded.isEmpty) unionRect.intersect(frame) else padded
        if (safe.isEmpty) return RegionResult(mask = null, letteringRect = unionRect, patchRect = unionRect, leaked = true)

        // Only expand lettering horizontally on open uniform paper when the box is
        // tall/narrow (classic vertical CJK column in a borderless/broken bubble).
        var lettering = safe
        if (safe.height > safe.width * 1.4f && charSizePx > 0f) {
            val luma = full ?: quarter
            val lumaScale = if (full != null) 1 else scale
            val ux0 = (unionRect.left / lumaScale).coerceIn(0, luma.width - 1)
            val ux1 = ((unionRect.right - 1) / lumaScale).coerceIn(0, luma.width - 1)
            val uy0 = (unionRect.top / lumaScale).coerceIn(0, luma.height - 1)
            val uy1 = ((unionRect.bottom - 1) / lumaScale).coerceIn(0, luma.height - 1)
            val ringSamples = ArrayList<Int>(64)
            val rStep = max(1, (uy1 - uy0) / 8)
            var y = uy0
            while (y <= uy1) {
                if (ux0 - 2 >= 0) ringSamples.add(luma[ux0 - 2, y])
                if (ux1 + 2 < luma.width) ringSamples.add(luma[ux1 + 2, y])
                y += rStep
            }
            if (ringSamples.size >= 4) {
                val bg = InkWallDetector.modalLuma(ringSamples)
                var uniformCount = 0
                for (v in ringSamples) {
                    if (abs(v / 255f - bg) <= Tuning.BG_TOLERANCE) uniformCount++
                }
                if (uniformCount.toFloat() / ringSamples.size >= 0.75f) {
                    val maxReachPx = min(
                        max((unionRect.height * 0.45f).roundToInt(), (charSizePx * 2.5f).roundToInt()),
                        (frame.width * 0.20f).roundToInt(),
                    )
                    val maxReach = (maxReachPx / lumaScale).coerceAtLeast(1)
                    val leftFree = probeUniformRun(luma, bg, ux0 - 1, -1, uy0, uy1, maxReach) * lumaScale
                    val rightFree = probeUniformRun(luma, bg, ux1 + 1, 1, uy0, uy1, maxReach) * lumaScale
                    // Keep a conservative margin from any detected ink/art edge.
                    val margin = max(padPx, 4)
                    val addL = (leftFree - margin).coerceAtLeast(0)
                    val addR = (rightFree - margin).coerceAtLeast(0)
                    if (addL > 0 || addR > 0) {
                        lettering = IntRect(
                            (safe.left - addL).coerceAtLeast(frame.left),
                            safe.top,
                            (safe.right + addR).coerceAtMost(frame.right),
                            safe.bottom,
                        )
                    }
                }
            }
        }
        return RegionResult(mask = null, letteringRect = lettering, patchRect = safe, leaked = true)
    }

    private fun probeUniformRun(
        luma: LumaImage,
        bg: Float,
        startX: Int,
        dx: Int,
        y0: Int,
        y1: Int,
        maxSteps: Int,
    ): Int {
        val midY0 = y0 + (y1 - y0) / 5
        val midY1 = y1 - (y1 - y0) / 5
        val sampleRows = 5
        val ys = IntArray(sampleRows) { i ->
            (midY0 + (midY1 - midY0) * i / (sampleRows - 1).coerceAtLeast(1)).coerceIn(0, luma.height - 1)
        }
        var dist = 0
        var x = startX
        while (dist < maxSteps && x in 0 until luma.width) {
            var hits = 0
            var strongHit = false
            for (y in ys) {
                val delta = abs(luma[x, y] / 255f - bg)
                if (delta >= 0.15f) strongHit = true
                if (delta > Tuning.BG_TOLERANCE) hits++
            }
            // Stop immediately on ANY ink stroke (including faint antialiased curved outlines)
            // so fallback expansion never crosses a bubble border.
            if (strongHit || hits >= 2) break
            dist++
            x += dx
        }
        return dist
    }

    private class Flooded(
        val mask: RowSpans,
        val minX: IntArray,
        val maxX: IntArray,
    )

    private fun flood(
        quarter: LumaImage,
        bound: IntRect,
        bg: Float,
        unionQ: IntRect,
        coverQ: IntRect,
        unionRect: IntRect,
        charSizePx: Float,
        scale: Int,
        full: LumaImage?,
        rgb: RgbSampler?,
        bridgeGapQ: Int = 0,
        seed: (Int, Int) -> Boolean,
    ): Flooded? {
        val w = bound.width
        val h = bound.height
        if (w <= 0 || h <= 0) return null

        // Optional RGB modal interior reference to stop hue-only webtoon leaks.
        val refRgb = if (rgb != null) sampleSeedRgb(quarter, bound, bg, scale, rgb, seed) else null
        val refR = if (refRgb != null) (refRgb shr 16) and 0xFF else 0
        val refG = if (refRgb != null) (refRgb shr 8) and 0xFF else 0
        val refB = if (refRgb != null) refRgb and 0xFF else 0

        val visited = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var head = 0
        var tail = 0
        fun index(x: Int, y: Int): Int = (y - bound.top) * w + (x - bound.left)

        // Wall exemption shrinks the cover box by 2 cells: glyphs filling a
        // tiny bubble put its outline on the cover edge, and exempting edge
        // cells let the flood cross the outline there.
        val exemptQ = IntRect(coverQ.left + 2, coverQ.top + 2, coverQ.right - 2, coverQ.bottom - 2)
            .takeIf { !it.isEmpty } ?: coverQ

        fun isFullResWall(qx: Int, qy: Int): Boolean {
            val f = full ?: return false
            // Never block cells inside the OCR text + attached furigana box (those hold glyphs).
            if (exemptQ.contains(qx, qy)) return false
            val fx0 = qx * scale
            val fy0 = qy * scale
            val fx1 = min(fx0 + scale, f.width)
            val fy1 = min(fy0 + scale, f.height)
            var contrastPixels = 0
            var softSum = 0f
            val strongDelta = (Tuning.WALL_FULL_RES_DELTA * 1.4f).coerceAtMost(0.45f)
            val softDelta = (Tuning.WALL_FULL_RES_DELTA * 0.85f).coerceAtLeast(0.22f)
            val sumDelta = softDelta * 0.7f
            for (fy in fy0 until fy1) {
                for (fx in fx0 until fx1) {
                    val delta = abs(f[fx, fy] / 255f - bg)
                    // A single crisp dark/bright pixel or 2+ antialiased border
                    // pixels blocks 1px curved pen strokes without pinhole leaks.
                    if (delta >= strongDelta) return true
                    if (delta >= softDelta) contrastPixels++
                    if (delta >= sumDelta) softSum += delta
                }
            }
            // Thin gray outlines (single soft pixel per block) still seal when
            // their combined soft contrast is substantial.
            return contrastPixels >= Tuning.WALL_FULL_RES_MIN_PIXELS ||
                softSum >= Tuning.WALL_FULL_RES_SUM_MIN
        }

        fun rawMatches(x: Int, y: Int): Boolean {
            if (x !in bound.left until bound.right || y !in bound.top until bound.bottom) return false
            if (abs(quarter[x, y] / 255f - bg) > Tuning.BG_TOLERANCE) return false
            if (isFullResWall(x, y)) return false
            if (rgb != null && refRgb != null && !unionQ.contains(x, y)) {
                val fx = (x * scale + scale / 2).coerceIn(0, rgb.width - 1)
                val fy = (y * scale + scale / 2).coerceIn(0, rgb.height - 1)
                val p = rgb.argb(fx, fy)
                val dr = abs(((p shr 16) and 0xFF) - refR)
                val dg = abs(((p shr 8) and 0xFF) - refG)
                val db = abs((p and 0xFF) - refB)
                if (max(dr, max(dg, db)) > Tuning.WALL_CHROMA_MAX_DELTA) return false
            }
            return true
        }

        // Optional pen-lift / narrow-tail gap bridging: seal short gaps (<= bridgeGapQ)
        // between two wall cells along the same row or column strictly outside `coverQ`.
        val bridgedWall: BooleanArray? = if (bridgeGapQ > 0) {
            val rawWall = BooleanArray(w * h)
            for (ly in 0 until h) {
                val qy = bound.top + ly
                val rowOff = ly * w
                for (lx in 0 until w) {
                    val qx = bound.left + lx
                    if (!coverQ.contains(qx, qy) && !rawMatches(qx, qy)) {
                        rawWall[rowOff + lx] = true
                    }
                }
            }
            val bridged = rawWall.copyOf()
            // Vertical gaps (seals artist pen-lifts on left/right oval walls).
            for (lx in 0 until w) {
                val qx = bound.left + lx
                var lastWall = -100
                for (ly in 0 until h) {
                    if (rawWall[ly * w + lx]) {
                        val gap = ly - lastWall - 1
                        if (gap in 1..bridgeGapQ) {
                            for (gy in lastWall + 1 until ly) {
                                if (!coverQ.contains(qx, bound.top + gy)) {
                                    bridged[gy * w + lx] = true
                                }
                            }
                        }
                        lastWall = ly
                    }
                }
            }
            // Horizontal gaps (seals narrow tails or pen-lifts on top/bottom walls).
            for (ly in 0 until h) {
                val qy = bound.top + ly
                val rowOff = ly * w
                var lastWall = -100
                for (lx in 0 until w) {
                    if (rawWall[rowOff + lx]) {
                        val gap = lx - lastWall - 1
                        if (gap in 1..bridgeGapQ) {
                            for (gx in lastWall + 1 until lx) {
                                if (!coverQ.contains(bound.left + gx, qy)) {
                                    bridged[rowOff + gx] = true
                                }
                            }
                        }
                        lastWall = lx
                    }
                }
            }
            bridged
        } else {
            null
        }

        fun matches(x: Int, y: Int): Boolean {
            if (x !in bound.left until bound.right || y !in bound.top until bound.bottom) return false
            if (bridgedWall != null && bridgedWall[index(x, y)]) return false
            return rawMatches(x, y)
        }

        for (y in bound.top until bound.bottom) {
            for (x in bound.left until bound.right) {
                if (seed(x, y) && matches(x, y)) {
                    visited[index(x, y)] = true
                    queue[tail++] = y * quarter.width + x
                }
            }
        }
        if (tail == 0) return null
        while (head < tail) {
            val code = queue[head++]
            val x = code % quarter.width
            val y = code / quarter.width
            if (x + 1 < bound.right && !visited[index(x + 1, y)] && matches(x + 1, y)) {
                visited[index(x + 1, y)] = true; queue[tail++] = y * quarter.width + x + 1
            }
            if (x - 1 >= bound.left && !visited[index(x - 1, y)] && matches(x - 1, y)) {
                visited[index(x - 1, y)] = true; queue[tail++] = y * quarter.width + x - 1
            }
            if (y + 1 < bound.bottom && !visited[index(x, y + 1)] && matches(x, y + 1)) {
                visited[index(x, y + 1)] = true; queue[tail++] = (y + 1) * quarter.width + x
            }
            if (y - 1 >= bound.top && !visited[index(x, y - 1)] && matches(x, y - 1)) {
                visited[index(x, y - 1)] = true; queue[tail++] = (y - 1) * quarter.width + x
            }
        }

        // Leak detection: only count interior search-bound edges, NOT image frame
        // edges, so bubbles clipped by a page/screen edge are NOT falsely discarded.
        val topInterior = bound.top > 0
        val bottomInterior = bound.bottom < quarter.height
        val leftInterior = bound.left > 0
        val rightInterior = bound.right < quarter.width
        var touched = 0
        var perimeter = 0
        var topTouched = 0
        var botTouched = 0
        var leftTouched = 0
        var rightTouched = 0
        if (topInterior) {
            for (x in bound.left until bound.right) {
                perimeter++
                if (visited[index(x, bound.top)]) {
                    touched++
                    topTouched++
                }
            }
        }
        if (bottomInterior && bound.height > 1) {
            for (x in bound.left until bound.right) {
                perimeter++
                if (visited[index(x, bound.bottom - 1)]) {
                    touched++
                    botTouched++
                }
            }
        }
        val yStart = if (topInterior) bound.top + 1 else bound.top
        val yEnd = if (bottomInterior) bound.bottom - 1 else bound.bottom
        val sideLen = (yEnd - yStart).coerceAtLeast(0)
        if (leftInterior) {
            for (y in yStart until yEnd) {
                perimeter++
                if (visited[index(bound.left, y)]) {
                    touched++
                    leftTouched++
                }
            }
        }
        if (rightInterior && bound.width > 1) {
            for (y in yStart until yEnd) {
                perimeter++
                if (visited[index(bound.right - 1, y)]) {
                    touched++
                    rightTouched++
                }
            }
        }
        // Count how many distinct image frame edges the flooded region actually touched.
        var frameEdgesTouched = 0
        if (!topInterior && (bound.left until bound.right).any { visited[index(it, bound.top)] }) frameEdgesTouched++
        if (!bottomInterior && bound.height > 1 && (bound.left until bound.right).any { visited[index(it, bound.bottom - 1)] }) frameEdgesTouched++
        if (!leftInterior && (bound.top until bound.bottom).any { visited[index(bound.left, it)] }) frameEdgesTouched++
        if (!rightInterior && bound.width > 1 && (bound.top until bound.bottom).any { visited[index(bound.right - 1, it)] }) frameEdgesTouched++

        if (perimeter > 0) {
            if (touched.toFloat() / perimeter > Tuning.LEAK_PERIMETER_FRACTION) return null
            // Reject if any single interior search-bound edge is predominantly breached (>60%).
            if (topInterior && w >= 8 && topTouched.toFloat() / w > 0.60f) return null
            if (bottomInterior && w >= 8 && botTouched.toFloat() / w > 0.60f) return null
            if (leftInterior && sideLen >= 8 && leftTouched.toFloat() / sideLen > 0.60f) return null
            if (rightInterior && sideLen >= 8 && rightTouched.toFloat() / sideLen > 0.60f) return null
            // Open panel / sky leak: flood touches a frame edge AND also escapes out an interior
            // search-bound edge (e.g. borderless narration spilling across the top of a panel).
            if (frameEdgesTouched >= 1 && touched >= 4) return null
            if (frameEdgesTouched >= 2) return null
        } else {
            // Search bound covers the whole image: reject if the flood swallowed the page.
            if (tail.toFloat() / (w * h).toFloat() > 0.65f) return null
        }

        // Fill interior holes ONLY inside unionQ.expand(2) (glyph strokes, furigana,
        // kanji loops) while preserving exterior concavities (double-lobed notches).
        // If an unvisited island outside unionQ.expand(2) is completely enclosed by
        // `visited`, the flood leaked around a bubble wall — reject as a leak!
        val exterior = BooleanArray(w * h)
        var eHead = 0
        var eTail = 0
        val eQueue = IntArray(w * h)
        fun enqueueExt(localX: Int, localY: Int) {
            val idx = localY * w + localX
            if (!visited[idx] && !exterior[idx]) {
                exterior[idx] = true
                eQueue[eTail++] = idx
            }
        }
        for (col in 0 until w) {
            enqueueExt(col, 0)
            if (h > 1) enqueueExt(col, h - 1)
        }
        for (row in 1 until h - 1) {
            enqueueExt(0, row)
            if (w > 1) enqueueExt(w - 1, row)
        }
        // If every perimeter pixel of bound was visited, the bound sat wholly inside a leak.
        if (eTail == 0) return null
        while (eHead < eTail) {
            val idx = eQueue[eHead++]
            val lx = idx % w
            val ly = idx / w
            if (lx + 1 < w) enqueueExt(lx + 1, ly)
            if (lx - 1 >= 0) enqueueExt(lx - 1, ly)
            if (ly + 1 < h) enqueueExt(lx, ly + 1)
            if (ly - 1 >= 0) enqueueExt(lx, ly - 1)
        }
        val glyphZone = coverQ.expand(2)
        var enclosedOutsideWallCells = 0
        for (i in 0 until w * h) {
            if (!visited[i] && !exterior[i]) {
                val qx = bound.left + (i % w)
                val qy = bound.top + (i / w)
                if (!glyphZone.contains(qx, qy) &&
                    (isFullResWall(qx, qy) || abs(quarter[qx, qy] / 255f - bg) >= 0.24f)
                ) {
                    enclosedOutsideWallCells++
                }
            }
        }
        if (enclosedOutsideWallCells >= 12) return null
        // Any remaining !exterior cell is strictly surrounded 360 deg by bubble interior
        // (glyph loops, furigana, or stray punctuation missed by OCR), never an exterior
        // double-lobe notch. Fill them so zero ghost strokes survive inside a closed bubble.
        val filled = BooleanArray(w * h) { i -> visited[i] || !exterior[i] }

        // When full-res luma is available, verify two properties of a real enclosed bubble:
        // 1. Interior uniformity: pixels inside the flooded region (outside unionQ) must
        //    actually be uniform bubble fill, not hatched/textured artwork whose quarter-scale
        //    average happened to look flat.
        // 2. Real boundary edge: a genuine bubble stops at a crisp ink outline or color step,
        //    not a smooth gradient sky drifting past BG_TOLERANCE.
        if (full != null) {
            if (!hasUniformInterior(filled, bound, unionQ, bg, scale, full)) return null
            if (isShaded(quarter, visited, bound, coverQ, bg)) return null
            if (!hasCrispBoundary(quarter, filled, bound, bg, scale, full, rgb, refRgb)) return null
        }

        val minX = IntArray(h) { -1 }
        val maxX = IntArray(h) { -1 }
        val segments = Array(h) { IntArray(0) }
        val rowSegBuf = ArrayList<Int>(8)
        for (row in 0 until h) {
            var lo = Int.MAX_VALUE
            var hi = Int.MIN_VALUE
            rowSegBuf.clear()
            var segStart = -1
            val rowOff = row * w
            for (col in 0 until w) {
                if (filled[rowOff + col]) {
                    if (col < lo) lo = col
                    if (col > hi) hi = col
                    if (segStart < 0) segStart = col
                } else if (segStart >= 0) {
                    rowSegBuf.add(bound.left + segStart)
                    rowSegBuf.add(bound.left + col - 1)
                    segStart = -1
                }
            }
            if (segStart >= 0) {
                rowSegBuf.add(bound.left + segStart)
                rowSegBuf.add(bound.left + w - 1)
            }
            if (hi >= lo) {
                minX[row] = bound.left + lo
                maxX[row] = bound.left + hi
                segments[row] = IntArray(rowSegBuf.size) { rowSegBuf[it] }
            }
        }
        val mask = RowSpans(bound.left, bound.top, w, h, minX, maxX, scale, segments)
        val covered = mask.boundingBoxFrame() ?: return null
        val textArea = unionRect.width.toLong() * unionRect.height.toLong()
        val effectiveTextArea = max(textArea, (charSizePx * charSizePx * 2.5f).toLong())
        val maskArea = covered.width.toLong() * covered.height.toLong()
        if (effectiveTextArea > 0 && maskArea > Tuning.REGION_MASK_AREA_FACTOR * effectiveTextArea) return null
        return Flooded(mask, minX, maxX)
    }

    /**
     * True when the flooded area drifts in tone the way a shaded panel does.
     * Balloons are one flat colour; filling a gradient flat leaves a visible blot.
     */
    private fun isShaded(
        quarter: LumaImage,
        visited: BooleanArray,
        bound: IntRect,
        coverQ: IntRect,
        bg: Float,
    ): Boolean {
        val w = bound.width
        val glyphs = coverQ.expand(1)
        var inside = 0
        var drifting = 0
        for (row in 1 until bound.height - 1) {
            for (col in 1 until w - 1) {
                val i = row * w + col
                if (!visited[i] || !visited[i - 1] || !visited[i + 1] || !visited[i - w] || !visited[i + w]) continue
                val x = bound.left + col
                val y = bound.top + row
                if (glyphs.contains(x, y)) continue
                inside++
                if (abs(quarter[x, y] / 255f - bg) > Tuning.REGION_SHADED_DELTA) drifting++
            }
        }
        return inside >= 24 && drifting > inside * Tuning.REGION_SHADED_FRACTION
    }

    /**
     * Checks that full-res pixels inside the flooded mask (outside the OCR text box)
     * are genuinely uniform paper/fill rather than high-contrast hatching or speedlines.
     */
    private fun hasUniformInterior(
        filled: BooleanArray,
        bound: IntRect,
        unionQ: IntRect,
        bg: Float,
        scale: Int,
        full: LumaImage,
    ): Boolean {
        val w = bound.width
        val h = bound.height
        var checked = 0
        var noisy = 0
        val step = max(1, (w * h) / 200)
        var i = 0
        while (i < w * h) {
            if (filled[i]) {
                val qx = bound.left + (i % w)
                val qy = bound.top + (i / w)
                if (!unionQ.contains(qx, qy)) {
                    val fx0 = qx * scale
                    val fy0 = qy * scale
                    val fx1 = min(fx0 + scale, full.width)
                    val fy1 = min(fy0 + scale, full.height)
                    for (fy in fy0 until fy1) {
                        for (fx in fx0 until fx1) {
                            checked++
                            if (abs(full[fx, fy] / 255f - bg) > 0.14f) noisy++
                        }
                    }
                }
            }
            i += step
        }
        if (checked < 16) return true
        return noisy.toFloat() / checked.toFloat() < 0.10f
    }

    /**
     * Checks that the interior perimeter of the flooded mask meets an actual crisp
     * luma wall or color step (not a smooth open gradient fading past BG_TOLERANCE).
     */
    private fun hasCrispBoundary(
        quarter: LumaImage,
        filled: BooleanArray,
        bound: IntRect,
        bg: Float,
        scale: Int,
        full: LumaImage,
        rgb: RgbSampler?,
        refRgb: Int?,
    ): Boolean {
        val w = bound.width
        val h = bound.height
        val refR = if (refRgb != null) (refRgb shr 16) and 0xFF else 0
        val refG = if (refRgb != null) (refRgb shr 8) and 0xFF else 0
        val refB = if (refRgb != null) refRgb and 0xFF else 0

        var boundaryTotal = 0
        var crispCount = 0

        fun checkBorderCell(qx: Int, qy: Int): Boolean {
            if (qx in 0 until quarter.width && qy in 0 until quarter.height) {
                if (abs(quarter[qx, qy] / 255f - bg) >= 0.24f) return true
            }
            val fx0 = (qx * scale).coerceIn(0, full.width - 1)
            val fy0 = (qy * scale).coerceIn(0, full.height - 1)
            val fx1 = min(fx0 + scale, full.width)
            val fy1 = min(fy0 + scale, full.height)
            for (fy in fy0 until fy1) {
                for (fx in fx0 until fx1) {
                    if (abs(full[fx, fy] / 255f - bg) >= 0.24f) return true
                }
            }
            if (rgb != null && refRgb != null) {
                val fx = (qx * scale + scale / 2).coerceIn(0, rgb.width - 1)
                val fy = (qy * scale + scale / 2).coerceIn(0, rgb.height - 1)
                val p = rgb.argb(fx, fy)
                val dr = abs(((p shr 16) and 0xFF) - refR)
                val dg = abs(((p shr 8) and 0xFF) - refG)
                val db = abs((p and 0xFF) - refB)
                if (max(dr, max(dg, db)) >= Tuning.WALL_CHROMA_MAX_DELTA) return true
            }
            return false
        }

        for (row in 0 until h) {
            for (col in 0 until w) {
                if (filled[row * w + col]) continue
                val adj = (col > 0 && filled[row * w + col - 1]) ||
                    (col + 1 < w && filled[row * w + col + 1]) ||
                    (row > 0 && filled[(row - 1) * w + col]) ||
                    (row + 1 < h && filled[(row + 1) * w + col])
                if (!adj) continue
                boundaryTotal++
                if (checkBorderCell(bound.left + col, bound.top + row)) crispCount++
            }
        }
        if (boundaryTotal < 8) return true
        return crispCount.toFloat() / boundaryTotal.toFloat() >= 0.45f
    }

    private fun sampleSeedRgb(
        quarter: LumaImage,
        bound: IntRect,
        bg: Float,
        scale: Int,
        rgb: RgbSampler,
        seed: (Int, Int) -> Boolean,
    ): Int? {
        val samples = ArrayList<Int>(32)
        for (y in bound.top until bound.bottom) {
            for (x in bound.left until bound.right) {
                if (!seed(x, y)) continue
                if (abs(quarter[x, y] / 255f - bg) > Tuning.BG_TOLERANCE) continue
                val fx = (x * scale + scale / 2).coerceIn(0, rgb.width - 1)
                val fy = (y * scale + scale / 2).coerceIn(0, rgb.height - 1)
                samples.add(rgb.argb(fx, fy))
                if (samples.size >= 48) break
            }
            if (samples.size >= 48) break
        }
        if (samples.isEmpty()) return null
        return ColorSampler.modalMedianArgb(samples)
    }

    /** Area of the mask's bounding box; an empty mask counts as unbounded. */
    private fun maskBoxArea(mask: RowSpans): Long {
        val box = mask.boundingBox() ?: return Long.MAX_VALUE
        return box.width.toLong() * box.height.toLong()
    }

    /** True when [mask] fills to the search bound far beyond the glyph union (escaped flood). */
    private fun isBoundLeakSuspect(mask: RowSpans, bound: IntRect, unionQ: IntRect): Boolean {
        val box = mask.boundingBox() ?: return false
        val touchesBound = box.left <= bound.left + 1 || box.top <= bound.top + 1 ||
            box.right >= bound.right - 1 || box.bottom >= bound.bottom - 1
        if (!touchesBound) return false
        val unionArea = unionQ.width.toLong() * unionQ.height.toLong()
        return unionArea > 0 && box.width.toLong() * box.height.toLong() > unionArea * 4
    }

    /** The flood followed the strokes. A balloon extends past the glyphs. */
    private fun hugsGlyphs(mask: RowSpans, union: IntRect, charSizePx: Float, scale: Int): Boolean {
        val box = mask.boundingBoxFrame() ?: return true
        val slop = min(scale * 2, max(scale, (charSizePx * 0.25f).roundToInt()))
        val within = box.left >= union.left - slop &&
            box.top >= union.top - slop &&
            box.right <= union.right + slop &&
            box.bottom <= union.bottom + slop
        if (!within) return false
        // Filled glyph boxes (a couple of giant glyphs) are the only tight
        // masks accepted below: wide trapped pockets on art (bars inset from
        // a large text box) can also taper and sit strictly inside.
        val filledBox = union.width <= charSizePx * 1.6f && union.height <= charSizePx * 3.2f
        if (!filledBox) return true
        // A tight mask that tapers on all four edges is a genuine small oval
        // interior (glyphs fill it), not paper trapped in the glyph box: the
        // trapped shape keeps full-width top/bottom rows and full-height sides.
        if (isOvalTapered(mask)) return false
        // A mask strictly inside the glyph box was sealed by a wall ring that
        // closes inside the box on every side (a filled tiny oval's outline);
        // trapped paper pockets reach the box edges instead.
        val strictlyInside = box.left >= union.left + scale && box.top >= union.top + scale &&
            box.right <= union.right - scale && box.bottom <= union.bottom - scale
        return !strictlyInside
    }

    /** True when the mask's first/last rows and first/last columns are all short (ellipse tips). */
    private fun isOvalTapered(mask: RowSpans): Boolean {
        val box = mask.boundingBox() ?: return false
        fun rowWidth(absY: Int): Int {
            val local = absY - mask.y0
            if (local !in 0 until mask.height) return 0
            val segs = mask.segmentsOf(local)
            var width = 0
            var i = 0
            while (i + 1 < segs.size) {
                if (segs[i + 1] >= segs[i]) width += segs[i + 1] - segs[i] + 1
                i += 2
            }
            return width
        }
        fun columnHeight(absX: Int): Int {
            var count = 0
            for (local in 0 until mask.height) {
                val segs = mask.segmentsOf(local)
                var i = 0
                while (i + 1 < segs.size) {
                    if (absX in segs[i]..segs[i + 1]) {
                        count++
                        break
                    }
                    i += 2
                }
            }
            return count
        }
        return rowWidth(box.top) <= box.width * 0.85 &&
            rowWidth(box.bottom - 1) <= box.width * 0.85 &&
            columnHeight(box.left) <= box.height * 0.85 &&
            columnHeight(box.right - 1) <= box.height * 0.85
    }

    /**
     * Polarity-symmetric modal background luma level (handles white bubbles,
     * dark/inverted horror bubbles, and tinted webtoon bubbles identically).
     */
    private fun backgroundLevel(
        quarter: LumaImage,
        region: IntRect,
        include: (Int, Int) -> Boolean = { _, _ -> true },
    ): Float? {
        val samples = ArrayList<Int>(256)
        for (y in region.top until region.bottom) {
            if (y !in 0 until quarter.height) continue
            for (x in region.left until region.right) {
                if (x !in 0 until quarter.width) continue
                if (!include(x, y)) continue
                samples.add(quarter[x, y])
            }
        }
        if (samples.isEmpty()) return null
        return InkWallDetector.modalLuma(samples)
    }
}
