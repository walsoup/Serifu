package app.walsoup.serifu.ml

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.model.SourceLanguage
import app.serifu.core.vision.OcrLine
import app.serifu.core.vision.charSizeOf
import app.serifu.core.vision.orientationOf
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import java.util.concurrent.Executor
import kotlin.math.max
import kotlin.math.roundToInt

class OcrEngine {
    private val recognizers = mutableMapOf<SourceLanguage, TextRecognizer>()
    private val retiring = mutableListOf<TextRecognizer>()
    private var inFlight = 0
    private val lock = Any()

    suspend fun recognize(bitmap: Bitmap, language: SourceLanguage): List<OcrLine> {
        val longSide = max(bitmap.width, bitmap.height)
        val scaleDown = if (longSide > Tuning.OCR_LONG_SIDE_MAX_PX) {
            Tuning.OCR_LONG_SIDE_MAX_PX.toFloat() / longSide
        } else {
            1f
        }
        // ML Kit tasks are not cancellable: a cancelled coroutine must not free
        // pixels the in-flight task still reads. Always hand it a privately owned
        // copy, recycled only after the task completes.
        val owned = if (scaleDown < 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scaleDown).roundToInt().coerceAtLeast(1),
                (bitmap.height * scaleDown).roundToInt().coerceAtLeast(1),
                true,
            )
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
        }
        val back = if (scaleDown < 1f) 1f / scaleDown else 1f
        // The recognizer and the pixels stay in use until the task itself ends,
        // which on cancellation is later than this coroutine.
        val finish = {
            if (owned !== bitmap && !owned.isRecycled) owned.recycle()
            synchronized(lock) {
                inFlight--
                closeRetiredLocked()
            }
        }
        val task = try {
            synchronized(lock) {
                inFlight++
                recognizerLocked(language)
            }.process(InputImage.fromBitmap(owned, 0))
        } catch (t: Throwable) {
            finish()
            throw t
        }
        task.addOnCompleteListener(DIRECT_EXECUTOR) { finish() }
        val text = task.await()
        return text.textBlocks.flatMap { block -> block.lines }.mapNotNull { line ->
            val box = line.boundingBox?.let { scale(it, back) } ?: return@mapNotNull null
            OcrLine(
                text = line.text,
                box = box,
                confidence = line.confidence,
                angleDeg = line.angle,
                language = line.recognizedLanguage,
                symbolBoxes = line.elements.flatMap { element ->
                    element.symbols.mapNotNull { symbol -> symbol.boundingBox?.let { scale(it, back) } }
                },
            )
        }
    }

    /**
     * Primary pass plus a half-scale rescue pass. ML Kit's detector misses
     * giant SFX glyphs at full resolution (e.g. ゴシ in Blackjack p7's sink
     * ovals) while finding them once they shrink to ordinary text size.
     * Only giant, non-overlapping rescue lines are merged back, so the
     * rescue pass cannot duplicate dialogue or promote background signage.
     */
    suspend fun recognizeWithRescue(bitmap: Bitmap, language: SourceLanguage): List<OcrLine> {
        val primary = recognize(bitmap, language)
        if (max(bitmap.width, bitmap.height) < Tuning.OCR_RESCUE_MIN_LONG_SIDE_PX) return primary
        var merged = primary
        var halfScaleCount = 0
        val smallW = (bitmap.width * Tuning.OCR_RESCUE_SCALE).roundToInt().coerceAtLeast(1)
        val smallH = (bitmap.height * Tuning.OCR_RESCUE_SCALE).roundToInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(bitmap, smallW, smallH, true)
        try {
            val raw = recognize(small, language)
            halfScaleCount = raw.size
            if (raw.isNotEmpty()) {
                val sx = bitmap.width.toFloat() / smallW
                val sy = bitmap.height.toFloat() / smallH
                val scaled = raw.map { line ->
                    line.copy(
                        box = scaleRect(line.box, sx, sy),
                        symbolBoxes = line.symbolBoxes.map { scaleRect(it, sx, sy) },
                    )
                }
                merged = mergeRescueLines(primary, scaled)
            }
        } finally {
            if (!small.isRecycled) small.recycle()
        }
        // Portrait frames: the half-scale pass shrinks giants below the
        // detector's floor (360px-wide frame). Fall back to tiles, which
        // present each giant at ordinary text size in its own crop.
        var tileCount = 0
        if (merged.size == primary.size) {
            val tileLines = recognizeTiles(bitmap, language)
            tileCount = tileLines.size
            if (tileLines.isNotEmpty()) {
                merged = mergeRescueLines(merged, tileLines, Tuning.OCR_RESCUE_TILE_MIN_CHAR_RATIO)
            }
        }
        Log.d(
            TAG,
            "rescue: primary=${primary.size} halfScale=$halfScaleCount tiles=$tileCount merged=${merged.size}",
        )
        return merged
    }

    /**
     * OCRs overlapping tiles of [bitmap], first brought down to the frame width
     * the tile size was tuned for. Boxes are mapped back to [bitmap] coords.
     */
    private suspend fun recognizeTiles(bitmap: Bitmap, language: SourceLanguage): List<OcrLine> {
        val shortSide = minOf(bitmap.width, bitmap.height)
        if (shortSide <= Tuning.OCR_RESCUE_TILE_FRAME_SHORT_PX) return recognizeFrameTiles(bitmap, language)
        val factor = Tuning.OCR_RESCUE_TILE_FRAME_SHORT_PX.toFloat() / shortSide
        val width = (bitmap.width * factor).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * factor).roundToInt().coerceAtLeast(1)
        val frame = Bitmap.createScaledBitmap(bitmap, width, height, true)
        try {
            val sx = bitmap.width.toFloat() / width
            val sy = bitmap.height.toFloat() / height
            return recognizeFrameTiles(frame, language).map { line ->
                line.copy(
                    box = scaleRect(line.box, sx, sy),
                    symbolBoxes = line.symbolBoxes.map { scaleRect(it, sx, sy) },
                )
            }
        } finally {
            if (!frame.isRecycled) frame.recycle()
        }
    }

    private suspend fun recognizeFrameTiles(bitmap: Bitmap, language: SourceLanguage): List<OcrLine> {
        val tile = Tuning.OCR_RESCUE_TILE_PX
        val overlap = Tuning.OCR_RESCUE_TILE_OVERLAP_PX
        val out = ArrayList<OcrLine>()
        for (oy in tileOrigins(bitmap.height, tile, overlap)) {
            for (ox in tileOrigins(bitmap.width, tile, overlap)) {
                val tw = minOf(tile, bitmap.width - ox)
                val th = minOf(tile, bitmap.height - oy)
                val crop = Bitmap.createBitmap(bitmap, ox, oy, tw, th)
                // A full-size "crop" of an immutable bitmap is that same bitmap.
                try {
                    for (line in recognize(crop, language)) {
                        out.add(
                            line.copy(
                                box = offsetRect(line.box, ox, oy),
                                symbolBoxes = line.symbolBoxes.map { offsetRect(it, ox, oy) },
                            ),
                        )
                    }
                } finally {
                    if (crop !== bitmap && !crop.isRecycled) crop.recycle()
                }
            }
        }
        return out
    }

    private fun offsetRect(rect: IntRect, dx: Int, dy: Int): IntRect =
        IntRect(rect.left + dx, rect.top + dy, rect.right + dx, rect.bottom + dy)

    /** Same as [reset]: a recognizer still running is closed when its task ends. */
    fun close() = reset()

    /**
     * Releases native recognizers without replacing this instance.
     * PagePipeline and TranslationCoordinator hold this reference, so the
     * instance must stay stable across memory trims; lazily rebuilt on next use.
     * If an inference is in flight, recognizers are marked for retirement and closed
     * as soon as the in-flight task completes, preventing mid-inference aborts.
     */
    fun reset() {
        synchronized(lock) {
            retiring.addAll(recognizers.values)
            recognizers.clear()
            closeRetiredLocked()
        }
    }

    private fun closeRetiredLocked() {
        if (inFlight > 0) return
        retiring.forEach { it.close() }
        retiring.clear()
    }

    private fun recognizerLocked(language: SourceLanguage): TextRecognizer =
        recognizers.getOrPut(language) {
            val options = when (language) {
                SourceLanguage.JA -> JapaneseTextRecognizerOptions.Builder().build()
                SourceLanguage.ZH -> ChineseTextRecognizerOptions.Builder().build()
                SourceLanguage.KO -> KoreanTextRecognizerOptions.Builder().build()
                else -> TextRecognizerOptions.DEFAULT_OPTIONS
            }
            TextRecognition.getClient(options)
        }

    private fun scaleRect(rect: IntRect, sx: Float, sy: Float): IntRect = IntRect(
        (rect.left * sx).roundToInt(),
        (rect.top * sy).roundToInt(),
        (rect.right * sx).roundToInt(),
        (rect.bottom * sy).roundToInt(),
    )

    private fun scale(rect: Rect, factor: Float): IntRect {
        if (factor == 1f) return IntRect(rect.left, rect.top, rect.right, rect.bottom)
        return IntRect(
            (rect.left * factor).roundToInt(),
            (rect.top * factor).roundToInt(),
            (rect.right * factor).roundToInt(),
            (rect.bottom * factor).roundToInt(),
        )
    }

    companion object {
        const val TAG = "SerifuOcr"

        /** Completion runs on ML Kit's own thread, so Main being busy cannot delay it. */
        private val DIRECT_EXECUTOR = Executor { it.run() }

        /** Tile origins covering [length] with [tile]-sized windows stepped by tile−overlap; last tile clamped to the far edge. */
        fun tileOrigins(length: Int, tile: Int, overlap: Int): List<Int> {
            if (length <= tile) return listOf(0)
            val step = maxOf(1, tile - overlap)
            val origins = ArrayList<Int>()
            var origin = 0
            while (origin + tile < length) {
                origins.add(origin)
                origin += step
            }
            val last = length - tile
            if (origins.lastOrNull() != last) origins.add(last)
            return origins
        }

        /**
         * Merges half-scale rescue lines (already mapped back to primary
         * coordinates) into the primary result. A rescue line survives only
         * when it is a missed giant: its char size clears
         * [Tuning.OCR_RESCUE_MIN_CHAR_RATIO] times the primary median (no
         * ratio gate when the primary pass found nothing), and it does not
         * overlap any already-accepted line (centre inside an inflated box,
         * or IoU >= 0.25).
         */
        fun mergeRescueLines(
            primary: List<OcrLine>,
            rescued: List<OcrLine>,
            minRatio: Float = Tuning.OCR_RESCUE_MIN_CHAR_RATIO,
        ): List<OcrLine> {
            if (rescued.isEmpty()) return primary
            val sizes = primary.map { charSizeOf(it, orientationOf(it)) }.sorted()
            val medianChar = if (sizes.isEmpty()) 0f else sizes[sizes.size / 2]
            val accepted = primary.toMutableList()
            for (line in rescued) {
                if (line.text.isBlank() || line.box.isEmpty) continue
                if (medianChar > 0f &&
                    charSizeOf(line, orientationOf(line)) < medianChar * minRatio
                ) {
                    continue
                }
                if (accepted.any { overlaps(line.box, it.box) }) continue
                accepted.add(line)
            }
            return accepted
        }

        private fun overlaps(a: IntRect, b: IntRect): Boolean {
            val inter = a.intersect(b)
            if (inter.isEmpty) return false
            val interArea = inter.width.toLong() * inter.height.toLong()
            val unionArea = a.width.toLong() * a.height.toLong() +
                b.width.toLong() * b.height.toLong() - interArea
            if (unionArea > 0 && interArea.toFloat() / unionArea.toFloat() >= 0.25f) return true
            val pad = minOf(a.width, a.height) / 4
            val inflated = IntRect(b.left - pad, b.top - pad, b.right + pad, b.bottom + pad)
            return inflated.contains(a.centerX, a.centerY)
        }
    }
}
