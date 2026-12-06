package app.walsoup.serifu.service

import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import app.serifu.core.coordinator.Event
import app.serifu.core.coordinator.Phase
import app.serifu.core.model.TriggerMode
import app.walsoup.serifu.SerifuApp
import app.walsoup.serifu.coordinator.TranslationCoordinator
import app.walsoup.serifu.overlay.emptyPage
import app.walsoup.serifu.settings.Settings
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class SerifuAccessibilityServiceScrollTest {
    @Test
    fun zeroDeltaScrollDoesNotHideOrCancelGrace() {
        val service = connectedService()
        val coordinator = readyCoordinator(service, "app.mihon")
        coordinator.showLetteringForTest(emptyPage())
        coordinator.onPillOutside()
        assertTrue(coordinator.isScrollHideGraceActive())

        service.onAccessibilityEvent(scrolled("app.mihon", dx = 0, dy = 0, className = "android.webkit.WebView"))
        assertTrue(coordinator.isScrollHideGraceActive())
        assertTrue(coordinator.canvasForTest.isShowing)
        assertEquals(0f, coordinator.canvasForTest.drawShiftY, 0.01f)
    }

    @Test
    fun scrollFromBackgroundConfiguredReaderDoesNotNudge() {
        val service = connectedService()
        val coordinator = readyCoordinator(service, "app.mihon")
        coordinator.showLetteringForTest(emptyPage())

        service.onAccessibilityEvent(
            scrolled("app.tachiyomi", dx = 0, dy = 80, className = "androidx.recyclerview.widget.RecyclerView"),
        )
        assertTrue(coordinator.canvasForTest.isShowing)
        assertEquals(0f, coordinator.canvasForTest.drawShiftY, 0.01f)
    }

    @Test
    fun configuredReaderInBackgroundDoesNotNudgeAfterPresencePoisonAttempt() {
        val service = connectedService()
        val app = RuntimeEnvironment.getApplication() as SerifuApp
        seedConfiguredReader(app, "app.mihon")
        val coordinator = coordinatorOverOtherApp(service, app, otherPkg = "com.android.chrome")
        coordinator.showLetteringForTest(emptyPage())
        coordinator.recordEventsForTest = true
        coordinator.sentEventsForTest.clear()

        service.onAccessibilityEvent(
            scrolled("app.mihon", dx = 0, dy = 40, className = "androidx.recyclerview.widget.RecyclerView"),
        )
        shadowOf(Looper.getMainLooper()).idle()
        service.onAccessibilityEvent(
            scrolled("app.mihon", dx = 0, dy = 80, className = "androidx.recyclerview.widget.RecyclerView"),
        )
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("com.android.chrome", app.readerPresence.value.foregroundPackage)
        assertFalse(app.readerPresence.value.reader)
        assertEquals(0f, coordinator.canvasForTest.drawShiftY, 0.01f)
        assertFalse(foregroundReaderStarted(coordinator))
    }

    @Test
    fun backgroundConfiguredReaderWindowDoesNotShowOrStartTranslation() {
        val service = connectedService()
        val app = RuntimeEnvironment.getApplication() as SerifuApp
        seedConfiguredReader(app, "app.mihon")
        val coordinator = coordinatorOverOtherApp(service, app, otherPkg = "com.android.chrome")
        coordinator.recordEventsForTest = true
        coordinator.sentEventsForTest.clear()

        service.onAccessibilityEvent(
            windowContent("app.mihon", "androidx.recyclerview.widget.RecyclerView"),
        )
        shadowOf(Looper.getMainLooper()).idle()
        service.onAccessibilityEvent(
            windowState("app.mihon", "android.widget.FrameLayout"),
        )
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("com.android.chrome", app.readerPresence.value.foregroundPackage)
        assertFalse(app.readerPresence.value.reader)
        assertFalse(coordinator.canvasForTest.isShowing)
        assertTrue(coordinator.phaseForTest is Phase.Off)
        assertFalse(foregroundReaderStarted(coordinator))
    }

    @Test
    fun openingConfiguredReaderStillStartsTranslation() {
        val service = connectedService()
        val app = RuntimeEnvironment.getApplication() as SerifuApp
        seedConfiguredReader(app, "app.mihon")
        val coordinator = coordinatorOverOtherApp(service, app, otherPkg = "com.android.chrome")
        coordinator.recordEventsForTest = true
        coordinator.sentEventsForTest.clear()

        service.onAccessibilityEvent(
            windowState("app.mihon", "app.mihon.ui.reader.ReaderActivity"),
        )
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("app.mihon", app.readerPresence.value.foregroundPackage)
        assertTrue(app.readerPresence.value.reader)
        assertTrue(foregroundReaderStarted(coordinator))
        assertTrue(coordinator.phaseForTest is Phase.Settling)
    }

    private fun foregroundReaderStarted(coordinator: TranslationCoordinator): Boolean =
        coordinator.sentEventsForTest.any { it is Event.ForegroundChanged && it.isReader }

    private fun seedConfiguredReader(app: SerifuApp, pkg: String) {
        runBlocking {
            app.settingsRepository.update {
                it.copy(mode = TriggerMode.AUTO, readerPackages = setOf(pkg))
            }
            app.settingsRepository.settings.filterNotNull().first { pkg in it.readerPackages }
        }
    }

    private fun coordinatorOverOtherApp(
        service: SerifuAccessibilityService,
        app: SerifuApp,
        otherPkg: String,
    ): TranslationCoordinator {
        app.readerPresence.value = EventRouter.State(
            foregroundPackage = otherPkg,
            reader = false,
        )
        val coordinator = service.coordinator ?: error("coordinator")
        coordinator.pushSettings(Settings(mode = TriggerMode.AUTO, readerPackages = setOf("app.mihon")))
        coordinator.onScreenOn()
        coordinator.send(Event.ForegroundChanged(isReader = false))
        shadowOf(Looper.getMainLooper()).idle()
        return coordinator
    }

    private fun readyCoordinator(service: SerifuAccessibilityService, pkg: String): TranslationCoordinator {
        val app = RuntimeEnvironment.getApplication() as SerifuApp
        app.readerPresence.value = EventRouter.State(
            foregroundPackage = pkg,
            reader = true,
        )
        val coordinator = service.coordinator ?: error("coordinator")
        coordinator.pushSettings(Settings(mode = TriggerMode.AUTO))
        coordinator.onScreenOn()
        coordinator.send(Event.ForegroundChanged(isReader = true))
        shadowOf(Looper.getMainLooper()).idle()
        return coordinator
    }

    private fun connectedService(): SerifuAccessibilityService {
        val controller = Robolectric.buildService(SerifuAccessibilityService::class.java).create()
        val service = controller.get()
        service.connectForTest()
        return service
    }

    private fun scrolled(
        packageName: String,
        dx: Int,
        dy: Int,
        className: String,
    ): AccessibilityEvent {
        val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_VIEW_SCROLLED)
        event.packageName = packageName
        event.className = className
        event.scrollDeltaX = dx
        event.scrollDeltaY = dy
        return event
    }

    private fun windowState(packageName: String, className: String): AccessibilityEvent {
        val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        event.packageName = packageName
        event.className = className
        return event
    }

    private fun windowContent(packageName: String, className: String): AccessibilityEvent {
        val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        event.packageName = packageName
        event.className = className
        return event
    }
}
