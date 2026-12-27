package app.serifu.core.vision

import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.geometry.RectMath
import app.serifu.core.image.LumaImage
import app.serifu.core.image.RgbSampler
import app.serifu.core.image.RowSpans
import app.serifu.core.model.BubbleKind
import app.serifu.core.model.SourceLanguage
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class ClusterConfig(
    val source: SourceLanguage,
    val frameWidth: Int,
    val frameHeight: Int,
    val patchPadPx: Int,
    val skipLatin: Boolean,
    val pill: IntRect?,
)

/** Image inputs for the vision-quality path (plan.md 10.5, 10.9, 10.10). */
data class VisionInputs(
    val full: LumaImage,
    val quarter: LumaImage,
    val rgb: RgbSampler,
    val refUnit: Float,
    /** Balloons traced beforehand; text in the same one belongs together. */
    val balloons: List<BalloonText.Balloon> = emptyList(),
)

data class ClusterOutcome(
    val clusters: List<SpeechBubbleCluster>,
    val inkWalls: List<Pair<IntRect, IntRect>>,
    val droppedFurigana: List<OcrLine>,
)

/**
 * Groups OCR lines into bubbles. The basic path uses orientation, size and
 * proximity (C1–C3); [clusterWithVision] adds furigana removal, the ink-wall
 * test (C4), region estimation, colour sampling and classification.
 */
object SpeechBubbleClusterer {
    fun cluster(lines: List<OcrLine>, config: ClusterConfig): List<SpeechBubbleCluster> {
        val kept = LineFilter.keep(
            lines,
            config.frameWidth,
            config.frameHeight,
            config.skipLatin,
            config.pill,
        )
        if (kept.isEmpty()) return emptyList()
        val furigana = if (config.source == SourceLanguage.JA) {
            FuriganaFilter.filter(kept)
        } else {
            FuriganaFilter.Result(kept, emptyList(), emptyMap())
        }
        val unionFind = UnionFind(furigana.kept.size)
        for (left in furigana.kept.indices) {
            for (right in left + 1 until furigana.kept.size) {
                if (merges(furigana.kept[left], furigana.kept[right])) unionFind.union(left, right)
            }
        }
        val frame = IntRect(0, 0, config.frameWidth, config.frameHeight)
        val built = unionFind.groups().mapNotNull { indexes ->
            build(indexes.map { furigana.kept[it] }, furigana.attachedBoxes, config, frame)
        }
        return ReadingOrder.sort(built, config.source, config.frameHeight)
            .mapIndexed { index, cluster -> cluster.copy(id = index) }
    }

    fun clusterWithVision(
        lines: List<OcrLine>,
        config: ClusterConfig,
        vision: VisionInputs,
    ): ClusterOutcome {
        val kept = LineFilter.keep(
            lines,
            config.frameWidth,
            config.frameHeight,
            config.skipLatin,
            config.pill,
        )
        if (kept.isEmpty()) return ClusterOutcome(emptyList(), emptyList(), emptyList())
        val furigana = if (config.source == SourceLanguage.JA) {
            FuriganaFilter.filter(kept)
        } else {
            FuriganaFilter.Result(kept, emptyList(), emptyMap())
        }
        val members = furigana.kept
        val unionFind = UnionFind(members.size)
        val walls = ArrayList<Pair<IntRect, IntRect>>()
        val home = members.map { BalloonText.indexOf(vision.balloons, it.line.box) }
        for (left in members.indices) {
            for (right in left + 1 until members.size) {
                val a = members[left]
                val b = members[right]
                if (home[left] != home[right]) continue
                if (home[left] >= 0) {
                    if (sameSpeech(a, b, vision.balloons[home[left]].mask)) unionFind.union(left, right)
                    continue
                }
                if (!mergesBasic(a, b)) continue
                val orientation = pairOrientation(a, b)
                if (InkWallDetector.hasWall(a.line.box, b.line.box, orientation, vision.full, vision.refUnit)) {
                    walls.add(a.line.box to b.line.box)
                    continue
                }
                unionFind.union(left, right)
            }
        }
        val frame = IntRect(0, 0, config.frameWidth, config.frameHeight)
        val prelim = unionFind.groups().mapNotNull { indexes ->
            prelimBuild(indexes.map { members[it] }, furigana.attachedBoxes, config, frame)
        }
        if (prelim.isEmpty()) {
            return ClusterOutcome(emptyList(), walls, furigana.dropped.map { it.line })
        }
        val medianChar = prelim.map { it.charSizePx }.sorted().let { it[it.size / 2] }
        val homes = prelim.map { BalloonText.indexOf(vision.balloons, it.members.first().box) }
        val enriched = prelim.mapIndexed { i, part ->
            val sharing = prelim.indices.filter { homes[i] >= 0 && homes[it] == homes[i] }
            enrich(part, config, vision, medianChar, sharing.map { prelim[it].coverRect }, sharing.indexOf(i))
        }
        val merged = if (enriched.size <= 1) {
            enriched
        } else {
            val mergeUf = UnionFind(enriched.size)
            for (i in enriched.indices) {
                for (j in i + 1 until enriched.size) {
                    if (sharesBubble(enriched[i], enriched[j], vision)) {
                        mergeUf.union(i, j)
                    }
                }
            }
            mergeUf.groups().map { group ->
                if (group.size == 1) {
                    enriched[group[0]]
                } else {
                    val combinedLines = group.flatMap { prelim[it].filteredMembers }
                        .distinctBy { it.line.box }
                    val mergedPrelim = prelimBuild(combinedLines, furigana.attachedBoxes, config, frame)
                    if (mergedPrelim != null) {
                        enrich(mergedPrelim, config, vision, medianChar)
                    } else {
                        enriched[group[0]]
                    }
                }
            }
        }
        val sorted = ReadingOrder.sort(merged, config.source, config.frameHeight)
            .mapIndexed { index, cluster -> cluster.copy(id = index) }
        return ClusterOutcome(sorted, walls, furigana.dropped.map { it.line })
    }

