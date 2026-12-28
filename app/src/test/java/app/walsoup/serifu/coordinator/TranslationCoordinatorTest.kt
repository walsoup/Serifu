package app.walsoup.serifu.coordinator

import android.os.Looper
import app.serifu.core.coordinator.Event
import app.serifu.core.model.SourceLanguage
import app.serifu.core.model.TriggerMode
import app.serifu.core.translate.EngineAvailability
import app.serifu.core.translate.EngineId
import app.serifu.core.translate.PageTranslationRequest
import app.serifu.core.translate.PageTranslationResult
import app.serifu.core.translate.TranslationEngine
import app.walsoup.serifu.capture.FrameConverter
import app.walsoup.serifu.capture.ScreenCapturer
import app.walsoup.serifu.ml.OcrEngine
import app.walsoup.serifu.overlay.LetteringRenderer
import app.walsoup.serifu.overlay.OverlayManager
import app.walsoup.serifu.overlay.emptyPage
import app.walsoup.serifu.service.EventRouter
import app.walsoup.serifu.service.SerifuAccessibilityService
import app.walsoup.serifu.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30])
class TranslationCoordinatorTest {

    private fun dummyTranslator() = object : TranslationEngine {
        override val id: EngineId = EngineId.MLKIT
        override suspend fun translatePage(request: PageTranslationRequest): PageTranslationResult =
            PageTranslationResult(EngineId.MLKIT, emptyMap())
        override suspend fun availability(source: SourceLanguage, target: String): EngineAvailability =
            EngineAvailability.Ready
        override fun close() {}
    }

    @Test
    fun hideForGestureUpdatesTimingsSafely() = runBlocking {
        val service = Robolectric.buildService(SerifuAccessibilityService::class.java).create().get()
        val overlays = OverlayManager(service)
        val capturer = ScreenCapturer(service, overlays, FrameConverter())
        val ocr = OcrEngine()
        val renderer = LetteringRenderer(service)
        val pipeline = PagePipeline(service, dummyTranslator(), renderer, ocr)

        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.Main)

        var publishedTimingsCount = 0
        val coordinator = TranslationCoordinator(
            scope = scope,
            context = service,
            overlays = overlays,
            capturer = capturer,
            ocr = ocr,
            pipeline = pipeline,
            presence = { EventRouter.State(reader = true) },
            writeSettings = {},
            clearObscuredFlag = {},
            openApp = {},
            notifyPermissionLost = {},
            publishTimings = { publishedTimingsCount++ },
        )

        coordinator.start()
        coordinator.pushSettings(Settings(mode = TriggerMode.AUTO))

        coordinator.hideForGesture()
        assertTrue(publishedTimingsCount >= 1)
        assertTrue(coordinator.timings.hideSamples >= 1)

