package app.walsoup.serifu.overlay

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.StaticLayout
import app.serifu.core.Tuning
import app.serifu.core.geometry.CoordinateMap
import app.serifu.core.model.BubbleKind

/**
 * Paints a [RenderPage] onto any [Canvas] — used both by the live [TranslationCanvasView]
 * overlay and by off-screen bitmap baking for whole-book translation.
 */
class RenderPagePainter {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val strokeRect = RectF()
    private val clipRect = RectF()

    fun draw(
        canvas: Canvas,
        page: RenderPage,
        density: Float,
        originX: Int = 0,
        originY: Int = 0,
    ) {
        if (page.bubbles.isEmpty()) return
        val effDensity = if (page.density > 0f) page.density else density.coerceAtLeast(0.5f)
        val edgePx = Tuning.PATCH_EDGE_STROKE_DP * effDensity
        val organicFeatherPx = Tuning.CLEAN_FEATHER_DP * effDensity
        val outlinePx = Tuning.OVERLAP_OUTLINE_DP * effDensity
        val tx = CoordinateMap.toCanvasX(0, originX).toFloat()
        val ty = CoordinateMap.toCanvasY(0, originY).toFloat()

        canvas.save()
        if (tx != 0f || ty != 0f) {
            canvas.translate(tx, ty)
        }

        // Pass 1: clean fills, concentric feathered edges, and overlap seam outlines.
        for (bubble in page.bubbles) {
            if (bubble.fillColor == 0) continue
            canvas.save()
            if (bubble.rotationDeg != 0f) {
                canvas.rotate(bubble.rotationDeg, bubble.patch.centerX(), bubble.patch.centerY())
            }
            fillPaint.color = bubble.fillColor
            val bgBmp = bubble.backgroundBitmap
            val clean = bubble.cleanPath
            if (bgBmp != null) {
                canvas.drawBitmap(bgBmp, null, bubble.patch, bitmapPaint)
            } else if (clean != null) {
                canvas.drawPath(clean, fillPaint)
                if (bubble.seamless) {
                    strokePaint.strokeWidth = organicFeatherPx
                    strokePaint.color = bubble.fillColor
                    strokePaint.alpha = Tuning.PATCH_EDGE_STROKE_ALPHA
                    canvas.drawPath(clean, strokePaint)
                }
            } else {
                if (bubble.softFeatherPx > 0f) {
                    drawConcentricFeather(
                        canvas = canvas,
                        rect = bubble.patch,
                        corner = bubble.patchCornerPx,
                        fillColor = bubble.fillColor,
                        featherPx = bubble.softFeatherPx,
                    )
                }
                canvas.drawRoundRect(bubble.patch, bubble.patchCornerPx, bubble.patchCornerPx, fillPaint)
                if (bubble.seamless && bubble.softFeatherPx <= 0f) {
                    strokePaint.strokeWidth = edgePx
                    strokePaint.color = bubble.fillColor
                    strokePaint.alpha = Tuning.PATCH_EDGE_STROKE_ALPHA
                    val grow = edgePx / 2f
                    strokeRect.set(bubble.patch)
                    strokeRect.inset(-grow, -grow)
                    canvas.drawRoundRect(
                        strokeRect,
                        bubble.patchCornerPx + grow,
                        bubble.patchCornerPx + grow,
                        strokePaint,
                    )
                }
            }
            if (bubble.outlineColor != 0) {
                strokePaint.strokeWidth = outlinePx
                strokePaint.color = bubble.outlineColor
                if (clean != null) {
                    canvas.drawPath(clean, strokePaint)
                } else {
                    canvas.drawRoundRect(bubble.patch, bubble.patchCornerPx, bubble.patchCornerPx, strokePaint)
                }
            }
            canvas.restore()
        }

        // Pass 2: lettering (organic-clipped when cleanPath governs the interior,
        // overhang-padded otherwise so slanted/diacritic glyphs are never sliced).
        for (bubble in page.bubbles) {
            canvas.save()
            if (bubble.rotationDeg != 0f) {
                canvas.rotate(bubble.rotationDeg, bubble.patch.centerX(), bubble.patch.centerY())
            }
            if (bubble.kind != BubbleKind.SFX && bubble.fillColor != 0) {
                val clean = bubble.cleanPath
                if (clean != null && bubble.clipToClean) {
                    canvas.clipPath(clean)
                } else if (bubble.clipToPatch) {
                    val pad = bubble.overhangPadPx
                    clipRect.set(bubble.patch)
                    clipRect.inset(-pad, -pad)
                    canvas.clipRect(clipRect)
                }
            }
            canvas.translate(bubble.layoutOrigin.x, bubble.layoutOrigin.y)
            if (bubble.textOutlineColor != 0 && bubble.textOutlineWidthPx > 0f) {
                drawOutlinedLayout(
                    canvas = canvas,
                    layout = bubble.layout,
                    fillColor = bubble.textColor,
                    outlineColor = bubble.textOutlineColor,
                    strokeWidthPx = bubble.textOutlineWidthPx,
                )
            } else if (bubble.kind == BubbleKind.SFX || bubble.fillColor == 0) {
                val proportionalStroke = (bubble.layout.paint.textSize * Tuning.SFX_OUTLINE_FONT_RATIO)
                    .coerceIn(Tuning.SFX_OUTLINE_MIN_DP * effDensity, Tuning.SFX_OUTLINE_MAX_DP * effDensity)
                val outline = if (bubble.textColor == Tuning.INK_ARGB) Tuning.PAPER_ARGB else Tuning.INK_ARGB
                drawOutlinedLayout(
                    canvas = canvas,
                    layout = bubble.layout,
                    fillColor = bubble.textColor,
                    outlineColor = outline,
                    strokeWidthPx = proportionalStroke,
                )
            } else {
                bubble.layout.draw(canvas)
            }
            canvas.restore()
        }
        canvas.restore()
    }

