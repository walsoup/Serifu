package app.serifu.core.image

import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import kotlin.math.sqrt

class BoxPyramid(
    val full: LumaImage,
    val quarter: LumaImage,
    val tiny: LumaImage,
)

class LumaImage(
    val width: Int,
    val height: Int,
    val bytes: ByteArray,
) {
    init {
        require(width > 0 && height > 0 && bytes.size == width * height) {
            "luma ${width}x$height does not match ${bytes.size} bytes"
        }
    }

    operator fun get(x: Int, y: Int): Int {
        require(x in 0 until width && y in 0 until height) {
            "luma read ($x,$y) outside ${width}x$height"
        }
        return bytes[y * width + x].toInt() and 0xFF
    }
}

object LumaMath {
    fun of(red: Int, green: Int, blue: Int): Int =
        (Tuning.LUMA_R * red + Tuning.LUMA_G * green + Tuning.LUMA_B * blue) shr 8

    /** Bin count for one side. Leftover pixels are dropped; a short side still yields one bin. */
    fun downsampledSide(source: Int, factor: Int): Int {
        require(factor >= 1)
        return (source / factor).coerceAtLeast(1)
    }

    /**
     * @param reuse when exactly the output size, it becomes the image's backing
     *   store (aliased, not copied). The caller must not touch it afterwards;
     *   the :app frame converter pools these buffers across frames.
     */
    fun boxDownsample(
        pixels: IntArray,
        width: Int,
        height: Int,
        factor: Int,
        reuse: ByteArray? = null,
    ): LumaImage {
        require(factor >= 1)
        require(pixels.size >= width * height)
        val outW = downsampledSide(width, factor)
        val outH = downsampledSide(height, factor)
        val bytes = reusedBytes(reuse, outW * outH)
        for (oy in 0 until outH) {
            for (ox in 0 until outW) {
                boxWindow(ox, oy, factor, width, height) { x0, x1, y0, y1 ->
                    var sum = 0
                    var count = 0
                    for (y in y0 until y1) {
                        val row = y * width
                        for (x in x0 until x1) {
                            sum += lumaOf(pixels[row + x])
                            count++
                        }
                    }
                    bytes[oy * outW + ox] = (if (count == 0) 0 else sum / count).toByte()
                }
            }
        }
        return LumaImage(outW, outH, bytes)
    }

    /**
     * One ARGB scan that matches three [boxDownsample] calls at factors 1,
     * [Tuning.LUMA_PYRAMID_QUARTER], and [Tuning.LUMA_PYRAMID_TINY].
     *
     * Each source pixel is converted with [of] once and added to every bin whose
     * window contains it. Bin edges are the same as [boxDownsample]
     * (`x1 = min(x0 + factor, width)`, and the same for y). A dimension that is
     * not a multiple of the factor drops the leftover strip; it does not stretch
     * the last bin. Each bin is stored as `(sum / count).toByte()`, where count
     * is the number of source pixels that fell in that bin.
     *
     * Quarter and tiny factors must be powers of two so the pixel walk can use
     * shifts and stepped bins. There is no integer division in that walk.
     *
     * [reuseFull], [reuseQuarter], and [reuseTiny] are used only when their
     * length is exactly the output size. [reuseQuarterSums] and [reuseTinySums]
     * are the same for the bin accumulators: an exact-size array is cleared and
     * reused, so a pooled buffer does not have to arrive zeroed.
     */
    fun boxPyramid(
        pixels: IntArray,
        width: Int,
        height: Int,
        reuseFull: ByteArray? = null,
        reuseQuarter: ByteArray? = null,
        reuseTiny: ByteArray? = null,
        reuseQuarterSums: IntArray? = null,
        reuseTinySums: IntArray? = null,
    ): BoxPyramid {
        require(width > 0 && height > 0)
        require(pixels.size >= width * height)
        val quarterFactor = Tuning.LUMA_PYRAMID_QUARTER
        val tinyFactor = Tuning.LUMA_PYRAMID_TINY
        val quarterShift = potShift(quarterFactor)
        val tinyShift = potShift(tinyFactor)
        require(tinyShift >= quarterShift) {
            "tiny factor $tinyFactor must be a multiple of quarter factor $quarterFactor"
        }
        val quarterW = downsampledSide(width, quarterFactor)
        val quarterH = downsampledSide(height, quarterFactor)
        val tinyW = downsampledSide(width, tinyFactor)
        val tinyH = downsampledSide(height, tinyFactor)
        val fullBytes = reusedBytes(reuseFull, width * height)
        val quarterBytes = reusedBytes(reuseQuarter, quarterW * quarterH)
        val tinyBytes = reusedBytes(reuseTiny, tinyW * tinyH)
        val quarterSums = reusedInts(reuseQuarterSums, quarterW * quarterH)
        val tinySums = reusedInts(reuseTinySums, tinyW * tinyH)
        val quarterCoverX = coveredSource(width, quarterW, quarterShift)
        val tinyCoverX = coveredSource(width, tinyW, tinyShift)
        val quarterCoverY = coveredSource(height, quarterH, quarterShift)
        val tinyCoverY = coveredSource(height, tinyH, tinyShift)
        val quarterGroupsPerTiny = tinyFactor ushr quarterShift
        var y = 0
        while (y < height) {
            val row = y * width
            val quarterRow = if (y < quarterCoverY) (y ushr quarterShift) * quarterW else -1
            val tinyRow = if (y < tinyCoverY) (y ushr tinyShift) * tinyW else -1
            accumulateRow(
                pixels = pixels,
                fullBytes = fullBytes,
                row = row,
                width = width,
                quarterSums = quarterSums,
                tinySums = tinySums,
                quarterRow = quarterRow,
                tinyRow = tinyRow,
                quarterCoverX = quarterCoverX,
                tinyCoverX = tinyCoverX,
                quarterShift = quarterShift,
                tinyShift = tinyShift,
                quarterFactor = quarterFactor,
                tinyFactor = tinyFactor,
                quarterGroupsPerTiny = quarterGroupsPerTiny,
            )
            y++
        }
        writeBoxAverages(quarterSums, quarterBytes, width, height, quarterW, quarterH, quarterFactor)
        writeBoxAverages(tinySums, tinyBytes, width, height, tinyW, tinyH, tinyFactor)
        return BoxPyramid(
            full = LumaImage(width, height, fullBytes),
            quarter = LumaImage(quarterW, quarterH, quarterBytes),
            tiny = LumaImage(tinyW, tinyH, tinyBytes),
        )
    }

