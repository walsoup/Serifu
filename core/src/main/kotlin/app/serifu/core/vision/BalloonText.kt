package app.serifu.core.vision

import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.image.LumaImage
import app.serifu.core.image.RgbSampler
import app.serifu.core.image.RowSpans
import app.serifu.core.model.SourceLanguage
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finds closed balloons around recognized text and works out what is written in
 * them from the ink itself.
 *
 * ML Kit often reads tategaki sideways: it reports rows that cut across several
 * columns, which scrambles the sentence, and skips the glyphs that do not line
 * up. The ink inside a closed balloon shows the real columns, so [plan] swaps
 * such rows for one blank line per column, to be read again column by column.
 */
object BalloonText {
    class Balloon(
        /** Scale-1 interior, glyphs included. */
        val mask: RowSpans,
        val lines: List<OcrLine>,
        /** Vertical columns from right to left; empty when the text is not vertical. */
        val columns: List<IntRect>,
    )

    /** [ready] lines can be used as they are; [blank] ones stand for columns still to be read. */
    class Plan(val balloons: List<Balloon>, val ready: List<OcrLine>, val blank: List<OcrLine>)

    fun plan(lines: List<OcrLine>, full: LumaImage, source: SourceLanguage, rgb: RgbSampler? = null): Plan {
        val balloons = find(lines, full, rgb)
        if (!VerticalRetileMath.isEligibleLanguage(source)) return Plan(balloons, lines, emptyList())
        val ready = lines.toMutableList()
        val blank = ArrayList<OcrLine>()
        for (balloon in balloons) {
            val matched = balloon.columns.associateWith { column -> balloon.lines.firstOrNull { reads(it, column) } }
            val unread = matched.filterValues { it == null }.keys
            if (unread.isEmpty()) continue
            val kept = matched.values.filterNotNull()
            ready.removeAll { line -> balloon.lines.any { it === line } && kept.none { it === line } }
            unread.mapTo(blank) { OcrLine("", it, 0f, 90f, source.tag, emptyList()) }
        }
        return Plan(balloons, ready, blank)
    }

    /**
     * Puts the lines together once the blank columns were [read]. [ready] holds
     * the plan's ready lines, in the same order. A balloon whose columns did not
     * come back well enough keeps what OCR first said about it.
     */
    fun settle(plan: Plan, ready: List<OcrLine>, read: List<OcrLine>): List<OcrLine> {
        val out = ready.toMutableList()
        for (balloon in plan.balloons) {
            val mine = read.filter { line -> balloon.columns.any { it == line.box } }
            if (mine.isEmpty()) continue
            val replaced = balloon.lines.filter { line -> plan.ready.none { it === line } }
            val accepted = accept(mine, replaced, balloon.columns)
            if (accepted != null) {
                out.addAll(accepted)
                continue
            }
            // A kept line may have grown over glyphs the restored lines already hold.
            for (i in plan.ready.indices) {
                val before = plan.ready[i]
                if (i >= ready.size || balloon.lines.none { it === before }) continue
                val grewInto = replaced.any {
                    !it.box.intersect(ready[i].box).isEmpty && it.box.intersect(before.box).isEmpty
                }
                if (grewInto) out[i] = before
            }
            out.addAll(replaced)
        }
        return out
    }

    /**
     * The lines that take the place of [replaced], or null when too much of the
     * balloon would be lost. Only stray marks may stay unread.
     */
    private fun accept(mine: List<OcrLine>, replaced: List<OcrLine>, columns: List<IntRect>): List<OcrLine>? {
        val total = mine.sumOf { it.box.height }
        val sure = mine.filter { LineFilter.isLettering(it.text, skipLatin = true) && LineFilter.isConfident(it) }
        val out = ArrayList<OcrLine>()
        var lost = 0
        for (line in mine) {
            // What OCR first read in this very column, though maybe not all of it.
            val own = replaced.filter { old ->
                line.box.contains(old.box.centerX, old.box.centerY) &&
                    columns.none { it != line.box && it.intersect(old.box).width > it.width * 0.25f }
            }
            val isSure = sure.any { it === line }
            val ownIsBetter = own.isNotEmpty() && (!isSure || own.sumOf { it.text.trim().length } >= line.text.trim().length) &&
                own.all { it.confidence >= line.confidence && LineFilter.isLettering(it.text, skipLatin = false) }
            when {
                ownIsBetter -> out.addAll(own)
                isSure -> out.add(line)
                // Beside columns that read well, or with nothing to go back to, a shaky reading
                // beats a hole. Zero means "not scored", which keeps the line filter from dropping it.
                LineFilter.isLettering(line.text, skipLatin = true) &&
                    (replaced.isEmpty() || sure.sumOf { it.box.height } * 2 > total) -> out.add(line.copy(confidence = 0f))
                replaced.isEmpty() -> Unit
                line.box.height <= line.box.width * STRAY_MARK_ASPECT -> lost += line.box.height
                else -> return null
            }
        }
        return out.takeIf { lost <= total * STRAY_MARK_SHARE }
    }

