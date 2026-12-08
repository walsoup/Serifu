package app.walsoup.serifu.ui.onboarding

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import app.walsoup.serifu.overlay.InkPaper
import app.walsoup.serifu.ui.components.Serifu

/**
 * 14.8.1 Welcome Illustration:
 * Three overlapping manga panels; the front panel holds a speech bubble
 * transitioning from vertical Japanese glyphs into horizontal lettered lines.
 */
@Composable
fun WelcomeIllustration(modifier: Modifier = Modifier) {
    val c = Serifu.colors
    Canvas(modifier) {
        val ink = c.text
        val paper = c.bg
        val stroke = Stroke(width = 1.5.dp.toPx())

        fun panel(left: Float, top: Float, w: Float, h: Float) {
            drawRoundRect(paper, Offset(left, top), Size(w, h), CornerRadius(4.dp.toPx()))
            drawRoundRect(ink, Offset(left, top), Size(w, h), CornerRadius(4.dp.toPx()), style = stroke)
        }

        // Back panels
        panel(size.width * 0.06f, size.height * 0.20f, size.width * 0.38f, size.height * 0.60f)
        panel(size.width * 0.24f, size.height * 0.12f, size.width * 0.38f, size.height * 0.60f)

        // Front focus panel
        val fx = size.width * 0.44f
        val fy = size.height * 0.16f
        val fw = size.width * 0.48f
        val fh = size.height * 0.68f
        panel(fx, fy, fw, fh)

        // Speech bubble inside the front panel
        val bubble = Path().apply {
            addOval(Rect(fx + fw * 0.10f, fy + fh * 0.18f, fx + fw * 0.90f, fy + fh * 0.72f))
        }
        drawPath(bubble, paper)
        drawPath(bubble, ink, style = stroke)

        // Lettered lines inside the bubble
        val lineStroke = 2.dp.toPx()
        repeat(3) { i ->
            val y = fy + fh * (0.34f + i * 0.10f)
            val startX = fx + fw * 0.24f
            val endX = fx + fw * (0.76f - i * 0.08f)
            drawLine(c.primary, Offset(startX, y), Offset(endX, y), lineStroke)
        }
    }
}

/**
 * 14.8.2 Language Seals:
 * Three traditional red Hanko seal stamps (日, 中, 한) stamped dynamically.
 */
@Composable
fun LanguageSeals(modifier: Modifier = Modifier) {
    val c = Serifu.colors
    Canvas(modifier) {
        val seals = listOf(
            Triple(-6f, 0.24f, "日"),
            Triple(2f, 0.50f, "中"),
            Triple(7f, 0.76f, "한"),
        )
        seals.forEach { (angle, cx, glyph) ->
            val pivot = Offset(size.width * cx, size.height * 0.5f)
            rotate(angle, pivot) {
                val side = 52.dp.toPx()
                val left = pivot.x - side / 2f
                val top = pivot.y - side / 2f
                val radius = CornerRadius(6.dp.toPx())

                // Hanko vermilion seal
                drawRoundRect(c.primary, Offset(left, top), Size(side, side), radius)
                drawRoundRect(c.text, Offset(left, top), Size(side, side), radius, style = Stroke(1.dp.toPx()))

                drawContext.canvas.nativeCanvas.drawText(
                    glyph,
                    pivot.x,
                    pivot.y + 7.dp.toPx(),
                    android.graphics.Paint().apply {
                        color = c.onPrimary.toArgb()
                        textSize = 20.dp.toPx()
                        textAlign = android.graphics.Paint.Align.CENTER
                        isFakeBoldText = true
                    },
                )
            }
        }
    }
}

/**
 * App info with the overflow mark in the header and the restricted-settings
 * row below it, so the lowest dot never sits on the red stroke.
 */
@Composable
fun RestrictedIllustration(modifier: Modifier = Modifier, callout: String) {
    val c = Serifu.colors
    Canvas(modifier) {
        val stroke = Stroke(1.5.dp.toPx())
        val left = size.width * 0.18f
        val top = size.height * 0.04f
        val w = size.width * 0.64f
        val h = size.height * 0.92f
        val corner = CornerRadius(8.dp.toPx())

        drawRoundRect(c.bg, Offset(left, top), Size(w, h), corner)
        drawRoundRect(c.text, Offset(left, top), Size(w, h), corner, style = stroke)

        val dotR = 2.2.dp.toPx()
        val dotX = left + w - 16.dp.toPx()
        val dotGap = 9.dp.toPx()
        val firstDot = top + 12.dp.toPx()
        repeat(3) { index ->
            drawCircle(c.text, dotR, Offset(dotX, firstDot + dotGap * index))
        }
        val dotsBottom = firstDot + dotGap * 2f + dotR
        val rowGap = 14.dp.toPx()
        val rowHeight = 32.dp.toPx()
        val rowLeft = left + 10.dp.toPx()
        val rowWidth = w - 20.dp.toPx()
        val maxRowTop = top + h - rowHeight - 12.dp.toPx()
        val rowTop = (dotsBottom + rowGap).coerceAtMost(maxRowTop).coerceAtLeast(dotsBottom + 8.dp.toPx())
        val rowCorner = CornerRadius(4.dp.toPx())

        drawRoundRect(c.bg, Offset(rowLeft, rowTop), Size(rowWidth, rowHeight), rowCorner)
        drawRoundRect(
            c.primary,
            Offset(rowLeft, rowTop),
            Size(rowWidth, rowHeight),
            rowCorner,
            style = Stroke(1.dp.toPx()),
        )

        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = c.text.toArgb()
            textAlign = android.graphics.Paint.Align.LEFT
            textSize = 11.dp.toPx()
        }
        val maxText = rowWidth - 16.dp.toPx()
        while (paint.measureText(callout) > maxText && paint.textSize > 8.dp.toPx()) {
            paint.textSize -= 0.5.dp.toPx()
        }
        val baseline = rowTop + rowHeight / 2f - (paint.ascent() + paint.descent()) / 2f
        drawContext.canvas.nativeCanvas.drawText(callout, rowLeft + 8.dp.toPx(), baseline, paint)
    }
}