    private fun reusedBytes(reuse: ByteArray?, size: Int): ByteArray =
        if (reuse != null && reuse.size == size) reuse else ByteArray(size)

    private fun reusedInts(reuse: IntArray?, size: Int): IntArray {
        if (reuse != null && reuse.size == size) {
            reuse.fill(0)
            return reuse
        }
        return IntArray(size)
    }

    /** Source pixels that fall in a bin. `bins shl shift` is `bins * 2^shift` with no division. */
    private fun coveredSource(source: Int, bins: Int, shift: Int): Int {
        val spanned = bins.toLong() shl shift
        return if (spanned >= source.toLong()) source else spanned.toInt()
    }

    private fun potShift(factor: Int): Int {
        require(factor >= 1 && factor and (factor - 1) == 0) {
            "pyramid factor $factor must be a power of two"
        }
        var shift = 0
        var value = factor
        while (value > 1) {
            value = value ushr 1
            shift++
        }
        return shift
    }

    private fun lumaOf(pixel: Int): Int =
        of((pixel shr 16) and 0xFF, (pixel shr 8) and 0xFF, pixel and 0xFF)

    /**
     * Shared bin edges for [boxDownsample], [downsampleLuma], and [writeBoxAverages].
     * `x0 = ox * factor`, `x1 = min(x0 + factor, sourceWidth)`, and the same for y.
     */
    private inline fun boxWindow(
        ox: Int,
        oy: Int,
        factor: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        block: (x0: Int, x1: Int, y0: Int, y1: Int) -> Unit,
    ) {
        val x0 = ox * factor
        val y0 = oy * factor
        block(x0, minOf(x0 + factor, sourceWidth), y0, minOf(y0 + factor, sourceHeight))
    }

    /**
     * Complete tiny bins are stepped so the inner pixel loop neither divides nor shifts.
     * The tail uses power-of-two shifts. Coverage matches `x / factor < outBins`.
     */
    private fun accumulateRow(
        pixels: IntArray,
        fullBytes: ByteArray,
        row: Int,
        width: Int,
        quarterSums: IntArray,
        tinySums: IntArray,
        quarterRow: Int,
        tinyRow: Int,
        quarterCoverX: Int,
        tinyCoverX: Int,
        quarterShift: Int,
        tinyShift: Int,
        quarterFactor: Int,
        tinyFactor: Int,
        quarterGroupsPerTiny: Int,
    ) {
        var x = 0
        if (quarterRow >= 0 && tinyRow >= 0) {
            val bothEnd = minOf(quarterCoverX, tinyCoverX)
            val alignedEnd = bothEnd and (tinyFactor - 1).inv()
            var tinyOx = 0
            while (x < alignedEnd) {
                var tinyAcc = 0
                var quarterOx = x ushr quarterShift
                var group = 0
                while (group < quarterGroupsPerTiny) {
                    var quarterAcc = 0
                    var step = 0
                    while (step < quarterFactor) {
                        val luma = lumaOf(pixels[row + x])
                        fullBytes[row + x] = luma.toByte()
                        quarterAcc += luma
                        x++
                        step++
                    }
                    quarterSums[quarterRow + quarterOx] += quarterAcc
                    tinyAcc += quarterAcc
                    quarterOx++
                    group++
                }
                tinySums[tinyRow + tinyOx] += tinyAcc
                tinyOx++
            }
        }
        while (x < width) {
            val luma = lumaOf(pixels[row + x])
            fullBytes[row + x] = luma.toByte()
            if (quarterRow >= 0 && x < quarterCoverX) {
                quarterSums[quarterRow + (x ushr quarterShift)] += luma
            }
            if (tinyRow >= 0 && x < tinyCoverX) {
                tinySums[tinyRow + (x ushr tinyShift)] += luma
            }
            x++
        }
    }

