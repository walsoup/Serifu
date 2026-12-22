package app.walsoup.serifu.ml

import android.os.SystemClock
import app.serifu.core.Tuning
import app.serifu.core.model.BubbleKind
import app.serifu.core.model.SourceLanguage
import app.serifu.core.translate.EngineAvailability
import app.serifu.core.translate.EngineId
import app.serifu.core.translate.PageTranslationRequest
import app.serifu.core.translate.PageTranslationResult
import app.serifu.core.translate.TranslationCache
import app.serifu.core.translate.TranslationEngine
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

enum class UnavailableReason {
    MISSING_PACK,
    WIFI_REQUIRED,
    NETWORK,
    TIMEOUT,
}

class TranslationUnavailable(
    val languageName: String,
    val reason: UnavailableReason = UnavailableReason.MISSING_PACK,
) : RuntimeException(languageName)

/**
 * On-device translator seam so unit tests can script download and translate
 * without a model pack. Production uses [MlKitTranslationEngine]'s ML Kit client.
 */
internal interface TranslateSession {
    suspend fun downloadModelIfNeeded(requireWifi: Boolean)
    suspend fun translate(text: String): String
    fun close()
}

/**
 * On-device ML Kit translation. Tasks cannot be cancelled; callers drop stale generations.
 * Sound effects are romanized instead of translated, because ML Kit turns them into noise.
 *
 * A slot is model-verified only after translate succeeds. A later failure clears that flag,
 * downloads the pack again, and retries once. A second failure hands back that bubble's source
 * line (uncacheable) so one bad bubble cannot drop the rest of the page.
 */
