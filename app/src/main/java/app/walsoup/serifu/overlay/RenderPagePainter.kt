package app.walsoup.serifu.overlay

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.StaticLayout
import app.serifu.core.Tuning
import app.serifu.core.model.BubbleKind

/**
 * Paints a [RenderPage] onto any [Canvas] — used both by the live [TranslationCanvasView]
 * overlay and by off-screen bitmap baking for whole-book translation.
 */
class RenderPagePainter {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val strokeRect = RectF()

    fun draw(
        canvas: Canvas,
        page: RenderPage,
        density: Float,
        originX: Int = 0,
        originY: Int = 0,
    ) {
        if (page.bubbles.isEmpty()) return
        val edgePx = Tuning.PATCH_EDGE_STROKE_DP * density
        val outlinePx = Tuning.OVERLAP_OUTLINE_DP * density
        canvas.save()
        if (originX != 0 || originY != 0) {
            canvas.translate(-originX.toFloat(), -originY.toFloat())
        }
        for (bubble in page.bubbles) {
            if (bubble.fillColor == 0) continue
            canvas.save()
            if (bubble.rotationDeg != 0f) {
                canvas.rotate(bubble.rotationDeg, bubble.patch.centerX(), bubble.patch.centerY())
            }
            fillPaint.color = bubble.fillColor
            val clean = bubble.cleanPath
            if (clean != null) {
                canvas.drawPath(clean, fillPaint)
                if (bubble.seamless) {
                    strokePaint.strokeWidth = Tuning.CLEAN_FEATHER_PX
                    strokePaint.color = bubble.fillColor
                    strokePaint.alpha = Tuning.PATCH_EDGE_STROKE_ALPHA
                    canvas.drawPath(clean, strokePaint)
                }
            } else {
                canvas.drawRoundRect(bubble.patch, bubble.patchCornerPx, bubble.patchCornerPx, fillPaint)
                if (bubble.seamless) {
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
        for (bubble in page.bubbles) {
            canvas.save()
            if (bubble.rotationDeg != 0f) {
                canvas.rotate(bubble.rotationDeg, bubble.patch.centerX(), bubble.patch.centerY())
            }
            if (bubble.kind != BubbleKind.SFX && bubble.fillColor != 0) {
                // Lettering never leaves the box it was detected in.
                canvas.clipRect(bubble.patch)
            }
            canvas.translate(bubble.layoutOrigin.x, bubble.layoutOrigin.y)
            if (bubble.kind == BubbleKind.SFX || bubble.fillColor == 0) {
                drawOutlinedLayout(canvas, bubble.layout, density)
            } else {
                bubble.layout.draw(canvas)
            }
            canvas.restore()
        }
        canvas.restore()
    }

    private fun drawOutlinedLayout(canvas: Canvas, layout: StaticLayout, density: Float) {
        val paint = layout.paint
        val origStyle = paint.style
        val origColor = paint.color
        val origStrokeWidth = paint.strokeWidth
        val origStrokeJoin = paint.strokeJoin
        val origStrokeCap = paint.strokeCap

        val strokeWidthPx = Tuning.SFX_OUTLINE_STROKE_DP * density
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = strokeWidthPx
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = Tuning.INK_ARGB

        layout.draw(canvas)

        paint.style = Paint.Style.FILL
        paint.color = Tuning.PAPER_ARGB
        layout.draw(canvas)

        paint.style = origStyle
        paint.color = origColor
        paint.strokeWidth = origStrokeWidth
        paint.strokeJoin = origStrokeJoin
        paint.strokeCap = origStrokeCap
    }
}
