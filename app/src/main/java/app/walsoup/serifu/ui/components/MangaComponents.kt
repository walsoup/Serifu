package app.walsoup.serifu.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape

/**
 * A manga-panel container: crisp ink border, 8dp corners, raised paper surface.
 * Public signature unchanged for the settings screens that embed it.
 */
@Composable
fun MangaPanel(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentDescription: String? = null,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    borderColor: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(containerColor)
            .border(1.5.dp, borderColor, shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = contentDescription,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(18.dp),
        content = content,
    )
}

/**
 * A genuine manga speech bubble with an ink outline and tail, rendering dialogue preview.
 * It is [minHeight] tall and grows when [fontSize] and the system font scale need more.
 */
@Composable
fun SpeechBubblePreview(
    text: String,
    fontFamily: FontFamily,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    minHeight: Dp = 130.dp,
    fontLabel: String? = null,
) {
    // A page bubble is paper and ink whatever the app theme is doing.
    val paper = Color(0xFFFFFFFF)
    val ink = Color(0xFF16140F)
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.matchParentSize()) {
                val strokeWidth = 1.5.dp.toPx()
                val bubbleWidth = size.width * 0.88f
                val bubbleHeight = size.height * 0.76f
                val left = (size.width - bubbleWidth) / 2f
                val top = 8.dp.toPx()

                val oval = Rect(left, top, left + bubbleWidth, top + bubbleHeight)
                val cx = oval.center.x
                val cy = oval.center.y
                val rx = oval.width / 2f
                val ry = oval.height / 2f
                // Mouth points sit exactly on the ellipse so the union outline
                // meets the oval without a chord cutting across the tail mouth.
                fun mouthY(x: Float): Float {
                    val dx = ((x - cx) / rx).coerceIn(-1f, 1f)
                    return cy + ry * kotlin.math.sqrt(1f - dx * dx)
                }
                val mouthLx = left + bubbleWidth * 0.34f
                val mouthRx = left + bubbleWidth * 0.48f
                val mouthLy = mouthY(mouthLx)
                val mouthRy = mouthY(mouthRx)
                val tipX = left + bubbleWidth * 0.26f
                val tipY = top + bubbleHeight + 14.dp.toPx()

                val fill = Path().apply {
                    addOval(oval)
                    moveTo(mouthLx, mouthLy)
                    lineTo(tipX, tipY)
                    lineTo(mouthRx, mouthRy)
                    close()
                }
                // One continuous union outline: the long way around the oval
                // from the left mouth to the right mouth, then out to the tip
                // and back. No stroke crosses the mouth, and no tail edge
                // pokes back inside the bubble.
                fun angleDeg(x: Float, y: Float): Float =
                    Math.toDegrees(kotlin.math.atan2(((y - cy) / ry).toDouble(), ((x - cx) / rx).toDouble())).toFloat()
                val outline = Path().apply {
                    moveTo(mouthLx, mouthLy)
                    val start = angleDeg(mouthLx, mouthLy)
                    val end = angleDeg(mouthRx, mouthRy)
                    arcTo(oval, start, (end - start + 360f) % 360f, forceMoveTo = false)
                    lineTo(tipX, tipY)
                    close()
                }

                drawPath(fill, paper)
                drawPath(outline, ink, style = Stroke(width = strokeWidth, join = StrokeJoin.Round))
            }

            Text(
                text = text,
                fontFamily = fontFamily,
                fontSize = fontSize,
                color = ink,
                textAlign = TextAlign.Center,
                // The tail takes the bottom of the box, so the balloon sits a little high.
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .padding(top = 22.dp, bottom = 34.dp),
            )
        }

        if (fontLabel != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = fontLabel,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                ),
                color = Color(0xFF6B6558),
            )
        }
    }
}

/**
 * Manga screentone dot grid drawn in Compose Canvas:
 * Diagonal 8dp spacing, Screentone grey at 16% alpha.
 */
@Composable
fun HalftoneScreentone(
    modifier: Modifier = Modifier,
    dotColor: Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.22f),
    spacing: Dp = 8.dp,
    dotRadius: Dp = 1.2.dp,
) {
    Canvas(modifier) {
        val step = spacing.toPx()
        val radius = dotRadius.toPx()
        var y = 0f
        var row = 0
        while (y < size.height) {
            val offsetX = if (row % 2 == 1) step / 2f else 0f
            var x = offsetX
            while (x < size.width) {
                drawCircle(dotColor, radius, Offset(x, y))
                x += step
            }
            y += step
            row++
        }
    }
}
