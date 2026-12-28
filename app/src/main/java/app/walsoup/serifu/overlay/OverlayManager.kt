package app.walsoup.serifu.overlay

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import app.walsoup.serifu.capture.VerticalInsets
import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.model.PillSide
import app.serifu.core.model.SourceLanguage
import app.serifu.core.model.TriggerMode
import kotlinx.coroutines.delay

interface OverlayEvents {
    fun onPillTap()
    fun onPillOutside()
    fun onPillDoubleTap()
    fun onPillHold(held: Boolean)
    fun onPillDocked(side: PillSide, yFraction: Float)
    fun hapticsEnabled(): Boolean
    fun onSource(language: SourceLanguage)
    fun onMode(mode: TriggerMode)
    fun onPauseToggle()
    fun onPeek(held: Boolean)
    fun onOpenApp()
    fun onOpenLanguages()
    fun onHudDismissed()
}

class OverlayManager(
    private val service: AccessibilityService,
) : PillHost, HudHost {
    private val wm = service.getSystemService(WindowManager::class.java)
    val canvas = TranslationCanvasView(service)
    val pill = FloatingControlPillView(service)
    private val hud = HudView(service)
    private val tooltip = TooltipView(service)
    private var hudParams: WindowManager.LayoutParams? = null
    private val tooltipDismiss = Runnable { dismissTooltip() }
    private var attached = false

    /** When a window was last taken down. The compositor needs a moment before a screenshot is free of it. */
    private var lastWindowGoneAtMs = 0L

    /** Set while a screenshot is keeping the tooltip off the screen. */
    @Volatile
    private var tooltipHeldBack = false
    private val tooltipReturn = Runnable { tooltip.visibility = View.VISIBLE }
    internal val tooltipForTest: View get() = tooltip
    var events: OverlayEvents? = null

    /** The HUD is still attached while it fades out, but it no longer counts as showing. */
    private var hudLeaving = false
    val isHudShowing: Boolean get() = hud.parent != null && !hudLeaving

    fun attach() {
        if (attached) return
        val pillLayout = window(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            FLAG_NOT_FOCUSABLE or FLAG_NOT_TOUCH_MODAL or FLAG_WATCH_OUTSIDE_TOUCH or
                FLAG_LAYOUT_IN_SCREEN or FLAG_LAYOUT_NO_LIMITS,
        )
        pill.bind(pillLayout, this)
        hud.bind(this)
        wm.addView(canvas, window(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            FLAG_NOT_FOCUSABLE or FLAG_NOT_TOUCHABLE or FLAG_LAYOUT_IN_SCREEN or FLAG_LAYOUT_NO_LIMITS,
        ))
        wm.addView(pill, pillLayout)
        canvas.hideImmediately()
        attached = true
    }

    fun detach() {
        if (!attached) return
        dismissTooltip()
        dismissHudImmediately()
        remove(canvas)
        remove(pill)
        attached = false
    }

    fun applyPill(
        glyph: String,
        phase: PillPhase,
        description: String,
        idleAlpha: Float,
        side: PillSide,
        yFraction: Float,
    ) {
        pill.render(glyph, phase, description, idleAlpha)
        pill.moveTo(side, yFraction)
    }

    fun setPillVisible(visible: Boolean) {
        pill.visibility = if (visible) View.VISIBLE else View.GONE
        if (!visible) dismissHud(animated = false)
    }

    fun showHud(model: HudModel, retried: Boolean = false) {
        if (isHudShowing) {
            dismissHud(animated = true)
            return
        }
        dismissHudImmediately()
        val pillRect = pillRectOnScreen()
        if (pillRect == null) {
            if (!retried) {
                pill.post { if (attached) showHud(model, retried = true) }
            }
            return
        }
        hud.render(model)
        val geo = geometry()
        val width = service.dp(Tuning.HUD_WIDTH_DP)
        hud.tailTowardEnd = pillRect.centerX > geo.width / 2
        hud.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val height = hud.measuredHeight.coerceAtLeast(service.dp(44))
        val params = window(width, height, PILL_FLAGS)
        hudParams = params
        val gap = service.dp(8)
        params.x = if (hud.tailTowardEnd) pillRect.left - width - gap else pillRect.right + gap
        params.y = geo.fitY(pillRect.centerY - height / 2, height)
        hud.alpha = 0f
        hud.scaleX = 0.92f
        hud.scaleY = 0.92f
        wm.addView(hud, params)
        hud.pivotX = if (hud.tailTowardEnd) width.toFloat() else 0f
        hud.pivotY = height / 2f
        hud.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(Tuning.HUD_ENTRANCE_MS.toLong())
            .setInterpolator(HudView.ENTRANCE)
            .start()
    }

    fun dismissHud(animated: Boolean) {
        if (hud.parent == null) return
        hud.stopTimer()
        hud.animate().cancel()
        if (!animated) {
            hudLeaving = false
            hudParams = null
            remove(hud)
            events?.onHudDismissed()
            return
        }
        hudLeaving = true
        hud.animate().alpha(0f).setDuration(Tuning.HUD_EXIT_MS.toLong()).withEndAction {
            hudLeaving = false
            hudParams = null
            remove(hud)
            events?.onHudDismissed()
        }.start()
    }

    fun dismissHudImmediately() {
        if (hud.parent == null) return
        hud.animate().cancel()
        hud.stopTimer()
        hudLeaving = false
        hudParams = null
        remove(hud)
    }

    /** Mirrors an important tooltip message into the HUD status line while it is open. */
    fun setHudStatus(message: String?) {
        if (!isHudShowing) return
        hud.setStatus(message)
        val params = hudParams ?: return
        hud.measure(
            View.MeasureSpec.makeMeasureSpec(params.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        params.height = hud.measuredHeight.coerceAtLeast(service.dp(44))
        params.y = geometry().fitY(params.y, params.height)
        try {
            wm.updateViewLayout(hud, params)
        } catch (_: IllegalArgumentException) {
            // The HUD was removed while the status was being applied.
        }
    }

    /**
     * Clears the screen of everything Serifu draws except the pill, which the
     * pipeline masks out. The HUD and the tooltip carry text of their own, and the
     * recogniser would read it as part of the page. Pair with [endScreenshot].
     */
    suspend fun prepareScreenshot() {
        dismissHudImmediately()
        // A screenshot this one replaces may still be about to bring the tooltip back.
        tooltip.removeCallbacks(tooltipReturn)
        if (tooltip.parent != null) {
            tooltipHeldBack = true
            if (tooltip.visibility == View.VISIBLE) {
                tooltip.visibility = View.INVISIBLE
                lastWindowGoneAtMs = SystemClock.uptimeMillis()
            }
        }
        canvas.awaitOffScreen()
        val wait = lastWindowGoneAtMs + Tuning.OFFSCREEN_SAFE_MS - SystemClock.uptimeMillis()
        if (wait > 0) delay(wait)
    }

    /** Puts back the tooltip [prepareScreenshot] hid. Callable from any thread. */
    fun endScreenshot() {
        if (!tooltipHeldBack) return
        tooltipHeldBack = false
        tooltip.post(tooltipReturn)
    }

    fun showTooltip(message: String, onClick: (() -> Unit)? = null) {
        tooltip.setMessage(message)
        tooltip.visibility = View.VISIBLE
        if (onClick != null) {
            tooltip.isClickable = true
            tooltip.setOnClickListener {
                dismissTooltip()
                onClick()
            }
        } else {
            tooltip.setOnClickListener(null)
            tooltip.isClickable = false
        }
        val pillRect = pillRectOnScreen() ?: return
        val geo = geometry()
        tooltip.tailOnEnd = pillRect.centerX >= geo.width / 2
        val width = tooltip.measuredWidthPx()
        val height = tooltip.measuredHeightPx()
        val flags = if (onClick != null) {
            FLAG_NOT_FOCUSABLE or FLAG_NOT_TOUCH_MODAL or FLAG_LAYOUT_IN_SCREEN or FLAG_LAYOUT_NO_LIMITS
        } else {
            FLAG_NOT_FOCUSABLE or FLAG_NOT_TOUCHABLE or FLAG_LAYOUT_IN_SCREEN or FLAG_LAYOUT_NO_LIMITS
        }
        val params = window(
            width,
            height,
            flags,
        )
        val gap = service.dp(8)
        params.x = if (tooltip.tailOnEnd) pillRect.left - width - gap else pillRect.right + gap
        params.y = geo.fitY(pillRect.centerY - height / 2, height)
        if (tooltip.parent == null) wm.addView(tooltip, params) else wm.updateViewLayout(tooltip, params)
        tooltip.removeCallbacks(tooltipDismiss)
        tooltip.postDelayed(tooltipDismiss, service.timeToAct(Tuning.TOOLTIP_DISMISS_MS))
    }

    fun dismissTooltip() {
        tooltip.removeCallbacks(tooltipDismiss)
        tooltip.setOnClickListener(null)
        tooltip.isClickable = false
        remove(tooltip)
    }

    fun reposition(side: PillSide, yFraction: Float) {
        dismissHudImmediately()
        pill.moveTo(side, yFraction)
    }

    fun pillRectOnScreen(): IntRect? {
        if (!attached || pill.visibility != View.VISIBLE || pill.width == 0) return null
        val location = IntArray(2)
        pill.getLocationOnScreen(location)
        return IntRect(location[0], location[1], location[0] + pill.width, location[1] + pill.height)
    }

    fun systemBars(): VerticalInsets {
        // Overlay windows are laid out over the bars, so some systems (One UI on
        // Android 16) report no bar insets to them. The display's own metrics and
        // the cutout still do.
        val types = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        val sources = listOfNotNull(
            canvas.rootWindowInsets,
            pill.rootWindowInsets,
            wm.maximumWindowMetrics.windowInsets,
        ).map { it.getInsetsIgnoringVisibility(types) }
        return VerticalInsets(sources.maxOfOrNull { it.top } ?: 0, sources.maxOfOrNull { it.bottom } ?: 0)
    }

    /**
     * AccessibilityService is not a visual context on Android 11+, so `service.display`
     * throws. Ask DisplayManager for the default display instead.
     */
    fun rotation(): Int {
        val display = service.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
        return display?.rotation ?: Surface.ROTATION_0
    }

    override fun geometry(): ScreenGeometry {
        val bounds = wm.currentWindowMetrics.bounds
        val bars = systemBars()
        return ScreenGeometry(bounds.width(), bounds.height(), bars.top, bars.bottom)
    }

    override fun updateLayout(params: WindowManager.LayoutParams) {
        if (pill.parent != null) wm.updateViewLayout(pill, params)
        // The HUD hangs off the pill, so it cannot stay where the pill used to be.
        if (isHudShowing) dismissHud(animated = true)
    }

    override fun onTap() = events?.onPillTap() ?: Unit

    override fun onOutside() = events?.onPillOutside() ?: Unit

    override fun onDoubleTap() = events?.onPillDoubleTap() ?: Unit

    override fun onHold(held: Boolean) = events?.onPillHold(held) ?: Unit

    override fun onDocked(side: PillSide, yFraction: Float) {
        events?.onPillDocked(side, yFraction)
    }

    override fun hapticsEnabled(): Boolean = events?.hapticsEnabled() == true

    override fun onSource(language: SourceLanguage) {
        events?.onSource(language)
    }

    override fun onMode(mode: TriggerMode) {
        events?.onMode(mode)
    }

    override fun onPauseToggle() {
        events?.onPauseToggle()
    }

    override fun onPeek(held: Boolean) {
        events?.onPeek(held)
    }

    override fun onOpenApp() {
        events?.onOpenApp()
    }

    override fun onOpenLanguages() {
        events?.onOpenLanguages()
    }

    override fun onDismiss() {
        dismissHud(animated = true)
    }

    private fun window(width: Int, height: Int, flags: Int): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
        }

    private fun remove(view: View) {
        if (view.parent != null) {
            lastWindowGoneAtMs = SystemClock.uptimeMillis()
            try {
                wm.removeView(view)
            } catch (_: IllegalArgumentException) {
                // Already detached.
            }
        }
    }

    private companion object {
        const val FLAG_NOT_FOCUSABLE = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        const val FLAG_NOT_TOUCHABLE = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        const val FLAG_NOT_TOUCH_MODAL = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        const val FLAG_WATCH_OUTSIDE_TOUCH = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        const val FLAG_LAYOUT_IN_SCREEN = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        const val FLAG_LAYOUT_NO_LIMITS = WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        const val PILL_FLAGS = FLAG_NOT_FOCUSABLE or FLAG_NOT_TOUCH_MODAL or FLAG_WATCH_OUTSIDE_TOUCH or
            FLAG_LAYOUT_IN_SCREEN or FLAG_LAYOUT_NO_LIMITS
    }
}
