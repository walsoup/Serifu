package app.walsoup.serifu.ui.components

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class KnownReaderAppsTest {
    private val icon: ImageBitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
    private val reader = LaunchableApp("reader", "Reader", icon)
    private val other = LaunchableApp("other", "Other", icon)
    private val chosen = setOf("reader")

    @Test
    fun chosenReadersAreUnknownRatherThanMissingUntilLookedUp() {
        assertNull(knownReaderApps(chosen, override = null, found = null, cached = null))
        assertEquals(emptyList<LaunchableApp>(), knownReaderApps(chosen, null, FoundReaders(chosen, emptyList()), null))
        assertEquals(listOf(reader), knownReaderApps(chosen, null, FoundReaders(chosen, listOf(reader)), null))
    }

    @Test
    fun nothingChosenNeedsNoLookup() {
        assertEquals(emptyList<LaunchableApp>(), knownReaderApps(emptySet(), null, null, null))
    }

    @Test
    fun anOverrideDecidesAloneEvenWhenEmpty() {
        val found = FoundReaders(chosen, listOf(reader))
        assertEquals(emptyList<LaunchableApp>(), knownReaderApps(chosen, emptyList(), found, listOf(reader)))
        assertEquals(listOf(reader), knownReaderApps(chosen, listOf(other, reader), null, null))
    }

    @Test
    fun aLookupForAnEarlierChoiceIsNotUsed() {
        val stale = FoundReaders(setOf("other"), listOf(other))
        assertNull(knownReaderApps(chosen, null, stale, null))
        assertEquals(listOf(reader), knownReaderApps(chosen, null, stale, listOf(other, reader)))
    }
}
