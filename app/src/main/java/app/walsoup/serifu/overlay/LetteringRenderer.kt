package app.walsoup.serifu.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.text.Layout
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.StaticLayout
import android.text.TextDirectionHeuristic
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.style.StyleSpan
import android.util.TypedValue
import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.layout.BalloonBreak
import app.serifu.core.layout.BubbleClean
import app.serifu.core.layout.CleanContour
import app.serifu.core.layout.MeasuredLine
import app.serifu.core.layout.StyledText
import app.serifu.core.layout.TextFitSearch
import app.serifu.core.model.BubbleKind
import app.serifu.core.model.LetteringFont
import app.serifu.core.model.SfxMode
import app.serifu.core.vision.BackgroundPatch
import app.serifu.core.vision.ColorSampler
import app.serifu.core.vision.OcrLine
import app.serifu.core.vision.SpeechBubbleCluster
import app.walsoup.serifu.settings.Settings
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Builds fitted layouts off the main thread. The canvas only draws the result.
 *
 * Guarantees:
 * - Organic contour-following cleaning & centered oval/diamond text shaping so
 *   bubble borders stay razor-sharp and never get painted over by rectangles.
 * - Zero silent clipping (3-phase fit + safe viewport-clamped overflow rescue).
 * - Seamless local-fill + concentric feather + adaptive contrast halo for FREE_TEXT.
 * - Crisp drawn border preservation for rectangular CAPTION boxes.
 * - Resolution-independent density scaling via [densityOverride] for whole-book baking.
 * - Multi-pass 2D collision resolution so neighboring texts never overlap.
 */
class LetteringRenderer(context: Context) {
    private val appContext = context.applicationContext

    fun build(
        clusters: List<SpeechBubbleCluster>,
        translations: Map<Int, String>,
        settings: Settings,
        frameW: Int,
        frameH: Int,
        rotation: Int,
        debugLines: List<OcrLine>,
        debugClusters: List<SpeechBubbleCluster> = clusters,
        debugWalls: List<Pair<IntRect, IntRect>> = emptyList(),
        debugDropped: List<OcrLine> = emptyList(),
        densityOverride: Float? = null,
        safeBounds: IntRect? = null,
    ): RenderPage {
        val metrics = appContext.resources.displayMetrics
        val dpScale = (densityOverride ?: metrics.density).coerceAtLeast(0.5f)
        val spScale = (densityOverride ?: TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            1f,
            metrics,
        )).coerceAtLeast(0.5f)
        val frameRect = RectF(0f, 0f, frameW.toFloat().coerceAtLeast(1f), frameH.toFloat().coerceAtLeast(1f))
        val viewport = if (safeBounds != null && !safeBounds.isEmpty) {
            RectF(
                safeBounds.left.toFloat().coerceIn(0f, frameRect.right),
                safeBounds.top.toFloat().coerceIn(0f, frameRect.bottom),
                safeBounds.right.toFloat().coerceIn(0f, frameRect.right),
                safeBounds.bottom.toFloat().coerceIn(0f, frameRect.bottom),
            ).takeIf { it.width() > 32f && it.height() > 32f } ?: frameRect
        } else {
            frameRect
        }

