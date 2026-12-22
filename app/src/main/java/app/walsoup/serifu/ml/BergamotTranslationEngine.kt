package app.walsoup.serifu.ml

import android.os.SystemClock
import android.util.Log
import app.serifu.bergamot.BergamotNative
import app.serifu.core.Tuning
import app.serifu.core.model.BubbleKind
import app.serifu.core.model.ModelVariant
import app.serifu.core.model.SourceLanguage
import app.serifu.core.translate.EngineAvailability
import app.serifu.core.translate.EngineId
import app.serifu.core.translate.ModelFiles
import app.serifu.core.translate.ModelRoute
import app.serifu.core.translate.PageTranslationRequest
import app.serifu.core.translate.PageTranslationResult
import app.serifu.core.translate.TranslationCache
import app.serifu.core.translate.TranslationEngine
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Seam over [BergamotNative] so tests can script slow or failing native calls. */
interface BergamotRuntime {
    val available: Boolean
    fun load(configYaml: String): Long
    fun translate(handle: Long, texts: Array<String>): Array<String>
    fun translatePivot(first: Long, second: Long, texts: Array<String>): Array<String>
    fun free(handle: Long)

    object Jni : BergamotRuntime {
        override val available: Boolean get() = BergamotNative.available
        override fun load(configYaml: String): Long = BergamotNative.load(configYaml)
        override fun translate(handle: Long, texts: Array<String>): Array<String> =
            BergamotNative.translate(handle, texts)
        override fun translatePivot(first: Long, second: Long, texts: Array<String>): Array<String> =
            BergamotNative.translatePivot(first, second, texts)
        override fun free(handle: Long) = BergamotNative.free(handle)
    }
}

/**
 * On-device Bergamot translation. One native batched call per page, model kept
 * warm on a dedicated thread, idle eviction after [Tuning.TRANSLATOR_IDLE_MS].
 */
