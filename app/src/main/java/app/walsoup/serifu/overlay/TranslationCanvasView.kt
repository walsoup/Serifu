package app.walsoup.serifu.overlay

import android.content.Context
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import app.serifu.core.Tuning
import android.view.animation.PathInterpolator
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

class TranslationCanvasView(context: Context) : View(context) {
    private val painter = DebugOverlayPainter()
    private val pagePainter = RenderPagePainter()
    private val location = IntArray(2)
    private var page: RenderPage? = null
    private var debug = false
    private var timings: app.walsoup.serifu.debug.PipelineTimings? = null
    private var originX = 0
    private var originY = 0
    // Draw-time offset only. View.translationX/Y would be picked up by
    // getLocationOnScreen and the painters would shift the lettering twice.
    private var shiftX = 0f
    private var shiftY = 0f
    private var laidOutWidth = 0
    private var laidOutHeight = 0
    var isShowing: Boolean = false
        private set
    var hiddenSinceUptimeMs: Long = SystemClock.uptimeMillis()
        private set

    internal val drawShiftX: Float get() = shiftX
    internal val drawShiftY: Float get() = shiftY

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setWillNotDraw(false)
    }

    fun hideImmediately() {
        isShowing = false
        animate().cancel()
        alpha = 0f
        visibility = INVISIBLE
        shiftX = 0f
        shiftY = 0f
        hiddenSinceUptimeMs = SystemClock.uptimeMillis()
    }

    fun clearPage() {
        page = null
        debug = false
        timings = null
        shiftX = 0f
        shiftY = 0f
        hideImmediately()
    }

    fun hasPage(): Boolean = page != null

    /** Adds screen pixels to the draw shift. No-op when the canvas is not showing. */
    fun nudge(dx: Float, dy: Float) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            post { nudge(dx, dy) }
            return
        }
        if (!isShowing || page == null) return
        shiftX += dx
        shiftY += dy
        invalidate()
    }

    fun updateTimings(timings: app.walsoup.serifu.debug.PipelineTimings) {
        this.timings = timings
        // Called from Default/IO workers; postInvalidate is thread-safe, invalidate is not.
        if (debug && visibility == VISIBLE) postInvalidate()
    }

    fun showPage(page: RenderPage, debug: Boolean) {
        val swapVisible = isShowing && visibility == VISIBLE
        shiftX = 0f
        shiftY = 0f
        this.page = page
        this.debug = debug
        refreshOrigin()
        isShowing = true
        visibility = VISIBLE
        animate().cancel()
        if (swapVisible) {
            alpha = 1f
            invalidate()
            return
        }
        alpha = 0f
        animate()
            .alpha(1f)
            .setDuration(Tuning.SHOW_FADE_MS.toLong())
            .setInterpolator(SHOW_INTERPOLATOR)
            .start()
        invalidate()
    }

    /** Per-bubble upgrade crossfade (plan.md 12.5): identical bubbles do not animate. */
    fun crossfadeTo(next: RenderPage, debug: Boolean) {
        val current = page
        if (current == null || current.bubbles.isEmpty()) {
            showPage(next, debug)
            return
        }
        val currentTexts = current.bubbles.associate { it.id to it.layout.text.toString() }
        val changed = next.bubbles.any { currentTexts[it.id] != it.layout.text.toString() }
        if (!changed) {
            // Same text everywhere: just refresh debug flags without animating.
            this.page = next
            this.debug = debug
            isShowing = true
            if (visibility != VISIBLE) {
                animate().cancel()
                alpha = 1f
                visibility = VISIBLE
            }
            invalidate()
            return
        }
        this.page = next
        this.debug = debug
        refreshOrigin()
        isShowing = true
        visibility = VISIBLE
        animate().cancel()
        alpha = 0.35f
        animate()
            .alpha(1f)
            .setDuration(Tuning.UPGRADE_CROSSFADE_MS.toLong())
            .setInterpolator(SHOW_INTERPOLATOR)
            .start()
        invalidate()
    }

    fun peek(held: Boolean) {
        if (visibility != VISIBLE && !held) return
        animate().cancel()
        animate()
            .alpha(if (held) 0f else 1f)
            .setDuration((if (held) Tuning.PEEK_HIDE_MS else Tuning.PEEK_SHOW_MS).toLong())
            .start()
    }

    suspend fun awaitOffScreen() {
        val alreadyHidden = visibility == INVISIBLE &&
            SystemClock.uptimeMillis() - hiddenSinceUptimeMs >= Tuning.OFFSCREEN_SAFE_MS
        if (alreadyHidden) return
        hideImmediately()
        withTimeoutOrNull(Tuning.FRAME_COMMIT_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val observer = viewTreeObserver
                val callback = Runnable {
                    if (cont.isActive) cont.resume(Unit)
                }
                if (!observer.isAlive) {
                    cont.resume(Unit)
                    return@suspendCancellableCoroutine
                }
                observer.registerFrameCommitCallback(callback)
                cont.invokeOnCancellation {
                    if (observer.isAlive) observer.unregisterFrameCommitCallback(callback)
                }
                invalidate()
            }
        }
        awaitNextVsync()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val w = right - left
        val h = bottom - top
        if (w != laidOutWidth || h != laidOutHeight) {
            if (laidOutWidth != 0 || laidOutHeight != 0) {
                shiftX = 0f
                shiftY = 0f
            }
            laidOutWidth = w
            laidOutHeight = h
        }
        refreshOrigin()
    }

    override fun onDraw(canvas: Canvas) {
        val drawn = page ?: return
        if (drawn.bubbles.isEmpty() && (!debug || drawn.debugLines.isEmpty() && drawn.debugClusters.isEmpty())) return
        val density = resources.displayMetrics.density
        val checkpoint = canvas.save()
        try {
            canvas.translate(shiftX, shiftY)
            pagePainter.draw(canvas, drawn, density, originX, originY)
            if (debug) painter.draw(canvas, drawn, originX, originY, density, timings)
        } finally {
            canvas.restoreToCount(checkpoint)
        }
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isVisibleToUser = false
    }

    private fun refreshOrigin() {
        if (!isAttachedToWindow) return
        getLocationOnScreen(location)
        originX = location[0]
        originY = location[1]
    }

    private suspend fun awaitNextVsync() {
        suspendCancellableCoroutine { cont ->
            val choreographer = Choreographer.getInstance()
            val callback = Choreographer.FrameCallback {
                if (cont.isActive) cont.resume(Unit)
            }
            choreographer.postFrameCallback(callback)
            cont.invokeOnCancellation { choreographer.removeFrameCallback(callback) }
        }
    }

    private companion object {
        val SHOW_INTERPOLATOR = PathInterpolator(0f, 0f, 0.2f, 1f)
    }
}
