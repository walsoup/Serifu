package app.walsoup.serifu.settings

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import app.serifu.core.model.SourceLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** A file cut short by a dying phone would otherwise crash every launch until app data is cleared. */
private val Context.serifuSettingsDataStore by preferencesDataStore(
    name = "serifu_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

object KnownReaders {
    private val catalog = listOf(
        "app.mihon",
        "org.koitharu.kotatsu",
        "eu.kanade.tachiyomi.sy",
        "eu.kanade.tachiyomi.j2k",
    )

    /** Manga, comic, and ebook packages beyond the original short catalog. */
    val extraPackages: Set<String> = setOf(
        "eu.kanade.tachiyomi",
        "eu.kanade.tachiyomi.az",
        "eu.kanade.tachiyomi.nek",
        "xyz.jmir.tachiyomi.mi",
        "app.komikku",
        "app.anikku",
        "ani.dantotsu",
        "com.naver.linewebtoon",
        "com.lezhin.comics",
        "com.viz.wsj.android",
        "com.marvel.comics",
        "com.comixology.comics",
        "com.kakao.page",
        "com.nhn.android.webtoon",
        "com.amazon.kindle",
        "com.google.android.apps.books",
        "org.readera",
        "org.readera.premium",
        "com.flyersoft.moonreader",
        "com.flyersoft.moonreaderp",
        "org.geometerplus.zlibrary.ui.android",
        "com.foobnix.pdf.reader",
        "org.coolreader",
        "com.github.axet.bookreader",
        "com.kobobooks.android",
        "org.koreader.launcher",
        "app.shosetsu.android",
        "com.artifex.mupdf.viewer.app",
        "com.adobe.reader",
    )

    /** Browsers stay listed as known but are never auto-enabled: any web page
     * would otherwise get capture in AUTO mode on first run. Explicit opt-in. */
    val browsers: Set<String> = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "org.chromium.chrome",
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "org.mozilla.fennec_fdroid",
        "com.brave.browser",
        "com.opera.browser",
        "com.opera.mini.native",
        "com.microsoft.emmx",
        "com.sec.android.app.sbrowser",
        "com.kiwibrowser.browser",
        "com.vivaldi.browser",
        "com.duckduckgo.mobile.android",
    )

    /**
     * VPNs, password managers, and system tools. Hidden from the default
     * reader list; a search can still find one if the name matches.
     */
    val denied: Set<String> = setOf(
        "com.nordvpn.android",
        "com.expressvpn.vpn",
        "com.surfshark.vpnclient.android",
        "com.privateinternetaccess.android",
        "com.protonvpn.android",
        "com.mullvad.mullvadvpn",
        "com.tailscale.ipn",
        "com.wireguard.android",
        "org.wireguard.android",
        "de.blinkt.openvpn",
        "net.openvpn.openvpn",
        "com.windscribe.vpn",
        "org.torproject.android",
        "com.cloudflare.onedotonedotonedotone",
        "com.cisco.anyconnect.vpn.android.avf",
        "com.x8bit.bitwarden",
        "com.lastpass.lpandroid",
        "com.onepassword.android",
        "com.agilebits.onepassword",
        "com.dashlane",
        "proton.android.pass",
        "com.proton.pass.android",
        "com.enpass.enpass",
        "com.authy.authy",
        "com.google.android.apps.authenticator2",
        "keepass2android.keepass2android",
        "com.twofasapp",
        "com.android.settings",
        "com.android.vending",
        "com.google.android.gms",
        "com.android.systemui",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.android.shell",
        "com.google.android.apps.nexuslauncher",
        "com.android.launcher",
        "com.android.launcher3",
        "com.sec.android.app.launcher",
        "com.google.android.dialer",
        "com.android.dialer",
        "com.google.android.contacts",
        "com.google.android.calculator",
        "com.android.calculator2",
        "com.google.android.apps.photos",
        "com.google.android.apps.maps",
        "com.google.android.apps.messaging",
        "com.android.documentsui",
        "com.google.android.documentsui",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "com.google.android.googlequicksearchbox",
        "com.sec.android.app.samsungapps",
        "com.samsung.android.lool",
    )

    private val deniedKeywords = listOf(
        "vpn",
        "wireguard",
        "openvpn",
        "tailscale",
        "zerotier",
        "bitwarden",
        "keepass",
        "1password",
        "lastpass",
        "dashlane",
        "protonpass",
        "enpass",
        "authenticator",
        "launcher",
        "keyboard",
        "inputmethod",
        "packageinstaller",
        "systemui",
        "filemanager",
        "calculator",
        "deskclock",
        "alarmclock",
        "dialer",
        "settings",
    )

    val packages: List<String> = (catalog + extraPackages + browsers).distinct()

    /** Auto-seeded on first run: manga and book readers, never browsers or utilities. */
    val autoSeed: List<String> = packages.filter { it !in browsers && it !in denied }

    fun isDenied(packageName: String): Boolean {
        if (packageName in packages) return false
        if (packageName in denied) return true
        val id = packageName.lowercase()
        return deniedKeywords.any { it in id }
    }

    /** Exact display names shared by two or more apps. Those rows show the package id. */
    fun labelsThatNeedPackageId(labels: Collection<String>): Set<String> =
        labels.groupingBy { it }.eachCount().filterValues { it > 1 }.keys

    fun installed(context: Context): Set<String> = autoSeed.filter { pkg ->
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(pkg, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }.toSet()
}

class SettingsRepository(
    private val context: Context,
    scope: CoroutineScope,
    private val crypto: ApiKeyCrypto = ApiKeyCrypto(context),
) {
    val settings: StateFlow<Settings?> = context.serifuSettingsDataStore.data
        .map { prefs -> prefs.toSettings(defaultReaders(prefs), crypto::decrypt) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    suspend fun update(transform: (Settings) -> Settings) {
        context.serifuSettingsDataStore.edit { prefs ->
            val storedKey = prefs[SettingsKeys.aiApiKey].orEmpty()
            val plainKey = crypto.decrypt(storedKey)
            val current = prefs.toSettings(defaultReaders(prefs)) { plainKey }
            transform(current).writeTo(prefs) { nextKey ->
                // An unchanged key keeps its stored form. Encrypting again would add a
                // Keystore round trip to every slider step, and a key that would not
                // decrypt just now reads as blank but must survive. The exception is a
                // key stored in the clear, from before there was encryption.
                if (nextKey == plainKey && storedKey != plainKey) storedKey else crypto.encrypt(nextKey)
            }
        }
    }

    /** Asking about every known reader app is slow, so only when nothing is stored yet. */
    private fun defaultReaders(prefs: Preferences): Set<String> =
        if (SettingsKeys.readerPackages in prefs) emptySet() else KnownReaders.installed(context)
}

fun sourceLabel(language: SourceLanguage): String = language.englishName