    private data class Prelim(
        val orientation: Orientation,
        val unionRect: IntRect,
        val coverRect: IntRect,
        val sourceText: String,
        val charSizePx: Float,
        val angleDeg: Float,
        val rotated: Boolean,
        val members: List<OcrLine>,
        val filteredMembers: List<FilteredLine>,
        /** Every box that holds source ink: the lines plus their furigana. */
        val inkBoxes: List<IntRect>,
        val glyphSizePx: Float,
    )

    private fun prelimBuild(
        members: List<FilteredLine>,
        attachedFurigana: Map<FilteredLine, List<IntRect>>,
        config: ClusterConfig,
        frame: IntRect,
    ): Prelim? {
        if (members.isEmpty()) return null
        val lines = members.map { it.line }
        val orientation = ReadingOrder.majority(members.map { it.orientation }, config.source)
        val sourceText = ReadingOrder.assemble(lines, members.map { it.orientation }, config.source)
        if (sourceText.isEmpty()) return null
        var union = IntRect.Empty
        for (line in lines) union = union.union(line.box)
        var cover = union
        for (m in members) {
            val furi = attachedFurigana[m] ?: continue
            for (box in furi) cover = cover.union(box)
        }
        cover = cover.intersect(frame).let { if (it.isEmpty) union else it }
        val sizes = members.map { it.charSize }.sorted()
        val anchor = members.maxBy { it.charSize }
        return Prelim(
            orientation = orientation,
            unionRect = union,
            coverRect = cover,
            sourceText = sourceText,
            charSizePx = sizes[sizes.size / 2],
            angleDeg = anchor.line.angleDeg,
            rotated = members.all { it.rotated },
            members = lines,
            filteredMembers = members,
            inkBoxes = lines.map { it.box } + members.flatMap { attachedFurigana[it].orEmpty() },
            glyphSizePx = min(sizes[sizes.size / 2], lines.maxOf { InkCover.glyphSize(it.box, it.text) }.toFloat()),
        )
    }