    private fun writeBoxAverages(
        sums: IntArray,
        bytes: ByteArray,
        sourceWidth: Int,
        sourceHeight: Int,
        outW: Int,
        outH: Int,
        factor: Int,
    ) {
        for (oy in 0 until outH) {
            for (ox in 0 until outW) {
                boxWindow(ox, oy, factor, sourceWidth, sourceHeight) { x0, x1, y0, y1 ->
                    val count = (x1 - x0) * (y1 - y0)
                    val sum = sums[oy * outW + ox]
                    bytes[oy * outW + ox] = (if (count == 0) 0 else sum / count).toByte()
                }
            }
        }
    }

    /**
     * Box-downsamples an existing [LumaImage] by [factor], avoiding repeated
     * full-resolution RGB reads when building the 1x -> 4x -> 16x pyramid.
     */
    fun downsampleLuma(src: LumaImage, factor: Int): LumaImage {
        require(factor >= 1)
        val outW = downsampledSide(src.width, factor)
        val outH = downsampledSide(src.height, factor)
        val bytes = ByteArray(outW * outH)
        for (oy in 0 until outH) {
            for (ox in 0 until outW) {
                boxWindow(ox, oy, factor, src.width, src.height) { x0, x1, y0, y1 ->
                    var sum = 0
                    var count = 0
                    for (y in y0 until y1) {
                        val row = y * src.width
                        for (x in x0 until x1) {
                            sum += src.bytes[row + x].toInt() and 0xFF
                            count++
                        }
                    }
                    bytes[oy * outW + ox] = (if (count == 0) 0 else sum / count).toByte()
                }
            }
        }
        return LumaImage(outW, outH, bytes)
    }

    fun isSecureBlack(image: LumaImage): Boolean {
        val n = image.bytes.size
        if (n == 0) return false
        var sum = 0L
        for (b in image.bytes) sum += b.toInt() and 0xFF
        val mean = sum.toFloat() / n
        var variance = 0.0
        for (b in image.bytes) {
            val delta = (b.toInt() and 0xFF) - mean
            variance += delta * delta
        }
        val std = sqrt(variance / n).toFloat()
        return mean < Tuning.SECURE_BLACK_MEAN_MAX && std < Tuning.SECURE_BLACK_STDDEV_MAX
    }
}

object PillMask {
    fun sampleRing(pixels: IntArray, width: Int, height: Int, rect: IntRect, ringPx: Int): IntArray {
        if (rect.isEmpty || ringPx <= 0) return IntArray(0)
        val found = ArrayList<Int>()
        val top = rect.top - ringPx
        val bottom = rect.bottom + ringPx
        val left = rect.left - ringPx
        val right = rect.right + ringPx
        for (y in top until bottom) {
            if (y !in 0 until height) continue
            val row = y * width
            val interiorY = y in rect.top until rect.bottom
            for (x in left until right) {
                if (x !in 0 until width) continue
                if (interiorY && x in rect.left until rect.right) continue
                found.add(pixels[row + x])
            }
        }
        return found.toIntArray()
    }

    fun medianArgb(samples: IntArray): Int {
        if (samples.isEmpty()) return 0
        fun channel(shift: Int): Int {
            val values = IntArray(samples.size) { (samples[it] shr shift) and 0xFF }
            values.sort()
            val mid = values.size / 2
            return if (values.size % 2 == 1) values[mid] else (values[mid - 1] + values[mid]) / 2
        }
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    fun fill(pixels: IntArray, width: Int, rect: IntRect, argb: Int) {
        if (rect.isEmpty) return
        for (y in rect.top until rect.bottom) {
            val row = y * width
            for (x in rect.left until rect.right) {
                pixels[row + x] = argb
            }
        }
    }
}

/**
 * Full-resolution RGB access for colour sampling (plan.md 10.10).
 * Implemented in :app over the screenshot [Bitmap]; kept here so
 * [ColorSampler] stays pure JVM.
 */
interface RgbSampler {
    val width: Int
    val height: Int
    fun argb(x: Int, y: Int): Int
}