class MlKitTranslationEngine(
    private val cache: TranslationCache = TranslationCache(),
    private val wifiOnly: () -> Boolean = { true },
    private val isOnUnmeteredNetwork: () -> Boolean = { true },
    private val clock: () -> Long = SystemClock::uptimeMillis,
) : TranslationEngine {
    private var sessionFactory: ((SourceLanguage, String) -> TranslateSession)? = null

    internal constructor(
        cache: TranslationCache = TranslationCache(),
        wifiOnly: () -> Boolean = { true },
        isOnUnmeteredNetwork: () -> Boolean = { true },
        clock: () -> Long = SystemClock::uptimeMillis,
        sessions: (SourceLanguage, String) -> TranslateSession,
    ) : this(cache, wifiOnly, isOnUnmeteredNetwork, clock) {
        sessionFactory = sessions
    }

    /** Guarded by itself: pages run on Default while the service closes on Main. */
    private val slots = HashMap<String, Slot>()

    override val id: EngineId = EngineId.MLKIT

    override suspend fun availability(source: SourceLanguage, target: String): EngineAvailability {
        val downloaded = RemoteModelManager.getInstance()
            .getDownloadedModels(TranslateRemoteModel::class.java)
            .await()
        val wanted = listOf(languageCode(source), targetCode(target))
        val present = downloaded.map { it.language }.toSet()
        return if (wanted.all { it in present }) {
            EngineAvailability.Ready
        } else {
            EngineAvailability.NeedsDownload(Tuning.MLKIT_PACK_APPROX_BYTES)
        }
    }

    override suspend fun translatePage(request: PageTranslationRequest): PageTranslationResult {
        evictIdle(clock())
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
        if (pending.isNotEmpty()) {
            val slot = client(request.source, request.target)
            val fresh = ArrayList<Attempt>(pending.size)
            slot.gate.withLock {
                // Verified means a previous translate succeeded, so the pack is already loaded.
                if (!slot.modelVerified) downloadModel(slot, request)
                val pageStarted = clock()
                for (bubble in pending) {
                    fresh.add(translateOrRecover(slot, request, bubble, pageStarted))
                }
            }
            for (attempt in fresh) {
                if (attempt.text.isEmpty()) continue
                translated[attempt.id] = attempt.text
                if (!attempt.cacheable) continue
                val source = pending.first { it.id == attempt.id }.text
                cache.put(cache.key(id, request.target, cacheKey(request, source)), attempt.text)
            }
        }
        return PageTranslationResult(id, translated)
    }

    override fun close() {
        val open = synchronized(slots) {
            slots.values.toList().also { slots.clear() }
        }
        open.forEach { it.session.close() }
    }

    private fun failureReason(timedOut: Boolean): UnavailableReason {
        if (wifiOnly() && !isOnUnmeteredNetwork()) return UnavailableReason.WIFI_REQUIRED
        return if (timedOut) UnavailableReason.TIMEOUT else UnavailableReason.MISSING_PACK
    }

    private fun evictIdle(now: Long) {
        val stale = synchronized(slots) {
            val expired = slots.filterValues { now - it.usedAt >= Tuning.TRANSLATOR_IDLE_MS }
            slots.keys.removeAll(expired.keys)
            expired.values.toList()
        }
        stale.forEach { it.session.close() }
    }

    private suspend fun downloadModel(slot: Slot, request: PageTranslationRequest) {
        val requireWifi = wifiOnly()
        android.util.Log.d(
            "MlKitTranslate",
            "download ${request.source.tag}->${request.target} wifiOnly=$requireWifi",
        )
        try {
            kotlinx.coroutines.withTimeout(Tuning.MLKIT_DOWNLOAD_TIMEOUT_MS) {
                slot.session.downloadModelIfNeeded(requireWifi)
            }
        } catch (timedOut: kotlinx.coroutines.TimeoutCancellationException) {
            android.util.Log.w(
                "MlKitTranslate",
                "download timed out after ${Tuning.MLKIT_DOWNLOAD_TIMEOUT_MS}ms " +
                    "(${request.source.tag}, wifiOnly=$requireWifi)",
            )
            throw TranslationUnavailable(request.source.englishName, failureReason(timedOut = true))
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            android.util.Log.e("MlKitTranslate", "downloadModelIfNeeded failed", t)
            throw TranslationUnavailable(request.source.englishName, failureReason(timedOut = false))
        }
    }

    /**
     * One translate failure clears [Slot.modelVerified] and rechecks the pack.
     * The retry gets a fresh cold budget. A second failure degrades this bubble to its
     * source text (uncacheable) and lets the rest of the page translate. A failing pack
     * recheck still throws [TranslationUnavailable] so the UI offers the download.
     */
    private suspend fun translateOrRecover(
        slot: Slot,
        request: PageTranslationRequest,
        bubble: app.serifu.core.translate.BubbleText,
        pageStarted: Long,
    ): Attempt {
        try {
            return translateBubble(slot, bubble, pageStarted)
        } catch (failed: TranslationFailed) {
            slot.modelVerified = false
            android.util.Log.w(
                "MlKitTranslate",
                "clearing verified model after translate failure; rechecking pack",
                failed,
            )
            downloadModel(slot, request)
            try {
                return translateBubble(slot, bubble, clock())
            } catch (again: TranslationFailed) {
                slot.modelVerified = false
                android.util.Log.w(
                    "MlKitTranslate",
                    "translation failed after model recheck; leaving [${bubble.id}] untranslated",
                    again,
                )
                return Attempt(bubble.id, bubble.text, cacheable = false)
            }
        }
    }

    private suspend fun translateBubble(
        slot: Slot,
        bubble: app.serifu.core.translate.BubbleText,
        pageStarted: Long,
    ): Attempt {
        if (!slot.modelVerified && clock() - pageStarted >= Tuning.MLKIT_PAGE_COLD_TIMEOUT_MS) {
            android.util.Log.w("MlKitTranslate", "page cold budget spent; leaving [${bubble.id}] untranslated")
            return Attempt(bubble.id, bubble.text, cacheable = false)
        }
        val budget = if (slot.modelVerified) Tuning.MLKIT_TRANSLATE_TIMEOUT_MS else Tuning.MLKIT_TRANSLATE_COLD_TIMEOUT_MS
        return try {
            val text = kotlinx.coroutines.withTimeoutOrNull(budget) {
                slot.session.translate(bubble.text).trim()
            }
            if (text == null) {
                if (app.walsoup.serifu.BuildConfig.DEBUG) {
                    android.util.Log.w(
                        "MlKitTranslate",
                        "timeout ${budget}ms [${bubble.id}]: '${bubble.text}'",
                    )
                } else {
                    android.util.Log.w("MlKitTranslate", "timeout ${budget}ms [${bubble.id}]")
                }
                Attempt(bubble.id, bubble.text, cacheable = false)
            } else {
                slot.modelVerified = true
                slot.usedAt = clock()
                if (app.walsoup.serifu.BuildConfig.DEBUG) {
                    android.util.Log.d("MlKitTranslate", "Translated [${bubble.id}]: '${bubble.text}' -> '$text'")
                } else {
                    android.util.Log.d("MlKitTranslate", "Translated [${bubble.id}]: ${bubble.text.length} chars -> ${text.length} chars")
                }
                Attempt(bubble.id, text, cacheable = true)
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            slot.modelVerified = false
            if (app.walsoup.serifu.BuildConfig.DEBUG) {
                android.util.Log.w("MlKitTranslate", "Failed translating bubble ${bubble.id}: '${bubble.text}'", t)
            } else {
                android.util.Log.w("MlKitTranslate", "Failed translating bubble ${bubble.id}", t)
            }
            throw TranslationFailed(t)
        }
    }

    private fun client(source: SourceLanguage, target: String): Slot {
        val key = "${languageCode(source)}|${targetCode(target)}"
        return synchronized(slots) {
            slots.getOrPut(key) { Slot(openSession(source, target), clock()) }
                .also { it.usedAt = clock() }
        }
    }

    private fun openSession(source: SourceLanguage, target: String): TranslateSession {
        val factory = sessionFactory
        if (factory != null) return factory(source, target)
        return openMlKit(source, target)
    }

    private fun openMlKit(source: SourceLanguage, target: String): TranslateSession =
        MlKitSession(languageCode(source), targetCode(target))

    private fun cacheKey(request: PageTranslationRequest, text: String): String =
        "${request.source.tag}|$text"

    private fun languageCode(source: SourceLanguage): String =
        TranslateLanguage.fromLanguageTag(source.tag) ?: TranslateLanguage.ENGLISH

    private fun targetCode(tag: String): String =
        TranslateLanguage.fromLanguageTag(tag) ?: TranslateLanguage.ENGLISH

    private class Slot(
        val session: TranslateSession,
        @Volatile var usedAt: Long,
        @Volatile var modelVerified: Boolean = false,
        val gate: Mutex = Mutex(),
    )

    private class Attempt(val id: Int, val text: String, val cacheable: Boolean)

    private class TranslationFailed(cause: Throwable) : RuntimeException(cause)

    private class MlKitSession(
        source: String,
        target: String,
    ) : TranslateSession {
        private val translator: Translator = Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(source)
                .setTargetLanguage(target)
                .build(),
        )

        override suspend fun downloadModelIfNeeded(requireWifi: Boolean) {
            val conditions = DownloadConditions.Builder().apply {
                if (requireWifi) requireWifi()
            }.build()
            translator.downloadModelIfNeeded(conditions).await()
        }

        override suspend fun translate(text: String): String = translator.translate(text).await()

        override fun close() {
            translator.close()
        }
    }
}