    private fun enrich(
        part: Prelim,
        config: ClusterConfig,
        vision: VisionInputs,
        medianChar: Float,
        /** Cover boxes of all texts in the same balloon, this one at [place]. */
        sharing: List<IntRect> = emptyList(),
        place: Int = 0,
    ): SpeechBubbleCluster {
        val balloon = vision.balloons.getOrNull(BalloonText.indexOf(vision.balloons, part.members.first().box))
        val region = balloon?.let {
            BubbleRegionEstimator.ofBalloon(
                if (sharing.size > 1) shareOf(it.mask, sharing, place) else it.mask,
                part.unionRect,
                config.patchPadPx,
                IntRect(0, 0, config.frameWidth, config.frameHeight),
            )
        } ?: BubbleRegionEstimator.estimate(
            quarter = vision.quarter,
            unionRect = part.unionRect,
            charSizePx = part.charSizePx,
            padPx = config.patchPadPx,
            full = vision.full,
            rgb = vision.rgb,
            coverRect = part.coverRect,
        )
        val ringStd = BubbleClassifier.ringStddev(vision.quarter, part.unionRect)
        val kind = BubbleClassifier.classify(
            mask = region.mask,
            ringStddev = ringStd,
            rotated = part.rotated,
            charSizePx = part.charSizePx,
            medianCharSizePx = medianChar,
            orientation = part.orientation,
        )
        val frame = IntRect(0, 0, config.frameWidth, config.frameHeight)
        val open = region.mask == null && (kind == BubbleKind.FREE_TEXT || kind == BubbleKind.DIALOGUE)
        val bgPatch = if (open) {
            BackgroundInpainter.estimate(vision.rgb, part.coverRect, part.charSizePx, frame)?.let { patch ->
                patch.withErased(
                    GlyphEraser.erase(vision.rgb, vision.full, patch.sourceRect, part.inkBoxes, part.glyphSizePx),
                )
            }
        } else {
            null
        }
        val fill: Int
        val effectiveStd: Float
        if (region.mask != null) {
            fill = ColorSampler.sampleFill(region.mask, vision.rgb, excludeRect = part.coverRect)
            effectiveStd = ringStd
        } else {
            val stats = ColorSampler.sampleRingStats(part.coverRect, config.patchPadPx, vision.rgb)
            fill = bgPatch?.centerColor ?: stats.fillColor
            effectiveStd = max(ringStd, stats.lumaStddev)
        }
        val patchRect = region.patchRect.union(part.coverRect.expand(config.patchPadPx)).intersect(frame)
            .let { if (it.isEmpty) region.patchRect else it }
        return SpeechBubbleCluster(
            id = 0,
            kind = kind,
            sourceText = part.sourceText,
            orientation = part.orientation,
            unionRect = part.unionRect,
            patchRect = patchRect,
            letteringRect = region.letteringRect,
            bubbleMask = region.mask,
            fillColor = fill,
            textColor = ColorSampler.textColorFor(fill),
            charSizePx = part.charSizePx,
            angleDeg = part.angleDeg,
            members = part.members,
            ringStddev = effectiveStd,
            coverRect = part.coverRect,
            backgroundPatch = bgPatch,
        )
    }

    private fun build(
        members: List<FilteredLine>,
        attachedFurigana: Map<FilteredLine, List<IntRect>>,
        config: ClusterConfig,
        frame: IntRect,
    ): SpeechBubbleCluster? {
        if (members.isEmpty()) return null
        val lines = members.map { it.line }
        val orientation = ReadingOrder.majority(members.map { it.orientation }, config.source)
        val sourceText = ReadingOrder.assemble(lines, members.map { it.orientation }, config.source)
        if (sourceText.isEmpty()) return null
        var union = IntRect.Empty
        for (line in lines) union = union.union(line.box)
        var cover = union
        for (m in members) {
            val furi = attachedFurigana[m] ?: continue
            for (box in furi) cover = cover.union(box)
        }
        val patch = cover.expand(config.patchPadPx).intersect(frame).let { clipped ->
            if (clipped.isEmpty) cover else clipped
        }
        val sizes = members.map { it.charSize }.sorted()
        val anchor = members.maxBy { it.charSize }
        val kind = if (members.all { it.rotated }) BubbleKind.SFX else BubbleKind.DIALOGUE
        return SpeechBubbleCluster(
            id = 0,
            kind = kind,
            sourceText = sourceText,
            orientation = orientation,
            unionRect = union,
            patchRect = patch,
            letteringRect = patch,
            fillColor = Tuning.PAPER_ARGB,
            textColor = Tuning.INK_ARGB,
            charSizePx = sizes[sizes.size / 2],
            angleDeg = anchor.line.angleDeg,
            members = lines,
            ringStddev = 0f,
            coverRect = cover,
        )
    }

    private fun merges(left: FilteredLine, right: FilteredLine): Boolean = mergesBasic(left, right)

    private fun mergesBasic(left: FilteredLine, right: FilteredLine): Boolean {
        if (!compatible(left.orientation, right.orientation)) return false
        val small = min(left.charSize, right.charSize)
        val large = max(left.charSize, right.charSize)
        if (small <= 0f || large / small > Tuning.SIZE_COMPAT_RATIO) return false
        return closeEnough(left, right, large)
    }

