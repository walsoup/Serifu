package app.walsoup.serifu.service

import android.view.accessibility.AccessibilityEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EventRouterTest {
    private val router = EventRouter()
    private val readers = setOf("app.mihon")

    @Test
    fun readerClearsObscured() {
        val obscured = EventRouter.State(foregroundPackage = "app.mihon", obscured = true, reader = true)
        val next = router.reduce(
            obscured,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            "app.mihon",
            "reader.ReaderActivity",
            readers,
            ownPackage = "app.walsoup.serifu",
            imePackage = "com.google.android.inputmethod.latin",
        )
        assertEquals("app.mihon", next.foregroundPackage)
        assertTrue(next.reader)
        assertFalse(next.obscured)
    }

    @Test
    fun systemUiAndImeObscureWithoutDroppingTheReader() {
        val reading = EventRouter.State(foregroundPackage = "app.mihon", reader = true)
        val shade = router.reduce(
            reading,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            "com.android.systemui",
            "Shade",
            readers,
            "app.walsoup.serifu",
            imePackage = "com.ime",
        )
        assertTrue(shade.obscured)
        assertTrue(shade.reader)
        assertEquals("app.mihon", shade.foregroundPackage)
        val ime = router.reduce(
            reading,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            "com.ime",
            "Ime",
            readers,
            "app.walsoup.serifu",
            imePackage = "com.ime",
        )
        assertTrue(ime.obscured)
        assertEquals("app.mihon", ime.foregroundPackage)
    }

    @Test
    fun companionHidesAndTestPageCountsAsAReader() {
        val reading = EventRouter.State(foregroundPackage = "app.mihon", reader = true)
        val home = router.reduce(
            reading,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            "app.walsoup.serifu",
            "app.walsoup.serifu.ui.MainActivity",
            readers,
            "app.walsoup.serifu",
            null,
        )
        assertFalse(home.reader)
        assertEquals("app.walsoup.serifu", home.foregroundPackage)
        val overlay = router.reduce(
            reading,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            "app.walsoup.serifu",
            "android.widget.FrameLayout",
            readers,
            "app.walsoup.serifu",
            null,
        )
        assertTrue(overlay.reader)
        assertEquals("app.mihon", overlay.foregroundPackage)
        val testPage = router.reduce(
            home,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            "app.walsoup.serifu",
            "app.walsoup.serifu.ui.testpage.TestPageActivity",
            readers,
            "app.walsoup.serifu",
            null,
        )
        assertTrue(testPage.reader)
    }

    @Test
    fun anotherAppOnWindowChangeIsNotAReader() {
        val reading = EventRouter.State(foregroundPackage = "app.mihon", reader = true)
        val next = router.reduce(
            reading,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            "com.android.settings",
            "Settings",
            readers,
            "app.walsoup.serifu",
            null,
        )
        assertFalse(next.reader)
        assertEquals("com.android.settings", next.foregroundPackage)
        val ignored = router.reduce(
            reading,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            "com.android.settings",
            "Settings",
            readers,
            "app.walsoup.serifu",
            null,
        )
        assertTrue(ignored.reader)
        assertEquals("app.mihon", ignored.foregroundPackage)
    }

    @Test
    fun backgroundReaderScrollDoesNotStealTrueForeground() {
        val chrome = EventRouter.State(foregroundPackage = "com.android.chrome", reader = false)
        val next = router.reduce(
            chrome,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            "app.mihon",
            "androidx.recyclerview.widget.RecyclerView",
            readers,
            "app.walsoup.serifu",
            null,
        )
        assertFalse(next.reader)
        assertEquals("com.android.chrome", next.foregroundPackage)
    }

    @Test
    fun backgroundReaderContentChangeDoesNotStealTrueForeground() {
        val chrome = EventRouter.State(foregroundPackage = "com.android.chrome", reader = false)
        val next = router.reduce(
            chrome,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            "app.mihon",
            "androidx.recyclerview.widget.RecyclerView",
            readers,
            "app.walsoup.serifu",
            null,
        )
        assertFalse(next.reader)
        assertEquals("com.android.chrome", next.foregroundPackage)
    }

    @Test
    fun backgroundReaderNonActivityWindowDoesNotStealTrueForeground() {
        val chrome = EventRouter.State(foregroundPackage = "com.android.chrome", reader = false)
        val next = router.reduce(
            chrome,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            "app.mihon",
            "android.widget.FrameLayout",
            readers,
            "app.walsoup.serifu",
            null,
        )
        assertFalse(next.reader)
        assertEquals("com.android.chrome", next.foregroundPackage)
    }

    @Test
    fun readerActivityWindowTakesTrueForeground() {
        val chrome = EventRouter.State(foregroundPackage = "com.android.chrome", reader = false)
        val next = router.reduce(
            chrome,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            "app.mihon",
            "app.mihon.ui.reader.ReaderActivity",
            readers,
            "app.walsoup.serifu",
            null,
        )
        assertTrue(next.reader)
        assertEquals("app.mihon", next.foregroundPackage)
        assertFalse(next.obscured)
    }

    @Test
    fun statusBarRedrawsDoNotObscureThePage() {
        val reading = EventRouter.State(foregroundPackage = "app.mihon", reader = true)
        for (pkg in listOf("com.android.systemui", "com.ime")) {
            for (type in listOf(
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
                AccessibilityEvent.TYPE_VIEW_SCROLLED,
            )) {
                val next = router.reduce(
                    reading, type, pkg, "android.widget.FrameLayout", readers, "app.walsoup.serifu", "com.ime",
                )
                assertEquals("$pkg type=$type", reading, next)
            }
        }
    }
}
