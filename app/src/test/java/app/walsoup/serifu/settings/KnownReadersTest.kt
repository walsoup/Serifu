package app.walsoup.serifu.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KnownReadersTest {
    @Test
    fun browsersAreKnownButNeverAutoSeeded() {
        assertTrue(KnownReaders.packages.contains("com.android.chrome"))
        assertTrue(KnownReaders.packages.contains("org.mozilla.firefox"))
        assertTrue("com.android.chrome" in KnownReaders.browsers)
        assertFalse("com.android.chrome" in KnownReaders.autoSeed)
        assertFalse("org.mozilla.firefox" in KnownReaders.autoSeed)
        assertTrue("app.mihon" in KnownReaders.autoSeed)
    }

    @Test
    fun extraReadersAreSeededAndBrowsersStayOptIn() {
        assertTrue("com.amazon.kindle" in KnownReaders.extraPackages)
        assertTrue("com.amazon.kindle" in KnownReaders.autoSeed)
        assertTrue("com.brave.browser" in KnownReaders.browsers)
        assertTrue("com.brave.browser" in KnownReaders.packages)
        assertFalse("com.brave.browser" in KnownReaders.autoSeed)
    }

    @Test
    fun utilitiesStayOffTheDefaultList() {
        assertTrue(KnownReaders.isDenied("com.nordvpn.android"))
        assertTrue(KnownReaders.isDenied("com.mullvad.mullvadvpn"))
        assertTrue(KnownReaders.isDenied("com.tailscale.ipn"))
        assertTrue(KnownReaders.isDenied("com.privateinternetaccess.android"))
        assertTrue(KnownReaders.isDenied("org.torproject.android"))
        assertTrue(KnownReaders.isDenied("com.x8bit.bitwarden"))
        assertTrue(KnownReaders.isDenied("com.agilebits.onepassword"))
        assertTrue(KnownReaders.isDenied("com.authy.authy"))
        assertTrue(KnownReaders.isDenied("com.google.android.apps.photos"))
        assertTrue(KnownReaders.isDenied("com.google.android.apps.maps"))
        assertTrue(KnownReaders.isDenied("com.google.android.apps.messaging"))
        assertTrue(KnownReaders.isDenied("com.android.settings"))
        assertFalse(KnownReaders.isDenied("app.mihon"))
        assertFalse(KnownReaders.isDenied("org.koreader.launcher"))
        assertFalse("com.nordvpn.android" in KnownReaders.autoSeed)
        assertFalse("com.android.settings" in KnownReaders.packages)
    }

    @Test
    fun packageIdIsForExactDuplicateNamesOnly() {
        val labels = KnownReaders.labelsThatNeedPackageId(listOf("Reader", "Mihon", "Reader", "reader"))
        assertTrue(labels == setOf("Reader"))
    }
}
