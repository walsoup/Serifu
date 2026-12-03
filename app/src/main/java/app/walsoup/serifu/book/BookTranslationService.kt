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
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import app.serifu.core.image.LumaImage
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
import app.walsoup.serifu.overlay.LetteringRenderer
import app.walsoup.serifu.overlay.RenderPagePainter
import app.walsoup.serifu.ml.NetworkStatus
import app.walsoup.serifu.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class BookTranslationService : Service() {
    private val serviceJob = SupervisorJob()
    private val scope = CoroutineScope(serviceJob + Dispatchers.IO)
    private var activeTask: Job? = null
    private val cancelRequested = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                cancelRequested.set(true)
                activeTask?.cancel()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val jobId = intent.getStringExtra(EXTRA_JOB_ID)
                if (jobId.isNullOrBlank()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                ensureChannel()
                cancelRequested.set(false)
                startForeground(NOTIFICATION_ID, buildNotification("Preparing…", 0, 0))
                activeTask?.cancel()
                activeTask = scope.launch {
                    runJob(jobId)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        serviceJob.cancel()
        _runningJobId.value = null
        super.onDestroy()
    }

    private suspend fun runJob(jobId: String) {
        val store = BookJobStore(File(filesDir, "books"))
        var job: BookJob = store.load(jobId) ?: run {
            stopSelf()
            return
        }
        _runningJobId.value = jobId
        job = job.copy(status = BookJobStatus.RUNNING, errorMessage = null, updatedAtMs = System.currentTimeMillis())
        store.save(job)
        notifyProgress(job)

        val app = applicationContext as SerifuApp
        val settings = app.settingsRepository.settings.value ?: Settings()
        val ocr = OcrEngine()
        val bergamotModels = app.bergamotModels
        val mlKit = MlKitTranslationEngine(
            wifiOnly = { app.settingsRepository.settings.value?.wifiOnlyDownloads == true },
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
                if (cancelRequested.get()) throw CancellationException("Cancelled by user")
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
                store.save(job)
                notifyProgress(job)
            }
            job = job.copy(status = BookJobStatus.COMPLETED, updatedAtMs = System.currentTimeMillis())
            store.save(job)
        } catch (_: CancellationException) {
            job = job.copy(status = BookJobStatus.CANCELLED, updatedAtMs = System.currentTimeMillis())
            store.save(job)
        } catch (t: Throwable) {
            job = job.copy(
                status = BookJobStatus.FAILED,
                errorMessage = t.message ?: "Translation failed",
                updatedAtMs = System.currentTimeMillis(),
            )
            store.save(job)
        } finally {
            ocr.reset()
            _runningJobId.value = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private suspend fun translateSinglePage(
        inFile: File,
        outFile: File,
        ocr: OcrEngine,
        pipeline: PagePipeline,
        painter: RenderPagePainter,
        settings: Settings,
    ) {
        val bitmap = BookIngestor.decodeSampledBitmap(inFile) ?: return
        try {
            val lines = if (bitmap.height > bitmap.width * StripSlicer.DEFAULT_MAX_ASPECT_RATIO) {
                val slices = StripSlicer.computeSlices(bitmap.width, bitmap.height)
                val sliceResults = mutableListOf<Pair<StripSlice, List<app.serifu.core.vision.OcrLine>>>()
                for (slice in slices) {
                    val sub = Bitmap.createBitmap(bitmap, 0, slice.yOffset, bitmap.width, slice.height)
                    try {
                        val recognized = ocr.recognize(sub, settings.sourceLanguage)
                        sliceResults.add(slice to recognized)
                    } finally {
                        sub.recycle()
                    }
                }
                StripSlicer.stitchOcrLines(sliceResults)
            } else {
                ocr.recognize(bitmap, settings.sourceLanguage)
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
                val page = if (pipeline.hasAiConfigured(settings) && lettering.request != null && lettering.outcome != null) {
                    pipeline.translateWithAi(
                        request = lettering.request,
                        clusters = lettering.clusters,
                        frameW = bitmap.width,
                        frameH = bitmap.height,
                        rotation = 0,
                        retiled = lettering.retiled,
                        outcome = lettering.outcome,
                        settings = settings,
                        densityOverride = bookDensity,
                    ) ?: lettering.page
                } else {
                    lettering.page
                }
                if (page != null) {
                    val canvas = Canvas(bitmap)
                    painter.draw(canvas, page, bookDensity)
                }
            }

            val format = when (outFile.extension.lowercase()) {
                "png" -> Bitmap.CompressFormat.PNG
                "webp" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                else -> Bitmap.CompressFormat.JPEG
            }
            outFile.outputStream().use { out ->
                bitmap.compress(format, 92, out)
            }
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
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.book_notif_title))
            .setContentText(text)
            .setProgress(total.coerceAtLeast(1), done, total <= 0)
            .setOngoing(true)
            .addAction(0, getString(R.string.book_action_cancel), cancelPending)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.book_notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            )
            nm.createNotificationChannel(channel)
        }
    }

    companion object {
        const val ACTION_START = "app.walsoup.serifu.book.START"
        const val ACTION_CANCEL = "app.walsoup.serifu.book.CANCEL"
        const val EXTRA_JOB_ID = "job_id"
        private const val CHANNEL_ID = "book_translation"
        private const val NOTIFICATION_ID = 4201

        private val _runningJobId = MutableStateFlow<String?>(null)
        val runningJobId: StateFlow<String?> = _runningJobId.asStateFlow()

        fun start(context: Context, jobId: String) {
            val intent = Intent(context, BookTranslationService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_JOB_ID, jobId)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun cancel(context: Context) {
            val intent = Intent(context, BookTranslationService::class.java).apply {
                action = ACTION_CANCEL
            }
            context.startService(intent)
        }
    }
}
