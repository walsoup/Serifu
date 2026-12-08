package app.walsoup.serifu.overlay

import app.serifu.core.geometry.IntRect
import app.serifu.core.image.RowSpans
import app.serifu.core.layout.BubbleClean
import app.serifu.core.model.BubbleKind
import app.serifu.core.vision.Orientation
import app.serifu.core.vision.SpeechBubbleCluster
import app.walsoup.serifu.settings.Settings
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Regression guard for narrow vertical oval (“0D”-class) lettering placement:
 * multi-word English in a tall narrow bubble whose source is two vertical
 * Japanese columns (“眠そうだな斉藤……”) rendered as
 * “IT'S / GOING / TO BE / BORN.”.
 *
 * On device the block sat right of the bubble center (left third empty) with
 * the widest line (“GOING”) crowding/crossing the right outline. Root cause:
 * multi-segment bubble masks decompose one lobe into overlapping vertical
 * ribbons (one flood segment per gap between glyph columns). The interior
 * box used for fitting/centering was derived from a single ribbon containing
 * the source-box center, so lettering was centered on the CJK columns
 * (cover center) instead of the bubble lobe.
 *
 * Asserts per case: (a) every line stays inside the bubble patch and inside
 * the oval wall at its mid-height with margin, (b) the text block is
 * horizontally centered on the bubble, (c) line advances stay >= 0.9em.
 * Cases (a)/(c) are guards; (b) must fail before the fix.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class NarrowOvalLetteringRegressionTest {

    // Bubble lobe: center (600,1000), radii (100,330) in a 1200x2400 frame.
    private val cx = 600
    private val cy = 1000
    private val rx = 100
    private val ry = 330
    private val density = 3.0f

    // Two source columns (right column reads first).
    private val rightCol = IntRect(628, 800, 684, 1220)
    private val leftCol = IntRect(544, 880, 600, 1140)
    private val coverBoth = IntRect(544, 800, 684, 1220)

    /** Multi-segment mask: oval interior split into segments at the glyph columns. */
    private fun segmentedMask(scale: Int = 4): RowSpans {
        val top = cy - ry
        val bottom = cy + ry
        val y0 = top / scale
        val rows = (bottom - top) / scale
        val minX = IntArray(rows)
        val maxX = IntArray(rows)
        val segs = Array(rows) { IntArray(0) }
        for (r in 0 until rows) {
            val y = (y0 + r) * scale + scale / 2f
            val t = (y - cy) / ry.toFloat()
            val half = rx * sqrt(max(0f, 1f - t * t))
            val lq = ((cx - half) / scale).toInt()
            val rq = ((cx + half) / scale).toInt()
            minX[r] = lq
            maxX[r] = rq
            val cuts = listOf(rightCol, leftCol).filter { y.toInt() in it.top until it.bottom }
            if (cuts.isEmpty()) {
                segs[r] = intArrayOf(lq, rq)
            } else {
                val out = ArrayList<Int>()
                var cur = lq
                for (col in cuts.sortedBy { it.left }) {
                    val cl = col.left / scale
                    val cr = col.right / scale
                    if (cl > cur) { out.add(cur); out.add(cl - 1) }
                    cur = max(cur, cr)
                }
                if (cur <= rq) { out.add(cur); out.add(rq) }
                segs[r] = out.toIntArray()
            }
        }
        return RowSpans(0, y0, 400, rows, minX, maxX, scale, segs)
    }

    private fun buildBubble(cover: IntRect): RenderBubble {
        val context = RuntimeEnvironment.getApplication()
        val cluster = SpeechBubbleCluster(
            id = 0, kind = BubbleKind.DIALOGUE, sourceText = "眠そうだな斉藤……",
            orientation = Orientation.VERTICAL,
            unionRect = cover,
            patchRect = IntRect(cx - rx, cy - ry, cx + rx, cy + ry),
            letteringRect = cover.expand(24),
            bubbleMask = segmentedMask(), coverRect = cover,
            fillColor = InkPaper.PAPER, textColor = InkPaper.INK,
            charSizePx = 56f, angleDeg = 0f, members = emptyList(),
        )
        val page = LetteringRenderer(context).build(
            clusters = listOf(cluster),
            translations = mapOf(0 to "It's going to be born."),
            settings = Settings(),
            frameW = 1200, frameH = 2400, rotation = 0, debugLines = emptyList(),
            densityOverride = density,
        )
        return page.bubbles.single()
    }

    private fun assertNarrowOvalPlacement(label: String, cover: IntRect) {
        val bubble = buildBubble(cover)
        val layout = bubble.layout
        assertTrue("$label: expected organic clip", bubble.clipToClean && bubble.cleanPath != null)
        assertTrue(
            "$label: expected multi-line break, got '${layout.text.toString().replace('\n', '|')}'",
            layout.lineCount >= 2,
        )

        // (c) Line advances stay >= ~0.9em (guards the earlier overlap slice).
        val size = layout.paint.textSize
        for (i in 0 until layout.lineCount - 1) {
            val advance = layout.getLineTop(i + 1) - layout.getLineTop(i)
            assertTrue(
                "$label: line $i advance ${advance / size}em < 0.9em",
                advance >= 0.9f * size,
            )
        }

        var minL = Float.MAX_VALUE
        var maxR = Float.MIN_VALUE
        for (i in 0 until layout.lineCount) {
            val l = bubble.layoutOrigin.x + layout.getLineLeft(i)
            val r = bubble.layoutOrigin.x + layout.getLineRight(i)
            if (l < minL) minL = l
            if (r > maxR) maxR = r
            val midY = bubble.layoutOrigin.y + (layout.getLineTop(i) + layout.getLineBottom(i)) / 2f

            // (a) Inside the bubble patch with margin.
            assertTrue(
                "$label: line $i left $l inside patch ${bubble.patch} with margin",
                l >= bubble.patch.left + 1.5f * density,
            )
            assertTrue(
                "$label: line $i right $r inside patch ${bubble.patch} with margin",
                r <= bubble.patch.right - 1.5f * density,
            )

            // (a) Inside the oval wall at the line's mid-height with margin
            // (the drawn outline sits at the ellipse edge; contours inset ~1px).
            val t = (midY - cy) / ry.toFloat()
            val halfW = rx * sqrt(max(0f, 1f - t * t))
            assertTrue(
                "$label: line $i left $l crosses oval wall ${cx - halfW} at y=$midY",
                l >= cx - halfW + 1.5f * density,
            )
            assertTrue(
                "$label: line $i right $r crosses oval wall ${cx + halfW} at y=$midY",
                r <= cx + halfW - 1.5f * density,
            )
        }

        // (b) Text block horizontally centered on the bubble.
        val blockCenter = (minL + maxR) / 2f
        assertTrue(
            "$label: text block center $blockCenter offset ${blockCenter - cx}px from bubble center $cx " +
                "(lines='${layout.text.toString().replace('\n', '|')}' size=$size)",
            abs(blockCenter - cx) <= 2f * density,
        )

        // Ghost guard: the clean contours must cover every source-box point.
        val contours = BubbleClean.contours(segmentedMask(), cover)
        var gy = cover.top + 4
        while (gy < cover.bottom - 2) {
            var gx = cover.left + 3
            while (gx < cover.right - 1) {
                assertTrue(
                    "$label: clean contours leave source point ($gx,$gy) uncovered (ghost glyph)",
                    contours.any { it.contains(gx.toFloat(), gy.toFloat()) },
                )
                gx += 12
            }
            gy += 20
        }
    }

    @Test
    fun narrowOvalBothColumnsCentered() {
        assertNarrowOvalPlacement("both-columns", coverBoth)
    }

    // NOTE: a cover box spanning only the right column is not a realistic
    // device input (coverRect always unions every member OCR box), and the
    // resulting ribbon set leaves the oval middle genuinely uncovered, so
    // no placement can satisfy the contour check there. The both-columns
    // geometry above is the device "0D" case.
}