    /** Whether two lines in the same balloon belong to one text. Looser than [mergesBasic]: columns may be staggered. */
    private fun sameSpeech(left: FilteredLine, right: FilteredLine, mask: RowSpans): Boolean {
        val a = left.line.box
        val b = right.line.box
        val small = min(glyphOf(left), glyphOf(right)).toFloat()
        val large = max(glyphOf(left), glyphOf(right)).toFloat()
        if (small <= 0f || large / small > Tuning.BALLOON_TEXT_SIZE_RATIO) return false
        val dx = RectMath.gapX(a, b).toFloat()
        val dy = RectMath.gapY(a, b).toFloat()
        if (sqrt(dx * dx + dy * dy) > Tuning.BALLOON_TEXT_REACH * large) return false
        return !hasWaist(mask, a, b)
    }

    /** One character's size. A lone 一 is thin, so single characters go by their long side. */
    private fun glyphOf(line: FilteredLine): Int {
        val box = line.line.box
        return if (line.orientation == Orientation.UNKNOWN) max(box.width, box.height) else InkCover.glyphSize(box, line.line.text)
    }

    /** True when the balloon narrows between [a] and [b], as it does between two lobes. */
    private fun hasWaist(mask: RowSpans, a: IntRect, b: IntRect): Boolean {
        fun widthAt(y: Int): Int {
            val row = y - mask.y0
            if (row !in 0 until mask.height) return 0
            val spans = mask.segmentsOf(row)
            var sum = 0
            for (i in 0 until spans.size - 1 step 2) sum += spans[i + 1] - spans[i] + 1
            return sum
        }
        fun heightAt(x: Int): Int = (0 until mask.height).count { row ->
            val spans = mask.segmentsOf(row)
            (0 until spans.size - 1 step 2).any { x in spans[it]..spans[it + 1] }
        }
        fun narrows(from: IntRange, gap: IntRange, to: IntRange, size: (Int) -> Int): Boolean {
            if (gap.isEmpty()) return false
            val ends = min(from.maxOfOrNull(size) ?: 0, to.maxOfOrNull(size) ?: 0)
            return gap.minOf(size) < ends * Tuning.BALLOON_WAIST_RATIO
        }
        val (top, bottom) = if (a.top <= b.top) a to b else b to a
        val (first, last) = if (a.left <= b.left) a to b else b to a
        return narrows(top.top until top.bottom, top.bottom until bottom.top, bottom.top until bottom.bottom, ::widthAt) ||
            narrows(first.left until first.right, first.right until last.left, last.left until last.right, ::heightAt)
    }

    /** The part of a balloon nearer to the text at [place] than to the [texts] it shares the balloon with. */
    private fun shareOf(mask: RowSpans, texts: List<IntRect>, place: Int): RowSpans {
        fun distance(box: IntRect, x: Int, y: Int): Long {
            val dx = max(0, max(box.left - x, x - box.right + 1)).toLong()
            val dy = max(0, max(box.top - y, y - box.bottom + 1)).toLong()
            return dx * dx + dy * dy
        }
        val minX = IntArray(mask.height) { -1 }
        val maxX = IntArray(mask.height) { -1 }
        val segments = Array(mask.height) { row ->
            val y = mask.y0 + row
            val spans = mask.segmentsOf(row)
            val found = ArrayList<Int>(4)
            for (i in 0 until spans.size - 1 step 2) {
                var start = -1
                for (x in spans[i]..spans[i + 1] + 1) {
                    val mine = x <= spans[i + 1] && texts.indices.minBy { distance(texts[it], x, y) } == place
                    if (mine && start < 0) start = x
                    if (!mine && start >= 0) {
                        found.add(start)
                        found.add(x - 1)
                        start = -1
                    }
                }
            }
            if (found.isNotEmpty()) {
                minX[row] = found.first()
                maxX[row] = found.last()
            }
            found.toIntArray()
        }
        return RowSpans(mask.x0, mask.y0, mask.width, mask.height, minX, maxX, mask.scale, segments)
    }

    private fun pairOrientation(left: FilteredLine, right: FilteredLine): Orientation = when {
        left.orientation == right.orientation -> left.orientation
        left.orientation == Orientation.UNKNOWN -> right.orientation
        else -> left.orientation
    }

    private fun compatible(left: Orientation, right: Orientation): Boolean =
        left == right || left == Orientation.UNKNOWN || right == Orientation.UNKNOWN

