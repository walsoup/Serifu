package app.walsoup.serifu.coordinator

import android.content.Context
import android.os.SystemClock
import android.util.Log
import app.walsoup.serifu.R
import app.walsoup.serifu.capture.CaptureOutcome
import app.walsoup.serifu.capture.CapturedFrame
import app.walsoup.serifu.capture.ScreenCapturer
import app.serifu.core.Tuning
import app.serifu.core.capture.ShotFailure
import app.serifu.core.change.FrameFingerprint
import app.serifu.core.change.PageCache
import app.serifu.core.change.ScrollEstimator
import app.serifu.core.coordinator.CaptureFailure
import app.serifu.core.coordinator.CoordinatorState
import app.serifu.core.coordinator.Effect
import app.serifu.core.coordinator.Event
import app.serifu.core.coordinator.Phase
import app.serifu.core.coordinator.Reducer
import app.serifu.core.coordinator.ReducerConfig
import app.serifu.core.image.LumaImage
import app.serifu.core.model.OnDeviceEngine
import app.serifu.core.model.PillSide
import app.serifu.core.model.QualityMode
import app.serifu.core.model.SourceLanguage
import app.serifu.core.model.TriggerMode
import app.serifu.core.translate.EngineId
import app.serifu.core.vision.LineFilter
import app.serifu.core.vision.SelfDetection
import app.walsoup.serifu.debug.PipelineTimings
import app.walsoup.serifu.ml.OcrEngine
import app.walsoup.serifu.ml.TranslationUnavailable
import app.walsoup.serifu.ml.UnavailableReason
import app.walsoup.serifu.overlay.HudModel
import app.walsoup.serifu.overlay.RenderBubble
import app.walsoup.serifu.overlay.RenderPage
import app.walsoup.serifu.overlay.OverlayEvents
import app.walsoup.serifu.overlay.OverlayManager
import app.walsoup.serifu.overlay.PillPhase
import app.walsoup.serifu.service.EventRouter
import app.walsoup.serifu.settings.Settings
import app.walsoup.serifu.ui.nav.Routes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Serial effect runner for [Reducer]. State changes only on this main-thread loop.
 * A result whose generation is no longer current is kept off the canvas.
 */
