package app.walsoup.serifu.ml

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import app.walsoup.serifu.capture.CapturedFrame
import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.image.LumaImage
import app.serifu.core.model.SourceLanguage
import app.serifu.core.vision.OcrLine
import app.serifu.core.vision.VerticalRetileMath
import kotlin.math.roundToInt

/**
 * Vertical re-tiling quality pass (plan.md 10.4.1): ML Kit's vertical
 * Japanese/Chinese recognition is the weakest link. Low-confidence or
 * count-mismatched vertical columns are split into glyph cells, laid out
 * as horizontal strips with quiet margins, and re-OCR'd in as few mosaics as
 * fit the OCR size limit. The better reading wins. Columns ML Kit never read as such come in as
 * `blank` lines and take whatever this pass reads, with its real confidence.
 */
class VerticalRetiler {
    suspend fun retile(
        lines: List<OcrLine>,
        frame: CapturedFrame,
        source: SourceLanguage,
        ocr: OcrEngine,
        extended: List<OcrLine> = emptyList(),
        blank: List<OcrLine> = emptyList(),
    ): List<OcrLine> = retile(lines, frame.bitmap, frame.luma.full, source, extended, blank, ocr::recognize)

    internal suspend fun retile(
        lines: List<OcrLine>,
        bitmap: Bitmap,
        full: LumaImage,
        source: SourceLanguage,
        extended: List<OcrLine>,
        blank: List<OcrLine>,
        recognize: suspend (Bitmap, SourceLanguage) -> List<OcrLine>,
    ): List<OcrLine> {
        if (!VerticalRetileMath.isEligibleLanguage(source) || lines.isEmpty()) return lines
        fun grew(line: OcrLine) = extended.any { it === line }
        fun isBlank(line: OcrLine) = blank.any { it === line }
        val candidates = lines.filter { VerticalRetileMath.needsRetile(it) || grew(it) || isBlank(it) }
        if (candidates.isEmpty()) return lines
        val strips = ArrayList<PlacedStrip>()
        try {
            for (line in candidates) {
                val strip = buildStrip(line, bitmap, full) ?: continue
                strips.add(strip)
            }
            if (strips.isEmpty()) return lines
            val improved = arrayOfNulls<Scored>(strips.size)
            val batches = VerticalRetileMath.mosaicBatches(
                strips.map { it.bitmap.width },
                strips.map { it.bitmap.height },
                Tuning.OCR_LONG_SIDE_MAX_PX,
            )
            for (batch in batches) {
                val part = batch.map { strips[it] }
                val mosaic = buildMosaic(part)
                try {
                    val reOcred = recognize(mosaic.bitmap, source)
                    assignToStrips(reOcred, part, mosaic.tops).forEachIndexed { i, scored -> improved[batch[i]] = scored }
                } finally {
                    mosaic.bitmap.recycle()
                }
            }
            if (improved.all { it == null }) return lines
            return lines.map { line ->
                // Identity: two structurally equal lines must not share a strip.
                val strip = strips.indexOfFirst { it.candidate === line }
                val scored = improved.getOrNull(strip)
                if (scored != null && isBlank(line)) {
                    // Weak scores are kept as they are: BalloonText.settle weighs them against the first reading.
                    line.copy(text = scored.text, confidence = scored.confidence)
                } else if (scored != null &&
                    (
                        VerticalRetileMath.shouldAccept(line, scored.text, scored.confidence) ||
                            (grew(line) && VerticalRetileMath.shouldAcceptExtension(line, scored.text, scored.confidence))
                        )
                ) {
                    line.copy(
                        text = scored.text,
                        confidence = scored.confidence,
                        symbolBoxes = emptyList(),
                    )
                } else {
                    line
                }
            }
        } finally {
            for (strip in strips) {
                if (!strip.bitmap.isRecycled) strip.bitmap.recycle()
            }
        }
    }

    private data class PlacedStrip(
        val candidate: OcrLine,
        val bitmap: Bitmap,
        val bgLuma: Int,
    )

    private data class Scored(val text: String, val confidence: Float)

    private data class Mosaic(val bitmap: Bitmap, val tops: List<Int>)

