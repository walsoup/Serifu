package app.walsoup.serifu.service

import android.view.accessibility.AccessibilityEvent

class EventRouter {
    data class State(
        val foregroundPackage: String? = null,
        val obscured: Boolean = false,
        val reader: Boolean = false,
    )

    fun reduce(
        state: State,
        eventType: Int,
        packageName: String?,
        className: String?,
        readers: Set<String>,
        ownPackage: String,
        imePackage: String?,
    ): State {
        val pkg = packageName ?: return state
        if (pkg == ownPackage) {
            val name = className.orEmpty()
            return when {
                // Test page is a reader. The companion activity is not.
                // Overlay windows share the package and must not steal foreground.
                name.endsWith("TestPageActivity") ->
                    state.copy(foregroundPackage = pkg, obscured = false, reader = true)
                name.endsWith("MainActivity") ->
                    state.copy(foregroundPackage = pkg, obscured = false, reader = false)
                else -> state
            }
        }
        if (pkg == SYSTEM_UI || (imePackage != null && pkg == imePackage)) {
            // Only a new window covers the page. The clock ticking in the status
            // bar is a content change and must not park AUTO until the next scroll.
            if (eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return state
            return state.copy(obscured = true)
        }
        val isReaderPkg = pkg in readers
        // True foreground comes only from TYPE_WINDOW_STATE_CHANGED. A
        // configured reader in the background used to rebrand any event as
        // foreground, which then let its next scroll nudge and its window
        // events resume translation over another app.
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (isReaderPkg) {
                val name = className.orEmpty()
                val activityWindow = name.endsWith("Activity")
                if (!activityWindow && pkg != state.foregroundPackage) {
                    return state
                }
                return state.copy(foregroundPackage = pkg, obscured = false, reader = true)
            }
            return state.copy(foregroundPackage = pkg, obscured = false, reader = false)
        }
        if (isReaderPkg && pkg == state.foregroundPackage) {
            return state.copy(obscured = false, reader = true)
        }
        return state
    }

    private companion object {
        const val SYSTEM_UI = "com.android.systemui"
    }
}
