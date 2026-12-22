package app.serifu.core.vision

import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.image.LumaImage
import app.serifu.core.image.RgbSampler
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Removes lettering that has no balloon behind it, one glyph pixel at a time.
 *
 * Painting a block over the text also wipes the shading and line art between
 * the glyphs. Here only the strokes (plus a thin rim for antialiasing) are
 * replaced: by a smooth blend of the untouched pixels around them, with the
 * grain of nearby screentone laid back on top.
 *
 * Strokes are told apart from screentone by comparing each pixel with the local
 * tone and grain: dots average out to the tone around them, strokes do not.
 */
object GlyphEraser {
    /**
     * @param area frame rectangle to produce pixels for
     * @param boxes text boxes; ink outside them is artwork and is left alone
     * @return ARGB pixels of [area]: opaque where a glyph was, transparent
     *   everywhere else. Null when the area is too large or holds no strokes.
     */
    fun erase(
        rgb: RgbSampler,
        full: LumaImage,
        area: IntRect,
        boxes: List<IntRect>,
        charSizePx: Float,
    ): IntArray? {
        if (area.isEmpty || charSizePx <= 0f) return null
        // Work a little past the output so its edges have clean pixels to draw on.
        val frame = IntRect(0, 0, min(full.width, rgb.width), min(full.height, rgb.height))
        val work = area.expand((charSizePx * 0.7f).roundToInt().coerceIn(6, 90)).intersect(frame)
        val w = work.width
        val h = work.height
        if (w <= 0 || h <= 0 || w.toLong() * h > Tuning.ERASE_MAX_PIXELS) return null

        val luma = IntArray(w * h) { i -> full[work.left + i % w, work.top + i / w] }
        val smooth = blur(luma, w, h, (charSizePx * 0.045f).roundToInt().coerceIn(1, 4))
        val rough = localTone(luma, smooth, w, h, charSizePx)

        val zone = BooleanArray(w * h)
        val rim = (charSizePx * 0.18f).roundToInt().coerceIn(3, 16)
        for (box in boxes) {
            val r = box.expand(rim).intersect(work)
            if (r.isEmpty) continue
            for (y in r.top until r.bottom) {
                val row = (y - work.top) * w
                zone.fill(true, row + r.left - work.left, row + r.right - work.left)
            }
        }

        val strokes = findStrokes(luma, smooth, rough, zone, w, h, charSizePx) ?: return null
        val hole = dilate(strokes, w, h, (charSizePx * 0.06f).roundToInt().coerceIn(2, 5))
        // Dense lettering drags the median towards itself, so measure again without it.
        val tone = localTone(luma, smooth, w, h, charSizePx, hole, rough)

        val colours = IntArray(w * h) { i -> rgb.argb(work.left + i % w, work.top + i / w) }
        val clean = BooleanArray(w * h) { i ->
            !hole[i] && abs(smooth[i] - tone.level[i]) <= max(Tuning.ERASE_INK_DELTA, tone.grain[i])
        }
        // Blend from local averages: a lone dot beside a stroke would smear into it.
        val reach = (charSizePx * 0.15f).roundToInt().coerceIn(2, 12)
        val sums = blur(IntArray(w * h) { if (clean[it]) luma[it] * 256 else 0 }, w, h, reach)
        val counts = blur(IntArray(w * h) { if (clean[it]) 256 else 0 }, w, h, reach)
        val calm = IntArray(w * h) { i ->
            if (clean[i] && counts[i] > 0) shift(colours[i], sums[i] / counts[i] - luma[i]) else colours[i]
        }
        val base = fillHoles(calm, clean, w, h) ?: return null
        regrain(luma, base, hole, clean, tone, w, h, charSizePx)

        val out = IntArray(area.width * area.height)
        for (y in area.top until area.bottom) {
            for (x in area.left until area.right) {
                if (!work.contains(x, y)) continue
                val i = (y - work.top) * w + (x - work.left)
                if (hole[i]) out[(y - area.top) * area.width + (x - area.left)] = base[i]
            }
        }
        return out
    }

    /** Per-pixel background luma and typical deviation from it (screentone grain). */
    private class Tone(val level: IntArray, val grain: IntArray)

