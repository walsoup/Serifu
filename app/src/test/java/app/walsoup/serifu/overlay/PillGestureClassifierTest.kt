package app.walsoup.serifu.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PillGestureClassifierTest {
    private fun classifier() = PillGestureClassifier(
        touchSlop = 16f,
        doubleTapSlop = 100f,
        longPressTimeoutMs = 400L,
        doubleTapTimeoutMs = 300L,
    )

    @Test
    fun singleTapEmitsTapAfterDoubleTapTimeout() {
        val c = classifier()
        assertTrue(c.onDown(100f, 100f, 0L).isEmpty())
        assertTrue(c.onUp(100f, 100f, 50L).isEmpty())
        assertTrue(c.onDoubleTapTimeout(200L).isEmpty())
        assertEquals(listOf(PillGestureEvent.Tap), c.onDoubleTapTimeout(350L))
    }

    @Test
    fun doubleTapFiresOnSecondUpAndNeverEmitsTap() {
        val c = classifier()
        assertTrue(c.onDown(100f, 100f, 0L).isEmpty())
        assertTrue(c.onUp(100f, 100f, 40L).isEmpty())
        assertTrue(c.onDown(105f, 105f, 120L).isEmpty())
        assertEquals(listOf(PillGestureEvent.DoubleTap), c.onUp(105f, 105f, 160L))
        assertTrue(c.onDoubleTapTimeout(500L).isEmpty())
    }

    @Test
    fun secondPressHeldPastLongPressTimeoutIsHoldNotDoubleTap() {
        val c = classifier()
        assertTrue(c.onDown(100f, 100f, 0L).isEmpty())
        assertTrue(c.onUp(100f, 100f, 40L).isEmpty())
        assertTrue(c.onDown(102f, 102f, 120L).isEmpty())
        assertEquals(listOf(PillGestureEvent.HoldStart), c.onLongPressTimeout(520L))
        assertEquals(listOf(PillGestureEvent.HoldEnd), c.onUp(102f, 102f, 700L))
        assertTrue(c.onDoubleTapTimeout(1100L).isEmpty())
    }

    @Test
    fun movementPastTouchSlopIsDragAndCancelsHoldAndDoubleTap() {
        val c = classifier()
        assertTrue(c.onDown(100f, 100f, 0L).isEmpty())
        assertEquals(listOf(PillGestureEvent.DragStart(130f, 100f)), c.onMove(130f, 100f))
        assertTrue(c.onLongPressTimeout(500L).isEmpty())
        assertEquals(listOf(PillGestureEvent.Drag(150f, 100f)), c.onMove(150f, 100f))
        assertEquals(listOf(PillGestureEvent.DragEnd(150f, 100f)), c.onUp(150f, 100f, 600L))
        assertTrue(c.onDoubleTapTimeout(1000L).isEmpty())
    }

    @Test
    fun cancelDuringHoldEmitsHoldEnd() {
        val c = classifier()
        c.onDown(100f, 100f, 0L)
        assertEquals(listOf(PillGestureEvent.HoldStart), c.onLongPressTimeout(400L))
        assertEquals(listOf(PillGestureEvent.HoldEnd), c.onCancel())
    }
}