open class BergamotTranslationEngine(
    private val models: BergamotModelManager,
    private val variant: () -> ModelVariant = { ModelVariant.FULL },
    private val cache: TranslationCache = TranslationCache(),
    private val clock: () -> Long = SystemClock::uptimeMillis,
    private val runtime: BergamotRuntime = BergamotRuntime.Jni,
    private val loadTimeoutMs: Long = Tuning.BERGAMOT_LOAD_TIMEOUT_MS,
    private val translateTimeoutMs: Long = Tuning.BERGAMOT_TRANSLATE_TIMEOUT_MS,
) : TranslationEngine {
    override val id: EngineId = EngineId.BERGAMOT

    /** The only thread that loads, runs, or frees native models. */
    private val nativeThread = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, THREAD_NAME).apply { isDaemon = true }
    }

    /** Written on [nativeThread] only. */
    @Volatile
    private var slot: Slot? = null
    private val closed = AtomicBoolean(false)

    /** The call that last ran past its budget; see [onNativeThread]. */
    @Volatile
    private var overdue: NativeCall? = null

    override suspend fun availability(source: SourceLanguage, target: String): EngineAvailability {
        if (!runtime.available) {
            return EngineAvailability.Unsupported("Bergamot native library failed to load")
        }
        val route = try {
            models.resolveRoute(source.tag, target, variant(), allowFetch = false)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Log.w(TAG, "catalog unavailable", t)
            return EngineAvailability.NeedsDownload(null)
        } ?: return if (models.hasCatalogCache()) {
            EngineAvailability.Unsupported("No Bergamot model for ${source.tag}→$target")
        } else {
            EngineAvailability.NeedsDownload(null)
        }
        return if (models.isRouteReady(route)) {
            EngineAvailability.Ready
        } else {
            EngineAvailability.NeedsDownload(route.totalBytes)
        }
    }

    suspend fun prewarm(source: SourceLanguage, target: String) {
        if (!runtime.available) return
        // Best-effort warm-up of a just-completed model: a load failure (missing
        // files, native load returning 0) must never crash the caller.
        try {
            val route = models.resolveRoute(source.tag, target, variant(), allowFetch = false) ?: return
            if (!models.isRouteReady(route)) return
            onNativeThread(loadTimeoutMs) {
                evictIdle(clock())
                ensureSlot(route)
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Log.w(TAG, "Bergamot prewarm failed", t)
        }
    }

    open override suspend fun translatePage(request: PageTranslationRequest): PageTranslationResult {
        if (!runtime.available) {
            throw TranslationUnavailable("Bergamot")
        }
        val route = models.resolveRoute(request.source.tag, request.target, variant(), allowFetch = false)
            ?: throw TranslationUnavailable(request.source.englishName)
        if (!models.isRouteReady(route)) {
            throw TranslationUnavailable(request.source.englishName)
        }

        val translated = HashMap<Int, String>()
        val pending = ArrayList<app.serifu.core.translate.BubbleText>()
        for (bubble in request.bubbles) {
            if (bubble.text.isBlank()) continue
            if (bubble.kind == BubbleKind.SFX) {
                translated[bubble.id] = SfxRomanizer.romanize(bubble.text, request.source)
                continue
            }
            val cached = cache.get(cache.key(id, request.target, cacheKey(request, bubble.text)))
            if (cached != null) translated[bubble.id] = cached else pending.add(bubble)
        }
        if (pending.isEmpty()) {
            return PageTranslationResult(id, translated)
        }

        val inputs = pending.map { it.text }.toTypedArray()
        val budget = if (isWarm(route)) translateTimeoutMs else loadTimeoutMs + translateTimeoutMs
        val outputs = onNativeThread(budget) {
            evictIdle(clock())
            val active = ensureSlot(route)
            when (active) {
                is Slot.Direct -> runtime.translate(active.handle, inputs)
                is Slot.Pivot -> runtime.translatePivot(active.first, active.second, inputs)
            }.also { active.usedAt = clock() }
        }
        if (outputs.size != pending.size) {
            throw IllegalStateException(
                "Bergamot returned ${outputs.size} translations for ${pending.size} inputs",
            )
        }

        for (index in pending.indices) {
            val bubble = pending[index]
            val text = outputs.getOrNull(index)?.trim().orEmpty()
            if (text.isEmpty()) continue
            translated[bubble.id] = text
            cache.put(cache.key(id, request.target, cacheKey(request, bubble.text)), text)
            if (app.walsoup.serifu.BuildConfig.DEBUG) {
                Log.d(TAG, "Translated [${bubble.id}]: '${bubble.text}' -> '$text'")
            } else {
                Log.d(TAG, "Translated [${bubble.id}]: ${bubble.text.length} chars -> ${text.length} chars")
            }
        }
        return PageTranslationResult(id, translated)
    }

    fun trimMemory() {
        runOnNativeThread { releaseSlot("on trim") }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runOnNativeThread { releaseSlot("on close") }
        // Work already queued, including the release above, still runs.
        nativeThread.shutdown()
    }

    private fun runOnNativeThread(block: () -> Unit) {
        try {
            nativeThread.execute(block)
        } catch (t: Throwable) {
            Log.w(TAG, "Bergamot thread refused work", t)
        }
    }

    /**
     * Runs [block] on the native thread and waits at most [timeoutMs].
     *
     * A JNI call cannot be interrupted, so the wait is what gets cancelled, not
     * the call: a skipped page or a timeout returns at once and the result is
     * dropped. While a timed-out call is still running, later pages fail fast
     * and use ML Kit instead of queueing behind it. The model stays loaded and
     * Bergamot resumes as soon as the call returns.
     */
    private suspend fun <T : Any> onNativeThread(timeoutMs: Long, block: () -> T): T {
        if (overdue?.finished == false) {
            throw IllegalStateException("Bergamot is still running a call that timed out")
        }
        val call = NativeCall()
        val result = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                nativeThread.execute {
                    try {
                        if (cont.isActive) cont.resumeWith(runCatching(block))
                    } finally {
                        call.finished = true
                    }
                }
            }
        }
        if (result != null) return result
        overdue = call
        throw IllegalStateException("Bergamot call exceeded ${timeoutMs}ms")
    }

    private class NativeCall {
        @Volatile var finished = false
    }

    private fun isWarm(route: ModelRoute): Boolean {
        val current = slot ?: return false
        return current.key == routeKey(route) && clock() - current.usedAt < Tuning.TRANSLATOR_IDLE_MS
    }

    /**
     * Drops the loaded model. The slot is cleared before freeing: if free()
     * fails, a retry must not free the same native handle twice (a native
     * double-free aborts the process and cannot be caught).
     */
    private fun releaseSlot(why: String) {
        val current = slot ?: return
        slot = null
        try {
            current.free(runtime)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to free native slot $why", t)
        }
    }

    private fun ensureSlot(route: ModelRoute): Slot {
        val key = routeKey(route)
        val existing = slot
        if (existing != null && existing.key == key) {
            existing.usedAt = clock()
            return existing
        }
        releaseSlot("before loading $key")
        val started = clock()
        val created = when (route) {
            is ModelRoute.Direct -> {
                val handle = loadModel(route.model)
                Slot.Direct(key, handle)
            }
            is ModelRoute.Pivot -> {
                val first = loadModel(route.first)
                val second = try {
                    loadModel(route.second)
                } catch (t: Throwable) {
                    runtime.free(first)
                    throw t
                }
                Slot.Pivot(key, first, second)
            }
        }
        created.usedAt = clock()
        Log.d(TAG, "loaded $key in ${created.usedAt - started}ms")
        slot = created
        return created
    }

    private fun loadModel(model: ModelFiles): Long {
        val paths = models.localPaths(model)
        val yaml = models.buildConfigYaml(paths)
        val handle = runtime.load(yaml)
        if (handle == 0L) {
            throw IllegalStateException("Bergamot failed to load ${model.pairCode}/${model.architecture}")
        }
        return handle
    }

    private fun evictIdle(now: Long) {
        val current = slot ?: return
        if (now - current.usedAt >= Tuning.TRANSLATOR_IDLE_MS) releaseSlot("when idle")
    }

    private fun routeKey(route: ModelRoute): String = when (route) {
        is ModelRoute.Direct ->
            "${route.model.from}-${route.model.to}|${route.model.architecture}|${route.model.version}"
        is ModelRoute.Pivot ->
            "${route.first.from}-${route.first.to}|${route.first.architecture}+" +
                "${route.second.from}-${route.second.to}|${route.second.architecture}"
    }

    private fun cacheKey(request: PageTranslationRequest, text: String): String =
        "${request.source.tag}|${variant().name}|$text"

    private sealed class Slot {
        abstract val key: String
        @Volatile var usedAt: Long = 0L
        abstract fun free(runtime: BergamotRuntime)

        class Direct(
            override val key: String,
            val handle: Long,
        ) : Slot() {
            private val freed = AtomicBoolean(false)
            override fun free(runtime: BergamotRuntime) {
                if (freed.compareAndSet(false, true)) runtime.free(handle)
            }
        }

        class Pivot(
            override val key: String,
            val first: Long,
            val second: Long,
        ) : Slot() {
            private val freed = AtomicBoolean(false)
            override fun free(runtime: BergamotRuntime) {
                if (!freed.compareAndSet(false, true)) return
                runtime.free(first)
                runtime.free(second)
            }
        }
    }

    private companion object {
        const val TAG = "BergamotTranslate"
        const val THREAD_NAME = "bergamot-translate"
    }
}