    /**
     * Median tone in a glyph-sized window. Strokes cover well under half of such
     * a window, so the median lands on the background between them.
     */
    private fun localTone(
        luma: IntArray,
        smooth: IntArray,
        w: Int,
        h: Int,
        charSizePx: Float,
        skip: BooleanArray? = null,
        fallback: Tone? = null,
    ): Tone {
        val step = (charSizePx / 8f).roundToInt().coerceIn(3, 12)
        val gw = (w + step - 1) / step
        val gh = (h + step - 1) / step
        val reach = (charSizePx / step).roundToInt().coerceAtLeast(2)
        fun at(gx: Int, gy: Int): Int =
            min(h - 1, gy * step + step / 2) * w + min(w - 1, gx * step + step / 2)

        fun median(histogram: IntArray, count: Int): Int {
            var seen = 0
            for (v in histogram.indices) {
                seen += histogram[v]
                if (seen * 2 >= count) return v
            }
            return histogram.size - 1
        }

        fun window(spare: IntArray?, pick: (Int) -> Int): IntArray {
            val histogram = IntArray(256)
            return IntArray(gw * gh) { cell ->
                histogram.fill(0)
                var count = 0
                val cx = cell % gw
                val cy = cell / gw
                for (gy in max(0, cy - reach)..min(gh - 1, cy + reach)) {
                    for (gx in max(0, cx - reach)..min(gw - 1, cx + reach)) {
                        val i = at(gx, gy)
                        if (skip != null && skip[i]) continue
                        histogram[pick(i).coerceIn(0, 255)]++
                        count++
                    }
                }
                if (count < 6 && spare != null) spare[at(cx, cy)] else median(histogram, count)
            }
        }

        fun upsample(grid: IntArray): IntArray = IntArray(w * h) { i ->
            val fx = ((i % w).toFloat() / step - 0.5f).coerceIn(0f, gw - 1f)
            val fy = ((i / w).toFloat() / step - 0.5f).coerceIn(0f, gh - 1f)
            val x0 = fx.toInt()
            val y0 = fy.toInt()
            val x1 = min(x0 + 1, gw - 1)
            val y1 = min(y0 + 1, gh - 1)
            val top = grid[y0 * gw + x0] * (1 - (fx - x0)) + grid[y0 * gw + x1] * (fx - x0)
            val bottom = grid[y1 * gw + x0] * (1 - (fx - x0)) + grid[y1 * gw + x1] * (fx - x0)
            (top * (1 - (fy - y0)) + bottom * (fy - y0)).roundToInt()
        }

        val level = upsample(window(fallback?.level) { smooth[it] })
        val grain = upsample(window(fallback?.grain) { abs(luma[it] - level[it]) })
        return Tone(level, grain)
    }

    private fun findStrokes(
        luma: IntArray,
        smooth: IntArray,
        tone: Tone,
        zone: BooleanArray,
        w: Int,
        h: Int,
        charSizePx: Float,
    ): BooleanArray? {
        // Which way the lettering departs from the page, and by how much.
        val darker = IntArray(256)
        val lighter = IntArray(256)
        var total = 0
        for (i in luma.indices) {
            if (!zone[i]) continue
            total++
            val away = smooth[i] - tone.level[i]
            if (away < 0) darker[-away]++ else lighter[away]++
        }
        if (total == 0) return null
        fun tail(histogram: IntArray): Int {
            var seen = 0
            for (v in 255 downTo 1) {
                seen += histogram[v]
                if (seen * 33 >= total) return v
            }
            return 0
        }
        val dark = tail(darker)
        val light = tail(lighter)
        val sign = if (dark >= light) -1 else 1
        val contrast = max(dark, light)
        if (contrast < Tuning.ERASE_INK_DELTA) return null

        val strokes = BooleanArray(w * h)
        val pending = BooleanArray(w * h)
        val firm = max(Tuning.ERASE_INK_DELTA, (contrast * 0.42f).roundToInt())
        for (i in luma.indices) {
            if (!zone[i]) continue
            val raw = (luma[i] - tone.level[i]) * sign
            if (tone.grain[i] <= Tuning.ERASE_QUIET_GRAIN) {
                strokes[i] = abs(raw) > Tuning.ERASE_INK_DELTA
            } else {
                strokes[i] = (smooth[i] - tone.level[i]) * sign > max(firm, tone.grain[i] * 3 / 2)
                pending[i] = raw > max((contrast * 0.5f).roundToInt(), tone.grain[i] * 2)
            }
        }
        // Hairlines and furigana blur away but are still longer than any dot.
        keepLong(pending.copyOf(), strokes, w, h, (charSizePx * 0.22f).roundToInt().coerceAtLeast(4))
        // Dakuten and dots are as short as screentone, but sit right beside a stroke.
        val beside = dilate(strokes, w, h, (charSizePx * 0.3f).roundToInt().coerceIn(3, 24))
        for (i in pending.indices) if (!beside[i]) pending[i] = false
        keepLong(pending, strokes, w, h, (charSizePx * 0.08f).roundToInt().coerceAtLeast(2))
        // A light rim is often drawn around dark lettering on tone, and vice versa.
        val near = dilate(strokes, w, h, (charSizePx * 0.18f).roundToInt().coerceIn(2, 14))
        val soft = max(Tuning.ERASE_INK_DELTA, (contrast * 0.2f).roundToInt())
        for (i in luma.indices) {
            if (near[i] && !strokes[i] && tone.grain[i] > Tuning.ERASE_QUIET_GRAIN &&
                abs(smooth[i] - tone.level[i]) > soft
            ) {
                strokes[i] = true
            }
        }
        return strokes
    }

