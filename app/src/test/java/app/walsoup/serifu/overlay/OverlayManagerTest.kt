package app.walsoup.serifu.overlay

import android.os.Looper
import android.view.View
import android.view.WindowManager
import app.serifu.core.Tuning
import app.serifu.core.model.SourceLanguage
import app.serifu.core.model.TriggerMode
import app.walsoup.serifu.service.SerifuAccessibilityService
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class OverlayManagerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var overlays: OverlayManager
    private val tooltip: View get() = overlays.tooltipForTest

    @Before
    fun attach() {
        overlays = OverlayManager(Robolectric.buildService(SerifuAccessibilityService::class.java).create().get())
        overlays.attach()
        advance(500)
    }

    @After
    fun detach() {
        scope.cancel()
        overlays.detach()
    }

    @Test
    fun theTooltipStaysOutOfTheScreenshot() {
        overlays.showTooltip("Translating this page once.")
        advance(100)
        assertEquals(View.VISIBLE, tooltip.visibility)

        val ready = scope.launch { overlays.prepareScreenshot() }
        advance(Tuning.OFFSCREEN_SAFE_MS)
        assertTrue(ready.isCompleted)
        assertEquals(View.INVISIBLE, tooltip.visibility)

        overlays.endScreenshot()
        advance(0)
        assertEquals("the reader still gets to see it", View.VISIBLE, tooltip.visibility)
    }

    @Test
    fun aReplacedScreenshotDoesNotBringTheTooltipBackEarly() {
        overlays.showTooltip("Translating this page once.")
        advance(100)
        scope.launch { overlays.prepareScreenshot() }
        advance(Tuning.OFFSCREEN_SAFE_MS)

        overlays.endScreenshot()
        scope.launch { overlays.prepareScreenshot() }
        advance(Tuning.OFFSCREEN_SAFE_MS)
        assertEquals(View.INVISIBLE, tooltip.visibility)

        overlays.endScreenshot()
        advance(0)
        assertEquals(View.VISIBLE, tooltip.visibility)
    }

    /** A pill tap closes the HUD and takes the screenshot in one go. */
    @Test
    fun aHudThatJustClosedGetsTimeToLeaveTheScreen() {
        overlays.showHud(HUD)
        advance(500)
        assertTrue(overlays.isHudShowing)
        overlays.dismissHudImmediately()

        val ready = scope.launch { overlays.prepareScreenshot() }
        assertFalse("the compositor may still be showing the HUD", ready.isCompleted)
        advance(Tuning.OFFSCREEN_SAFE_MS)
        assertTrue(ready.isCompleted)
    }

    @Test
    fun aClearScreenIsPhotographedWithoutWaiting() {
        assertTrue(scope.launch { overlays.prepareScreenshot() }.isCompleted)
    }

    @Test
    fun movingThePillClosesTheHud() {
        overlays.showHud(HUD)
        advance(500)
        assertTrue(overlays.isHudShowing)

        overlays.updateLayout(overlays.pill.layoutParams as WindowManager.LayoutParams)
        assertFalse(overlays.isHudShowing)
    }

    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private companion object {
        val HUD = HudModel(source = SourceLanguage.JA, mode = TriggerMode.AUTO, paused = false)
    }
}