        val english = settings.targetLanguage.equals("en", ignoreCase = true)
        val bubbles = ArrayList<RenderBubble>(clusters.size)
        for (cluster in clusters) {
            val raw = translations[cluster.id]?.trim().orEmpty()
            if (raw.isEmpty()) continue
            if (cluster.kind == BubbleKind.SFX && settings.sfxMode == SfxMode.OFF) continue
            val caps = settings.classicCaps && english
            val styled = StyledText.parse(raw, caps)
            if (styled.plain.isBlank()) continue
            bubbles.add(
                when (cluster.kind) {
                    BubbleKind.SFX -> sfx(cluster, styled, settings, dpScale, spScale, frameRect, viewport)
                    BubbleKind.FREE_TEXT -> freeText(cluster, styled, caps, settings, dpScale, spScale, frameRect, viewport)
                    BubbleKind.DIALOGUE, BubbleKind.CAPTION -> dialogue(cluster, styled, caps, settings, dpScale, spScale, frameRect, viewport)
                },
            )
        }
        resolveOverlaps(bubbles, dpScale, frameRect, viewport)
        return RenderPage(
            bubbles = bubbles,
            frameW = frameW,
            frameH = frameH,
            rotation = rotation,
            sourceLines = clusters.map { it.sourceText },
            debugLines = debugLines,
            debugClusters = debugClusters,
            debugWalls = debugWalls,
            debugDropped = debugDropped,
            density = dpScale,
        )
    }

    private fun dialogue(
        cluster: SpeechBubbleCluster,
        styled: StyledText,
        caps: Boolean,
        settings: Settings,
        dpScale: Float,
        spScale: Float,
        frameRect: RectF,
        viewport: RectF,
    ): RenderBubble {
        val fillColor = withAlpha(cluster.fillColor, Tuning.FILL_ALPHA)
        val textColor = ColorSampler.textColorFor(fillColor)
        val paint = letteringPaint(settings, textColor)
        val charPack = isCharPackTarget(settings.targetLanguage, styled.plain)
        val textDir = textDirectionFor(settings.targetLanguage, styled.plain)
        val includePad = needsIncludePad(styled.plain)
        val coverRect = cluster.coverRect.toRectF()

        val isCaption = cluster.kind == BubbleKind.CAPTION
        val contours: List<CleanContour>? = if (!isCaption) {
            cluster.bubbleMask?.let { BubbleClean.contours(it, cluster.coverRect) }
        } else {
            null
        }
        val clean = contours?.let { cs ->
            val p = pathOf(cs)
            // Safety net: segmented ribbons can leave pockets of the source text
            // box uncovered (ghost glyphs near the bubble edge). If the contours
            // do not cover the source cover/union box, add that box (safely
            // inside the bubble interior, clamped to the contour bounds) to the
            // clean fill so no source stroke shows through.
            val sourceBox = RectF(cluster.coverRect.toRectF()).apply { union(cluster.unionRect.toRectF()) }
            if (sourceBox.width() > 8f && sourceBox.height() > 8f &&
                !BubbleClean.isExact(cluster.bubbleMask!!) &&
                !coversSourceBox(cs, sourceBox)
            ) {
                val bounds = RectF()
                p.computeBounds(bounds, true)
                val rect = RectF(sourceBox).apply { inset(-3f, -3f) }
                rect.left = max(rect.left, bounds.left)
                rect.top = max(rect.top, bounds.top)
                rect.right = min(rect.right, bounds.right)
                rect.bottom = min(rect.bottom, bounds.bottom)
                if (rect.width() > 0f && rect.height() > 0f) {
                    p.addRect(rect, Path.Direction.CW)
                }
            }
            p
        }
        val organic = clean != null && !clean.isEmpty

        // For rectangular captions with a detected mask, inset the fill inside
        // the mask frame so the manga's drawn black box border stays razor-crisp.
        val captionInterior: RectF? = if (isCaption && cluster.bubbleMask != null) {
            cluster.bubbleMask!!.boundingBoxFrame()?.toRectF()?.let { maskBox ->
                val borderInset = Tuning.CAPTION_BORDER_INSET_PX * (dpScale / 3f).coerceAtLeast(0.75f)
                val inset = RectF(maskBox)
                if (inset.width() > borderInset * 4f && inset.height() > borderInset * 4f) {
                    inset.inset(borderInset, borderInset)
                }
                inset.union(coverRect)
                inset.intersect(frameRect)
                inset
            }
        } else {
            null
        }

        // For organic dialogue bubbles, compute the true visual interior box of the
        // lobe containing the source text so lettering sits dead-center in the oval
        // instead of skewed toward a narrow vertical CJK column.
        val organicBox: RectF? = if (organic) {
            computeOrganicInteriorBox(contours, coverRect, dp(2f, dpScale))
        } else {
            null
        }

        val safeBox = when {
            captionInterior != null -> {
                val pad = dp(3f, dpScale)
                val inner = RectF(captionInterior)
                if (inner.width() > pad * 4f && inner.height() > pad * 4f) inner.inset(pad, pad)
                inner
            }
            organicBox != null -> RectF(organicBox)
            else -> RectF(cluster.letteringRect.toRectF())
        }
        if (safeBox.width() < 1f) safeBox.right = safeBox.left + 1f
        if (safeBox.height() < 1f) safeBox.bottom = safeBox.top + 1f

        val contourBounds: RectF? = if (organic) {
            RectF().also { clean.computeBounds(it, true) }
        } else {
            null
        }

        fun overhangFor(sizePx: Float): Float {
            val factor = if (settings.letteringFont == LetteringFont.PATRICK_HAND || styled.boldRanges.isNotEmpty()) {
                0.10f
            } else {
                0.06f
            }
            return ceil(sizePx * factor)
        }

        fun buildLayout(
            sizePx: Float,
            widthPx: Float,
            tightMode: Boolean = false,
            shapedContours: List<CleanContour>? = null,
            centerX: Float = safeBox.centerX(),
            centerY: Float = safeBox.centerY(),
        ): StaticLayout {
            paint.textSize = sizePx
            paint.letterSpacing = if (tightMode) 0f else tracking(styled.plain, caps)
            // Use StaticLayout's exact desired-width measurer (accounts for bold spans,
            // fake-bold synthesis, kerning, and letter-spacing identically to StaticLayout!).
            val hasBold = styled.boldRanges.isNotEmpty()
            val measureFn: (String) -> Float = { segment ->
                measureSegmentExact(segment, hasBold, paint)
            }
            val broken = if (shapedContours != null && shapedContours.isNotEmpty()) {
                shapeLinesForContour(
                    styled = styled,
                    fallbackWidth = widthPx,
                    sizePx = sizePx,
                    centerX = centerX,
                    centerY = centerY,
                    contours = shapedContours,
                    wallPadPx = dp(2f, dpScale),
                    measure = measureFn,
                    charPack = charPack,
                )
            } else {
                BalloonBreak.lines(styled.plain, widthPx, measureFn, charPack)
            }
            val joined = if (broken.isEmpty()) styled.plain else broken.joinToString("\n")
            val spannable = toSpannable(joined, styled.remapToBroken(joined))
            val lead = if (tightMode) min(leading(broken.size), 0.86f) else leading(broken.size)
            // Ensure StaticLayout's column width accommodates the widest broken line cleanly
            // without unexpected 1px wraps onto trailing punctuation. For contour-shaped
            // ovals, equator lines can legitimately be wider than the pinched safeBox width
            // (and fitsInContour verifies every line's exact bounds against the oval walls).
            var maxBrokenW = widthPx
            if (broken.isNotEmpty()) {
                val shaped = shapedContours != null && shapedContours.isNotEmpty()
                for (line in broken) {
                    val wLine = measureFn(line)
                    if (wLine > maxBrokenW && (shaped || wLine <= widthPx + dp(2f, dpScale))) {
                        maxBrokenW = wLine
                    }
                }
            }
            return layout(spannable, paint, maxBrokenW, lead, textDir, includePad)
        }

        fun fitsInContour(
            trial: StaticLayout,
            cx: Float,
            cy: Float,
            activeContours: List<CleanContour>,
            tightEdge: Boolean = false,
        ): Boolean {
            val ox = cx - trial.width / 2f
            val oy = cy - trial.height / 2f
            val edgeMargin = dp(if (tightEdge) 0.5f else 1.5f, dpScale)
            for (i in 0 until trial.lineCount) {
                val lLeft = ox + trial.getLineLeft(i) - edgeMargin
                val lRight = ox + trial.getLineRight(i) + edgeMargin
                if (lRight <= lLeft) continue
                val topY = oy + trial.getLineTop(i) + 1.5f
                val midY = oy + (trial.getLineTop(i) + trial.getLineBottom(i)) / 2f
                val botY = oy + trial.getLineBottom(i) - 1.5f
                for (y in floatArrayOf(topY, midY, botY)) {
                    val span = BubbleClean.safeSpanAtY(activeContours, y, preferCenterX = cx, insetPx = if (tightEdge) 0f else 0.5f)
                        ?: return false
                    if (lLeft < span.first || lRight > span.second) return false
                }
            }
            return true
        }

        val minPrefPx = sp(settings.minFontSp, spScale)
        val maxPrefPx = sp(settings.maxFontSp, spScale)
        val absMinPx = sp(Tuning.ABSOLUTE_MIN_FONT_SP, spScale)
        val emergencyMinPx = sp(Tuning.EMERGENCY_MIN_FONT_SP, spScale)

        val baseW = safeBox.width().coerceAtLeast(1f)
        val baseH = safeBox.height().coerceAtLeast(1f)
        val cx = safeBox.centerX()
        val cy = safeBox.centerY()

        var chosenLayout: StaticLayout? = null
        var chosenBox = RectF(safeBox)
        var fitsInsideClean = organic

        // Phase 1: Binary-search [minFontSp, maxFontSp] inside the bubble's safe interior
        // (with contour-aware shaping & verification for organic bubbles).
        val phase1 = TextFitSearch.searchExact(baseW, baseH, minPrefPx, maxPrefPx) { size, width ->
            val trial = buildLayout(size, width, tightMode = false, shapedContours = contours, centerX = cx, centerY = cy)
            val contourOk = !organic || fitsInContour(trial, cx, cy, contours)
            val widthOk = organic || maxLineWidth(trial) <= width + dp(2f, dpScale)
            val breakBad = !charPack && midWordBreak(trial)
            MeasuredLine(
                heightPx = if (contourOk && widthOk) trial.height.toFloat() else Float.MAX_VALUE,
                midWordBreak = breakBad || !widthOk,
            )
        }
        if (phase1 != null) {
            chosenLayout = buildLayout(phase1.sizePx, baseW, tightMode = false, shapedContours = contours, centerX = cx, centerY = cy)
        }

        // Phase 2: Try full interior contour dimensions at [minFontSp, maxFontSp] FIRST
        // (respecting user accessibility minFontSp). Under default minFontSp, allow shrinking
        // to ABSOLUTE_MIN_FONT_SP inside a narrow bubble before punching past its borders;
        // if the user explicitly raised minFontSp (> default) for accessibility, prefer expanding.
        val userRaisedMinFont = settings.minFontSp > Tuning.MIN_FONT_SP_DEFAULT
        var phase3Overflowed = false
        if (chosenLayout == null) {
            val phase2Box = if (organic && contourBounds != null) {
                val inset = dp(2f, dpScale)
                val fullLobe = computeOrganicInteriorBox(contours, coverRect, inset, heightFraction = 0.88f)
                    ?: contourBounds
                if (fullLobe.width() >= safeBox.width() || fullLobe.height() >= safeBox.height()) fullLobe else safeBox
            } else {
                safeBox
            }
            val p2W = phase2Box.width().coerceAtLeast(1f)
            val p2H = phase2Box.height().coerceAtLeast(1f)
            val p2Cx = phase2Box.centerX()
            val p2Cy = phase2Box.centerY()
            val phase2Pref = if (organic) {
                TextFitSearch.searchExact(p2W, p2H, minPrefPx, maxPrefPx) { size, width ->
                    val trial = buildLayout(size, width, tightMode = true, shapedContours = contours, centerX = p2Cx, centerY = p2Cy)
                    val contourOk = fitsInContour(trial, p2Cx, p2Cy, contours)
                    MeasuredLine(
                        heightPx = if (contourOk) trial.height.toFloat() else Float.MAX_VALUE,
                        midWordBreak = !charPack && midWordBreak(trial),
                    )
                }
            } else {
                null
            }
            if (phase2Pref != null) {
                chosenBox = RectF(phase2Box)
                chosenLayout = buildLayout(phase2Pref.sizePx, p2W, tightMode = true, shapedContours = contours, centerX = p2Cx, centerY = p2Cy)
            } else if (organic || !userRaisedMinFont) {
                // Shrink down to emergencyMinPx inside the bubble's safe interior before
                // ever punching a white rectangle through a narrow bubble's drawn borders.
                val shrinkFloor = emergencyMinPx
                val phase2Shrink = TextFitSearch.searchExact(p2W, p2H, shrinkFloor, minPrefPx) { size, width ->
                    val trial = buildLayout(size, width, tightMode = true, shapedContours = contours, centerX = p2Cx, centerY = p2Cy)
                    val contourOk = !organic || fitsInContour(trial, p2Cx, p2Cy, contours, tightEdge = true)
                    val widthOk = organic || maxLineWidth(trial) <= width + dp(2f, dpScale)
                    MeasuredLine(
                        heightPx = if (contourOk && widthOk) trial.height.toFloat() else Float.MAX_VALUE,
                        midWordBreak = (!charPack && midWordBreak(trial)) || !widthOk,
                    )
                }
                if (phase2Shrink != null) {
                    chosenBox = RectF(phase2Box)
                    chosenLayout = buildLayout(phase2Shrink.sizePx, p2W, tightMode = true, shapedContours = contours, centerX = p2Cx, centerY = p2Cy)
                }
            }
        }

        // Phase 3: Overflow rescue — tries minPrefPx widened/taller BEFORE dropping below
        // settings.minFontSp, then shrinks to emergencyMinPx (never below) so zero text clips!
        if (chosenLayout == null) {
            phase3Overflowed = true
            val maxAvailW = (viewport.width() - dp(8f, dpScale)).coerceAtLeast(baseW)
            val maxAvailH = (viewport.height() - dp(8f, dpScale)).coerceAtLeast(baseH)
            val fit = TextFitSearch.fit(baseW, baseH, minPrefPx, maxPrefPx, absMinPx) { size, width ->
                val cappedW = width.coerceAtMost(maxAvailW)
                val trial = buildLayout(size, cappedW, tightMode = true)
                val widthOk = maxLineWidth(trial) <= cappedW + dp(2f, dpScale)
                MeasuredLine(trial.height.toFloat(), (!charPack && midWordBreak(trial)) || !widthOk)
            }
            var finalW = fit.widthPx.coerceIn(baseW, maxAvailW)
            var finalSize = fit.sizePx
            var trial = buildLayout(finalSize, finalW, tightMode = true)
            if (trial.height > maxAvailH && finalW < maxAvailW) {
                finalW = maxAvailW
                trial = buildLayout(finalSize, finalW, tightMode = true)
            }
            while (trial.height > maxAvailH && finalSize > emergencyMinPx) {
                finalSize = (finalSize * 0.9f).coerceAtLeast(emergencyMinPx)
                trial = buildLayout(finalSize, finalW, tightMode = true)
                if (finalSize <= emergencyMinPx) break
            }
            chosenLayout = trial
            val neededW = max(baseW, maxLineWidth(trial) + overhangFor(finalSize) * 2f + dp(8f, dpScale))
                .coerceAtMost(viewport.width())
            val neededH = max(baseH, trial.height.toFloat() + dp(6f, dpScale))
                .coerceAtMost(viewport.height())
            chosenBox = clampRectToBounds(
                RectF(cx - neededW / 2f, cy - neededH / 2f, cx + neededW / 2f, cy + neededH / 2f),
                viewport,
            )
            fitsInsideClean = organic && fitsInContour(trial, chosenBox.centerX(), chosenBox.centerY(), contours)
        }

        val fitted = chosenLayout
        val overhangPad = overhangFor(fitted.paint.textSize)
        val useOrganicClean = organic && fitsInsideClean

        val patch = when {
            captionInterior != null -> RectF(captionInterior)
            useOrganicClean -> RectF(cluster.patchRect.toRectF())
            // If an organic bubble had to overflow in Phase 3, build the expanded patch around
            // the text box + source cover (NOT rectangular maskFrame) so we minimize border intrusion.
            organic -> RectF(chosenBox).apply { union(coverRect) }
            else -> RectF(cluster.patchRect.toRectF())
        }
        patch.union(coverRect)
        // For crisp caption boxes that fit inside their ruled frame, keep patch strictly
        // inside `captionInterior` so the drawn black caption border stays 100% intact.
        // For non-overflowing fallback bubbles, keep patch tight to `chosenBox` (no extra
        // +5dp outward bloat that would erase thin nearby balloon outlines!).
        if (!useOrganicClean && (captionInterior == null || phase3Overflowed)) {
            patch.union(chosenBox)
            if (phase3Overflowed) {
                val padX = dp(4f, dpScale)
                val padY = dp(3f, dpScale)
                val textW = maxLineWidth(fitted) + overhangPad * 2f + padX * 2f
                val textH = fitted.height.toFloat() + padY * 2f
                val textRect = RectF(
                    chosenBox.centerX() - textW / 2f,
                    chosenBox.centerY() - textH / 2f,
                    chosenBox.centerX() + textW / 2f,
                    chosenBox.centerY() + textH / 2f,
                )
                patch.union(textRect)
            }
        }
        clampPatchToFrame(patch, frameRect)

        val actualMaxW = maxLineWidth(fitted)
        val minOriginX = frameRect.left - (fitted.width - actualMaxW) / 2f
        val maxOriginX = frameRect.right - (fitted.width + actualMaxW) / 2f
        val layoutX = (chosenBox.centerX() - fitted.width / 2f)
            .coerceIn(min(minOriginX, maxOriginX), max(minOriginX, maxOriginX))
        val layoutY = (chosenBox.centerY() - fitted.height / 2f)
            .coerceIn(frameRect.top, (frameRect.bottom - fitted.height).coerceAtLeast(frameRect.top))
        val origin = PointF(layoutX, layoutY)

        val corner = dp(
            if (isCaption) Tuning.CAPTION_CORNER_DP else Tuning.DIALOGUE_CORNER_DP,
            dpScale,
        )
        val expandedPastOrganic = organic && !useOrganicClean
        // Open text has no balloon to repaint: lift out the glyphs themselves so
        // nearby outlines and shading survive, and let the halo carry the contrast.
        val erased = if (organic || captionInterior != null) null else cluster.backgroundPatch?.let(::erasedBitmap)
        if (erased != null) {
            val source = cluster.backgroundPatch!!
            return RenderBubble(
                id = cluster.id,
                kind = cluster.kind,
                patch = source.sourceRect.toRectF(),
                patchCornerPx = corner,
                fillColor = fillColor,
                textColor = textColor,
                layout = fitted,
                layoutOrigin = origin,
                rotationDeg = 0f,
                seamless = true,
                outlineColor = 0,
                sourceTextForDebug = cluster.sourceText,
                textOutlineColor = haloFor(fillColor, textColor, source.isGradient),
                textOutlineWidthPx = dp(ERASED_HALO_DP, dpScale),
                overhangPadPx = overhangPad,
                backgroundBitmap = erased,
                clipToPatch = false,
            )
        }
        return RenderBubble(
            id = cluster.id,
            kind = cluster.kind,
            patch = patch,
            patchCornerPx = corner,
            fillColor = fillColor,
            textColor = textColor,
            layout = fitted,
            layoutOrigin = origin,
            rotationDeg = 0f,
            seamless = !isCaption,
            outlineColor = 0,
            sourceTextForDebug = cluster.sourceText,
            // Lettering too wide for its balloon hangs over the edge on a halo; the
            // balloon itself is still cleaned along its own outline, never as a block.
            cleanPath = if (organic) clean else null,
            textOutlineColor = if (expandedPastOrganic) haloFor(fillColor, textColor, textured = false) else 0,
            textOutlineWidthPx = if (expandedPastOrganic) dp(ERASED_HALO_DP, dpScale) else 0f,
            clipToClean = useOrganicClean,
            overhangPadPx = overhangPad,
        )
    }

    /** True when some clean contour covers every sampled point of [box]. */
    private fun coversSourceBox(contours: List<CleanContour>, box: RectF): Boolean {
        val xs = floatArrayOf(box.left + 2f, box.centerX(), box.right - 2f)
        val ys = floatArrayOf(box.top + 2f, box.centerY(), box.bottom - 2f)
        for (x in xs) {
            for (y in ys) {
                if (!contours.any { it.contains(x, y) }) return false
            }
        }
        return true
    }

    /**
     * Computes a centered interior rectangle from the lobe of [contours] that
     * contains [coverRect], giving oval/round/double-lobed bubbles natural
     * dead-center lettering placement instead of hugging the old CJK column.
     */
    private fun computeOrganicInteriorBox(
        contours: List<CleanContour>,
        coverRect: RectF,
        insetPx: Float,
        heightFraction: Float = 0.76f,
    ): RectF? {
        val preferX = coverRect.centerX()
        val preferY = coverRect.centerY()
        fun contourHeight(c: CleanContour): Float {
            val xy = c.xy
            var minY = Float.MAX_VALUE
            var maxY = Float.MIN_VALUE
            var i = 1
            while (i < xy.size) {
                if (xy[i] < minY) minY = xy[i]
                if (xy[i] > maxY) maxY = xy[i]
                i += 2
            }
            return maxY - minY
        }
        // Pick the tallest contour overlapping the cover center region. Cover-
        // expanded ribbons can "contain" the center while spanning only the
        // source-band height; the full lobe ribbon is the tallest one and
        // anchors the band/centre to the whole bubble.
        val target = contours.filter { it.contains(preferX, preferY) }.maxByOrNull { contourHeight(it) }
            ?: contours.maxByOrNull { contourHeight(it) }
            ?: return null

        val xy = target.xy
        var minY = Float.MAX_VALUE
        var maxY = Float.MIN_VALUE
        var i = 1
        while (i < xy.size) {
            if (xy[i] < minY) minY = xy[i]
            if (xy[i] > maxY) maxY = xy[i]
            i += 2
        }
        val h = maxY - minY
        if (h < 8f) return null

        // Multi-segment masks decompose one bubble lobe into overlapping vertical
        // ribbons (one flood segment per gap between glyph columns), each expanded
        // to the source cover box by BubbleClean. A single ribbon's span is thus
        // centered on the CJK columns, not the bubble center, which right-shifts
        // lettering (and starves its width) in narrow vertical bubbles. Merge
        // every contour whose span at [y] overlaps the target span by over half
        // its width (ribbons of one lobe); genuinely disjoint lobes (figure-8
        // pinch) stay unmerged so lobe-local placement is preserved.
        fun mergedSpanAtY(y: Float): Pair<Float, Float>? {
            // Keep the target span's width but re-center it on the union of ALL
            // contour spans at this height (segmented ribbons re-join into the
            // lobe they came from). Pure widening broke contour verification
            // for narrow bubbles; recentering fixes the right-shift without
            // changing the box width.
            val targetSpan = target.spanAtY(y) ?: return null
            var lo = Float.MAX_VALUE
            var hi = Float.MIN_VALUE
            for (c in contours) {
                val s = c.spanAtY(y) ?: continue
                if (s.first < lo) lo = s.first
                if (s.second > hi) hi = s.second
            }
            if (lo >= hi) return targetSpan
            val cxU = (lo + hi) / 2f
            val halfW = (targetSpan.second - targetSpan.first) / 2f
            return (cxU - halfW) to (cxU + halfW)
        }

        val trim = (1f - heightFraction) / 2f
        val y0 = minY + h * trim
        val y1 = maxY - h * trim
        val midY = (y0 + y1) / 2f
        val midSpan = mergedSpanAtY(midY) ?: return null
        val centerX = (midSpan.first + midSpan.second) / 2f

        // Sample spans across the body band and take the 75th-percentile width
        // (oval middle is wide, tips taper — contour shaping handles the tips).
        val widths = ArrayList<Float>(11)
        for (s in 0..10) {
            val y = y0 + (y1 - y0) * s / 10f
            val span = mergedSpanAtY(y) ?: continue
            val half = min(centerX - span.first, span.second - centerX) - insetPx
            if (half > 4f) widths.add(half * 2f)
        }
        if (widths.isEmpty()) return null
        widths.sort()
        val bodyW = widths[(widths.size * 0.65f).toInt().coerceIn(0, widths.lastIndex)]
        val boxTop = (y0 + insetPx).coerceAtMost(midY - 2f)
        val boxBot = (y1 - insetPx).coerceAtLeast(midY + 2f)
        return RectF(centerX - bodyW / 2f, boxTop, centerX + bodyW / 2f, boxBot)
    }

    /**
     * Dedicated seamless renderer for stray/free text (`BubbleKind.FREE_TEXT`):
     * panel margins, open/borderless bubbles, narrator side-notes, and text
     * directly over screentone or manga artwork.
     *
     * Completely independent of [Settings.sfxMode]:
     * - ALWAYS erases the source glyphs using the locally sampled background fill
     *   (never leaving raw CJK double-vision, never stamping an ugly black box
     *   over white art).
     * - Uses concentric soft feathered edges so the clean patch melts naturally
     *   into white margins, dark panels, or screentone artwork.
     * - Adds a subtle matching-polarity contrast halo when over textured/busy art.
     */
    private fun freeText(
        cluster: SpeechBubbleCluster,
        styled: StyledText,
        caps: Boolean,
        settings: Settings,
        dpScale: Float,
        spScale: Float,
        frameRect: RectF,
        viewport: RectF,
    ): RenderBubble {
        val bgPatch = cluster.backgroundPatch
        val fillColor = withAlpha(bgPatch?.centerColor ?: cluster.fillColor, Tuning.FILL_ALPHA)
        val textColor = ColorSampler.textColorFor(fillColor)
        val centerLum = ColorSampler.relativeLuminance(fillColor)
        val texturedBg = cluster.ringStddev >= Tuning.FREE_TEXT_UNIFORM_STDDEV_MAX ||
            (bgPatch != null && bgPatch.isGradient) ||
            centerLum in 0.08f..0.90f

        val paint = letteringPaint(settings, textColor)
        val hasBold = styled.boldRanges.isNotEmpty()
        val charPack = isCharPackTarget(settings.targetLanguage, styled.plain)
        val textDir = textDirectionFor(settings.targetLanguage, styled.plain)
        val includePad = needsIncludePad(styled.plain)

        val coverRect = cluster.coverRect.toRectF()
        val area = RectF(cluster.letteringRect.toRectF())
        area.union(coverRect)
        val padX = dp(Tuning.TAG_PAD_HORIZONTAL_DP * 0.75f, dpScale)
        val padY = dp(Tuning.TAG_PAD_VERTICAL_DP * 0.75f, dpScale)
        // Give tall narrow vertical borderless narrations (like CJK columns over screentone)
        // a comfortable, balanced horizontal reading width so adjacent narrations render at
        // consistent readable sizes instead of crushing the narrower column.
        val rawW = max(area.width(), coverRect.width())
        val rawH = max(area.height(), coverRect.height())
        val naturalW = if (rawH > rawW * 1.8f && bgPatch != null) {
            max(rawW, min(rawH * 0.42f, viewport.width() * 0.22f))
        } else {
            rawW
        }
        val baseW = naturalW.coerceAtLeast(dp(36f, dpScale)).coerceAtMost((viewport.width() - padX * 2f).coerceAtLeast(1f))
        val baseH = rawH.coerceAtLeast(dp(18f, dpScale))

        fun buildLayout(sizePx: Float, widthPx: Float, tightMode: Boolean = false): StaticLayout {
            paint.textSize = sizePx
            paint.letterSpacing = if (tightMode) 0f else tracking(styled.plain, caps)
            val measureFn: (String) -> Float = { seg -> measureSegmentExact(seg, hasBold, paint) }
            val broken = BalloonBreak.lines(styled.plain, widthPx, measureFn, charPack)
            val joined = if (broken.isEmpty()) styled.plain else broken.joinToString("\n")
            val spannable = toSpannable(joined, styled.remapToBroken(joined))
            val lead = if (tightMode) min(leading(broken.size), 0.88f) else leading(broken.size)
            var maxBrokenW = widthPx
            if (broken.isNotEmpty()) {
                for (line in broken) {
                    val wLine = measureFn(line)
                    if (wLine > maxBrokenW && wLine <= widthPx + dp(2f, dpScale)) {
                        maxBrokenW = wLine
                    }
                }
            }
            return layout(spannable, paint, maxBrokenW, lead, textDir, includePad)
        }

        val minPrefPx = sp(settings.minFontSp, spScale)
        val maxPrefPx = sp(settings.maxFontSp, spScale)
        val absMinPx = sp(Tuning.ABSOLUTE_MIN_FONT_SP, spScale)
        val emergencyMinPx = sp(Tuning.EMERGENCY_MIN_FONT_SP, spScale)
        val maxAvailW = (viewport.width() - padX * 2f).coerceAtLeast(baseW)
        val maxAvailH = (viewport.height() - padY * 2f).coerceAtLeast(baseH)

        // For tall borderless narrations, cap height to a clean vertical proportion so
        // short phrases don't balloon to giant 22sp headlines while long phrases stay balanced.
        val fitH = if (rawH > rawW * 1.8f && bgPatch != null) {
            min(baseH, baseW * 1.15f).coerceAtLeast(dp(48f, dpScale))
        } else {
            baseH
        }
        val effectiveMaxPx = if (bgPatch != null && rawH > rawW * 1.8f) {
            min(maxPrefPx, sp(15, spScale).coerceAtLeast(minPrefPx))
        } else {
            maxPrefPx
        }

        var fitted: StaticLayout? = TextFitSearch.searchExact(baseW, fitH, minPrefPx, effectiveMaxPx) { size, width ->
            val trial = buildLayout(size, width)
            val widthOk = maxLineWidth(trial) <= width + dp(2f, dpScale)
            MeasuredLine(trial.height.toFloat(), (!charPack && midWordBreak(trial)) || !widthOk)
        }?.let { buildLayout(it.sizePx, baseW) }

        if (fitted == null) {
            val fit = TextFitSearch.fit(baseW, baseH, minPrefPx, effectiveMaxPx, absMinPx) { size, width ->
                val cappedW = width.coerceAtMost(maxAvailW)
                val trial = buildLayout(size, cappedW, tightMode = true)
                val widthOk = maxLineWidth(trial) <= cappedW + dp(2f, dpScale)
                MeasuredLine(trial.height.toFloat(), (!charPack && midWordBreak(trial)) || !widthOk)
            }
            var w = fit.widthPx.coerceIn(baseW, maxAvailW)
            var sz = fit.sizePx
            var trial = buildLayout(sz, w, tightMode = true)
            if (trial.height > maxAvailH && w < maxAvailW) {
                w = maxAvailW
                trial = buildLayout(sz, w, tightMode = true)
            }
            while (trial.height > maxAvailH && sz > emergencyMinPx) {
                sz = (sz * 0.9f).coerceAtLeast(emergencyMinPx)
                trial = buildLayout(sz, w, tightMode = true)
                if (sz <= emergencyMinPx) break
            }
            fitted = trial
        }

        val overhangPad = ceil(fitted.paint.textSize * 0.12f)
        val textW = maxLineWidth(fitted) + overhangPad * 2f
        val textH = fitted.height.toFloat()

        val cx = coverRect.centerX()
        val cy = coverRect.centerY()
        val textBoxW = textW + padX * 2f
        val textBoxH = textH + padY * 2f
        val textPlate = clampRectToBounds(
            RectF(cx - textBoxW / 2f, cy - textBoxH / 2f, cx + textBoxW / 2f, cy + textBoxH / 2f),
            viewport,
        )

        val featherPx = dp(Tuning.FREE_TEXT_FEATHER_DP, dpScale)
        val bgBitmap: Bitmap?
        val patch: RectF
        val clipToPatch: Boolean
        if (bgPatch != null) {
            // Paint ONLY the tight 2D harmonic-inpainted region around the source glyphs + halo
            // so untouched gradient/screentone artwork outside the Japanese column stays 100% intact.
            patch = RectF(bgPatch.sourceRect.toRectF())
            clampPatchToFrame(patch, frameRect)
            bgBitmap = erasedBitmap(bgPatch)
                ?: buildFeatheredBackgroundBitmap(bgPatch, frameRect, featherPx = max(dp(4.5f, dpScale), 8f))
            clipToPatch = false
        } else {
            val slop = max(dp(3f, dpScale), cluster.charSizePx * 0.12f)
            val sourceCover = RectF(coverRect).apply { inset(-slop, -slop) }
            patch = RectF(textPlate).apply { union(sourceCover) }
            clampPatchToFrame(patch, frameRect)
            bgBitmap = null
            clipToPatch = true
        }

        val origin = PointF(
            textPlate.centerX() - fitted.width / 2f,
            textPlate.centerY() - fitted.height / 2f,
        )

        val haloColor = if (texturedBg || bgBitmap != null) haloFor(fillColor, textColor, texturedBg) else 0
        val haloWidth = when {
            bgBitmap != null -> dp(ERASED_HALO_DP, dpScale)
            texturedBg -> dp(Tuning.FREE_TEXT_HALO_STROKE_DP, dpScale)
            else -> 0f
        }

        return RenderBubble(
            id = cluster.id,
            kind = cluster.kind,
            patch = patch,
            patchCornerPx = dp(Tuning.TAG_CORNER_DP + 6f, dpScale),
            fillColor = fillColor,
            textColor = textColor,
            layout = fitted,
            layoutOrigin = origin,
            rotationDeg = 0f,
            seamless = true,
            outlineColor = 0,
            sourceTextForDebug = cluster.sourceText,
            cleanPath = null,
            textOutlineColor = haloColor,
            textOutlineWidthPx = haloWidth,
            softFeatherPx = if (bgBitmap != null) featherPx else featherPx,
            clipToClean = false,
            overhangPadPx = overhangPad,
            backgroundBitmap = bgBitmap,
            clipToPatch = clipToPatch,
        )
    }

    /** Glyph-shaped replacement pixels at full resolution, or null when none were computed. */
    private fun erasedBitmap(patch: BackgroundPatch): Bitmap? = patch.erased?.let { pixels ->
        Bitmap.createBitmap(pixels, patch.sourceRect.width, patch.sourceRect.height, Bitmap.Config.ARGB_8888)
    }

    /**
     * Halo behind lettering that sits directly on the page. On plain paper it
     * matches the paper, so it only shows where the text crosses a line.
     */
    private fun haloFor(fill: Int, text: Int, textured: Boolean): Int {
        if (!textured) return fill or (0xFF shl 24)
        val r = Color.red(fill)
        val g = Color.green(fill)
        val b = Color.blue(fill)
        val grey = max(r, max(g, b)) - min(r, min(g, b)) < 12
        return if (ColorSampler.relativeLuminance(text) < 0.2f) {
            if (grey) Color.WHITE else Tuning.PAPER_ARGB
        } else {
            if (grey) Color.BLACK else Tuning.INK_ARGB
        }
    }

    /**
     * Converts a compact 2D harmonic [BackgroundPatch] into a pre-feathered ARGB_8888
     * [Bitmap] whose interior is 100% opaque (zero ghost glyphs) and whose outer
     * [featherPx] rim smoothly dissolves into the surrounding gradient or screentone
     * via cubic smoothstep alpha.
     */
    private fun buildFeatheredBackgroundBitmap(
        bgPatch: BackgroundPatch,
        frameRect: RectF,
        featherPx: Float,
    ): Bitmap {
        val sr = bgPatch.sourceRect
        val srcW = sr.width.coerceAtLeast(1)
        val srcH = sr.height.coerceAtLeast(1)
        val bw = srcW.coerceIn(bgPatch.width, 96)
        val bh = srcH.coerceIn(bgPatch.height, 192)
        val out = IntArray(bw * bh)

        val gw = bgPatch.width
        val gh = bgPatch.height
        val gp = bgPatch.pixels

        // Don't feather away edges that sit directly on the image frame boundary.
        val featherL = if (sr.left <= frameRect.left + 1f) 0f else min(featherPx, srcW * 0.22f)
        val featherR = if (sr.right >= frameRect.right - 1f) 0f else min(featherPx, srcW * 0.22f)
        val featherT = if (sr.top <= frameRect.top + 1f) 0f else min(featherPx, srcH * 0.22f)
        val featherB = if (sr.bottom >= frameRect.bottom - 1f) 0f else min(featherPx, srcH * 0.22f)

        fun smoothstep(t: Float): Float {
            val c = t.coerceIn(0f, 1f)
            return c * c * (3f - 2f * c)
        }

        for (y in 0 until bh) {
            val fy = (y + 0.5f) * srcH / bh
            val aT = if (featherT > 0.5f) smoothstep(fy / featherT) else 1f
            val aB = if (featherB > 0.5f) smoothstep((srcH - fy) / featherB) else 1f
            val aY = min(aT, aB)

            val gyF = (y + 0.5f) * (gh - 1) / bh
            val gy0 = gyF.toInt().coerceIn(0, gh - 1)
            val gy1 = (gy0 + 1).coerceAtMost(gh - 1)
            val wy = gyF - gy0

            val rowOff = y * bw
            for (x in 0 until bw) {
                val fx = (x + 0.5f) * srcW / bw
                val aL = if (featherL > 0.5f) smoothstep(fx / featherL) else 1f
                val aR = if (featherR > 0.5f) smoothstep((srcW - fx) / featherR) else 1f
                val alpha = (min(aY, min(aL, aR)) * 255f).roundToInt().coerceIn(0, 255)

                val gxF = (x + 0.5f) * (gw - 1) / bw
                val gx0 = gxF.toInt().coerceIn(0, gw - 1)
                val gx1 = (gx0 + 1).coerceAtMost(gw - 1)
                val wx = gxF - gx0

                val c00 = gp[gy0 * gw + gx0]
                val c10 = gp[gy0 * gw + gx1]
                val c01 = gp[gy1 * gw + gx0]
                val c11 = gp[gy1 * gw + gx1]

                val r = bilerp((c00 shr 16) and 0xFF, (c10 shr 16) and 0xFF, (c01 shr 16) and 0xFF, (c11 shr 16) and 0xFF, wx, wy)
                val g = bilerp((c00 shr 8) and 0xFF, (c10 shr 8) and 0xFF, (c01 shr 8) and 0xFF, (c11 shr 8) and 0xFF, wx, wy)
                val b = bilerp(c00 and 0xFF, c10 and 0xFF, c01 and 0xFF, c11 and 0xFF, wx, wy)
                out[rowOff + x] = (alpha shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Bitmap.createBitmap(out, bw, bh, Bitmap.Config.ARGB_8888)
    }

    private fun bilerp(c00: Int, c10: Int, c01: Int, c11: Int, wx: Float, wy: Float): Int {
        val top = c00 + (c10 - c00) * wx
        val bot = c01 + (c11 - c01) * wx
        return (top + (bot - top) * wy).roundToInt().coerceIn(0, 255)
    }

    private fun sfx(
        cluster: SpeechBubbleCluster,
        styled: StyledText,
        settings: Settings,
        dpScale: Float,
        spScale: Float,
        frameRect: RectF,
        viewport: RectF,
    ): RenderBubble {
        val isCover = settings.sfxMode == SfxMode.COVER
        val bgLum = ColorSampler.relativeLuminance(cluster.fillColor)
        val uniformBrightArt = bgLum > 0.80f && cluster.ringStddev < 0.08f

        val fillColor: Int
        val textColor: Int
        val outlineColor: Int
        if (isCover) {
            fillColor = withAlpha(cluster.fillColor, Tuning.FILL_ALPHA)
            textColor = ColorSampler.textColorFor(fillColor)
            outlineColor = if (ColorSampler.relativeLuminance(textColor) < 0.2f) Tuning.PAPER_ARGB else Tuning.INK_ARGB
        } else {
            fillColor = 0
            if (uniformBrightArt) {
                textColor = Tuning.INK_ARGB
                outlineColor = Tuning.PAPER_ARGB
            } else {
                textColor = Tuning.PAPER_ARGB
                outlineColor = Tuning.INK_ARGB
            }
        }

        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            isSubpixelText = true
            color = textColor
            typeface = OverlayTypefaces.sfx(appContext)
        }
        val charPack = isCharPackTarget(settings.targetLanguage, styled.plain)
        val textDir = textDirectionFor(settings.targetLanguage, styled.plain)
        val includePad = needsIncludePad(styled.plain)
        val spannable = toSpannable(styled.plain, styled.boldRanges)

        val area = RectF(cluster.letteringRect.toRectF())
        val cover = cluster.coverRect.toRectF()
        val padX = dp(Tuning.TAG_PAD_HORIZONTAL_DP, dpScale)
        val padY = dp(Tuning.TAG_PAD_VERTICAL_DP, dpScale)
        val maxW = (area.width() - padX * 2f).coerceAtLeast(dp(24f, dpScale))
        val maxH = (area.height() - padY * 2f).coerceAtLeast(dp(16f, dpScale))
        val minPx = sp(Tuning.SFX_MIN_SP, spScale)
        val maxPx = sp(Tuning.SFX_MAX_SP, spScale)
        val floorPx = sp(minOf(Tuning.SFX_MIN_SP, Tuning.ABSOLUTE_MIN_FONT_SP), spScale)
        val maxAvailW = (viewport.width() - padX * 2f).coerceAtLeast(maxW)

        val fit = TextFitSearch.fit(maxW, maxH, minPx, maxPx, floorPx) { size, width ->
            paint.textSize = size
            val cappedW = width.coerceAtMost(maxAvailW)
            val trial = layout(spannable, paint, cappedW, Tuning.LINE_SPACING_MULTIPLIER, textDir, includePad)
            MeasuredLine(trial.height.toFloat(), !charPack && midWordBreak(trial))
        }
        val fittedW = fit.widthPx.coerceIn(maxW, maxAvailW)
        paint.textSize = fit.sizePx
        val fitted = layout(spannable, paint, fittedW, Tuning.LINE_SPACING_MULTIPLIER, textDir, includePad)

        val strokeWidthPx = (fit.sizePx * Tuning.SFX_OUTLINE_FONT_RATIO)
            .coerceIn(dp(Tuning.SFX_OUTLINE_MIN_DP, dpScale), dp(Tuning.SFX_OUTLINE_MAX_DP, dpScale))
        val overhangPad = ceil(fit.sizePx * 0.18f + strokeWidthPx * 0.5f)
        val lineMax = maxLineWidth(fitted)
        val tagW = (lineMax + overhangPad * 2f + padX).coerceAtMost(viewport.width())
        val tagH = (fitted.height + overhangPad + padY).coerceAtMost(viewport.height())
        val rotation = cluster.angleDeg.coerceIn(-Tuning.SFX_ANGLE_CLAMP_DEG, Tuning.SFX_ANGLE_CLAMP_DEG)

        val rad = Math.toRadians(abs(rotation).toDouble())
        val rotW = (tagW * cos(rad) + tagH * sin(rad)).toFloat()
        val rotH = (tagW * sin(rad) + tagH * cos(rad)).toFloat()
        val safeCx = cover.centerX().coerceIn(
            viewport.left + rotW / 2f,
            (viewport.right - rotW / 2f).coerceAtLeast(viewport.left + rotW / 2f),
        )
        val safeCy = cover.centerY().coerceIn(
            viewport.top + rotH / 2f,
            (viewport.bottom - rotH / 2f).coerceAtLeast(viewport.top + rotH / 2f),
        )
        val box = RectF(safeCx - tagW / 2f, safeCy - tagH / 2f, safeCx + tagW / 2f, safeCy + tagH / 2f)

        if (isCover) {
            val slop = max(dp(4f, dpScale), cluster.charSizePx * 0.30f)
            val source = RectF(cover).apply { inset(-slop, -slop) }
            box.union(source)
            clampPatchToFrame(box, frameRect)
        }

        val origin = PointF(
            box.centerX() - fitted.width / 2f,
            box.centerY() - fitted.height / 2f,
        )
        return RenderBubble(
            id = cluster.id,
            kind = cluster.kind,
            patch = box,
            patchCornerPx = dp(Tuning.TAG_CORNER_DP, dpScale),
            fillColor = fillColor,
            textColor = textColor,
            layout = fitted,
            layoutOrigin = origin,
            rotationDeg = rotation,
            seamless = isCover,
            outlineColor = 0,
            sourceTextForDebug = cluster.sourceText,
            cleanPath = null,
            textOutlineColor = outlineColor,
            textOutlineWidthPx = if (isCover) strokeWidthPx * 0.65f else strokeWidthPx,
            softFeatherPx = if (isCover) dp(4f, dpScale) else 0f,
            clipToClean = false,
            overhangPadPx = overhangPad,
        )
    }

    /**
     * Multi-pass 2D overlap & collision resolver:
     * 1. Deduplicates ONLY near-identical duplicates (>70% overlap AND equal normalized text).
     *    Never deletes distinct bubbles by substring `contains`.
     * 2. Iteratively separates colliding text bounding boxes along the minimum-displacement
     *    axis while pinning `clipToClean` bubbles inside their organic `cleanPath` and clamping
     *    to [viewport] (never under status/nav bars).
     * 3. Cleanly re-fits shifted non-organic patches around their final text bounds (never
     *    bloating from intermediate positions and never letting text stick out past corners)
     *    and trims overlapping patch borders so no neighbor outline slices through text.
     */
    private fun resolveOverlaps(
        bubbles: MutableList<RenderBubble>,
        dpScale: Float,
        frameRect: RectF,
        viewport: RectF,
    ) {
        if (bubbles.size <= 1) return

        val toRemove = mutableSetOf<Int>()
        for (i in bubbles.indices) {
            if (i in toRemove) continue
            for (j in i + 1 until bubbles.size) {
                if (j in toRemove) continue
                val a = bubbles[i]
                val b = bubbles[j]
                if (a.patch.isEmpty || b.patch.isEmpty) continue
                val overlap = overlapArea(a.patch, b.patch)
                val smaller = min(a.patch.width() * a.patch.height(), b.patch.width() * b.patch.height())
                if (smaller <= 0f) continue
                if (overlap > 0.70f * smaller) {
                    val normA = normalizeForDedup(a.layout.text.toString())
                    val normB = normalizeForDedup(b.layout.text.toString())
                    if (normA.isNotEmpty() && normA == normB) {
                        toRemove.add(j)
                    }
                }
            }
        }
        if (toRemove.isNotEmpty()) {
            val survivors = bubbles.filterIndexed { index, _ -> index !in toRemove }
            bubbles.clear()
            bubbles.addAll(survivors)
        }

        val minGap = dp(Tuning.COLLISION_MIN_GAP_DP, dpScale)
        val shiftedFlags = BooleanArray(bubbles.size)
        repeat(6) {
            var movedAny = false
            for (i in bubbles.indices) {
                for (j in i + 1 until bubbles.size) {
                    val a = bubbles[i]
                    val b = bubbles[j]
                    // Never shift organic clipToClean bubbles outside their cleanPath.
                    if (a.clipToClean && b.clipToClean) continue
                    val boxA = textBounds(a)
                    val boxB = textBounds(b)
                    val overlapX = min(boxA.right, boxB.right) - max(boxA.left, boxB.left) + minGap
                    val overlapY = min(boxA.bottom, boxB.bottom) - max(boxA.top, boxB.top) + minGap
                    if (overlapX <= 0f || overlapY <= 0f) continue

                    movedAny = true
                    if (overlapY <= overlapX) {
                        val aAbove = boxA.centerY() <= boxB.centerY()
                        when {
                            a.clipToClean -> {
                                if (shiftBubbleText(b, 0f, if (aAbove) overlapY else -overlapY, viewport)) shiftedFlags[j] = true
                            }
                            b.clipToClean -> {
                                if (shiftBubbleText(a, 0f, if (aAbove) -overlapY else overlapY, viewport)) shiftedFlags[i] = true
                            }
                            else -> {
                                val half = overlapY / 2f
                                if (shiftBubbleText(a, 0f, if (aAbove) -half else half, viewport)) shiftedFlags[i] = true
                                if (shiftBubbleText(b, 0f, if (aAbove) half else -half, viewport)) shiftedFlags[j] = true
                            }
                        }
                    } else {
                        val aLeft = boxA.centerX() <= boxB.centerX()
                        when {
                            a.clipToClean -> {
                                if (shiftBubbleText(b, if (aLeft) overlapX else -overlapX, 0f, viewport)) shiftedFlags[j] = true
                            }
                            b.clipToClean -> {
                                if (shiftBubbleText(a, if (aLeft) -overlapX else overlapX, 0f, viewport)) shiftedFlags[i] = true
                            }
                            else -> {
                                val half = overlapX / 2f
                                if (shiftBubbleText(a, if (aLeft) -half else half, 0f, viewport)) shiftedFlags[i] = true
                                if (shiftBubbleText(b, if (aLeft) half else -half, 0f, viewport)) shiftedFlags[j] = true
                            }
                        }
                    }
                }
            }
            if (!movedAny) return@repeat
        }

        // Re-fit patches of shifted non-organic bubbles cleanly around their final text bounds
        // (no bloated intermediate union, generous padding so text never crosses rounded corners).
        val padX = dp(7f, dpScale)
        val padY = dp(4f, dpScale)
        for (i in bubbles.indices) {
            val b = bubbles[i]
            if (!shiftedFlags[i] || b.clipToClean || b.backgroundBitmap != null || b.fillColor == 0) continue
            val tb = textBounds(b)
            b.patch.set(tb.left - padX, tb.top - padY, tb.right + padX, tb.bottom + padY)
            clampPatchToFrame(b.patch, frameRect)
        }

        // Trim overlapping non-organic patches along the midpoint between separated text boxes
        // so a neighbor's border line NEVER slices through another bubble's glyphs.
        val borderGap = dp(1f, dpScale)
        for (i in bubbles.indices) {
            for (j in i + 1 until bubbles.size) {
                val a = bubbles[i]
                val b = bubbles[j]
                if (a.clipToClean || b.clipToClean || a.backgroundBitmap != null || b.backgroundBitmap != null) continue
                if (a.fillColor == 0 || b.fillColor == 0) continue
                if (overlapArea(a.patch, b.patch) <= 0f) continue
                val tbA = textBounds(a)
                val tbB = textBounds(b)
                val dx = abs(tbA.centerX() - tbB.centerX())
                val dy = abs(tbA.centerY() - tbB.centerY())
                if (dy >= dx) {
                    val topB = if (tbA.centerY() <= tbB.centerY()) a else b
                    val botB = if (tbA.centerY() <= tbB.centerY()) b else a
                    val tbTop = textBounds(topB)
                    val tbBot = textBounds(botB)
                    if (tbTop.bottom <= tbBot.top) {
                        val splitY = (tbTop.bottom + tbBot.top) / 2f
                        topB.patch.bottom = min(topB.patch.bottom, (splitY - borderGap).coerceAtLeast(tbTop.bottom + 1f))
                        botB.patch.top = max(botB.patch.top, (splitY + borderGap).coerceAtMost(tbBot.top - 1f))
                    }
                } else {
                    val leftB = if (tbA.centerX() <= tbB.centerX()) a else b
                    val rightB = if (tbA.centerX() <= tbB.centerX()) b else a
                    val tbLeft = textBounds(leftB)
                    val tbRight = textBounds(rightB)
                    if (tbLeft.right <= tbRight.left) {
                        val splitX = (tbLeft.right + tbRight.left) / 2f
                        leftB.patch.right = min(leftB.patch.right, (splitX - borderGap).coerceAtLeast(tbLeft.right + 1f))
                        rightB.patch.left = max(rightB.patch.left, (splitX + borderGap).coerceAtMost(tbRight.left - 1f))
                    }
                }
            }
        }

        // Only draw seam outlines on overlapping opaque patches when neither patch's border
        // crosses the other bubble's text bounding box.
        for (i in bubbles.indices) {
            for (j in i + 1 until bubbles.size) {
                val a = bubbles[i]
                val b = bubbles[j]
                if (a.fillColor == 0 || b.fillColor == 0) continue
                if (a.backgroundBitmap != null || b.backgroundBitmap != null) continue
                if (a.patch.isEmpty || b.patch.isEmpty) continue
                val overlap = overlapArea(a.patch, b.patch)
                val smaller = min(a.patch.width() * a.patch.height(), b.patch.width() * b.patch.height())
                if (smaller <= 0f || overlap <= Tuning.OVERLAP_OUTLINE_FRACTION * smaller) continue
                val tbA = textBounds(a)
                val tbB = textBounds(b)
                if (overlapArea(a.patch, tbB) <= 0f && overlapArea(b.patch, tbA) <= 0f) {
                    a.outlineColor = outlineFor(a.fillColor)
                    b.outlineColor = outlineFor(b.fillColor)
                }
            }
        }
    }

    private fun shiftBubbleText(bubble: RenderBubble, dx: Float, dy: Float, bounds: RectF): Boolean {
        if (bubble.clipToClean) return false
        val current = textBounds(bubble)
        var clampedDx = dx
        var clampedDy = dy
        if (current.left + clampedDx < bounds.left) clampedDx = bounds.left - current.left
        if (current.right + clampedDx > bounds.right) clampedDx = bounds.right - current.right
        if (current.top + clampedDy < bounds.top) clampedDy = bounds.top - current.top
        if (current.bottom + clampedDy > bounds.bottom) clampedDy = bounds.bottom - current.bottom
        if (abs(clampedDx) < 0.1f && abs(clampedDy) < 0.1f) return false

        bubble.layoutOrigin.offset(clampedDx, clampedDy)
        return true
    }

    private fun textBounds(bubble: RenderBubble): RectF {
        val layout = bubble.layout
        var minL = Float.MAX_VALUE
        var maxR = Float.MIN_VALUE
        for (i in 0 until layout.lineCount) {
            val l = layout.getLineLeft(i)
            val r = layout.getLineRight(i)
            if (l < minL) minL = l
            if (r > maxR) maxR = r
        }
        if (minL >= maxR) {
            minL = 0f
            maxR = layout.width.toFloat()
        }
        val pad = bubble.overhangPadPx
        val rect = RectF(
            bubble.layoutOrigin.x + minL - pad,
            bubble.layoutOrigin.y - pad * 0.25f,
            bubble.layoutOrigin.x + maxR + pad,
            bubble.layoutOrigin.y + layout.height + pad * 0.25f,
        )
        if (bubble.rotationDeg != 0f) {
            val rad = Math.toRadians(abs(bubble.rotationDeg).toDouble())
            val w = rect.width()
            val h = rect.height()
            val rw = (w * cos(rad) + h * sin(rad)).toFloat()
            val rh = (w * sin(rad) + h * cos(rad)).toFloat()
            val cx = rect.centerX()
            val cy = rect.centerY()
            return RectF(cx - rw / 2f, cy - rh / 2f, cx + rw / 2f, cy + rh / 2f)
        }
        return rect
    }

    /**
     * Shapes text lines to follow the actual horizontal widths of an organic
     * speech balloon contour (narrower top/bottom lines inside ovals & diamonds).
     */
    private fun shapeLinesForContour(
        styled: StyledText,
        fallbackWidth: Float,
        sizePx: Float,
        centerX: Float,
        centerY: Float,
        contours: List<CleanContour>,
        wallPadPx: Float,
        measure: (String) -> Float,
        charPack: Boolean,
    ): List<String> {
        val initial = BalloonBreak.lines(styled.plain, fallbackWidth, measure, charPack)
        if (initial.size <= 1) return initial
        val estLineH = sizePx * leading(initial.size) * 1.15f
        val totalH = estLineH * initial.size
        val startY = centerY - totalH / 2f
        val widths = FloatArray(initial.size) { lineIdx ->
            val yTop = startY + lineIdx * estLineH + 1f
            val yMid = startY + (lineIdx + 0.5f) * estLineH
            val yBot = startY + (lineIdx + 1f) * estLineH - 1f
            var allowed = fallbackWidth
            for (y in floatArrayOf(yTop, yMid, yBot)) {
                val span = BubbleClean.safeSpanAtY(contours, y, preferCenterX = centerX, insetPx = wallPadPx)
                if (span != null) {
                    val half = min(centerX - span.first, span.second - centerX)
                    if (half > 0f) {
                        allowed = min(allowed, half * 2f)
                    }
                }
            }
            allowed.coerceAtLeast(sizePx)
        }
        val needsShaping = widths.any { it < fallbackWidth * 0.94f }
        if (!needsShaping) return initial
        return BalloonBreak.linesForWidths(
            styled.plain,
            { idx -> widths[idx.coerceIn(0, widths.lastIndex)] },
            measure,
            charPack,
        )
    }

    /**
     * Exact width measurement using Android's [Layout.getDesiredWidth] so
     * [BalloonBreak] agrees with [StaticLayout] on kerning, letter-spacing,
     * and bold span / fake-bold synthesis.
     */
    private fun measureSegmentExact(
        segment: String,
        hasBold: Boolean,
        paint: TextPaint,
    ): Float {
        if (segment.isEmpty()) return 0f
        if (!hasBold) return Layout.getDesiredWidth(segment, paint)
        val sb = SpannableStringBuilder(segment)
        sb.setSpan(StyleSpan(Typeface.BOLD), 0, segment.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        return max(Layout.getDesiredWidth(segment, paint), Layout.getDesiredWidth(sb, paint))
    }

    private fun toSpannable(text: String, boldRanges: List<IntRange>): CharSequence {
        if (boldRanges.isEmpty()) return text
        val builder = SpannableStringBuilder(text)
        for (range in boldRanges) {
            val start = range.first.coerceIn(0, text.length)
            val end = (range.last + 1).coerceIn(start, text.length)
            if (end > start) {
                builder.setSpan(StyleSpan(Typeface.BOLD), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return builder
    }

    private fun letteringPaint(settings: Settings, color: Int): TextPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true
        this.color = color
        typeface = OverlayTypefaces.of(appContext, settings.letteringFont)
        letterSpacing = if (settings.classicCaps && settings.targetLanguage.equals("en", ignoreCase = true)) {
            Tuning.LETTER_SPACING_CAPS
        } else {
            0f
        }
    }

    internal fun layout(
        text: CharSequence,
        paint: TextPaint,
        widthPx: Float,
        spacing: Float = Tuning.LINE_SPACING_MULTIPLIER,
        textDir: TextDirectionHeuristic = TextDirectionHeuristics.FIRSTSTRONG_LTR,
        includePad: Boolean = false,
    ): StaticLayout {
        val width = ceil(widthPx).toInt().coerceAtLeast(1)
        // Snapshot-copy the paint: StaticLayout freezes line tops at build time
        // but draws glyphs at the paint's CURRENT textSize, so a later trial
        // mutating this shared builder paint would compress line advance and
        // overlap consecutive lines. The copy makes every built layout immune.
        return StaticLayout.Builder.obtain(text, 0, text.length, TextPaint(paint), width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setTextDirection(textDir)
            .setIncludePad(includePad)
            .setLineSpacing(0f, spacing)
            .setBreakStrategy(LineBreaker.BREAK_STRATEGY_SIMPLE)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .build()
    }

    private fun maxLineWidth(layout: StaticLayout): Float {
        var maxW = 0f
        for (i in 0 until layout.lineCount) {
            maxW = max(maxW, layout.getLineWidth(i))
        }
        return maxW
    }

    private fun clampRectToBounds(rect: RectF, bounds: RectF): RectF {
        val w = rect.width().coerceAtMost(bounds.width())
        val h = rect.height().coerceAtMost(bounds.height())
        val left = rect.left.coerceIn(bounds.left, (bounds.right - w).coerceAtLeast(bounds.left))
        val top = rect.top.coerceIn(bounds.top, (bounds.bottom - h).coerceAtLeast(bounds.top))
        return RectF(left, top, left + w, top + h)
    }

    private fun clampPatchToFrame(patch: RectF, frame: RectF) {
        patch.left = patch.left.coerceIn(frame.left, frame.right)
        patch.top = patch.top.coerceIn(frame.top, frame.bottom)
        patch.right = patch.right.coerceIn(patch.left, frame.right)
        patch.bottom = patch.bottom.coerceIn(patch.top, frame.bottom)
    }

    private fun pathOf(contours: List<CleanContour>): Path {
        val path = Path()
        for (contour in contours) {
            val xy = contour.xy
            if (xy.size < 6) continue
            path.moveTo(xy[0], xy[1])
            var index = 2
            while (index + 1 < xy.size) {
                path.lineTo(xy[index], xy[index + 1])
                index += 2
            }
            path.close()
        }
        return path
    }

    /** Open tracking on a short shout, a little air on caps, almost none on a paragraph. */
    private fun tracking(text: String, caps: Boolean): Float {
        val letters = text.count { !it.isWhitespace() }
        val shouty = text.any { it == '!' || it == '?' } || caps
        return when {
            letters in 1..10 && shouty -> Tuning.LETTER_SPACING_SHOUT
            caps -> Tuning.LETTER_SPACING_CAPS
            else -> Tuning.LETTER_SPACING_DIALOGUE
        }
    }

    private fun leading(lineCount: Int): Float = when {
        lineCount >= 5 -> Tuning.BALLOON_LEADING_TIGHT
        lineCount >= 3 -> Tuning.BALLOON_LEADING_STACKED
        else -> Tuning.BALLOON_LEADING_OPEN
    }

    private fun midWordBreak(fitted: StaticLayout): Boolean {
        val text = fitted.text
        if (fitted.lineCount <= 1) return false
        for (line in 0 until fitted.lineCount - 1) {
            val end = fitted.getLineEnd(line)
            if (end <= 0 || end >= text.length) continue
            val before = text[end - 1]
            val after = text[end]
            if (before == '-' || before == '—' || before == '–' || before == '/' || before == '\n') continue
            // Reject BOTH mid-word letter/digit splits AND orphaned trailing punctuation
            // (e.g. "IMPOSSIBLE\n!" or "COMING\n!").
            if (before.isLetterOrDigit() && (after.isLetterOrDigit() || after in TRAILING_PUNCT)) return true
            if (before in OPENING_PUNCT && after.isLetterOrDigit()) return true
        }
        return false
    }

    private fun isCharPackTarget(tag: String, text: String): Boolean {
        val base = tag.substringBefore('-').lowercase(Locale.ENGLISH)
        return base in CHAR_PACK_LANGS || BalloonBreak.isSpacelessScript(text)
    }

    private fun textDirectionFor(tag: String, text: String): TextDirectionHeuristic {
        val base = tag.substringBefore('-').lowercase(Locale.ENGLISH)
        if (base in RTL_LANGS) return TextDirectionHeuristics.RTL
        for (c in text) {
            val dir = Character.getDirectionality(c)
            if (dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
                dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
            ) {
                return TextDirectionHeuristics.FIRSTSTRONG_RTL
            }
            if (dir == Character.DIRECTIONALITY_LEFT_TO_RIGHT) {
                return TextDirectionHeuristics.FIRSTSTRONG_LTR
            }
        }
        return TextDirectionHeuristics.FIRSTSTRONG_LTR
    }

    /** True when text contains combining marks, tall diacritics, or complex scripts needing font pad. */
    private fun needsIncludePad(text: String): Boolean {
        for (c in text) {
            val code = c.code
            if (code >= 0x00C0) {
                val type = Character.getType(c)
                if (type == Character.NON_SPACING_MARK.toInt() ||
                    type == Character.COMBINING_SPACING_MARK.toInt() ||
                    code in 0x00C0..0x024F ||
                    code in 0x0590..0x06FF ||
                    code in 0x0900..0x0E7F ||
                    code in 0x1E00..0x1EFF
                ) {
                    return true
                }
            }
        }
        return false
    }

    private fun normalizeForDedup(text: String): String =
        text.lowercase(Locale.ROOT).replace(DEDUP_STRIP_REGEX, "").trim()

    private fun overlapArea(a: RectF, b: RectF): Float {
        val width = min(a.right, b.right) - max(a.left, b.left)
        val height = min(a.bottom, b.bottom) - max(a.top, b.top)
        if (width <= 0f || height <= 0f) return 0f
        return width * height
    }

    private fun outlineFor(fill: Int): Int {
        val toward = if (ColorSampler.relativeLuminance(fill) > 0.18f) Color.BLACK else Color.WHITE
        return blend(fill, toward, Tuning.OVERLAP_OUTLINE_CONTRAST)
    }

    private fun blend(from: Int, to: Int, amount: Float): Int {
        fun channel(shift: Int): Int {
            val start = (from shr shift) and 0xFF
            val end = (to shr shift) and 0xFF
            return (start + (end - start) * amount).roundToInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    private fun dp(value: Float, dpScale: Float): Float = value * dpScale

    private fun sp(value: Int, spScale: Float): Float = value.toFloat() * spScale

    private fun IntRect.toRectF(): RectF = RectF(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())

    companion object {
        private const val ERASED_HALO_DP = 2.6f
        private val CHAR_PACK_LANGS = setOf("ja", "zh", "th", "lo", "km", "my")
        private val RTL_LANGS = setOf("ar", "he", "iw", "fa", "ur")
        private val DEDUP_STRIP_REGEX = Regex("[\\s\\p{P}]+")
        private val TRAILING_PUNCT = setOf('!', '?', '.', ',', ':', ';', '\'', '"', '”', '’', ')', ']', '…')
        private val OPENING_PUNCT = setOf('(', '[', '"', '“', '‘', '¡', '¿')

        /**
         * Resolution-independent density for off-screen book baking so a manga
         * page produces identical typography regardless of which phone baked it.
         */
        fun bookDensity(frameW: Int, frameH: Int): Float {
            val shortSide = min(frameW, frameH).coerceAtLeast(1).toFloat()
            return (shortSide / Tuning.BOOK_REFERENCE_SHORT_DP).coerceIn(1.25f, 4.5f)
        }
    }
}