    /** Index of the balloon that holds the middle of [box], or -1. */
    fun indexOf(balloons: List<Balloon>, box: IntRect): Int =
        balloons.indexOfFirst { contains(it.mask, box.centerX, box.centerY) }

    /** True when [line] already is a reading of the whole [column] and nothing else. */
    private fun reads(line: OcrLine, column: IntRect): Boolean {
        val shared = line.box.intersect(column)
        return !shared.isEmpty && shared.height >= column.height * 0.85f && shared.width >= column.width * 0.5f &&
            line.box.width <= column.width * 1.6f && line.box.height <= column.height * 1.25f &&
            (column.height < column.width * 2 || VerticalRetileMath.isGeometricallyVertical(line.box))
    }

    private fun contains(mask: RowSpans, x: Int, y: Int): Boolean {
        val row = y - mask.y0
        if (row !in 0 until mask.height) return false
        val spans = mask.segmentsOf(row)
        for (i in 0 until spans.size - 1 step 2) if (x in spans[i]..spans[i + 1]) return true
        return false
    }

    fun find(lines: List<OcrLine>, full: LumaImage, rgb: RgbSampler? = null): List<Balloon> {
        val upright = lines.filterNot { LineFilter.isOffAxis(it.angleDeg) }
        val tracer = Tracer(full, rgb, upright.map { it.box })
        val masks = ArrayList<Pair<RowSpans, List<IntRect>>>()
        for (line in upright) {
            if (masks.any { contains(it.first, line.box.centerX, line.box.centerY) }) continue
            val glyph = InkCover.glyphSize(line.box, line.text)
            if (glyph < Tuning.INK_COVER_MIN_GLYPH_PX) continue
            val traced = tracer.trace(line.box, glyph) ?: continue
            if (!contains(traced.first, line.box.centerX, line.box.centerY)) continue
            masks.add(traced)
        }
        // Only now is it known which balloon each line lies in, whatever order they came in.
        val inside = lines.groupBy { line -> masks.indexOfFirst { contains(it.first, line.box.centerX, line.box.centerY) } }
        return masks.mapIndexedNotNull { i, (mask, ink) ->
            val here = inside[i].orEmpty()
            val sizes = here.filterNot { LineFilter.isOffAxis(it.angleDeg) }
                .map { InkCover.glyphSize(it.box, it.text) }.sorted()
            if (sizes.isEmpty()) return@mapIndexedNotNull null
            val glyph = sizes[sizes.size / 2]
            // Steeper or bigger lettering is a sound effect: it stays as it is and its ink is not a column.
            val (members, effects) = here.partition { !LineFilter.isOffAxis(it.angleDeg) || isTiltedDialogue(it, glyph) }
            val boxes = members.map { it.box }
            val writing = ink.filter { blob ->
                effects.none { it.box.contains(blob.centerX, blob.centerY) } ||
                    boxes.any { it.contains(blob.centerX, blob.centerY) }
            }
            if (isOversized(mask, writing, glyph, boxes)) return@mapIndexedNotNull null
            Balloon(mask, members, columnsOf(writing, glyph, boxes))
        }
    }

    /** Dialogue that OCR reported at a slight slant, as opposed to a slanted sound effect. */
    private fun isTiltedDialogue(line: OcrLine, glyph: Int): Boolean {
        val axis = abs(line.angleDeg) % 90f
        return min(axis, 90f - axis) <= Tuning.BALLOON_MAX_TILT_DEG &&
            InkCover.glyphSize(line.box, line.text) <= glyph * Tuning.SIZE_COMPAT_RATIO
    }

    /** Far more room than the lettering calls for: a panel that happens to hold some text. */
    private fun isOversized(mask: RowSpans, ink: List<IntRect>, glyph: Int, boxes: List<IntRect>): Boolean {
        val area = mask.boundingBox() ?: return true
        val text = (clusterNearSeeds(ink, glyph, boxes) + boxes).fold(IntRect.Empty) { all, box -> all.union(box) }
        val textArea = max(text.width.toLong() * text.height, (glyph * glyph * 2.5f).toLong())
        return area.width.toLong() * area.height > textArea * Tuning.REGION_MASK_AREA_FACTOR
    }