    /** Adds the 8-connected components of [candidates] at least [length] long to [into]. */
    private fun keepLong(candidates: BooleanArray, into: BooleanArray, w: Int, h: Int, length: Int) {
        val queue = IntArray(w * h)
        for (seed in candidates.indices) {
            if (!candidates[seed]) continue
            var head = 0
            var tail = 0
            queue[tail++] = seed
            candidates[seed] = false
            var left = w
            var right = 0
            var top = h
            var bottom = 0
            while (head < tail) {
                val at = queue[head++]
                val x = at % w
                val y = at / w
                left = min(left, x)
                right = max(right, x)
                top = min(top, y)
                bottom = max(bottom, y)
                for (ny in max(0, y - 1)..min(h - 1, y + 1)) {
                    for (nx in max(0, x - 1)..min(w - 1, x + 1)) {
                        val next = ny * w + nx
                        if (candidates[next]) {
                            candidates[next] = false
                            queue[tail++] = next
                        }
                    }
                }
            }
            if (max(right - left, bottom - top) + 1 >= length) {
                for (k in 0 until tail) into[queue[k]] = true
            }
        }
    }

    /** Lays the grain of the nearest clean spot with a similar tone over the filled holes. */
    private fun regrain(
        luma: IntArray,
        base: IntArray,
        hole: BooleanArray,
        clean: BooleanArray,
        tone: Tone,
        w: Int,
        h: Int,
        charSizePx: Float,
    ) {
        val unit = (charSizePx * 0.2f).roundToInt().coerceAtLeast(4)
        val dx = ArrayList<Int>()
        val dy = ArrayList<Int>()
        for (ring in 1..8) {
            for ((ox, oy) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, -1 to -1, 1 to -1, -1 to 1)) {
                dx.add(ox * ring * unit)
                dy.add(oy * ring * unit)
            }
        }
        var last = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                if (!hole[i] || tone.grain[i] <= Tuning.ERASE_QUIET_GRAIN) continue
                fun usable(k: Int): Boolean {
                    val sx = x + dx[k]
                    val sy = y + dy[k]
                    if (sx !in 0 until w || sy !in 0 until h) return false
                    val s = sy * w + sx
                    return clean[s] && abs(tone.level[s] - tone.level[i]) <= 14
                }
                // Staying on one offset keeps the copied dots in step.
                if (!usable(last)) last = dx.indices.firstOrNull(::usable) ?: continue
                val s = (y + dy[last]) * w + x + dx[last]
                val limit = tone.grain[i] * 3
                val grain = (luma[s] - tone.level[s]).coerceIn(-limit, limit)
                base[i] = shift(base[i], grain)
            }
        }
    }

    /** Adds [by] to every colour channel. */
    private fun shift(argb: Int, by: Int): Int {
        fun channel(at: Int): Int = (((argb shr at) and 0xFF) + by).coerceIn(0, 255)
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun blur(src: IntArray, w: Int, h: Int, radius: Int): IntArray {
        val across = IntArray(w * h)
        for (y in 0 until h) {
            var sum = 0
            var count = 0
            for (x in 0 until min(radius, w)) {
                sum += src[y * w + x]
                count++
            }
            for (x in 0 until w) {
                if (x + radius < w) {
                    sum += src[y * w + x + radius]
                    count++
                }
                if (x - radius - 1 >= 0) {
                    sum -= src[y * w + x - radius - 1]
                    count--
                }
                across[y * w + x] = sum / count
            }
        }
        val out = IntArray(w * h)
        for (x in 0 until w) {
            var sum = 0
            var count = 0
            for (y in 0 until min(radius, h)) {
                sum += across[y * w + x]
                count++
            }
            for (y in 0 until h) {
                if (y + radius < h) {
                    sum += across[(y + radius) * w + x]
                    count++
                }
                if (y - radius - 1 >= 0) {
                    sum -= across[(y - radius - 1) * w + x]
                    count--
                }
                out[y * w + x] = sum / count
            }
        }
        return out
    }

    /** Square dilation, one axis at a time. */
    private fun dilate(src: BooleanArray, w: Int, h: Int, radius: Int): BooleanArray {
        val across = BooleanArray(w * h)
        for (y in 0 until h) {
            var last = Int.MIN_VALUE / 2
            for (x in 0 until w + radius) {
                if (x < w && src[y * w + x]) last = x
                val at = x - radius
                if (at in 0 until w && last >= at - radius) across[y * w + at] = true
            }
        }
        val out = BooleanArray(w * h)
        for (x in 0 until w) {
            var last = Int.MIN_VALUE / 2
            for (y in 0 until h + radius) {
                if (y < h && across[y * w + x]) last = y
                val at = y - radius
                if (at in 0 until h && last >= at - radius) out[at * w + x] = true
            }
        }
        return out
    }

    private class Level(val w: Int, val h: Int) {
        val r = FloatArray(w * h)
        val g = FloatArray(w * h)
        val b = FloatArray(w * h)
        val weight = FloatArray(w * h)
    }

    /**
     * Pull-push interpolation: average the known pixels into ever smaller
     * images, then fill the unknown ones back down from the smaller levels.
     */
    private fun fillHoles(colours: IntArray, known: BooleanArray, w: Int, h: Int): IntArray? {
        val base = Level(w, h)
        var any = false
        for (i in colours.indices) {
            if (!known[i]) continue
            any = true
            base.r[i] = ((colours[i] shr 16) and 0xFF).toFloat()
            base.g[i] = ((colours[i] shr 8) and 0xFF).toFloat()
            base.b[i] = (colours[i] and 0xFF).toFloat()
            base.weight[i] = 1f
        }
        if (!any) return null
        val levels = arrayListOf(base)
        while (levels.last().w > 1 || levels.last().h > 1) levels.add(shrink(levels.last()))
        for (k in levels.size - 2 downTo 0) expandInto(levels[k], levels[k + 1])
        fun channel(v: Float): Int = v.roundToInt().coerceIn(0, 255)
        return IntArray(w * h) { i ->
            (0xFF shl 24) or (channel(base.r[i]) shl 16) or (channel(base.g[i]) shl 8) or channel(base.b[i])
        }
    }

    private fun shrink(src: Level): Level {
        val out = Level((src.w + 1) / 2, (src.h + 1) / 2)
        for (y in 0 until out.h) {
            for (x in 0 until out.w) {
                var r = 0f
                var g = 0f
                var b = 0f
                var sum = 0f
                for (sy in y * 2..min(y * 2 + 1, src.h - 1)) {
                    for (sx in x * 2..min(x * 2 + 1, src.w - 1)) {
                        val i = sy * src.w + sx
                        val k = src.weight[i]
                        r += src.r[i] * k
                        g += src.g[i] * k
                        b += src.b[i] * k
                        sum += k
                    }
                }
                if (sum <= 0f) continue
                val o = y * out.w + x
                out.r[o] = r / sum
                out.g[o] = g / sum
                out.b[o] = b / sum
                out.weight[o] = min(1f, sum)
            }
        }
        return out
    }

    private fun expandInto(dst: Level, coarse: Level) {
        for (y in 0 until dst.h) {
            val cy = (y + 0.5f) / 2f - 0.5f
            val y0 = cy.toInt().coerceIn(0, coarse.h - 1)
            val y1 = min(y0 + 1, coarse.h - 1)
            val fy = max(0f, cy - y0)
            for (x in 0 until dst.w) {
                val i = y * dst.w + x
                val known = dst.weight[i]
                if (known >= 1f) continue
                val cx = (x + 0.5f) / 2f - 0.5f
                val x0 = cx.toInt().coerceIn(0, coarse.w - 1)
                val x1 = min(x0 + 1, coarse.w - 1)
                val fx = max(0f, cx - x0)
                fun mix(v: FloatArray): Float {
                    val top = v[y0 * coarse.w + x0] * (1f - fx) + v[y0 * coarse.w + x1] * fx
                    val bottom = v[y1 * coarse.w + x0] * (1f - fx) + v[y1 * coarse.w + x1] * fx
                    return top * (1f - fy) + bottom * fy
                }
                dst.r[i] = dst.r[i] * known + mix(coarse.r) * (1f - known)
                dst.g[i] = dst.g[i] * known + mix(coarse.g) * (1f - known)
                dst.b[i] = dst.b[i] * known + mix(coarse.b) * (1f - known)
                dst.weight[i] = 1f
            }
        }
    }
}