    private fun closeEnough(left: FilteredLine, right: FilteredLine, charSize: Float): Boolean {
        val a = left.line.box
        val b = right.line.box
        val orientation = pairOrientation(left, right)
        return when (orientation) {
            Orientation.VERTICAL -> {
                val minH = min(a.height, b.height).coerceAtLeast(1)
                RectMath.gapX(a, b) < Tuning.VERTICAL_GAP_X_FACTOR * charSize &&
                    RectMath.overlapY(a, b).toFloat() / minH > Tuning.VERTICAL_OVERLAP_Y
            }
            Orientation.HORIZONTAL -> {
                val minW = min(a.width, b.width).coerceAtLeast(1)
                RectMath.gapY(a, b) < Tuning.HORIZONTAL_GAP_Y_FACTOR * charSize &&
                    RectMath.overlapX(a, b).toFloat() / minW > Tuning.HORIZONTAL_OVERLAP_X
            }
            Orientation.UNKNOWN -> centerDistance(a, b) < Tuning.UNKNOWN_CENTER_FACTOR * charSize
        }
    }

    private fun centerDistance(a: IntRect, b: IntRect): Float {
        val dx = (a.centerX - b.centerX).toFloat()
        val dy = (a.centerY - b.centerY).toFloat()
        return sqrt(dx * dx + dy * dy)
    }

    private fun sharesBubble(a: SpeechBubbleCluster, b: SpeechBubbleCluster, vision: VisionInputs): Boolean {
        if (vision.balloons.isNotEmpty()) {
            // Texts in one traced balloon that got this far apart were kept apart on purpose.
            val home = BalloonText.indexOf(vision.balloons, a.members.first().box)
            if (home >= 0 || home != BalloonText.indexOf(vision.balloons, b.members.first().box)) return false
        }
        // Never fuse distinct bubble classes like CAPTION + DIALOGUE or SFX without masks.
        if (a.kind != b.kind) {
            if (a.kind == BubbleKind.CAPTION || b.kind == BubbleKind.CAPTION) return false
            if (a.kind == BubbleKind.SFX || b.kind == BubbleKind.SFX) {
                if (a.bubbleMask == null || b.bubbleMask == null) return false
                val small = min(a.charSizePx, b.charSizePx)
                val large = max(a.charSizePx, b.charSizePx)
                if (small <= 0f || large / small > Tuning.SIZE_COMPAT_RATIO) return false
            }
        }
        // Respect ink walls between the two clusters so post-enrichment merging
        // never undoes a legitimate border split.
        val sepOrientation = if (RectMath.gapX(a.unionRect, b.unionRect) >= RectMath.gapY(a.unionRect, b.unionRect)) {
            Orientation.VERTICAL
        } else {
            Orientation.HORIZONTAL
        }
        if (InkWallDetector.hasWall(a.unionRect, b.unionRect, sepOrientation, vision.full, vision.refUnit)) {
            return false
        }

        val patchInter = a.patchRect.intersect(b.patchRect)
        if (patchInter.isEmpty) return false
        val patchInterArea = patchInter.width.toLong() * patchInter.height.toLong()
        val minPatchArea = minOf(
            a.patchRect.width.toLong() * a.patchRect.height.toLong(),
            b.patchRect.width.toLong() * b.patchRect.height.toLong(),
        )
        if (minPatchArea <= 0L) return false

        val letteringInter = a.letteringRect.intersect(b.letteringRect)
        val letteringInterArea = if (letteringInter.isEmpty) 0L else letteringInter.width.toLong() * letteringInter.height.toLong()
        val minLetteringArea = minOf(
            a.letteringRect.width.toLong() * a.letteringRect.height.toLong(),
            b.letteringRect.width.toLong() * b.letteringRect.height.toLong(),
        )

        val letteringOverlap = if (minLetteringArea > 0L) letteringInterArea.toFloat() / minLetteringArea.toFloat() else 0f
        val patchOverlap = patchInterArea.toFloat() / minPatchArea.toFloat()

        val aCenterInB = b.patchRect.contains(a.unionRect.centerX, a.unionRect.centerY) ||
            b.letteringRect.contains(a.unionRect.centerX, a.unionRect.centerY)
        val bCenterInA = a.patchRect.contains(b.unionRect.centerX, b.unionRect.centerY) ||
            a.letteringRect.contains(b.unionRect.centerX, b.unionRect.centerY)

        val maskPresent = a.bubbleMask != null && b.bubbleMask != null
        val letteringThreshold = if (maskPresent) Tuning.BUBBLE_MERGE_LETTERING_OVERLAP else Tuning.BUBBLE_MERGE_FALLBACK_OVERLAP
        val patchThreshold = if (maskPresent) Tuning.BUBBLE_MERGE_PATCH_OVERLAP else Tuning.BUBBLE_MERGE_FALLBACK_OVERLAP

        return letteringOverlap >= letteringThreshold ||
            patchOverlap >= patchThreshold ||
            (maskPresent && (aCenterInB || bCenterInA))
    }
}