    /**
     * Groups the [ink] of one balloon into vertical columns, right to left.
     * Returns nothing for horizontal writing or when the ink does not fall into
     * clear columns.
     */
    internal fun columnsOf(
        ink: List<IntRect>,
        glyphGuess: Int,
        seeds: List<IntRect> = emptyList(),
    ): List<IntRect> {
        if (ink.isEmpty()) return emptyList()
        val activeInk = if (seeds.isNotEmpty()) clusterNearSeeds(ink, glyphGuess, seeds) else ink
        if (activeInk.isEmpty()) return emptyList()

        val charEst = estimateCharSize(activeInk, glyphGuess)
        var box = IntRect.Empty
        for (blob in activeInk) box = box.union(blob)
        val join = max(1, (charEst * 0.08f).roundToInt())
        val across = runs(activeInk.map { it.left to it.right }, join)
        val along = runs(activeInk.map { it.top to it.bottom }, join)

        // Glyphs such as い fall apart into side-by-side strokes: rejoin what fits in one glyph.
        val rawSlots = ArrayList<Pair<Int, Int>>()
        for (run in across) {
            val last = rawSlots.lastOrNull()
            if (last != null && run.second - last.first <= charEst * 1.15f) {
                rawSlots[rawSlots.lastIndex] = last.first to run.second
            } else {
                rawSlots.add(run)
            }
        }
        val minColHeight = max(4, (charEst * 0.45f).roundToInt())
        val slots = ArrayList<Pair<Int, Int>>()
        val slotBlobs = ArrayList<List<IntRect>>()
        val slotBounds = ArrayList<IntRect>()
        for (slot in rawSlots) {
            val (left, right) = slot
            val members = activeInk.filter { it.left >= left && it.right <= right }
            if (members.isEmpty()) continue
            var cell = IntRect.Empty
            for (blob in members) cell = cell.union(blob)
            if (cell.height < minColHeight) continue
            slots.add(slot)
            slotBlobs.add(members)
            slotBounds.add(cell)
        }
        if (slots.isEmpty()) return emptyList()

        val vertical = if (slots.size == 1) {
            box.height > box.width * Tuning.VERTICAL_ASPECT
        } else {
            val maxColHeight = slotBounds.maxOf { it.height }
            if (maxColHeight <= charEst * 1.6f) {
                false
            } else if (along.size == 1) {
                // Multi-row horizontal text always leaves a row gutter; staggered vertical columns collapse along.
                true
            } else {
                // Thin slots (ー, 一) make no column but do fill the space between their neighbours.
                val colGap = columnGap(rawSlots, charEst)
                val intraYGap = meanIntraColumnGap(slotBlobs, join)
                intraYGap <= 0f || colGap > intraYGap * 1.15f
            }
        }
        if (!vertical) return emptyList()

        val widths = slots.map { it.second - it.first }.sorted()
        val glyph = widths[((widths.size - 1) * 0.8f).roundToInt()]
        if (glyph > charEst * 1.8f || widths.last() > glyph * 1.6f) return emptyList()

        val columns = ArrayList<IntRect>()
        for ((i, slot) in slots.withIndex()) {
            val (left, right) = slot
            if (i > 0 && right - left <= glyph * 0.62f) {
                val beside = slots[i - 1]
                val ruby = beside.second - beside.first >= glyph * 0.75f && left - beside.second <= glyph * 0.4f
                if (ruby) continue
            }
            val cell = slotBounds[i]
            val spare = ((glyph - cell.width) / 2).coerceAtLeast(0)
            columns.add(IntRect(cell.left - spare, cell.top, cell.right + spare, cell.bottom))
        }
        return columns.sortedByDescending { it.centerX }
    }

    /**
     * Keeps only the ink blobs connected to the recognized [seeds], dropping
     * stray specks or nearby artwork that slipped past a loose balloon edge.
     */
    private fun clusterNearSeeds(ink: List<IntRect>, glyphGuess: Int, seeds: List<IntRect>): List<IntRect> {
        val nearInit = ink.filter { blob ->
            seeds.any { !blob.intersect(it.expand(max(4, glyphGuess / 2))).isEmpty }
        }
        val charEst = estimateCharSize(if (nearInit.isNotEmpty()) nearInit else ink, glyphGuess)
        val reach = max((charEst * 1.6f).roundToInt(), 24)
        val padSeed = max(4, charEst / 2)
        val visited = BooleanArray(ink.size)
        val queue = IntArray(ink.size)
        var head = 0
        var tail = 0
        for (i in ink.indices) {
            if (seeds.any { !ink[i].intersect(it.expand(padSeed)).isEmpty }) {
                visited[i] = true
                queue[tail++] = i
            }
        }
        if (tail == 0) return ink
        while (head < tail) {
            val a = ink[queue[head++]]
            for (j in ink.indices) {
                if (visited[j]) continue
                val b = ink[j]
                val dx = max(0, max(a.left - b.right, b.left - a.right))
                val dy = max(0, max(a.top - b.bottom, b.top - a.bottom))
                if (dx <= reach && dy <= reach) {
                    visited[j] = true
                    queue[tail++] = j
                }
            }
        }
        return ink.filterIndexed { i, _ -> visited[i] }
    }