        scope.cancel()
    }

    @Test
    fun screenOffStopsProcessingAndCancelsGeneration() = runBlocking {
        val service = Robolectric.buildService(SerifuAccessibilityService::class.java).create().get()
        val overlays = OverlayManager(service)
        val capturer = ScreenCapturer(service, overlays, FrameConverter())
        val ocr = OcrEngine()
        val renderer = LetteringRenderer(service)
        val pipeline = PagePipeline(service, dummyTranslator(), renderer, ocr)

        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.Main)

        val coordinator = TranslationCoordinator(
            scope = scope,
            context = service,
            overlays = overlays,
            capturer = capturer,
            ocr = ocr,
            pipeline = pipeline,
            presence = { EventRouter.State(reader = true) },
            writeSettings = {},
            clearObscuredFlag = {},
            openApp = {},
            notifyPermissionLost = {},
            publishTimings = {},
        )

        coordinator.start()
        coordinator.pushSettings(Settings(mode = TriggerMode.AUTO))

        assertTrue(coordinator.screenIsOn)
        coordinator.onScreenOff()
        assertFalse(coordinator.screenIsOn)

        coordinator.onScreenOn()
        assertTrue(coordinator.screenIsOn)

        scope.cancel()
    }

    @Test
    fun hiddenCanvasStaysHiddenOnScrollAfterVolumeAndCapture() = runBlocking {
        val env = harness()
        env.coordinator.showLetteringForTest(emptyPage())
        assertTrue(env.overlays.canvas.isShowing)

        env.coordinator.hideForGesture()
        assertFalse(env.overlays.canvas.isShowing)
        env.coordinator.trackScroll(0, 40)
        assertFalse(env.overlays.canvas.isShowing)
        assertEquals(0f, env.overlays.canvas.drawShiftY, 0.01f)

        env.now = 2_000L
        env.coordinator.send(Event.SettleElapsed)
        shadowOf(Looper.getMainLooper()).idle()
        env.overlays.canvas.showPage(emptyPage(), debug = false)
        assertTrue(env.overlays.canvas.isShowing)
        env.coordinator.trackScroll(0, 25, "capture")
        assertEquals(0f, env.overlays.canvas.drawShiftY, 0.01f)

        env.scope.cancel()
    }

    @Test
    fun scrollHideGraceIsCancelledByShowCurrentAndPillTap() = runBlocking {
        val env = harness()
        env.coordinator.showLetteringForTest(emptyPage())
        env.coordinator.onPillOutside()
        assertTrue(env.coordinator.isScrollHideGraceActive())
        env.coordinator.showLetteringForTest(emptyPage())
        assertFalse(env.coordinator.isScrollHideGraceActive())
        assertTrue(env.overlays.canvas.isShowing)

        env.coordinator.onPillOutside()
        assertTrue(env.coordinator.isScrollHideGraceActive())
        env.coordinator.onPillTap()
        assertFalse(env.coordinator.isScrollHideGraceActive())

        env.scope.cancel()
    }

    @Test
    fun nudgeIsBlockedWhileObscuredBackgroundOrCapturing() = runBlocking {
        var presence = EventRouter.State(reader = true)
        val env = harness(presence = { presence })
        env.coordinator.showLetteringForTest(emptyPage())
        env.coordinator.trackScroll(0, 20, "rv")
        assertEquals(-20f, env.overlays.canvas.drawShiftY, 0.01f)

        env.coordinator.showLetteringForTest(emptyPage())
        presence = EventRouter.State(reader = true, obscured = true)
        env.coordinator.trackScroll(0, 30, "obscured")
        assertFalse(env.overlays.canvas.isShowing)

        env.coordinator.showLetteringForTest(emptyPage())
        presence = EventRouter.State(reader = false)
        env.coordinator.trackScroll(0, 30, "bg")
        assertFalse(env.overlays.canvas.isShowing)

        env.scope.cancel()
    }

    @Test
    fun zeroDeltaScrollIsANoOp() = runBlocking {
        val env = harness()
        env.coordinator.showLetteringForTest(emptyPage())
        env.coordinator.onPillOutside()
        assertTrue(env.coordinator.isScrollHideGraceActive())
        env.coordinator.trackScroll(0, 0)
        assertTrue(env.coordinator.isScrollHideGraceActive())
        assertTrue(env.overlays.canvas.isShowing)
        assertEquals(0f, env.overlays.canvas.drawShiftY, 0.01f)

        env.coordinator.trackScroll(0, 15, "rv")
        assertFalse(env.coordinator.isScrollHideGraceActive())
        assertEquals(-15f, env.overlays.canvas.drawShiftY, 0.01f)
        env.coordinator.trackScroll(0, 40, "appbar")
        assertEquals(-15f, env.overlays.canvas.drawShiftY, 0.01f)

        env.scope.cancel()
    }

    /** Opening the HUD parks AUTO, so a choice that changes nothing still has to report it closing. */
    @Test
    fun pickingWhatIsAlreadyOnOnlyClosesTheHud() = runBlocking {
        val env = harness()
        env.coordinator.recordEventsForTest = true

        env.coordinator.onMode(TriggerMode.AUTO)
        env.coordinator.onSource(SourceLanguage.JA)

        assertEquals(
            listOf<Event>(Event.HudDismissed, Event.HudDismissed),
            env.coordinator.sentEventsForTest,
        )

        env.scope.cancel()
    }

    private fun harness(
        presence: () -> EventRouter.State = { EventRouter.State(reader = true) },
    ): Harness {
        val service = Robolectric.buildService(SerifuAccessibilityService::class.java).create().get()
        val overlays = OverlayManager(service)
        val capturer = ScreenCapturer(service, overlays, FrameConverter())
        val ocr = OcrEngine()
        val renderer = LetteringRenderer(service)
        val pipeline = PagePipeline(service, dummyTranslator(), renderer, ocr)
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.Main.immediate)
        var now = 1_000L
        val coordinator = TranslationCoordinator(
            scope = scope,
            context = service,
            overlays = overlays,
            capturer = capturer,
            ocr = ocr,
            pipeline = pipeline,
            presence = presence,
            writeSettings = {},
            clearObscuredFlag = {},
            openApp = {},
            notifyPermissionLost = {},
            publishTimings = {},
            clock = { now },
        )
        coordinator.start()
        coordinator.pushSettings(Settings(mode = TriggerMode.AUTO))
        shadowOf(Looper.getMainLooper()).idle()
        return Harness(coordinator, overlays, scope, nowSetter = { now = it })
    }

    private class Harness(
        val coordinator: TranslationCoordinator,
        val overlays: OverlayManager,
        val scope: CoroutineScope,
        private val nowSetter: (Long) -> Unit,
    ) {
        var now: Long
            get() = error("write-only")
            set(value) { nowSetter(value) }
    }
}
