package app.walsoup.serifu.overlay

import android.content.Context
import android.view.accessibility.AccessibilityManager

/** [defaultMs], or longer when Android's "Time to take action" setting asks for it. */
internal fun Context.timeToAct(defaultMs: Long): Long {
    val manager = getSystemService(AccessibilityManager::class.java) ?: return defaultMs
    return manager.getRecommendedTimeoutMillis(
        defaultMs.toInt(),
        AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS,
    ).toLong()
}
