package app.walsoup.serifu.book

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import app.serifu.core.image.LumaMath
import app.serifu.core.model.ModelVariant
import app.serifu.core.model.OnDeviceEngine
import app.serifu.core.model.QualityMode
import app.walsoup.serifu.R
import app.walsoup.serifu.SerifuApp
import app.walsoup.serifu.capture.CapturedFrame
import app.walsoup.serifu.capture.LumaPyramid
import app.walsoup.serifu.capture.VerticalInsets
import app.walsoup.serifu.coordinator.PagePipeline
import app.walsoup.serifu.ml.BergamotTranslationEngine
import app.walsoup.serifu.ml.MlKitTranslationEngine
import app.walsoup.serifu.ml.OcrEngine
import app.walsoup.serifu.ml.OnDeviceTranslationEngine
import app.walsoup.serifu.ml.RemoteAiTranslationEngine
import app.walsoup.serifu.ml.TranslationUnavailable
import app.walsoup.serifu.overlay.LetteringRenderer
import app.walsoup.serifu.overlay.RenderPagePainter
import app.walsoup.serifu.ml.NetworkStatus
import app.walsoup.serifu.settings.Settings
import app.walsoup.serifu.ui.MainActivity
import app.walsoup.serifu.ui.nav.Routes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class BookTranslationService : Service() {
    private val serviceJob = SupervisorJob()
    private val scope = CoroutineScope(serviceJob + Dispatchers.IO)
    private var activeTask: Job? = null

    /** Newest start command; stopping with it is a no-op if another start is already queued. */
    private var lastStartId = 0

    /** Identifies the newest job, so a replaced one cannot stop the service under its successor. */
    private var currentRun = 0
    private var destroyed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val jobId = intent?.getStringExtra(EXTRA_JOB_ID)
        if (intent?.action == ACTION_START && !jobId.isNullOrBlank()) {
            startJob(jobId)
        } else {
            val task = activeTask
            if (task?.isActive == true) {
                if (intent?.action == ACTION_CANCEL) task.cancel()
            } else {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    private fun startJob(jobId: String) {
        ensureChannel()
        try {
            startForeground(NOTIFICATION_ID, buildNotification(getString(R.string.book_notif_preparing), 0, 0))
        } catch (refused: IllegalStateException) {
            // Android 12+ refuses background starts and Android 15+ caps dataSync time per
            // day. The book stays in the library with its Resume button.
            Log.w(TAG, "Foreground start refused", refused)
            if (activeTask?.isActive != true) stopSelf(lastStartId)
            return
        }
        val previous = activeTask
        val run = ++currentRun
        _runningJobId.value = jobId
        activeTask = scope.launch {
            try {
                previous?.cancelAndJoin()
                runJob(jobId)
            } finally {
                withContext(NonCancellable + Dispatchers.Main) { finishRun(run) }
            }
        }
    }

    private fun finishRun(run: Int) {
        if (destroyed || run != currentRun) return
        _runningJobId.value = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(lastStartId)
    }

    /** Android 15+ ends dataSync services after their daily budget; not stopping here is a crash. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground time budget spent; pausing the book")
        activeTask?.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        destroyed = true
        serviceJob.cancel()
        _runningJobId.value = null
        super.onDestroy()
    }

    private suspend fun runJob(jobId: String) {
        val store = BookJobStore(File(filesDir, "books"))
        var job: BookJob = store.load(jobId) ?: return
        job = job.copy(status = BookJobStatus.RUNNING, errorMessage = null, updatedAtMs = System.currentTimeMillis())
        store.update(job)
        notifyProgress(job)

        val app = applicationContext as SerifuApp
        val saved = app.settingsRepository.settings.filterNotNull().first()
        // A book page is baked once, so there is nothing to upgrade progressively: ask the
        // AI first and let the pipeline fall back on-device when it fails. FAST never does.
        val settings = if (saved.quality == QualityMode.BEST_PROGRESSIVE) {
            saved.copy(quality = QualityMode.BEST_ONLY)
        } else {
            saved
        }
        val ocr = OcrEngine()
        val bergamotModels = app.bergamotModels
        val mlKit = MlKitTranslationEngine(
            wifiOnly = { app.settingsRepository.settings.value?.wifiOnlyDownloads != false },
            isOnUnmeteredNetwork = { NetworkStatus.isUnmetered(applicationContext) },
        )
        val bergamot = BergamotTranslationEngine(
            models = bergamotModels,
            variant = { app.settingsRepository.settings.value?.bergamotVariant ?: ModelVariant.FULL },
        )
        val translator = OnDeviceTranslationEngine(
            mlKit = mlKit,
            bergamot = bergamot,
            models = bergamotModels,
            preferred = { app.settingsRepository.settings.value?.onDeviceEngine ?: OnDeviceEngine.MLKIT },
            variant = { app.settingsRepository.settings.value?.bergamotVariant ?: ModelVariant.FULL },
            quality = { app.settingsRepository.settings.value?.quality ?: QualityMode.FAST },
        )
        val remoteAi = RemoteAiTranslationEngine(
            settingsProvider = { app.settingsRepository.settings.value ?: Settings() },
        )
        val pipeline = PagePipeline(this, translator, LetteringRenderer(this), ocr, remoteAi = remoteAi)
        val painter = RenderPagePainter()
        val inDir = store.inDir(jobId)
        val outDir = store.outDir(jobId).apply { mkdirs() }

        try {
            for (index in job.pageNames.indices) {
                currentCoroutineContext().ensureActive()
                if (index in job.completedPages) continue

                val pageName = job.pageNames[index]
                val inFile = File(inDir, pageName)
                val outFile = File(outDir, pageName)
                if (inFile.exists()) {
                    translateSinglePage(
                        inFile = inFile,
                        outFile = outFile,
                        ocr = ocr,
                        pipeline = pipeline,
                        painter = painter,
                        settings = settings,
                    )
                }
                job = job.copy(
                    completedPages = job.completedPages + index,
                    updatedAtMs = System.currentTimeMillis(),
                )
                if (!store.update(job)) break
                notifyProgress(job)
            }
            store.update(job.copy(status = BookJobStatus.COMPLETED, updatedAtMs = System.currentTimeMillis()))
        } catch (cancelled: CancellationException) {
            // A timeout is also a CancellationException, but nobody asked to stop.
            if (currentCoroutineContext().isActive) {
                fail(store, job, cancelled)
            } else {
                store.update(job.copy(status = BookJobStatus.CANCELLED, updatedAtMs = System.currentTimeMillis()))
                throw cancelled
            }
        } catch (t: Throwable) {
            fail(store, job, t)
        } finally {
            ocr.close()
            translator.close()
            // Deleted while a page was being written: drop whatever that write left behind.
            if (!store.jobFile(jobId).exists()) store.delete(jobId)
        }
    }

    private fun fail(store: BookJobStore, job: BookJob, cause: Throwable) {
        Log.e(TAG, "Book translation failed", cause)
        val message = if (cause is TranslationUnavailable) {
            getString(R.string.book_error_model, cause.languageName)
        } else {
            getString(R.string.book_error_generic)
        }
        store.update(
            job.copy(
                status = BookJobStatus.FAILED,
                errorMessage = message,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    private suspend fun translateSinglePage(
        inFile: File,
        outFile: File,
        ocr: OcrEngine,
        pipeline: PagePipeline,
        painter: RenderPagePainter,
        settings: Settings,
    ) {
        val bitmap = BookIngestor.decodeSampledBitmap(inFile)
        if (bitmap == null) {
            // Unreadable here, but keep the page so the book and its exports stay complete.
            inFile.copyTo(outFile, overwrite = true)
            return
        }
        try {
            val lines = if (StripSlicer.isStrip(bitmap.width, bitmap.height)) {
                val slices = StripSlicer.computeSlices(bitmap.width, bitmap.height)
                val sliceResults = mutableListOf<Pair<StripSlice, List<app.serifu.core.vision.OcrLine>>>()
                for (slice in slices) {
                    val sub = Bitmap.createBitmap(bitmap, 0, slice.yOffset, bitmap.width, slice.height)
                    try {
                        val recognized = ocr.recognizeWithRescue(sub, settings.sourceLanguage)
                        sliceResults.add(slice to recognized)
                    } finally {
                        sub.recycle()
                    }
                }
                StripSlicer.stitchOcrLines(sliceResults)
            } else {
                ocr.recognizeWithRescue(bitmap, settings.sourceLanguage)
            }

            if (lines.isNotEmpty()) {
                val frame = buildCapturedFrame(bitmap)
                // Resolution-independent density so baked book pages look identical
                // across phones, tablets, and arbitrary CBZ/PDF scan resolutions.
                val bookDensity = LetteringRenderer.bookDensity(bitmap.width, bitmap.height)
                val lettering = pipeline.letter(
                    lines = lines,
                    frame = frame,
                    settings = settings,
                    pill = null,
                    previousLines = emptyList(),
                    now = { SystemClock.uptimeMillis() },
                    densityOverride = bookDensity,
                )
                val page = lettering.page
                if (page != null) {
                    val canvas = Canvas(bitmap)
                    painter.draw(canvas, page, bookDensity)
                }
            }

            val format = when (outFile.extension.lowercase()) {
                "png" -> Bitmap.CompressFormat.PNG
                "webp" -> Bitmap.CompressFormat.WEBP_LOSSY
                else -> Bitmap.CompressFormat.JPEG
            }
            val written = outFile.outputStream().use { out -> bitmap.compress(format, 92, out) }
            if (!written) throw IOException("Could not write ${outFile.name}")
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    internal fun buildCapturedFrame(bitmap: Bitmap): CapturedFrame {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        // Build the exact same BT.709 1x -> 4x -> 16x luma pyramid hierarchically
        // so BubbleRegionEstimator, BubbleClassifier, and InkWallDetector behave
        // identically on baked books and live screen captures with low peak memory.
        val full = LumaMath.boxDownsample(pixels, w, h, 1)
        val quarter = LumaMath.downsampleLuma(full, app.serifu.core.Tuning.LUMA_PYRAMID_QUARTER)
        val tiny = LumaMath.downsampleLuma(quarter, app.serifu.core.Tuning.SCROLL_FINE_SCALE)
        return CapturedFrame(
            bitmap = bitmap,
            luma = LumaPyramid(full, quarter, tiny),
            rotation = 0,
            systemBars = VerticalInsets(0, 0),
            timestampUptime = SystemClock.uptimeMillis(),
            secureBlack = false,
            onRecycle = {},
        )
    }

    private fun notifyProgress(job: BookJob) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(
            NOTIFICATION_ID,
            buildNotification(job.title, job.completedCount, job.totalPages),
        )
    }

    private fun buildNotification(title: String, done: Int, total: Int): Notification {
        val text = if (total > 0) {
            getString(R.string.book_notif_progress, title, done, total)
        } else {
            title
        }
        val cancelIntent = Intent(this, BookTranslationService::class.java).apply {
            action = ACTION_CANCEL
        }
        val cancelPending = PendingIntent.getService(
            this,
            1,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val openLibrary = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_NAV_ROUTE, Routes.Book)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP,
            )
        }
        val openPending = PendingIntent.getActivity(
            this,
            2,
            openLibrary,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentIntent(openPending)
            .setSmallIcon(R.drawable.ic_stat_serifu)
            .setContentTitle(getString(R.string.book_notif_title))
            .setContentText(text)
            .setProgress(total.coerceAtLeast(1), done, total <= 0)
            .setOngoing(true)
            .addAction(0, getString(R.string.book_action_cancel), cancelPending)
            .build()
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.book_notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    companion object {
        const val ACTION_START = "app.walsoup.serifu.book.START"
        const val ACTION_CANCEL = "app.walsoup.serifu.book.CANCEL"
        const val EXTRA_JOB_ID = "job_id"
        private const val TAG = "BookTranslation"
        private const val CHANNEL_ID = "book_translation"
        private const val NOTIFICATION_ID = 4201

        private val _runningJobId = MutableStateFlow<String?>(null)
        val runningJobId: StateFlow<String?> = _runningJobId.asStateFlow()

        /**
         * Returns false when Android refuses the start, which happens if a long import
         * finishes after the user has left the app. The book can be resumed later.
         */
        fun start(context: Context, jobId: String): Boolean {
            val intent = Intent(context, BookTranslationService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_JOB_ID, jobId)
            }
            return try {
                context.startForegroundService(intent)
                true
            } catch (refused: IllegalStateException) {
                Log.w(TAG, "Start refused", refused)
                false
            }
        }

        fun cancel(context: Context) {
            if (_runningJobId.value == null) return
            val intent = Intent(context, BookTranslationService::class.java).apply {
                action = ACTION_CANCEL
            }
            context.startService(intent)
        }
    }
}