    /**
     * Multi-ring concentric feathered strokes around [rect] that smoothly dissolve
     * a FREE_TEXT or COVER backing into surrounding paper or screentone artwork
     * identically on both hardware-accelerated Views and off-screen software Bitmaps.
     */
    private fun drawConcentricFeather(
        canvas: Canvas,
        rect: RectF,
        corner: Float,
        fillColor: Int,
        featherPx: Float,
    ) {
        val steps = FEATHER_ALPHAS.size
        val ringWidth = (featherPx / steps).coerceAtLeast(1f)
        strokePaint.strokeWidth = ringWidth + 0.5f
        for (i in steps - 1 downTo 0) {
            val expand = ringWidth * (i + 0.5f)
            strokeRect.set(rect)
            strokeRect.inset(-expand, -expand)
            strokePaint.color = fillColor
            strokePaint.alpha = FEATHER_ALPHAS[i]
            canvas.drawRoundRect(strokeRect, corner + expand, corner + expand, strokePaint)
        }
    }

    private fun drawOutlinedLayout(
        canvas: Canvas,
        layout: StaticLayout,
        fillColor: Int,
        outlineColor: Int,
        strokeWidthPx: Float,
    ) {
        val paint = layout.paint
        val origStyle = paint.style
        val origColor = paint.color
        val origStrokeWidth = paint.strokeWidth
        val origStrokeJoin = paint.strokeJoin
        val origStrokeCap = paint.strokeCap

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = strokeWidthPx
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = outlineColor
        layout.draw(canvas)

        paint.style = Paint.Style.FILL
        paint.color = fillColor
        layout.draw(canvas)

        paint.style = origStyle
        paint.color = origColor
        paint.strokeWidth = origStrokeWidth
        paint.strokeJoin = origStrokeJoin
        paint.strokeCap = origStrokeCap
    }

    private companion object {
        val FEATHER_ALPHAS = intArrayOf(190, 120, 60, 22)
    }
}
