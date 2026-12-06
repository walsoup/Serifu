package app.walsoup.serifu.overlay

import android.graphics.PointF
import android.graphics.RectF
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import app.serifu.core.model.BubbleKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class TranslationCanvasViewTest {
    @Test
    fun nudgeDoesNotResurrectAHiddenCanvas() {
        val canvas = TranslationCanvasView(RuntimeEnvironment.getApplication())
        canvas.showPage(emptyPage(), debug = false)
        assertTrue(canvas.isShowing)
        canvas.nudge(0f, -40f)
        assertEquals(-40f, canvas.drawShiftY, 0.01f)

        canvas.hideImmediately()
        assertFalse(canvas.isShowing)
        assertEquals(View.INVISIBLE, canvas.visibility)
        canvas.nudge(0f, -20f)
        assertFalse(canvas.isShowing)
        assertEquals(View.INVISIBLE, canvas.visibility)
        assertEquals(0f, canvas.drawShiftY, 0.01f)
    }

    @Test
    fun showPageSwapWhileVisibleDoesNotBlinkThroughZeroAlpha() {
        val canvas = TranslationCanvasView(RuntimeEnvironment.getApplication())
        canvas.showPage(emptyPage(), debug = false)
        canvas.alpha = 1f
        canvas.showPage(emptyPage(), debug = false)
        assertEquals(1f, canvas.alpha, 0.01f)
        assertTrue(canvas.isShowing)
        assertEquals(0f, canvas.drawShiftX, 0.01f)
        assertEquals(0f, canvas.drawShiftY, 0.01f)
    }

    @Test
    fun crossfadeToPreservesScrollShift() {
        val canvas = TranslationCanvasView(RuntimeEnvironment.getApplication())
        canvas.showPage(pageWithText("draft"), debug = false)
        canvas.nudge(12f, -30f)
        canvas.crossfadeTo(pageWithText("draft"), debug = false)
        assertEquals(12f, canvas.drawShiftX, 0.01f)
        assertEquals(-30f, canvas.drawShiftY, 0.01f)
        canvas.crossfadeTo(pageWithText("upgrade"), debug = false)
        assertEquals(12f, canvas.drawShiftX, 0.01f)
        assertEquals(-30f, canvas.drawShiftY, 0.01f)
        assertTrue(canvas.isShowing)
    }

    @Test
    fun onLayoutSizeChangeResetsShift() {
        val canvas = TranslationCanvasView(RuntimeEnvironment.getApplication())
        canvas.layout(0, 0, 1080, 1920)
        canvas.showPage(emptyPage(), debug = false)
        canvas.nudge(8f, 16f)
        canvas.layout(0, 0, 1920, 1080)
        assertEquals(0f, canvas.drawShiftX, 0.01f)
        assertEquals(0f, canvas.drawShiftY, 0.01f)
    }
}

internal fun emptyPage(): RenderPage = RenderPage(
    bubbles = emptyList(),
    frameW = 1080,
    frameH = 1920,
    rotation = 0,
    sourceLines = emptyList(),
    debugLines = emptyList(),
)

internal fun pageWithText(text: String): RenderPage {
    val paint = TextPaint().apply { textSize = 24f }
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, 200).build()
    return RenderPage(
        bubbles = listOf(
            RenderBubble(
                id = 1,
                kind = BubbleKind.DIALOGUE,
                patch = RectF(0f, 0f, 100f, 50f),
                patchCornerPx = 8f,
                fillColor = 0xFFFFFFFF.toInt(),
                textColor = 0xFF000000.toInt(),
                layout = layout,
                layoutOrigin = PointF(0f, 0f),
                rotationDeg = 0f,
                seamless = false,
                outlineColor = 0,
                sourceTextForDebug = text,
            ),
        ),
        frameW = 1080,
        frameH = 1920,
        rotation = 0,
        sourceLines = listOf(text),
        debugLines = emptyList(),
    )
}