    private fun buildStrip(line: OcrLine, bitmap: Bitmap, full: LumaImage): PlacedStrip? {
        val charSize = VerticalRetileMath.verticalCharSize(line.box)
        if (charSize <= 0f) return null
        val box = line.box.intersect(IntRect(0, 0, bitmap.width, bitmap.height))
        if (box.isEmpty || box.width <= 0 || box.height <= 0) return null
        val bg = VerticalRetileMath.backgroundLevel(full, box)
        val cells = if (line.text.isEmpty()) {
            VerticalRetileMath.blankCells(full, box, charSize, bg)
        } else {
            VerticalRetileMath.projectionCells(full, box, charSize, bg)
                ?: VerticalRetileMath.fixedCells(box, charSize)
        }
        if (cells.isEmpty() || (cells.size < 2 && line.text.isNotEmpty())) return null
        val rawMaxH = cells.maxOf { it.height }.coerceAtLeast(1)
        val upscale = if (rawMaxH < Tuning.VERTICAL_RETILE_MIN_STRIP_HEIGHT_PX) {
            (Tuning.VERTICAL_RETILE_MIN_STRIP_HEIGHT_PX.toFloat() / rawMaxH).coerceAtMost(2f)
        } else {
            1f
        }
        val spacing = (Tuning.VERTICAL_RETILE_CELL_SPACING * charSize * upscale).roundToInt().coerceAtLeast(2)
        val pad = (charSize * Tuning.VERTICAL_RETILE_STRIP_PAD_FACTOR * upscale).roundToInt().coerceAtLeast(8)
        val contentH = (rawMaxH * upscale).roundToInt().coerceAtLeast(1)
        val contentW = cells.sumOf { (it.width * upscale).roundToInt().coerceAtLeast(1) } +
            spacing * (cells.size - 1)
        val stripW = contentW + pad * 2
        val stripH = contentH + pad * 2
        if (stripW <= 0 || stripH <= 0 || stripW > 4096 || stripH > 4096) return null
        val strip = Bitmap.createBitmap(stripW, stripH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(strip)
        canvas.drawColor(grey(bg))
        val paint = if (upscale > 1f) Paint(Paint.FILTER_BITMAP_FLAG) else null
        var x = pad
        for (cell in cells) {
            val src = Rect(cell.left, cell.top, cell.right, cell.bottom)
            val dstW = (cell.width * upscale).roundToInt().coerceAtLeast(1)
            val dstH = (cell.height * upscale).roundToInt().coerceAtLeast(1)
            val top = pad + (contentH - dstH) / 2
            val dst = Rect(x, top, x + dstW, top + dstH)
            canvas.drawBitmap(bitmap, src, dst, paint)
            x += dstW + spacing
        }
        return PlacedStrip(line, strip, bg)
    }

    private fun buildMosaic(strips: List<PlacedStrip>): Mosaic {
        val maxH = strips.maxOf { it.bitmap.height }.coerceAtLeast(1)
        val gap = VerticalRetileMath.mosaicGap(maxH)
        val width = strips.maxOf { it.bitmap.width }.coerceAtLeast(1)
        val tops = ArrayList<Int>(strips.size)
        var height = 0
        for (strip in strips) {
            tops.add(height)
            height += strip.bitmap.height + gap
        }
        height = (height - gap).coerceAtLeast(1)
        val mosaic = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(mosaic)
        val paint = Paint()
        for (i in strips.indices) {
            val strip = strips[i]
            val top = tops[i]
            paint.color = grey(strip.bgLuma)
            canvas.drawRect(0f, top.toFloat(), width.toFloat(), (top + strip.bitmap.height).toFloat(), paint)
            canvas.drawBitmap(strip.bitmap, 0f, top.toFloat(), null)
        }
        return Mosaic(mosaic, tops)
    }

    private fun assignToStrips(
        reOcred: List<OcrLine>,
        strips: List<PlacedStrip>,
        tops: List<Int>,
    ): List<Scored?> {
        val perStrip = List(strips.size) { mutableListOf<OcrLine>() }
        for (line in reOcred) {
            val cy = line.box.centerY
            for (i in strips.indices) {
                val top = tops.getOrNull(i) ?: continue
                if (cy in top until top + strips[i].bitmap.height) {
                    perStrip[i].add(line)
                    break
                }
            }
        }
        return perStrip.map { group ->
            if (group.isEmpty()) {
                null
            } else {
                val ordered = group.sortedBy { it.box.left }
                val text = ordered.joinToString("") { it.text.trim() }
                val confidence = ordered.map { it.confidence }.average().toFloat()
                Scored(text, confidence)
            }
        }
    }

    private fun grey(luma: Int): Int {
        val v = luma.coerceIn(0, 255)
        return (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    }
}
