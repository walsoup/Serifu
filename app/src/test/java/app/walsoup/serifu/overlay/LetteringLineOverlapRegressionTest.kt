package app.walsoup.serifu.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import app.serifu.core.geometry.IntRect
import app.serifu.core.model.BubbleKind
import app.serifu.core.model.LetteringFont
import app.serifu.core.vision.Orientation
import app.serifu.core.vision.SpeechBubbleCluster
import app.walsoup.serifu.settings.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Regression guard for the on-device multi-line lettering overlap
 * (narrow vertical bubbles; consecutive lines colliding at ~0.4em advance).
 *
 * Root mechanism (proven on JVM): [android.text.StaticLayout] freezes line
 * tops at build time, but glyphs are drawn at the paint's CURRENT textSize.
 * If the shared builder paint's textSize is mutated after a layout is built
 * (the trial pattern used by every fit search in [LetteringRenderer]),
 * glyphs render larger while line advance stays frozen -> lines overlap.
 *
 * [LetteringRenderer.layout] must therefore snapshot-copy the paint so a
 * built layout can never be mutated through the builder/trial paint.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class LetteringLineOverlapRegressionTest {

    @Test
    fun postBuildBuilderPaintMutationCannotCompressLines() {
        val context = RuntimeEnvironment.getApplication()
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = OverlayTypefaces.of(context, LetteringFont.COMIC_NEUE)
            textSize = 30f
            isSubpixelText = true
        }
        val layout = LetteringRenderer(context).layout(
            text = "AAAA\nBBBB",
            paint = paint,
            widthPx = 300f,
            spacing = 0.92f,
            textDir = TextDirectionHeuristics.FIRSTSTRONG_LTR,
            includePad = false,
        )
        assertEquals(2, layout.lineCount)

        // Simulate any post-build mutation of the builder/trial paint (exactly
        // what successive fit-search trials do to the shared paint instance).
        paint.textSize = 75f

        val bmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        canvas.translate(50f, 20f)
        layout.draw(canvas)

        val bands = darkRowBands(bmp, 0 until 400, 0 until 400)
        assertEquals(
            "consecutive lines must stay separated after builder-paint mutation; " +
                "merged glyph bands mean line advance collapsed (on-device overlap)",
            2, bands.size,
        )
    }

    @Test
    fun narrowVerticalEnglishBubbleKeepsFullLineAdvance() {
        val context = RuntimeEnvironment.getApplication()
        val density = 3.0f
        val union = IntRect(300, 300, 480, 1440) // 60dp x 380dp narrow vertical bubble
        val cluster = SpeechBubbleCluster(
            id = 0, kind = BubbleKind.DIALOGUE, sourceText = "教授の実験の手伝いでさ……",
            orientation = Orientation.VERTICAL,
            unionRect = union, patchRect = union.expand(24), letteringRect = union,
            fillColor = InkPaper.PAPER, textColor = InkPaper.INK,
            charSizePx = 28f * density, angleDeg = 0f, members = emptyList(),
        )
        val texts = listOf(
            "I teach by teaching, actually",
            "24th in the morning",
            "Then it's mine",
        )
        for (text in texts) {
            val page = LetteringRenderer(context).build(
                clusters = listOf(cluster),
                translations = mapOf(0 to text),
                settings = Settings(
                    letteringFont = LetteringFont.COMIC_NEUE,
                    classicCaps = true,
                    targetLanguage = "en",
                ),
                frameW = 3600, frameH = 4800, rotation = 0, debugLines = emptyList(),
                densityOverride = density,
            )
            val bubble = page.bubbles.single()
            val layout = bubble.layout
            assertTrue("expected multi-line break for '$text'", layout.lineCount >= 2)
            val size = layout.paint.textSize
            for (i in 0 until layout.lineCount - 1) {
                val advance = layout.getLineTop(i + 1) - layout.getLineTop(i)
                assertTrue(
                    "line $i advance ${advance / size}em < 0.9em for '$text' " +
                        "(text='${layout.text.toString().replace('\n', '|')}')",
                    advance >= 0.9f * size,
                )
            }
        }
    }

    private fun darkRowBands(bmp: Bitmap, xs: IntRange, ys: IntRange): List<Pair<Int, Int>> {
        val spans = mutableListOf<Pair<Int, Int>>()
        var start = -1
        var gap = 0
        for (y in ys) {
            var dark = false
            for (x in xs step 2) {
                if (Color.red(bmp.getPixel(x, y)) < 128) { dark = true; break }
            }
            if (dark) {
                if (start < 0) start = y
                gap = 0
            } else if (start >= 0) {
                gap++
                if (gap > 1) { spans.add(start to y - gap); start = -1; gap = 0 }
            }
        }
        if (start >= 0) spans.add(start to ys.last - gap)
        return spans
    }
}
