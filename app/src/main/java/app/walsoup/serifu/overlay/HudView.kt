package app.walsoup.serifu.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import app.serifu.core.Tuning
import app.serifu.core.model.SourceLanguage
import app.serifu.core.model.TriggerMode
import app.walsoup.serifu.R
import app.walsoup.serifu.ui.components.DarkPalette
import app.walsoup.serifu.ui.components.LightPalette
import androidx.compose.ui.graphics.toArgb
import android.view.animation.PathInterpolator

data class HudModel(
    val source: SourceLanguage,
    val mode: TriggerMode,
    val paused: Boolean,
    val phaseLabel: String? = null,
    val engineLabel: String? = null,
)

interface HudHost {
    fun onSource(language: SourceLanguage)
    fun onMode(mode: TriggerMode)
    fun onPauseToggle()
    fun onPeek(held: Boolean)
    fun onOpenApp()
    fun onOpenLanguages()
    fun onDismiss()
}

/**
 * Overlay tokens mirrored from `LightPalette` / `DarkPalette` in
 * `ui/components/ModelUi.kt`. Overlay Views are not Compose, so the resolved
 * values are read from the palette objects rather than ad-hoc literals.
 */
private data class HudPalette(
    val surface: Int,
    val text: Int,
    val textSecondary: Int,
    val hairline: Int,
    val primary: Int,
    val onPrimary: Int,
    val primaryPressed: Int,
)

private fun pressed(primary: Int): Int = (primary and 0x00FFFFFF) or 0x33000000

private val LightHudPalette = HudPalette(
    surface = LightPalette.surface.toArgb(),
    text = LightPalette.text.toArgb(),
    textSecondary = LightPalette.textSecondary.toArgb(),
    hairline = LightPalette.hairline.toArgb(),
    primary = LightPalette.primary.toArgb(),
    onPrimary = LightPalette.onPrimary.toArgb(),
    primaryPressed = pressed(LightPalette.primary.toArgb()),
)

private val DarkHudPalette = HudPalette(
    surface = DarkPalette.surface.toArgb(),
    text = DarkPalette.text.toArgb(),
    textSecondary = DarkPalette.textSecondary.toArgb(),
    hairline = DarkPalette.hairline.toArgb(),
    primary = DarkPalette.primary.toArgb(),
    onPrimary = DarkPalette.onPrimary.toArgb(),
    primaryPressed = pressed(DarkPalette.primary.toArgb()),
)