class TranslationCoordinator(
    private val scope: CoroutineScope,
    private val context: Context,
    private val overlays: OverlayManager,
    private val capturer: ScreenCapturer,
    private val ocr: OcrEngine,
    private val pipeline: PagePipeline,
    private val presence: () -> EventRouter.State,
    private val writeSettings: ((Settings) -> Settings) -> Unit,
    private val clearObscuredFlag: () -> Unit,
    private val openApp: () -> Unit,
    private val notifyPermissionLost: () -> Unit,
    private val publishTimings: (PipelineTimings) -> Unit,
    private val resolveEngineId: (Settings) -> EngineId = { EngineId.MLKIT },
    private val openAppRoute: (String) -> Unit = { openApp() },
    private val clock: () -> Long = SystemClock::uptimeMillis,
) : OverlayEvents {
    private val events = Channel<Event>(Channel.UNLIMITED)
    private val frames = HashMap<Long, CapturedFrame>()
    private val pages = LinkedHashMap<Long, RenderPage>()
    private class PrevPageSnapshot(
        val tiny: LumaImage,
        val quarter: LumaImage,
        val captureMs: Long,
        val page: RenderPage,
        val sourceLanguage: SourceLanguage,
        val targetLanguage: String,
        val engineId: EngineId,
    )

    /** The AI pass a progressive page is still owed, kept so that turning back to it can finish the job. */
    private class PendingUpgrade(
        val lettered: PagePipeline.Lettering,
        val safeBounds: app.serifu.core.geometry.IntRect?,
    )

    private class CachedPage(val page: RenderPage, val pendingUpgrade: PendingUpgrade? = null)

    private val pageCache = PageCache<CachedPage>()
    @Volatile
    private var prevSnapshot: PrevPageSnapshot? = null
    private var prevReaderPkg: String? = null
    private var previousLines: List<String> = emptyList()
    private var nextFrameId = 1L
    private var nextPageId = 1L
    @Volatile
    private var state: CoordinatorState = CoordinatorState()
    private var settleJob: Job? = null
    private var scrollHideGrace: Job? = null
    private var lockedScrollSource: String? = null
    private var scrollSourceLockUntilMs: Long = 0
    private var workJob: Job? = null
    private val aiJobs = HashMap<Long, Job>()
    private val timingsLock = Any()
    @Volatile
    private var settings = Settings()
    private var applied = Settings()
    private var hasSettings = false
    private var screenOn = true
    private var paused = false
    private var secureHintShown = false
    private var ocrUnavailableHintShown = false
    private var lastEngine: EngineId? = null
    private var fallbackToastShownFor: String? = null

    @Volatile
    private var pipelineStageRes: Int? = null

    @Volatile
    private var shownTexts: List<String> = emptyList()
    private var selfDiscarded = 0

    @Volatile
    var timings: PipelineTimings = PipelineTimings()
        private set

    private fun updateTimings(transform: (PipelineTimings) -> PipelineTimings): PipelineTimings =
        synchronized(timingsLock) {
            val next = transform(timings)
            timings = next
            next
        }

    val readerForeground: Boolean get() = presence().reader && screenOn
    val screenIsOn: Boolean get() = screenOn

    fun start() = scope.launch {
        for (event in events) {
            val transition = Reducer.reduce(state, event, clock(), config())
            state = transition.state
            transition.effects.forEach(::run)
            syncChrome()
        }
    }

    fun send(event: Event) {
        if (recordEventsForTest) sentEventsForTest += event
        events.trySend(event)
    }

    fun pushSettings(value: Settings) {
        if (hasSettings && value == applied) {
            syncChrome()
            return
        }
        val previous = settings
        settings = value
        applied = value
        val first = !hasSettings
        hasSettings = true
        if (first) {
            send(Event.SessionStarted)
            return
        }
        var signaled = false
        if (previous.mode != value.mode) {
            send(Event.ModeChanged)
            signaled = true
        }
        if (previous.sourceLanguage != value.sourceLanguage || previous.targetLanguage != value.targetLanguage) {
            prevSnapshot = null
            send(Event.LanguageChanged)
            signaled = true
        }
        if (previous.quality != value.quality ||
            previous.onDeviceEngine != value.onDeviceEngine ||
            previous.bergamotVariant != value.bergamotVariant
        ) {
            prevSnapshot = null
            send(Event.EngineChanged)
            signaled = true
        }
        if (previous.debugOverlay != value.debugOverlay) {
            overlays.canvas.clearPage()
            send(Event.LanguageChanged)
            signaled = true
        }
        if (!signaled) syncChrome()
    }

    /** Hides on the calling thread and records how long that took. The reducer hide is a second, idempotent pass. */
    fun hideForGesture() {
        hideCanvasNow()
    }

    /**
     * Follows a reader scroll. A (0, 0) delta is a complete no-op so WebView/pager
     * placeholders do not flicker a real scroll or cancel [scrollHideGrace].
     * Non-zero AUTO keep-lettering is owned by [ReducerConfig.canKeepLettering]:
     * only an unobscured foreground reader with a visible canvas, never during capture.
     */
    fun trackScroll(dx: Int, dy: Int, sourceKey: String = DEFAULT_SCROLL_SOURCE) {
        if (dx == 0 && dy == 0) return
        if (!acceptScrollSource(sourceKey)) return
        val cfg = config()
        val keep = cfg.canKeepLettering(state.phase, overlays.canvas.isShowing)
        if (keep) {
            cancelScrollHideGrace()
            overlays.canvas.nudge(-dx.toFloat(), -dy.toFloat())
        } else if (!cfg.canAuto() || state.phase is Phase.Off || state.phase is Phase.Error) {
            hideForGesture()
        }
        send(Event.Scrolled)
    }

    internal fun isScrollHideGraceActive(): Boolean = scrollHideGrace?.isActive == true

    internal val canvasForTest get() = overlays.canvas
    internal val phaseForTest: Phase get() = state.phase
    internal var recordEventsForTest = false
    internal val sentEventsForTest = mutableListOf<Event>()

    internal fun showLetteringForTest(page: RenderPage) {
        showCurrent(rememberPage(page))
    }

    private fun hideCanvasNow() {
        cancelScrollHideGrace()
        lockedScrollSource = null
        val started = System.nanoTime()
        overlays.canvas.hideImmediately()
        val elapsedUs = (System.nanoTime() - started) / 1_000
        val snapshot = updateTimings { it.copy(hideUs = elapsedUs, hideSamples = it.hideSamples + 1) }
        publishTimings(snapshot)
        Log.d(TAG, "hide=${elapsedUs / 1000.0}ms")
    }

    private fun cancelScrollHideGrace() {
        scrollHideGrace?.cancel()
        scrollHideGrace = null
    }

    private fun acceptScrollSource(sourceKey: String): Boolean {
        val now = clock()
        val lockMs = settings.settleDelayMs.toLong()
        if (lockedScrollSource != null && now >= scrollSourceLockUntilMs) {
            lockedScrollSource = null
        }
        val locked = lockedScrollSource
        if (locked == null) {
            lockedScrollSource = sourceKey
            scrollSourceLockUntilMs = now + lockMs
            return true
        }
        if (locked != sourceKey) return false
        scrollSourceLockUntilMs = now + lockMs
        return true
    }

    private suspend fun refreshChrome() {
        withContext(Dispatchers.Main) { syncChrome() }
    }

    fun onScreenOff() {
        screenOn = false
        send(Event.ScreenOff)
    }

    fun onScreenOn() {
        screenOn = true
        send(Event.ScreenOn)
    }

    fun onConfigurationChanged() {
        overlays.reposition(settings.pillSide, settings.pillYFraction)
        send(Event.ConfigurationChanged)
    }

    override fun onPillTap() {
        cancelScrollHideGrace()
        if (overlays.isHudShowing) overlays.dismissHudImmediately()
        if (settings.mode == TriggerMode.OFF) {
            overlays.showTooltip(context.getString(R.string.translate_once_notice))
            send(Event.PillTap)
            return
        }
        send(Event.PillTap)
    }

    override fun onPillOutside() {
        if (settings.mode == TriggerMode.AUTO && !overlays.isHudShowing && !paused) {
            cancelScrollHideGrace()
            scrollHideGrace = scope.launch {
                delay(Tuning.SCROLL_HIDE_GRACE_MS)
                hideCanvasNow()
            }
        } else {
            hideForGesture()
        }
        if (overlays.isHudShowing) overlays.dismissHudImmediately()
        clearObscuredFlag()
        send(Event.TouchDown)
    }

    override fun onPillDoubleTap() {
        if (overlays.isHudShowing) {
            overlays.dismissHud(animated = true)
            return
        }
        overlays.showHud(
            HudModel(
                settings.sourceLanguage,
                settings.mode,
                paused,
                phaseWord(),
                hudEngineLabel(),
            ),
        )
        send(Event.HudOpened)
    }

    override fun onPillHold(held: Boolean) {
        overlays.canvas.peek(held)
    }

    override fun onPillDocked(side: PillSide, yFraction: Float) {
        val fraction = Tuning.snapPillYFraction(yFraction)
        replaceSettings(settings.copy(pillSide = side, pillYFraction = fraction))
        writeSettings { it.copy(pillSide = side, pillYFraction = fraction) }
    }

    override fun hapticsEnabled(): Boolean = settings.haptics

    override fun onSource(language: SourceLanguage) {
        overlays.pill.confirmHaptic()
        if (language == settings.sourceLanguage) {
            closeHudUnchanged()
            return
        }
        replaceSettings(settings.copy(sourceLanguage = language))
        writeSettings { it.copy(sourceLanguage = language) }
        if (overlays.isHudShowing) overlays.dismissHudImmediately()
        send(Event.LanguageChanged)
    }

    override fun onMode(mode: TriggerMode) {
        overlays.pill.confirmHaptic()
        if (mode == settings.mode) {
            closeHudUnchanged()
            return
        }
        replaceSettings(settings.copy(mode = mode))
        writeSettings { it.copy(mode = mode) }
        if (overlays.isHudShowing) overlays.dismissHudImmediately()
        send(Event.ModeChanged)
    }

    /** The choice was already on, so the page stays. Opening the HUD parked AUTO, and only this event restarts it. */
    private fun closeHudUnchanged() {
        if (overlays.isHudShowing) overlays.dismissHudImmediately()
        send(Event.HudDismissed)
    }

    override fun onPauseToggle() {
        overlays.pill.confirmHaptic()
        paused = !paused
        if (overlays.isHudShowing) overlays.dismissHudImmediately()
        send(Event.PauseChanged(paused))
    }

    override fun onPeek(held: Boolean) {
        overlays.canvas.peek(held)
    }

    override fun onOpenApp() {
        overlays.dismissHudImmediately()
        openApp()
    }

    override fun onOpenLanguages() {
        overlays.dismissHudImmediately()
        openAppRoute(Routes.Languages)
    }

    private fun hudEngineLabel(): String? {
        val last = lastEngine ?: return null
        return context.getString(
            when {
                last == EngineId.BERGAMOT -> R.string.hud_engine_bergamot
                last == EngineId.AI_REMOTE || last == EngineId.GEMMA4_E2B -> R.string.hud_engine_ai
                settings.onDeviceEngine == OnDeviceEngine.BERGAMOT &&
                    settings.quality != QualityMode.BEST_ONLY -> R.string.hud_engine_mlkit_fallback
                else -> R.string.hud_engine_mlkit
            },
        )
    }

    override fun onHudDismissed() {
        send(Event.HudDismissed)
    }

    private fun replaceSettings(value: Settings) {
        settings = value
        applied = value
    }

    private fun config(): ReducerConfig = ReducerConfig(
        mode = settings.mode,
        paused = paused,
        obscured = presence().obscured,
        readerForeground = presence().reader,
        screenOn = screenOn,
        hudVisible = overlays.isHudShowing,
        settleDelayMs = settings.settleDelayMs.toLong(),
        minIntervalMs = capturer.minIntervalMs,
        lastScreenshotUptimeMs = capturer.lastScreenshotRequestUptimeMs,
    )

    private fun run(effect: Effect) {
        when (effect) {
            Effect.InvalidateGeneration -> {
                settleJob?.cancel()
                workJob?.cancel()
                synchronized(aiJobs) {
                    aiJobs.values.forEach { it.cancel() }
                    aiJobs.clear()
                }
            }
            Effect.HideCanvas -> {
                cancelScrollHideGrace()
                overlays.canvas.hideImmediately()
            }
            Effect.CancelSettle -> settleJob?.cancel()
            is Effect.ScheduleSettle -> {
                settleJob?.cancel()
                val wait = (effect.deadline - clock()).coerceAtLeast(0)
                settleJob = scope.launch {
                    delay(wait)
                    send(Event.SettleElapsed)
                }
            }
            is Effect.Capture -> launchCapture(effect.generation, effect.notBefore)
            is Effect.Process -> {
                val generation = effect.generation
                val frameId = effect.frameId
                val job = scope.launch(Dispatchers.Default) { runProcess(generation, frameId) }
                // Cancelled before it started: the frame is still parked and holds a full-screen bitmap.
                job.invokeOnCompletion { takeFrame(frameId)?.recycle() }
                workJob = job
            }
            is Effect.RecycleFrame -> takeFrame(effect.frameId)?.recycle()
            is Effect.ShowPage -> show(effect.pageId)
            is Effect.CrossfadeTo -> crossfade(effect.pageId)
            is Effect.CachePage -> Unit
            Effect.ClearPageCache -> {
                cancelScrollHideGrace()
                lockedScrollSource = null
                synchronized(pages) { pages.clear() }
                pageCache.clear()
                prevSnapshot = null
                previousLines = emptyList()
                shownTexts = emptyList()
                overlays.canvas.clearPage()
            }
            Effect.NotifyPermissionLost -> {
                val message = context.getString(R.string.tooltip_permission)
                overlays.showTooltip(message)
                overlays.setHudStatus(message)
                notifyPermissionLost()
            }
            Effect.ShowSecureTooltip -> if (!secureHintShown) {
                secureHintShown = true
                val message = context.getString(R.string.tooltip_secure)
                overlays.showTooltip(message)
                overlays.setHudStatus(message)
            }
            Effect.ShowCaptureFailedTooltip -> {
                val message = context.getString(R.string.tooltip_capture_failed)
                overlays.showTooltip(message)
                overlays.setHudStatus(message)
            }
            Effect.ShowPill -> overlays.setPillVisible(true)
            Effect.HidePill -> overlays.setPillVisible(false)
        }
    }

    private fun launchCapture(generation: Long, notBefore: Long) {
        workJob?.cancel()
        workJob = scope.launch {
            var orphan: CapturedFrame? = null
            try {
                when (val outcome = capturer.capture(notBefore) { generation == state.generation }) {
                    CaptureOutcome.Superseded -> Unit
                    is CaptureOutcome.Failed -> send(failureEvent(generation, outcome.failure))
                    is CaptureOutcome.Ready -> {
                        if (generation != state.generation) {
                            orphan = outcome.frame
                            return@launch
                        }
                        val frameId = keepFrame(outcome.frame)
                        send(Event.CaptureSucceeded(generation, frameId))
                    }
                }
            } finally {
                orphan?.recycle()
            }
        }
    }

    private suspend fun runProcess(generation: Long, frameId: Long) {
        var frame = takeFrame(frameId) ?: return
        var recaptured = false
        val started = clock()
        try {
            pipelineStageRes = R.string.phase_recognising
            refreshChrome()
            while (true) {
                if (generation != state.generation) return
                if (frame.secureBlack) {
                    send(Event.FrameIsSecureBlack(generation))
                    return
                }
                val frameW = frame.bitmap.width
                val frameH = frame.bitmap.height
                val topInset = frame.systemBars.top
                val bottomInset = frame.systemBars.bottom
                val readerPkg = presence().foregroundPackage
                if (readerPkg != prevReaderPkg) {
                    pageCache.clear()
                    prevSnapshot = null
                    prevReaderPkg = readerPkg
                }
                var cacheResult = "miss"
                val fpStarted = clock()
                val fingerprint =
                    FrameFingerprint.of(frame.luma.tiny, frameW, frameH, topInset, bottomInset)
                val fingerprintMs = (clock() - fpStarted).coerceAtLeast(0)
                val engineId = expectedEngineId(settings)
                val variant = if (engineId == EngineId.BERGAMOT) settings.bergamotVariant.name else null
                val cached = pageCache.get(
                    fingerprint,
                    frame.rotation,
                    settings.sourceLanguage,
                    settings.targetLanguage,
                    engineId,
                    variant,
                )
                if (cached != null) {
                    if (generation != state.generation) return
                    val exact = cached.page
                    val snapshot = updateTimings {
                        it.copy(
                            captureMs = frame.captureMs,
                            convertMs = frame.convertMs,
                            fingerprintMs = fingerprintMs,
                            ocrMs = 0,
                            clusterMs = 0,
                            translateMlKitMs = 0,
                            translateBergamotMs = 0,
                            translateGemmaMs = 0,
                            layoutMs = 0,
                            totalMs = (clock() - started).coerceAtLeast(0),
                            cacheResult = "exact",
                            selfDiscarded = selfDiscarded,
                        )
                    }
                    publishTimings(snapshot)
                    overlays.canvas.updateTimings(snapshot)
                    Log.d(TAG, "cache=exact total=${snapshot.totalMs}ms")
                    snapshotPrev(frame, exact, settings.sourceLanguage, settings.targetLanguage, engineId)
                    send(Event.PageReady(generation, rememberPage(exact)))
                    // The reader turned the page before the AI answered, so it still has to be asked.
                    cached.pendingUpgrade?.let {
                        launchProgressiveAiUpgrade(generation, fingerprint, frameW, frameH, frame.rotation, it)
                    }
                    return
                }
                if (!recaptured && presence().reader) {
                    val snap = prevSnapshot
                    if (snap != null &&
                        clock() - snap.captureMs < Tuning.SCROLL_REUSE_WINDOW_MS &&
                        snap.sourceLanguage == settings.sourceLanguage &&
                        snap.targetLanguage == settings.targetLanguage &&
                        snap.engineId == engineId &&
                        snap.page.frameW == frameW &&
                        snap.page.frameH == frameH &&
                        snap.page.rotation == frame.rotation
                    ) {
                        val estimate = ScrollEstimator.estimate(
                            snap.tiny, frame.luma.tiny, snap.quarter, frame.luma.quarter,
                            frameH, topInset, bottomInset,
                        )
                        if (estimate != null && generation == state.generation) {
                            val screenDyPx = -estimate.dyPx
                            val preview = shiftPage(snap.page, screenDyPx, frameW, frameH)
                            if (preview != null) {
                                cacheResult = "shift dy=${estimate.dyPx}"
                                val shiftSnapshot = updateTimings {
                                    it.copy(
                                        captureMs = frame.captureMs,
                                        convertMs = frame.convertMs,
                                        fingerprintMs = fingerprintMs,
                                        ocrMs = 0,
                                        clusterMs = 0,
                                        translateMlKitMs = 0,
                                        translateBergamotMs = 0,
                                        translateGemmaMs = 0,
                                        layoutMs = 0,
                                        totalMs = (clock() - started).coerceAtLeast(0),
                                        cacheResult = cacheResult,
                                        selfDiscarded = selfDiscarded,
                                    )
                                }
                                publishTimings(shiftSnapshot)
                                overlays.canvas.updateTimings(shiftSnapshot)
                                send(Event.PageReady(generation, rememberPage(preview)))
                            }
                        }
                    }
                }
                val ocrStarted = clock()
                val lines = try {
                    LineFilter.outsideBars(
                        ocr.recognizeWithRescue(frame.bitmap, settings.sourceLanguage),
                        topInset,
                        bottomInset,
                        frameH,
                    )
                } catch (cancelled: CancellationException) {
                    abandonUnlessCancelled(generation, cancelled)
                    return
                } catch (t: Throwable) {
                    if (isMlKitUnavailable(t)) {
                        Log.w(TAG, "OCR model unavailable (downloading)", t)
                        if (!ocrUnavailableHintShown && generation == state.generation) {
                            ocrUnavailableHintShown = true
                            val message = context.getString(R.string.ocr_model_downloading_tooltip)
                            withContext(Dispatchers.Main) {
                                overlays.showTooltip(message)
                                overlays.setHudStatus(message)
                            }
                        }
                        send(Event.PageEmpty(generation))
                        return
                    }
                    send(Event.CaptureFailed(generation, CaptureFailure.OTHER))
                    return
                }
                val ocrDone = clock()
                Log.d(TAG, "recognize completed: lines=${lines.size}, gen=$generation, stateGen=${state.generation}")
                if (generation != state.generation) return
                if (!recaptured && SelfDetection.leaked(lines, shownTexts)) {
                    recaptured = true
                    selfDiscarded += 1
                    frame.recycle()
                    val notBefore = capturer.lastScreenshotRequestUptimeMs + capturer.minIntervalMs
                    when (val outcome = capturer.capture(notBefore) { generation == state.generation }) {
                        CaptureOutcome.Superseded -> return
                        is CaptureOutcome.Failed -> {
                            send(failureEvent(generation, outcome.failure))
                            return
                        }
                        is CaptureOutcome.Ready -> frame = outcome.frame
                    }
                    continue
                }
                pipelineStageRes = R.string.phase_translating
                refreshChrome()
                // View reads are Main-only; snapshot before the Default-bound pipeline call.
                val pillRect = withContext(Dispatchers.Main) { overlays.pillRectOnScreen() }
                if (generation != state.generation) return
                val safeBounds = app.serifu.core.geometry.IntRect(
                    0,
                    topInset.coerceIn(0, frameH),
                    frameW,
                    (frameH - bottomInset).coerceIn(topInset.coerceIn(0, frameH), frameH),
                ).takeIf { !it.isEmpty }
                val lettered = try {
                    pipeline.letter(
                        lines = lines,
                        frame = frame,
                        settings = settings,
                        pill = pillRect,
                        previousLines = previousLines,
                        now = clock,
                        safeBounds = safeBounds,
                    )
                } catch (cancelled: CancellationException) {
                    abandonUnlessCancelled(generation, cancelled)
                    return
                } catch (missing: TranslationUnavailable) {
                    Log.w(TAG, "TranslationUnavailable: ${missing.languageName} (${missing.reason})")
                    if (generation == state.generation) {
                        val msgRes = when (missing.reason) {
                            UnavailableReason.WIFI_REQUIRED -> R.string.tooltip_wifi_tap
                            UnavailableReason.TIMEOUT -> R.string.tooltip_timeout_tap
                            else -> R.string.tooltip_model_tap
                        }
                        withContext(Dispatchers.Main) {
                            overlays.showTooltip(context.getString(msgRes, missing.languageName)) {
                                openAppRoute(Routes.Languages)
                            }
                        }
                        send(Event.PageEmpty(generation))
                    }
                    return
                } catch (t: Throwable) {
                    Log.e(TAG, "pipeline.letter threw", t)
                    send(Event.CaptureFailed(generation, CaptureFailure.OTHER))
                    return
                }
                val finished = clock()
                Log.d(TAG, "letter completed: bubbles=${lettered.page?.bubbles?.size}, gen=$generation, stateGen=${state.generation}")
                if (generation != state.generation) return
                val page = lettered.page
                val letterSnapshot = updateTimings {
                    it.copy(
                        captureMs = frame.captureMs,
                        convertMs = frame.convertMs,
                        fingerprintMs = fingerprintMs,
                        ocrMs = (ocrDone - ocrStarted).coerceAtLeast(0),
                        clusterMs = lettered.clusterMs,
                        translateMlKitMs = lettered.translateMs,
                        translateBergamotMs = lettered.translateBergamotMs,
                        translateGemmaMs = lettered.translateGemmaMs,
                        layoutMs = lettered.layoutMs,
                        totalMs = (finished - started).coerceAtLeast(0),
                        cacheResult = cacheResult,
                        selfDiscarded = selfDiscarded,
                    )
                }
                publishTimings(letterSnapshot)
                overlays.canvas.updateTimings(letterSnapshot)
                Log.d(
                    TAG,
                    "lines=${lines.size} bubbles=${page?.bubbles?.size ?: 0} ocr=${letterSnapshot.ocrMs}ms " +
                        "translateMlKit=${letterSnapshot.translateMlKitMs}ms translateBergamot=${letterSnapshot.translateBergamotMs}ms " +
                        "translateAi=${letterSnapshot.translateGemmaMs}ms total=${letterSnapshot.totalMs}ms cache=$cacheResult engine=${lettered.engine}",
                )
                lastEngine = lettered.engine
                if (page == null) {
                    prevSnapshot = null
                    send(Event.PageEmpty(generation))
                } else {
                    val pairKey = "${settings.sourceLanguage.tag}->${settings.targetLanguage}"
                    val fellBack = settings.onDeviceEngine == OnDeviceEngine.BERGAMOT &&
                        settings.quality != QualityMode.BEST_ONLY &&
                        lettered.engine == EngineId.MLKIT
                    if (fellBack && fallbackToastShownFor != pairKey) {
                        fallbackToastShownFor = pairKey
                        // OverlayManager.addView needs the main thread; runProcess runs on Default.
                        withContext(Dispatchers.Main) {
                            overlays.showTooltip(context.getString(R.string.overlay_fallback_toast))
                        }
                    }
                    val pendingUpgrade = PendingUpgrade(lettered, safeBounds).takeIf {
                        settings.quality == app.serifu.core.model.QualityMode.BEST_PROGRESSIVE &&
                            pipeline.hasAiConfigured(settings) &&
                            lettered.request != null &&
                            lettered.outcome != null
                    }
                    val variant = if (lettered.engine == EngineId.BERGAMOT) settings.bergamotVariant.name else null
                    pageCache.put(
                        fingerprint,
                        frame.rotation,
                        settings.sourceLanguage,
                        settings.targetLanguage,
                        lettered.engine,
                        variant,
                        CachedPage(page, pendingUpgrade),
                    )
                    snapshotPrev(frame, page, settings.sourceLanguage, settings.targetLanguage, lettered.engine)
                    send(Event.PageReady(generation, rememberPage(page)))
                    pendingUpgrade?.let {
                        launchProgressiveAiUpgrade(generation, fingerprint, frameW, frameH, frame.rotation, it)
                    }
                }
                return
            }
        } finally {
            pipelineStageRes = null
            frame.recycle()
        }
    }

    /**
     * An ML Kit client closed mid-task reports a cancelled task, which looks
     * exactly like this coroutine being cancelled. Treating it as such would
     * leave the page in Processing forever, so end the page when we are still active.
     */
    private suspend fun abandonUnlessCancelled(generation: Long, cancelled: CancellationException) {
        currentCoroutineContext().ensureActive()
        Log.w(TAG, "An engine was closed mid-page", cancelled)
        send(Event.CaptureFailed(generation, CaptureFailure.OTHER))
    }

    private fun show(pageId: Long) {
        val showing = state.phase as? Phase.Showing ?: return
        if (showing.pageId != pageId) return
        showCurrent(pageId)
    }

    private fun crossfade(pageId: Long) {
        val showing = state.phase as? Phase.Showing ?: return
        if (showing.pageId != pageId) {
            // The upgrade arrived for a superseded generation; still update the
            // last-shown bookkeeping but do not animate a stale page in.
            val page = synchronized(pages) { pages[pageId] }
            if (page != null) {
                shownTexts = page.bubbles.map { it.layout.text.toString() }
                previousLines = page.sourceLines.take(Tuning.PREVIOUS_PAGE_CONTEXT_LINES)
            }
            return
        }
        showCurrent(pageId, crossfade = true)
    }

    private fun launchProgressiveAiUpgrade(
        generation: Long,
        fingerprint: FrameFingerprint,
        frameW: Int,
        frameH: Int,
        rotation: Int,
        upgrade: PendingUpgrade,
    ) {
        val lettered = upgrade.lettered
        val request = lettered.request ?: return
        val outcome = lettered.outcome ?: return
        // Launch lazily so we can register the job under synchronized(aiJobs) BEFORE
        // it starts executing. If InvalidateGeneration intervened between runProcess
        // and here, state.generation changed and we discard the job without running it.
        val job = scope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val aiStart = clock()
            try {
                val upgraded = pipeline.translateWithAi(
                    request = request,
                    clusters = lettered.clusters,
                    frameW = frameW,
                    frameH = frameH,
                    rotation = rotation,
                    retiled = lettered.retiled,
                    outcome = outcome,
                    settings = settings,
                    safeBounds = upgrade.safeBounds,
                )
                val aiMs = (clock() - aiStart).coerceAtLeast(0)
                if (generation == state.generation && upgraded != null) {
                    withContext(Dispatchers.Main) {
                        if (generation == state.generation) {
                            val aiSnapshot = updateTimings { it.copy(translateGemmaMs = aiMs) }
                            publishTimings(aiSnapshot)
                            overlays.canvas.updateTimings(aiSnapshot)
                            // Replace the base page so flipping back shows the AI translation.
                            val variant = if (lettered.engine == EngineId.BERGAMOT) settings.bergamotVariant.name else null
                            pageCache.put(
                                fingerprint,
                                rotation,
                                settings.sourceLanguage,
                                settings.targetLanguage,
                                lettered.engine,
                                variant,
                                CachedPage(upgraded),
                            )
                            val pageId = rememberPage(upgraded)
                            lastEngine = EngineId.AI_REMOTE
                            send(Event.UpgradeReady(generation, pageId))
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                if (cancelled is TimeoutCancellationException) {
                    Log.w(TAG, "Progressive AI upgrade timed out", cancelled)
                } else {
                    throw cancelled
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Progressive AI upgrade failed", t)
            } finally {
                synchronized(aiJobs) {
                    if (aiJobs[generation]?.isCompleted == true) aiJobs.remove(generation)
                }
            }
        }
        val shouldStart = synchronized(aiJobs) {
            if (generation != state.generation) {
                job.cancel()
                false
            } else {
                aiJobs[generation]?.cancel()
                aiJobs[generation] = job
                true
            }
        }
        if (shouldStart) {
            job.invokeOnCompletion { synchronized(aiJobs) { aiJobs.remove(generation, job) } }
            job.start()
        }
    }

    private fun showCurrent(pageId: Long, crossfade: Boolean = false) {
        val page = synchronized(pages) { pages[pageId] } ?: return
        cancelScrollHideGrace()
        lockedScrollSource = null
        shownTexts = page.bubbles.map { it.layout.text.toString() }
        previousLines = page.sourceLines.take(Tuning.PREVIOUS_PAGE_CONTEXT_LINES)
        overlays.canvas.updateTimings(timings)
        if (crossfade) {
            overlays.canvas.crossfadeTo(page, settings.debugOverlay)
        } else {
            overlays.canvas.showPage(page, settings.debugOverlay)
        }
    }

    private fun syncChrome() {
        val visible = presence().reader && screenOn
        overlays.setPillVisible(visible)
        if (!visible) return
        val mode = context.getString(
            when {
                settings.mode == TriggerMode.OFF -> R.string.pill_mode_off
                paused -> R.string.pill_mode_paused
                settings.mode == TriggerMode.MANUAL -> R.string.pill_mode_manual
                else -> R.string.pill_mode_auto
            },
        )
        overlays.applyPill(
            glyph = settings.sourceLanguage.seal,
            phase = pillPhase(),
            description = phaseDescription(mode),
            idleAlpha = settings.pillIdleAlpha,
            side = settings.pillSide,
            yFraction = settings.pillYFraction,
        )
    }

    private fun phaseWordRes(): Int? = when (state.phase) {
        is Phase.Capturing -> R.string.phase_capturing
        is Phase.Processing -> pipelineStageRes ?: R.string.phase_recognising
        else -> null
    }

    private fun phaseWord(): String? = phaseWordRes()?.let { context.getString(it) }

    private fun phaseDescription(mode: String): String {
        val phase = phaseWord()
        return if (phase == null) {
            context.getString(R.string.pill_content_description, settings.sourceLanguage.englishName, mode)
        } else {
            context.getString(
                R.string.pill_content_description_phase,
                settings.sourceLanguage.englishName,
                mode,
                phase,
            )
        }
    }

    private fun pillPhase(): PillPhase = when {
        settings.mode == TriggerMode.OFF -> PillPhase.OFF
        state.phase is Phase.Error -> PillPhase.ERROR
        state.phase is Phase.Capturing || state.phase is Phase.Processing -> PillPhase.PROCESSING
        paused -> PillPhase.PAUSED
        settings.mode == TriggerMode.MANUAL -> PillPhase.MANUAL
        else -> PillPhase.AUTO_READY
    }

    private fun keepFrame(frame: CapturedFrame): Long = synchronized(frames) {
        val id = nextFrameId++
        frames[id] = frame
        id
    }

    private fun snapshotPrev(
        frame: CapturedFrame,
        page: RenderPage,
        sourceLanguage: SourceLanguage,
        targetLanguage: String,
        engineId: EngineId,
    ) {
        prevSnapshot = PrevPageSnapshot(
            tiny = LumaImage(
                frame.luma.tiny.width,
                frame.luma.tiny.height,
                frame.luma.tiny.bytes.copyOf(),
            ),
            quarter = LumaImage(
                frame.luma.quarter.width,
                frame.luma.quarter.height,
                frame.luma.quarter.bytes.copyOf(),
            ),
            captureMs = clock(),
            page = page,
            sourceLanguage = sourceLanguage,
            targetLanguage = targetLanguage,
            engineId = engineId,
        )
    }

    private fun isMlKitUnavailable(t: Throwable): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is com.google.mlkit.common.MlKitException &&
                cur.errorCode == com.google.mlkit.common.MlKitException.UNAVAILABLE
            ) {
                return true
            }
            cur = cur.cause
        }
        return false
    }

    /** Shift preview (plan.md 9.3): glue the previous lettering to the scrolled page. */
    private fun shiftPage(prev: RenderPage, dyPx: Int, frameW: Int, frameH: Int): RenderPage? {
        if (prev.frameW != frameW || prev.frameH != frameH) return null
        if (dyPx == 0) return prev
        val screen = android.graphics.RectF(0f, 0f, frameW.toFloat(), frameH.toFloat())
        val shifted = ArrayList<RenderBubble>(prev.bubbles.size)
        for (bubble in prev.bubbles) {
            if (bubble.patch.width() <= 0f || bubble.patch.height() <= 0f) continue
            val patch = android.graphics.RectF(bubble.patch)
            patch.offset(0f, dyPx.toFloat())
            val visible = android.graphics.RectF(patch)
            if (!visible.intersect(screen)) continue
            val fraction = visible.width() * visible.height() / (patch.width() * patch.height())
            if (fraction < Tuning.SHIFT_PREVIEW_ONSCREEN_FRACTION) continue
            shifted.add(
                RenderBubble(
                    id = bubble.id,
                    kind = bubble.kind,
                    patch = patch,
                    patchCornerPx = bubble.patchCornerPx,
                    fillColor = bubble.fillColor,
                    textColor = bubble.textColor,
                    layout = bubble.layout,
                    layoutOrigin = android.graphics.PointF(
                        bubble.layoutOrigin.x,
                        bubble.layoutOrigin.y + dyPx,
                    ),
                    rotationDeg = bubble.rotationDeg,
                    seamless = bubble.seamless,
                    outlineColor = bubble.outlineColor,
                    sourceTextForDebug = bubble.sourceTextForDebug,
                    cleanPath = bubble.cleanPath?.let { src ->
                        android.graphics.Path(src).apply { offset(0f, dyPx.toFloat()) }
                    },
                    textOutlineColor = bubble.textOutlineColor,
                    textOutlineWidthPx = bubble.textOutlineWidthPx,
                    softFeatherPx = bubble.softFeatherPx,
                    clipToClean = bubble.clipToClean,
                    overhangPadPx = bubble.overhangPadPx,
                    backgroundBitmap = bubble.backgroundBitmap,
                    clipToPatch = bubble.clipToPatch,
                ),
            )
        }
        if (shifted.isEmpty()) return null
        return RenderPage(
            bubbles = shifted,
            frameW = prev.frameW,
            frameH = prev.frameH,
            rotation = prev.rotation,
            sourceLines = prev.sourceLines,
            debugLines = emptyList(),
            debugClusters = prev.debugClusters,
            debugWalls = prev.debugWalls,
            debugDropped = prev.debugDropped,
            density = prev.density,
        )
    }

    private fun expectedEngineId(settings: Settings): EngineId {
        return if (settings.quality == app.serifu.core.model.QualityMode.BEST_ONLY && pipeline.hasAiConfigured(settings)) {
            EngineId.AI_REMOTE
        } else {
            resolveEngineId(settings)
        }
    }

    private fun takeFrame(id: Long): CapturedFrame? = synchronized(frames) { frames.remove(id) }

    private fun rememberPage(page: RenderPage): Long = synchronized(pages) {
        val id = nextPageId++
        pages[id] = page
        while (pages.size > Tuning.PAGE_CACHE_SIZE) {
            val eldest = pages.entries.firstOrNull()?.key ?: break
            pages.remove(eldest)
        }
        id
    }

    private fun failureEvent(generation: Long, failure: ShotFailure): Event = when (failure) {
        ShotFailure.INTERVAL_SHORT -> Event.CaptureFailed(generation, CaptureFailure.INTERVAL_SHORT)
        ShotFailure.INTERNAL -> Event.CaptureFailed(generation, CaptureFailure.INTERNAL)
        ShotFailure.NO_ACCESS -> Event.CaptureFailed(generation, CaptureFailure.NO_ACCESS)
        ShotFailure.SECURE_WINDOW -> Event.CaptureFailed(generation, CaptureFailure.SECURE)
        ShotFailure.OTHER -> Event.CaptureFailed(generation, CaptureFailure.OTHER)
    }

    private companion object {
        const val TAG = "Serifu"
        const val DEFAULT_SCROLL_SOURCE = "default"
    }
}
