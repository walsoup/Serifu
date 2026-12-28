package app.walsoup.serifu.ui.components

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

data class LaunchableApp(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap,
)

/** The largest size any reader list draws an icon at. */
private const val ICON_DP = 36

/** Every launchable app, or only [packageName]'s entry when given. */
fun loadLaunchableApps(context: Context, packageName: String? = null): List<LaunchableApp> {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
    val resolved = if (Build.VERSION.SDK_INT >= 33) {
        context.packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.queryIntentActivities(intent, 0)
    }
    // In pixels of this screen: a fixed 48 px was stretched to more than twice its size.
    val iconPx = (ICON_DP * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
    return resolved.mapNotNull { info ->
        val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
        val label = info.loadLabel(context.packageManager).toString()
        val bitmap = info.loadIcon(context.packageManager).toBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888)
        LaunchableApp(pkg, label.ifBlank { pkg }, bitmap.asImageBitmap())
    }.distinctBy { it.packageName }
}

/**
 * Screenshot tests set this so reader lists stay on a fixed fixture instead of
 * querying whatever packages the device happens to expose. Null keeps the
 * package-manager lookup.
 */
val LocalLaunchableAppsOverride = staticCompositionLocalOf<List<LaunchableApp>?> { null }

private object LaunchableAppsCache {
    private const val TTL_MS = 60_000L

    @Volatile
    var apps: List<LaunchableApp>? = null
        private set

    @Volatile
    var loadedAtMs: Long = 0L
        private set

    fun isFresh(nowMs: Long = android.os.SystemClock.elapsedRealtime()): Boolean =
        apps != null && (nowMs - loadedAtMs) < TTL_MS

    fun store(list: List<LaunchableApp>, nowMs: Long = android.os.SystemClock.elapsedRealtime()) {
        apps = list
        loadedAtMs = nowMs
    }
}

/** Loads launchable apps off the main thread; empty until loaded. */
@Composable
fun rememberLaunchableApps(): List<LaunchableApp> {
    LocalLaunchableAppsOverride.current?.let { return it }
    val context = LocalContext.current
    val apps by produceState(LaunchableAppsCache.apps ?: emptyList(), context) {
        if (!LaunchableAppsCache.isFresh()) {
            val loaded = withContext(Dispatchers.IO) { loadLaunchableApps(context) }
            LaunchableAppsCache.store(loaded)
            value = loaded
        }
    }
    return apps
}

/** The launchable apps found for a set of chosen [packages]. */
internal data class FoundReaders(val packages: Set<String>, val apps: List<LaunchableApp>)

/**
 * The launchable apps among [packages], or null while that is still unknown, so a
 * chosen reader never shows as missing before it has been looked up. Never touches
 * the package manager itself.
 */
internal fun knownReaderApps(
    packages: Set<String>,
    override: List<LaunchableApp>?,
    found: FoundReaders?,
    cached: List<LaunchableApp>?,
): List<LaunchableApp>? = when {
    override != null -> override.filter { it.packageName in packages }
    packages.isEmpty() -> emptyList()
    found?.packages == packages -> found.apps
    else -> cached?.filter { it.packageName in packages }
}

/**
 * The launchable apps among [packages]; null until known. The few chosen ones are
 * looked up first, off the main thread, and the full list is refreshed after that.
 */
@Composable
fun rememberReaderApps(packages: Set<String>): List<LaunchableApp>? {
    val override = LocalLaunchableAppsOverride.current
    val context = LocalContext.current
    val found by produceState<FoundReaders?>(null, packages, context, override) {
        if (override != null || packages.isEmpty() || LaunchableAppsCache.isFresh()) return@produceState
        if (LaunchableAppsCache.apps == null) {
            value = FoundReaders(packages, withContext(Dispatchers.IO) { packages.flatMap { loadLaunchableApps(context, it) } })
        }
        val all = withContext(Dispatchers.IO) { loadLaunchableApps(context) }
        LaunchableAppsCache.store(all)
        value = FoundReaders(packages, all.filter { it.packageName in packages })
    }
    return remember(packages, override, found) {
        knownReaderApps(packages, override, found, LaunchableAppsCache.apps)
    }
}
