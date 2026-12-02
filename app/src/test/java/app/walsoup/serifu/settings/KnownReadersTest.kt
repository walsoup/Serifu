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
        assertTrue(KnownReaders.isDenied("com.x8bit.bitwarden"))
        assertTrue(KnownReaders.isDenied("com.android.settings"))
        assertFalse(KnownReaders.isDenied("app.mihon"))
        assertFalse("com.nordvpn.android" in KnownReaders.autoSeed)
        assertFalse("com.android.settings" in KnownReaders.packages)
    }

    @Test
    fun packageIdIsForExactDuplicateNamesOnly() {
        val labels = KnownReaders.labelsThatNeedPackageId(listOf("Reader", "Mihon", "Reader", "reader"))
        assertTrue(labels == setOf("Reader"))
    }
}
