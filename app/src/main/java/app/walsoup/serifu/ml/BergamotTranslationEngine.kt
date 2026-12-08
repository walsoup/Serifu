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
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * On-device Bergamot translation. One native batched call per page, model kept
 * warm on a dedicated thread, idle eviction after [Tuning.TRANSLATOR_IDLE_MS].
 */
open class BergamotTranslationEngine(
    private val models: BergamotModelManager,
    private val variant: () -> ModelVariant = { ModelVariant.FULL },
    private val cache: TranslationCache = TranslationCache(),
    private val clock: () -> Long = SystemClock::uptimeMillis,
    private val dispatcher: ExecutorCoroutineDispatcher = Executors
        .newSingleThreadExecutor { runnable ->
            Thread(runnable, THREAD_NAME).apply { isDaemon = true }
        }
        .asCoroutineDispatcher(),
) : TranslationEngine {
    override val id: EngineId = EngineId.BERGAMOT

    @Volatile
    private var slot: Slot? = null
    private val closed = AtomicBoolean(false)

    /** Recreated when a native call outlives its timeout (see [poisonDispatcher]). */
    @Volatile
    private var activeDispatcher: ExecutorCoroutineDispatcher = dispatcher

    override suspend fun availability(source: SourceLanguage, target: String): EngineAvailability {
        if (!BergamotNative.available) {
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
        if (!BergamotNative.available) return
        // Best-effort warm-up of a just-completed model: a load failure (missing
        // files, native load returning 0) must never crash the caller.
        try {
            val route = models.resolveRoute(source.tag, target, variant(), allowFetch = false) ?: return
            if (!models.isRouteReady(route)) return
            onNativeThread {
                evictIdleLocked(clock())
                withTimeout(Tuning.BERGAMOT_LOAD_TIMEOUT_MS) {
                    ensureSlot(route)
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Log.w(TAG, "Bergamot prewarm failed", t)
        }
    }

    open override suspend fun translatePage(request: PageTranslationRequest): PageTranslationResult {
        if (!BergamotNative.available) {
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

        val outputs = onNativeThread {
            evictIdleLocked(clock())
            val active = withTimeout(Tuning.BERGAMOT_LOAD_TIMEOUT_MS) {
                ensureSlot(route)
            }
            val inputs = pending.map { it.text }.toTypedArray()
            withTimeout(Tuning.BERGAMOT_TRANSLATE_TIMEOUT_MS) {
                when (active) {
                    is Slot.Direct -> BergamotNative.translate(active.handle, inputs)
                    is Slot.Pivot -> BergamotNative.translatePivot(active.first, active.second, inputs)
                }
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
        try {
            activeDispatcher.asExecutor().execute {
                val current = slot
                slot = null
                try {
                    current?.free()
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to free native slot on trim", t)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to dispatch trim to Bergamot dispatcher", t)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val disp = activeDispatcher
        val release = {
            val current = slot
            slot = null
            try {
                current?.free()
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to free native slot", t)
            }
        }
        if (Thread.currentThread().name == THREAD_NAME) {
            release()
            disp.close()
        } else {
            try {
                disp.asExecutor().execute {
                    try {
                        release()
                    } finally {
                        disp.close()
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to dispatch release to Bergamot dispatcher", t)
                disp.close()
            }
        }
    }

    private suspend fun <T> onNativeThread(block: suspend () -> T): T {
        val disp = activeDispatcher
        try {
            return withContext(disp) { block() }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            poisonDispatcher(disp)
            throw timeout
        }
    }

    /**
     * A JNI call cannot be cancelled: after a timeout the stuck call still owns
     * the single native thread, and every later call would queue behind it and
     * time out too. Abandon the thread for a fresh one; the abandoned handles
     * are freed on the old thread once the stuck call returns, then it closes.
     */
    private fun poisonDispatcher(disp: ExecutorCoroutineDispatcher) {
        val abandoned: Slot?
        synchronized(this) {
            if (disp !== activeDispatcher || closed.get()) return
            Log.w(TAG, "Bergamot native call timed out; recycling the native thread")
            abandoned = slot
            slot = null
            activeDispatcher = Executors
                .newSingleThreadExecutor { runnable ->
                    Thread(runnable, THREAD_NAME).apply { isDaemon = true }
                }
                .asCoroutineDispatcher()
        }
        try {
            disp.asExecutor().execute {
                try {
                    abandoned?.free()
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to free abandoned native slot", t)
                } finally {
                    disp.close()
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to retire poisoned Bergamot dispatcher", t)
            try {
                disp.close()
            } catch (_: Throwable) {
                // Already closed.
            }
        }
    }

    private fun ensureSlot(route: ModelRoute): Slot {
        val key = routeKey(route)
        val existing = slot
        if (existing != null && existing.key == key) {
            existing.usedAt = clock()
            return existing
        }
        if (existing != null) {
            // Null the slot before freeing: if free() fails, a retry must not
            // free the same native handle twice (a native double-free aborts
            // the process and cannot be caught).
            slot = null
            try {
                existing.free()
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to free previous Bergamot slot", t)
            }
        }
        val started = clock()
        val created = when (route) {
            is ModelRoute.Direct -> {
                val handle = loadModel(route.model)
                Slot.Direct(key, handle, clock())
            }
            is ModelRoute.Pivot -> {
                val first = loadModel(route.first)
                val second = try {
                    loadModel(route.second)
                } catch (t: Throwable) {
                    BergamotNative.free(first)
                    throw t
                }
                Slot.Pivot(key, first, second, clock())
            }
        }
        Log.d(TAG, "loaded $key in ${clock() - started}ms")
        slot = created
        return created
    }

    private fun loadModel(model: ModelFiles): Long {
        val paths = models.localPaths(model)
        val yaml = models.buildConfigYaml(paths)
        val handle = BergamotNative.load(yaml)
        if (handle == 0L) {
            throw IllegalStateException("Bergamot failed to load ${model.pairCode}/${model.architecture}")
        }
        return handle
    }

    private fun evictIdleLocked(now: Long) {
        val current = slot ?: return
        if (now - current.usedAt >= Tuning.TRANSLATOR_IDLE_MS) {
            slot = null
            try {
                current.free()
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to evict idle Bergamot slot", t)
            }
        }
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
        abstract var usedAt: Long
        abstract fun free()

        class Direct(
            override val key: String,
            val handle: Long,
            override var usedAt: Long,
        ) : Slot() {
            private val freed = AtomicBoolean(false)
            override fun free() {
                if (freed.compareAndSet(false, true)) BergamotNative.free(handle)
            }
        }

        class Pivot(
            override val key: String,
            val first: Long,
            val second: Long,
            override var usedAt: Long,
        ) : Slot() {
            private val freed = AtomicBoolean(false)
            override fun free() {
                if (!freed.compareAndSet(false, true)) return
                BergamotNative.free(first)
                BergamotNative.free(second)
            }
        }
    }

    private companion object {
        const val TAG = "BergamotTranslate"
        const val THREAD_NAME = "bergamot-translate"
    }
}