    /** Real glyph size from the ink itself, so a sideways OCR box cannot distort it. */
    private fun estimateCharSize(ink: List<IntRect>, glyphGuess: Int): Int {
        val floor = max(4, (glyphGuess * 0.25f).roundToInt())
        val sizes = ink.map { max(it.width, it.height) }.filter { it >= floor }.sorted()
        if (sizes.size < 3) return glyphGuess.coerceAtLeast(1)
        return sizes[(sizes.size - 1) * 3 / 4].coerceAtLeast(1)
    }

    private fun meanIntraColumnGap(slotBlobs: List<List<IntRect>>, join: Int): Float {
        var sum = 0f
        var count = 0
        for (blobs in slotBlobs) {
            val yRuns = runs(blobs.map { it.top to it.bottom }, join)
            for (k in 0 until yRuns.size - 1) {
                sum += (yRuns[k + 1].first - yRuns[k].second)
                count++
            }
        }
        return if (count == 0) 0f else sum / count
    }

    private fun runs(spans: List<Pair<Int, Int>>, join: Int): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        for (span in spans.sortedBy { it.first }) {
            val last = out.lastOrNull()
            if (last != null && span.first <= last.second + join) {
                out[out.lastIndex] = last.first to max(last.second, span.second)
            } else {
                out.add(span)
            }
        }
        return out
    }

    /** The usual gap between [slots]. Ruby counts as part of the column it sits beside. */
    private fun columnGap(slots: List<Pair<Int, Int>>, charSize: Int): Float {
        val joined = ArrayList<Pair<Int, Int>>()
        for (slot in slots) {
            val last = joined.lastOrNull()
            val ruby = last != null && slot.second - slot.first <= charSize * 0.62f &&
                last.second - last.first >= charSize * 0.75f && slot.first - last.second <= charSize * 0.4f
            if (last != null && ruby) joined[joined.lastIndex] = last.first to slot.second else joined.add(slot)
        }
        val gaps = (if (joined.size > 1) joined else slots).zipWithNext { a, b -> b.first - a.second }.sorted()
        // The middle one, so that a single wide word space says nothing.
        return if (gaps.isEmpty()) 0f else gaps[(gaps.size - 1) / 2].toFloat()
    }

    private class Tracer(
        private val full: LumaImage,
        private val rgb: RgbSampler?,
        /** Every upright OCR box, to tell lettering from outline where the two touch. */
        private val textBoxes: List<IntRect>,
    ) {
        private val w = full.width
        private val h = full.height
        private val state = ByteArray(w * h)
        private val limit = (w.toLong() * h * Tuning.BALLOON_MAX_FRAME_FRACTION).toInt().coerceAtLeast(1)
        private val queue = IntArray(limit + 4)
        private val closed = ArrayList<IntArray>()

        /** Pixel rows of [rgb], fetched once: a flood jumps between rows all the time. */
        private val rgbRows = arrayOfNulls<IntArray>(if (rgb != null) h else 0)
        private var paperRgb: Int? = null

        /** The balloon interior around [text] and the boxes of all ink in it, or null when nothing closes. */
        fun trace(text: IntRect, glyph: Int): Pair<RowSpans, List<IntRect>>? {
            val contrast = InkCover.contrastOf(full, text) ?: return null
            val paper = contrast.background
            val delta = min(PAPER_DELTA, (abs(contrast.background - contrast.ink) * 0.45f).roundToInt()).coerceAtLeast(12)
            paperRgb = samplePaper(text, paper, delta)
            val plain = tracePlain(text, glyph, paper, delta)
            // A rejected area must not look taken to the next line in the same balloon.
            for (area in closed) for (at in area) state[at] = FRESH
            closed.clear()
            val suspect = plain == null || isSuspect(plain.first, plain.second, text)
            if (!suspect) return plain.first to plain.second
            val bridged = traceBridged(text, glyph, paper, delta)
            if (plain == null) return bridged?.let { it.first to it.second }
            if (bridged != null && bridged.third < plain.third * 0.75f) {
                return bridged.first to bridged.second
            }
            return plain.first to plain.second
        }

        private fun isSuspect(mask: RowSpans, ink: List<IntRect>, text: IntRect): Boolean {
            val row = text.centerY - mask.y0
            if (row in 0 until mask.height && mask.segmentsOf(row).size > 2) return true
            val box = mask.boundingBox() ?: return false
            val textArea = text.width.toLong() * text.height.toLong()
            return textArea > 0L && box.width.toLong() * box.height.toLong() > textArea * 18L && ink.size > 16
        }

        private fun tracePlain(
            text: IntRect,
            glyph: Int,
            paper: Int,
            delta: Int,
        ): Triple<RowSpans, List<IntRect>, Int>? {
            val seeds = seedRect(text)
            var best: IntArray? = null
            for (y in seeds.top until seeds.bottom) {
                for (x in seeds.left until seeds.right) {
                    val at = y * w + x
                    if (state[at] == LEAKED && isPaper(at, paper, delta)) return null
                    if (state[at] != FRESH || !isPaper(at, paper, delta)) continue
                    val size = flood(at, paper, delta)
                    if (size < 0) return null
                    val area = queue.copyOf(size)
                    closed.add(area)
                    if (size > (best?.size ?: 0)) best = area
                }
            }
            val area = best ?: return null
            if (area.size < text.width.toLong() * text.height * 0.4f) return null
            val res = outline(area, w, 0, 0, glyph, paper, delta, text) ?: return null
            return Triple(res.first, res.second, area.size)
        }

        /**
         * Local 1D gap-bridging retry for balloons with a narrow open tail or
         * pen-lift gap. Real ink is still read from the unbridged pixels so
         * bridging never merges glyphs together.
         */
        private fun traceBridged(
            text: IntRect,
            glyph: Int,
            paper: Int,
            delta: Int,
        ): Triple<RowSpans, List<IntRect>, Int>? {
            val pad = min(max(w, h) / 4, max(text.width, text.height) * 4).coerceIn(180, 360)
            val win = text.expand(pad).intersect(IntRect(0, 0, w, h))
            val ww = win.width
            val wh = win.height
            if (ww < 8 || wh < 8) return null

            val wall = BooleanArray(ww * wh)
            for (ly in 0 until wh) {
                val fy = win.top + ly
                val row = ly * ww
                for (lx in 0 until ww) {
                    val fx = win.left + lx
                    if (!isPaper(fx, fy, paper, delta)) wall[row + lx] = true
                }
            }
            val bridge = (glyph * 0.4f).roundToInt().coerceIn(4, 10)
            val exempt = text.expand(max(2, glyph / 2))
            val bridged = wall.copyOf()
            for (ly in 0 until wh) {
                val fy = win.top + ly
                val row = ly * ww
                var last = -1000
                for (lx in 0 until ww) {
                    if (wall[row + lx]) {
                        val gap = lx - last - 1
                        if (gap in 1..bridge) {
                            for (gx in last + 1 until lx) {
                                if (!exempt.contains(win.left + gx, fy)) bridged[row + gx] = true
                            }
                        }
                        last = lx
                    }
                }
            }
            for (lx in 0 until ww) {
                val fx = win.left + lx
                var last = -1000
                for (ly in 0 until wh) {
                    if (wall[ly * ww + lx]) {
                        val gap = ly - last - 1
                        if (gap in 1..bridge) {
                            for (gy in last + 1 until ly) {
                                if (!exempt.contains(fx, win.top + gy)) bridged[gy * ww + lx] = true
                            }
                        }
                        last = ly
                    }
                }
            }

            val vis = BooleanArray(ww * wh)
            val localLimit = min(limit, ww * wh)
            val lq = IntArray(localLimit + 4)
            val seeds = seedRect(text).intersect(win)
            var best: IntArray? = null
            for (fy in seeds.top until seeds.bottom) {
                for (fx in seeds.left until seeds.right) {
                    val start = (fy - win.top) * ww + (fx - win.left)
                    if (vis[start] || bridged[start]) continue
                    var head = 0
                    var tail = 0
                    var open = false
                    lq[tail++] = start
                    vis[start] = true
                    while (head < tail && !open) {
                        val at = lq[head++]
                        val cx = at % ww
                        val cy = at / ww
                        if (cx == 0 || cy == 0 || cx == ww - 1 || cy == wh - 1 || tail >= localLimit) {
                            open = true
                            break
                        }
                        for (side in 0..3) {
                            val next = when (side) {
                                0 -> at - 1
                                1 -> at + 1
                                2 -> at - ww
                                else -> at + ww
                            }
                            if (!vis[next] && !bridged[next]) {
                                vis[next] = true
                                lq[tail++] = next
                            }
                        }
                    }
                    if (open) return null
                    if (tail > (best?.size ?: 0)) best = lq.copyOf(tail)
                }
            }
            val area = best ?: return null
            if (area.size < text.width.toLong() * text.height * 0.4f) return null
            val res = outline(area, ww, win.left, win.top, glyph, paper, delta, text) ?: return null
            return Triple(res.first, res.second, area.size)
        }

        private fun seedRect(text: IntRect): IntRect = IntRect(
            text.left + text.width / 4,
            text.top + text.height / 4,
            text.right - text.width / 4,
            text.bottom - text.height / 4,
        ).intersect(IntRect(0, 0, w, h))

        private fun isPaper(at: Int, paper: Int, delta: Int): Boolean = isPaper(at % w, at / w, paper, delta)

        private fun isPaper(x: Int, y: Int, paper: Int, delta: Int): Boolean =
            abs(full[x, y] - paper) <= delta && hueShift(x, y) <= Tuning.WALL_CHROMA_MAX_DELTA

        /** Largest channel difference from the paper colour; 0 without colour. */
        private fun hueShift(x: Int, y: Int): Int {
            val ref = paperRgb ?: return 0
            val p = argb(x, y) ?: return 0
            return max(
                abs(((p shr 16) and 0xFF) - ((ref shr 16) and 0xFF)),
                max(abs(((p shr 8) and 0xFF) - ((ref shr 8) and 0xFF)), abs((p and 0xFF) - (ref and 0xFF))),
            )
        }

        private fun argb(x: Int, y: Int): Int? {
            if (rgb == null || x >= rgb.width || y >= rgb.height) return null
            val row = rgbRows[y] ?: IntArray(rgb.width) { rgb.argb(it, y) }.also { rgbRows[y] = it }
            return row[x]
        }

        private fun samplePaper(text: IntRect, paper: Int, delta: Int): Int? {
            if (rgb == null) return null
            val area = seedRect(text)
            if (area.isEmpty) return null
            val step = max(1, max(area.width, area.height) / 24)
            val samples = ArrayList<Int>()
            for (y in area.top until area.bottom step step) {
                for (x in area.left until area.right step step) {
                    if (abs(full[x, y] - paper) <= delta) argb(x, y)?.let { samples.add(it) }
                }
            }
            return if (samples.isEmpty()) null else ColorSampler.modalMedianArgb(samples)
        }

        /** Size of the filled area, left in [queue]; -1 when it runs into open paper. */
        private fun flood(seed: Int, paper: Int, delta: Int): Int {
            var head = 0
            var tail = 0
            var open = false
            queue[tail++] = seed
            state[seed] = CLOSED
            while (head < tail && !open) {
                val at = queue[head++]
                val x = at % w
                val y = at / w
                if (x == 0 || y == 0 || x == w - 1 || y == h - 1 || tail >= limit) {
                    open = true
                    break
                }
                for (side in 0..3) {
                    val next = when (side) {
                        0 -> at - 1
                        1 -> at + 1
                        2 -> at - w
                        else -> at + w
                    }
                    if (state[next] == CLOSED || !isPaper(next, paper, delta)) continue
                    if (state[next] == LEAKED) {
                        open = true
                        break
                    }
                    state[next] = CLOSED
                    queue[tail++] = next
                }
            }
            if (!open) return tail
            for (i in 0 until tail) state[queue[i]] = LEAKED
            return -1
        }

        /**
         * Lettering that touches the outline is connected to the outside and
         * leaves a bite in the interior. Fills such bites up to the line between
         * the rows that do reach the outline, inside the OCR boxes only, so the
         * outline itself stays out.
         */
        private fun reclaimTouchingInk(cell: ByteArray, bw: Int, bh: Int, x0: Int, y0: Int, glyph: Int) {
            for (text in textBoxes) {
                val box = IntRect(text.left - 1 - x0, text.top - 1 - y0, text.right + 1 - x0, text.bottom + 1 - y0)
                    .intersect(IntRect(0, 0, bw, bh))
                if (box.isEmpty) continue
                var known = 0
                for (y in box.top until box.bottom) {
                    for (x in box.left until box.right) if (cell[y * bw + x] != OUTSIDE) known++
                }
                val size = box.width * box.height
                // Text of a neighbouring balloon shares no paper with this one.
                if (known == size || known < size * 0.05f) continue
                val near = box.expand(glyph).intersect(IntRect(0, 0, bw, bh))
                val rows = ArrayList<Int>()
                val lefts = IntArray(bh)
                val rights = IntArray(bh)
                for (y in near.top until near.bottom) {
                    val first = (near.left until near.right).firstOrNull { cell[y * bw + it] != OUTSIDE } ?: continue
                    rows.add(y)
                    lefts[y] = first
                    rights[y] = (near.right - 1 downTo first).first { cell[y * bw + it] != OUTSIDE }
                }
                if (rows.size < 2) continue
                val start = SnugBalloon.envelope(rows) { lefts[it].toFloat() }
                val end = SnugBalloon.envelope(rows) { -rights[it].toFloat() }
                for (y in max(box.top, rows.first())..min(box.bottom - 1, rows.last())) {
                    val from = max(box.left, ceil(start[y - rows.first()]).toInt())
                    val to = min(box.right - 1, floor(-end[y - rows.first()]).toInt())
                    for (x in from..to) if (cell[y * bw + x] == OUTSIDE) cell[y * bw + x] = FRESH
                }
            }
        }

        /** Balloon paper is one flat tone; filling a shaded panel flat leaves a visible blot. */
        private fun isShaded(cell: ByteArray, bw: Int, bh: Int, x0: Int, y0: Int): Boolean {
            val cols = bw / BLOCK
            val rows = bh / BLOCK
            val tones = IntArray(cols * rows) { -1 }
            for (i in tones.indices) {
                var sum = 0
                for (dy in 0 until BLOCK) {
                    for (dx in 0 until BLOCK) {
                        val x = i % cols * BLOCK + dx
                        val y = i / cols * BLOCK + dy
                        if (sum < 0 || cell[y * bw + x] != INSIDE) sum = -1 else sum += full[x0 + x, y0 + y]
                    }
                }
                if (sum >= 0) tones[i] = sum / (BLOCK * BLOCK)
            }
            // Blocks next to ink or the outline carry its soft edge.
            val open = ArrayList<Int>()
            for (row in 1 until rows - 1) {
                for (col in 1 until cols - 1) {
                    val i = row * cols + col
                    if (tones[i] >= 0 && tones[i - 1] >= 0 && tones[i + 1] >= 0 && tones[i - cols] >= 0 && tones[i + cols] >= 0) {
                        open.add(tones[i])
                    }
                }
            }
            if (open.size < 24) return false
            open.sort()
            val usual = open[open.size / 2]
            return open.count { abs(it - usual) > Tuning.REGION_SHADED_DELTA * 255 } > open.size * Tuning.REGION_SHADED_FRACTION
        }

        /** True when the area ends at real edges rather than fading past the paper tolerance. */
        private fun hasCrispEdge(cell: ByteArray, bw: Int, bh: Int, x0: Int, y0: Int, paper: Int): Boolean {
            var edges = 0
            var crisp = 0
            for (y in 1 until bh - 1) {
                for (x in 1 until bw - 1) {
                    if (cell[y * bw + x] != INSIDE) continue
                    for (side in 0..3) {
                        val dx = if (side == 0) -1 else if (side == 1) 1 else 0
                        val dy = if (side == 2) -1 else if (side == 3) 1 else 0
                        if (cell[(y + dy) * bw + x + dx] != OUTSIDE) continue
                        edges++
                        for (step in 1..BLOCK) {
                            val fx = x0 + x + dx * step
                            val fy = y0 + y + dy * step
                            if (fx !in 0 until w || fy !in 0 until h) break
                            if (abs(full[fx, fy] - paper) >= CRISP_DELTA || hueShift(fx, fy) >= Tuning.WALL_CHROMA_MAX_DELTA) {
                                crisp++
                                break
                            }
                        }
                    }
                }
            }
            return edges < 8 || crisp >= edges * 0.45f
        }

        /**
         * True when [blobs] are mostly not lettering: dots away from any glyph
         * (screentone) or long strokes (hatching).
         */
        private fun isTextured(blobs: List<IntRect>, counts: List<Int>, glyph: Int, area: Int): Boolean {
            val letters = blobs.filter { max(it.width, it.height) >= glyph * 0.5f && max(it.width, it.height) <= glyph * 2.6f }
            var dots = 0
            var noise = 0L
            for ((i, blob) in blobs.withIndex()) {
                if (textBoxes.any { it.contains(blob.centerX, blob.centerY) }) continue
                val long = max(blob.width, blob.height)
                val dot = long <= max(3f, glyph * 0.4f)
                if (!dot && long <= glyph * 2.6f) continue
                if (dot) {
                    val reach = blob.expand(glyph)
                    if (letters.any { !it.intersect(reach).isEmpty }) continue
                    if (++dots > MAX_STRAY_DOTS) return true
                }
                noise += counts[i]
            }
            return noise > area * 0.10f
        }

        private fun outline(
            area: IntArray,
            stride: Int,
            offX: Int,
            offY: Int,
            glyph: Int,
            paper: Int,
            delta: Int,
            text: IntRect,
        ): Pair<RowSpans, List<IntRect>>? {
            var left = w
            var top = h
            var right = 0
            var bottom = 0
            for (at in area) {
                val fx = offX + at % stride
                val fy = offY + at / stride
                left = min(left, fx)
                right = max(right, fx + 1)
                top = min(top, fy)
                bottom = max(bottom, fy + 1)
            }
            // One spare pixel all around, so everything outside the area is connected.
            val x0 = left - 1
            val y0 = top - 1
            val bw = right - left + 2
            val bh = bottom - top + 2
            val cell = ByteArray(bw * bh)
            for (at in area) {
                val fx = offX + at % stride
                val fy = offY + at / stride
                cell[(fy - y0) * bw + fx - x0] = INSIDE
            }
            val stack = IntArray(bw * bh)

            // Mark everything reachable from the outside border as OUTSIDE.
            var outSize = 0
            stack[outSize++] = 0
            cell[0] = OUTSIDE
            while (outSize > 0) {
                val at = stack[--outSize]
                val x = at % bw
                val y = at / bw
                for (ny in max(0, y - 1)..min(bh - 1, y + 1)) {
                    for (nx in max(0, x - 1)..min(bw - 1, x + 1)) {
                        val next = ny * bw + nx
                        if (cell[next] == FRESH) {
                            cell[next] = OUTSIDE
                            stack[outSize++] = next
                        }
                    }
                }
            }

            reclaimTouchingInk(cell, bw, bh, x0, y0, glyph)

            // Ensure the seed text center actually sits inside the traced interior.
            val cx = text.centerX - x0
            val cy = text.centerY - y0
            if (cx !in 0 until bw || cy !in 0 until bh || cell[cy * bw + cx] == OUTSIDE) return null
            if (isShaded(cell, bw, bh, x0, y0) || !hasCrispEdge(cell, bw, bh, x0, y0, paper)) return null

            // Extract real ink components from the unbridged image inside !OUTSIDE.
            val inkGrid = BooleanArray(bw * bh)
            for (row in 0 until bh) {
                val fy = y0 + row
                if (fy !in 0 until h) continue
                val rowOff = row * bw
                for (col in 0 until bw) {
                    if (cell[rowOff + col] == OUTSIDE) continue
                    val fx = x0 + col
                    if (fx in 0 until w && !isPaper(fx, fy, paper, delta)) {
                        inkGrid[rowOff + col] = true
                    }
                }
            }

            val ink = ArrayList<IntRect>()
            val blobs = ArrayList<IntRect>()
            val counts = ArrayList<Int>()
            var inkArea = 0L
            for (i in inkGrid.indices) {
                if (!inkGrid[i]) continue
                var sz = 0
                var count = 0
                var l = bw
                var t = bh
                var r = 0
                var b = 0
                stack[sz++] = i
                inkGrid[i] = false
                while (sz > 0) {
                    val at = stack[--sz]
                    val x = at % bw
                    val y = at / bw
                    count++
                    l = min(l, x)
                    t = min(t, y)
                    r = max(r, x + 1)
                    b = max(b, y + 1)
                    for (ny in max(0, y - 1)..min(bh - 1, y + 1)) {
                        for (nx in max(0, x - 1)..min(bw - 1, x + 1)) {
                            val next = ny * bw + nx
                            if (inkGrid[next]) {
                                inkGrid[next] = false
                                stack[sz++] = next
                            }
                        }
                    }
                }
                val box = IntRect(x0 + l, y0 + t, x0 + r, y0 + b)
                val long = max(box.width, box.height)
                val short = min(box.width, box.height)
                // Anything bigger than a character is a drawing: this is a panel, not a balloon.
                if (short > glyph * 1.9f || (long > glyph * 2.6f && short > glyph * 0.5f)) return null
                blobs.add(box)
                counts.add(count)
                if (count < 3) continue
                ink.add(box)
                inkArea += box.width.toLong() * box.height
            }
            if (ink.isEmpty() || area.size > inkArea * Tuning.BALLOON_MAX_PAPER_PER_INK) return null
            if (isTextured(blobs, counts, glyph, area.size)) return null

            val minX = IntArray(bh) { -1 }
            val maxX = IntArray(bh) { -1 }
            val spans = Array(bh) { row ->
                val found = ArrayList<Int>(4)
                var start = -1
                for (col in 0..bw) {
                    val within = col < bw && cell[row * bw + col] != OUTSIDE
                    if (within && start < 0) start = col
                    if (!within && start >= 0) {
                        // Slivers next to a wobbly outline are not lobes of their own.
                        if (col - start >= 3) {
                            found.add(x0 + start)
                            found.add(x0 + col - 1)
                        }
                        start = -1
                    }
                }
                if (found.isNotEmpty()) {
                    minX[row] = found.first()
                    maxX[row] = found.last()
                }
                found.toIntArray()
            }
            return RowSpans(x0, y0, bw, bh, minX, maxX, scale = 1, rowSegments = spans) to ink
        }
    }

    /** An unread column this short, in widths, may be a stray mark. */
    private const val STRAY_MARK_ASPECT = 1.6f

    /** Share of the unread column height that stray marks may make up. */
    private const val STRAY_MARK_SHARE = 0.2f

    private const val PAPER_DELTA = 28
    private const val CRISP_DELTA = 61
    private const val BLOCK = 4
    private const val MAX_STRAY_DOTS = 16
    private const val FRESH: Byte = 0
    private const val CLOSED: Byte = 1
    private const val LEAKED: Byte = 2
    private const val INSIDE: Byte = 1
    private const val OUTSIDE: Byte = 2
}