/** The live pill: an opaque paper disc, vermilion 日, one hairline ring. */
@Composable
fun EnableIllustration(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val radius = minOf(size.width, size.height) * 0.42f
        val center = Offset(size.width / 2f, size.height / 2f)
        val strokePx = 1.dp.toPx()
        drawCircle(Color(InkPaper.PAPER), radius, center)
        drawCircle(
            Color(InkPaper.INK),
            radius - strokePx / 2f,
            center,
            style = Stroke(strokePx),
        )
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = InkPaper.HANKO
            textAlign = android.graphics.Paint.Align.CENTER
            textSize = radius * 0.72f
            isFakeBoldText = true
        }
        val baseline = center.y - (paint.ascent() + paint.descent()) / 2f
        drawContext.canvas.nativeCanvas.drawText("日", center.x, baseline, paint)
    }
}

enum class OnboardingGesture { Tap, Hold, Drag }

/** Inline gesture mark. Hold is a progress arc, not two full circles. */
@Composable
fun OnboardingGestureIcon(gesture: OnboardingGesture, modifier: Modifier = Modifier) {
    val c = Serifu.colors
    Canvas(modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val stroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
        when (gesture) {
            OnboardingGesture.Tap -> {
                drawCircle(c.primary, 3.dp.toPx(), Offset(cx, cy))
                drawCircle(c.primary, minOf(size.width, size.height) * 0.32f, Offset(cx, cy), style = stroke)
            }
            OnboardingGesture.Hold -> {
                drawCircle(c.primary, 3.5.dp.toPx(), Offset(cx, cy))
                val radius = minOf(size.width, size.height) * 0.36f
                drawArc(
                    color = c.primary,
                    startAngle = -90f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = Offset(cx - radius, cy - radius),
                    size = Size(radius * 2f, radius * 2f),
                    style = stroke,
                )
            }
            OnboardingGesture.Drag -> {
                val top = cy - size.height * 0.34f
                val bottom = cy + size.height * 0.34f
                drawLine(c.primary, Offset(cx, top), Offset(cx, bottom), 2.dp.toPx(), cap = StrokeCap.Round)
                val head = 4.dp.toPx()
                drawLine(c.primary, Offset(cx, top), Offset(cx - head, top + head), 2.dp.toPx(), cap = StrokeCap.Round)
                drawLine(c.primary, Offset(cx, top), Offset(cx + head, top + head), 2.dp.toPx(), cap = StrokeCap.Round)
                drawLine(c.primary, Offset(cx, bottom), Offset(cx - head, bottom - head), 2.dp.toPx(), cap = StrokeCap.Round)
                drawLine(c.primary, Offset(cx, bottom), Offset(cx + head, bottom - head), 2.dp.toPx(), cap = StrokeCap.Round)
            }
        }
    }
}

/**
 * 14.8.6 Try It Illustration:
 * Speech bubble with a stamped checkmark seal.
 */
@Composable
fun TryIllustration(modifier: Modifier = Modifier) {
    val c = Serifu.colors
    Canvas(modifier) {
        val stroke = Stroke(1.5.dp.toPx())
        val bubble = Path().apply {
            addOval(
                Rect(
                    size.width * 0.20f,
                    size.height * 0.16f,
                    size.width * 0.80f,
                    size.height * 0.82f,
                ),
            )
        }
        drawPath(bubble, c.bg)
        drawPath(bubble, c.text, style = stroke)

        // Hanko check seal
        val side = 32.dp.toPx()
        val sealLeft = size.width * 0.60f
        val sealTop = size.height * 0.20f
        drawRoundRect(c.primary, Offset(sealLeft, sealTop), Size(side, side), CornerRadius(4.dp.toPx()))

        // Check mark in white
        val checkPath = Path().apply {
            moveTo(sealLeft + side * 0.25f, sealTop + side * 0.50f)
            lineTo(sealLeft + side * 0.45f, sealTop + side * 0.72f)
            lineTo(sealLeft + side * 0.78f, sealTop + side * 0.28f)
        }
        drawPath(checkPath, c.onPrimary, style = Stroke(width = 2.5.dp.toPx()))
    }
}