private fun hudPalette(context: Context): HudPalette {
    val night = (context.resources.configuration.uiMode and
        android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
        android.content.res.Configuration.UI_MODE_NIGHT_YES
    return if (night) DarkHudPalette else LightHudPalette
}

class HudView(context: Context) : LinearLayout(context) {
    private var colors = hudPalette(context)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.surface }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = colors.hairline
        strokeWidth = dpF(1f)
    }
    private val panel = RectF()
    private val corner = dpF(12f)
    private var host: HudHost? = null
    var tailTowardEnd = false
    private val dismissRunnable = Runnable { host?.onDismiss() }
    private var statusContainer: LinearLayout? = null
    private var statusText: TextView? = null

    init {
        orientation = VERTICAL
        setWillNotDraw(false)
        isClickable = true
    }

    fun bind(host: HudHost) {
        this.host = host
    }

    fun render(model: HudModel) {
        refreshPalette()
        removeAllViews()
        statusContainer = null
        statusText = null
        val gap = dp(8)
        addView(statusRow(gap, model.phaseLabel))
        val langScroll = android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(16))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        val langRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            spaceSegments()
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, dp(48))
            SourceLanguage.entries.forEach { language ->
                val view = segment(language.nativeName, language == model.source, letterSpace = false, minWidthPx = dp(56)) {
                    host?.onSource(language)
                }
                addView(view)
                if (language == model.source) {
                    langScroll.post {
                        langScroll.smoothScrollTo((view.left - dp(16)).coerceAtLeast(0), 0)
                    }
                }
            }
        }
        langScroll.addView(langRow)
        addView(langScroll)
        addView(divider(gap))
        addView(row(gap).apply {
            addView(modeSegment(R.string.hud_mode_auto, TriggerMode.AUTO, model.mode))
            addView(modeSegment(R.string.hud_mode_manual, TriggerMode.MANUAL, model.mode))
            addView(modeSegment(R.string.hud_mode_off, TriggerMode.OFF, model.mode))
        })
        addView(divider(gap))
        addView(row(gap).apply {
            val pauseLabel = context.getString(if (model.paused) R.string.hud_resume else R.string.hud_pause)
            addView(segment(pauseLabel, selected = model.paused, letterSpace = false) { host?.onPauseToggle() })
            addView(peekSegment())
            addView(segment(context.getString(R.string.hud_open), selected = false, letterSpace = false) { host?.onOpenApp() })
        })
        if (model.engineLabel != null) {
            addView(divider(gap))
            addView(row(gap).apply {
                addView(TextView(context).apply {
                    text = model.engineLabel
                    gravity = Gravity.CENTER_VERTICAL
                    textSize = 11f
                    maxLines = 1
                    setTextColor(colors.textSecondary)
                    layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                })
                addView(
                    segment(
                        context.getString(R.string.hud_open_languages),
                        selected = false,
                        letterSpace = false,
                    ) { host?.onOpenLanguages() },
                )
            })
        }
        applyPadding()
        poke()
    }

    /** Updates the status/error line at the top of the HUD without rebuilding the controls. */
    fun setStatus(message: String?) {
        val container = statusContainer ?: return
        val text = statusText ?: return
        val has = !message.isNullOrBlank()
        container.visibility = if (has) VISIBLE else GONE
        text.visibility = if (has) VISIBLE else GONE
        text.text = message.orEmpty()
        if (has) poke()
    }

    /** The service outlives theme changes, so re-resolve the palette whenever the HUD is rebuilt. */
    private fun refreshPalette() {
        val next = hudPalette(context)
        if (next == colors) return
        colors = next
        fill.color = next.surface
        stroke.color = next.hairline
    }

    fun poke() {
        removeCallbacks(dismissRunnable)
        postDelayed(dismissRunnable, context.timeToAct(Tuning.HUD_DISMISS_MS))
    }

    fun stopTimer() {
        removeCallbacks(dismissRunnable)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                host?.onDismiss()
                return true
            }
            // Stay open for as long as a finger is down, dragging, or holding Peek.
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_POINTER_UP -> stopTimer()
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> poke()
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        stopTimer()
        super.onDetachedFromWindow()
    }

    override fun dispatchDraw(canvas: Canvas) {
        panel.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(panel, corner, corner, fill)
        val inset = stroke.strokeWidth / 2f
        panel.inset(inset, inset)
        canvas.drawRoundRect(panel, corner, corner, stroke)
        super.dispatchDraw(canvas)
    }

    private fun applyPadding() {
        val pad = dp(16)
        setPadding(pad, pad, pad, pad)
    }

    private fun row(gap: Int): LinearLayout = LinearLayout(context).apply {
        orientation = HORIZONTAL
        spaceSegments()
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(48))
        this.tag = gap
    }

    /** Space between segments only, so a row lines up with both edges of the panel. */
    private fun LinearLayout.spaceSegments() {
        showDividers = SHOW_DIVIDER_MIDDLE
        dividerDrawable = android.graphics.drawable.GradientDrawable().apply { setSize(dp(4), 0) }
    }

    private fun divider(gap: Int): LinearLayout = LinearLayout(context).apply {
        orientation = VERTICAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        addView(spacer(gap))
        addView(View(context).apply {
            setBackgroundColor(colors.hairline)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(1))
        })
        addView(spacer(gap))
    }

    private fun spacer(gap: Int): View = View(context).apply {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, gap)
    }

    private fun statusRow(gap: Int, label: String?): LinearLayout {
        val container = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        val text = statusLabel(label.orEmpty())
        container.addView(text)
        container.addView(spacer(gap))
        val has = !label.isNullOrBlank()
        container.visibility = if (has) VISIBLE else GONE
        text.visibility = if (has) VISIBLE else GONE
        statusContainer = container
        statusText = text
        return container
    }

    private fun statusLabel(value: String): TextView = TextView(context).apply {
        text = value
        textSize = 11f
        maxLines = 3
        setEllipsize(android.text.TextUtils.TruncateAt.END)
        setTextColor(colors.text)
        setPadding(dp(6), dp(6), dp(6), dp(6))
    }

    private fun modeSegment(labelRes: Int, mode: TriggerMode, current: TriggerMode): TextView =
        segment(context.getString(labelRes), mode == current, letterSpace = true) { host?.onMode(mode) }

    /**
     * Every segment of a row is the same width, so a larger font size has nowhere to
     * grow: without this, "Hold to peek" loses its last word.
     */
    private fun TextView.shrinkToFit(maxSp: Float) {
        val smallest = dp(8)
        val largest = sp(maxSp).toInt().coerceAtLeast(smallest + 1)
        setAutoSizeTextTypeUniformWithConfiguration(smallest, largest, 1, TypedValue.COMPLEX_UNIT_PX)
    }

    private fun segment(
        label: String,
        selected: Boolean,
        letterSpace: Boolean,
        minWidthPx: Int = 0,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        maxLines = 1
        if (minWidthPx > 0) textSize = 11.5f else shrinkToFit(if (label.length > 5) 10.5f else 11.5f)
        setPadding(dp(6), 0, dp(6), 0)
        isSelected = selected
        accessibilityDelegate = ButtonRole
        setTextColor(if (selected) colors.onPrimary else colors.text)
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dpF(7f)
            if (selected) {
                setColor(this@HudView.colors.primary)
            } else {
                setColor(android.graphics.Color.TRANSPARENT)
                setStroke(dp(1), this@HudView.colors.hairline)
            }
        }
        if (letterSpace) letterSpacing = 0.02f
        setOnClickListener { onClick() }
        val width = if (minWidthPx > 0) LayoutParams.WRAP_CONTENT else 0
        val weight = if (minWidthPx > 0) 0f else 1f
        layoutParams = LayoutParams(width, LayoutParams.MATCH_PARENT, weight)
        if (minWidthPx > 0) minimumWidth = minWidthPx
        contentDescription = label
    }

    /** Peek is hold-only, so the segment names the gesture instead of leaving it to discover. */
    private fun peekSegment(): TextView = TextView(context).apply {
        text = context.getString(R.string.hud_peek)
        gravity = Gravity.CENTER
        maxLines = 1
        shrinkToFit(10.5f)
        setPadding(dp(6), 0, dp(6), 0)
        setTextColor(colors.text)
        contentDescription = context.getString(R.string.hud_peek_description)
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dpF(7f)
            setColor(android.graphics.Color.TRANSPARENT)
            setStroke(dp(1), this@HudView.colors.hairline)
        }
        layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
        setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    (v.background as? android.graphics.drawable.GradientDrawable)?.setColor(colors.primaryPressed)
                    host?.onPeek(true)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    (v.background as? android.graphics.drawable.GradientDrawable)?.setColor(android.graphics.Color.TRANSPARENT)
                    host?.onPeek(false)
                    true
                }
                else -> false
            }
        }
    }

    /** The segments are styled TextViews; a screen reader should still call them buttons. */
    private object ButtonRole : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = android.widget.Button::class.java.name
        }
    }

    companion object {
        val ENTRANCE = PathInterpolator(0.4f, 0f, 0.2f, 1f)
    }
}
