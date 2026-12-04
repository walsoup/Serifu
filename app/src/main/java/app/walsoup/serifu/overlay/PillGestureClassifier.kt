package app.walsoup.serifu.overlay

import kotlin.math.hypot

sealed interface PillGestureEvent {
    data object Tap : PillGestureEvent
    data object DoubleTap : PillGestureEvent
    data object HoldStart : PillGestureEvent
    data object HoldEnd : PillGestureEvent
    data class DragStart(val x: Float, val y: Float) : PillGestureEvent
    data class Drag(val x: Float, val y: Float) : PillGestureEvent
    data class DragEnd(val x: Float, val y: Float) : PillGestureEvent
}

/**
 * Pure-Kotlin state machine for classifying floating-pill touch gestures into
 * tap, double-tap, hold (start/end), and drag (start/move/end).
 */
class PillGestureClassifier(
    private val touchSlop: Float,
    private val doubleTapSlop: Float,
    private val longPressTimeoutMs: Long,
    private val doubleTapTimeoutMs: Long,
) {
    private var active = false
    private var dragging = false
    private var holding = false
    private var potentialDoubleTap = false
    private var pendingSingleTap = false

    private var downX = 0f
    private var downY = 0f
    private var downTimeMs = 0L
    private var lastX = 0f
    private var lastY = 0f

    private var lastTapUpX = 0f
    private var lastTapUpY = 0f
    private var lastTapUpTimeMs = 0L

    fun onDown(x: Float, y: Float, timeMs: Long): List<PillGestureEvent> {
        val events = mutableListOf<PillGestureEvent>()
        if (holding) {
            holding = false
            events.add(PillGestureEvent.HoldEnd)
        }
        active = true
        dragging = false
        downX = x
        downY = y
        lastX = x
        lastY = y
        downTimeMs = timeMs

        if (pendingSingleTap &&
            (timeMs - lastTapUpTimeMs) < doubleTapTimeoutMs &&
            hypot(x - lastTapUpX, y - lastTapUpY) < doubleTapSlop
        ) {
            potentialDoubleTap = true
            pendingSingleTap = false
        } else {
            potentialDoubleTap = false
            pendingSingleTap = false
        }
        return events
    }

    fun onMove(x: Float, y: Float): List<PillGestureEvent> {
        if (!active) return emptyList()
        lastX = x
        lastY = y
        if (!dragging) {
            if (hypot(x - downX, y - downY) > touchSlop) {
                dragging = true
                potentialDoubleTap = false
                pendingSingleTap = false
                val events = mutableListOf<PillGestureEvent>()
                if (holding) {
                    holding = false
                    events.add(PillGestureEvent.HoldEnd)
                }
                events.add(PillGestureEvent.DragStart(x, y))
                return events
            }
            return emptyList()
        }
        return listOf(PillGestureEvent.Drag(x, y))
    }

    fun onUp(x: Float, y: Float, timeMs: Long): List<PillGestureEvent> {
        if (!active) return emptyList()
        active = false
        lastX = x
        lastY = y

        if (dragging) {
            dragging = false
            return listOf(PillGestureEvent.DragEnd(x, y))
        }
        if (holding) {
            holding = false
            potentialDoubleTap = false
            return listOf(PillGestureEvent.HoldEnd)
        }
        if (potentialDoubleTap) {
            potentialDoubleTap = false
            pendingSingleTap = false
            return listOf(PillGestureEvent.DoubleTap)
        }
        pendingSingleTap = true
        lastTapUpX = x
        lastTapUpY = y
        lastTapUpTimeMs = timeMs
        return emptyList()
    }

    fun onCancel(): List<PillGestureEvent> {
        active = false
        potentialDoubleTap = false
        pendingSingleTap = false
        val events = mutableListOf<PillGestureEvent>()
        if (holding) {
            holding = false
            events.add(PillGestureEvent.HoldEnd)
        }
        if (dragging) {
            dragging = false
            events.add(PillGestureEvent.DragEnd(lastX, lastY))
        }
        return events
    }

    fun onLongPressTimeout(timeMs: Long): List<PillGestureEvent> {
        if (active && !dragging && !holding && (timeMs - downTimeMs) >= longPressTimeoutMs) {
            holding = true
            potentialDoubleTap = false
            return listOf(PillGestureEvent.HoldStart)
        }
        return emptyList()
    }

    fun onDoubleTapTimeout(timeMs: Long): List<PillGestureEvent> {
        if (pendingSingleTap && !active && (timeMs - lastTapUpTimeMs) >= doubleTapTimeoutMs) {
            pendingSingleTap = false
            return listOf(PillGestureEvent.Tap)
        }
        return emptyList()
    }
}
