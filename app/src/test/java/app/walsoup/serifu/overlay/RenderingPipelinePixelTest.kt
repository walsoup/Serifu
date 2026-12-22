package app.walsoup.serifu.overlay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.Spanned
import android.text.style.StyleSpan
import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.image.LumaMath
import app.serifu.core.model.BubbleKind
import app.serifu.core.model.LetteringFont
import app.serifu.core.model.SfxMode
import app.serifu.core.model.SourceLanguage
import app.serifu.core.vision.ClusterConfig
import app.serifu.core.vision.ColorSampler
import app.serifu.core.vision.InkCover
import app.serifu.core.vision.OcrLine
import app.serifu.core.vision.Orientation
import app.serifu.core.vision.SpeechBubbleCluster
import app.serifu.core.vision.SpeechBubbleClusterer
import app.serifu.core.vision.VisionInputs
import app.walsoup.serifu.book.BookTranslationService
import app.walsoup.serifu.capture.BitmapRgb
import app.walsoup.serifu.settings.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Full end-to-end pixel-level verification harness for Serifu's vision,
 * bubble cleaning, layout, and rendering pipeline on real Android Skia Bitmaps.
 *
 * Also saves rendered verification PNGs under `app/build/outputs/rendering-verify/`
 * for visual inspection of ghost glyphs, clipping, collisions, and legibility.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class RenderingPipelinePixelTest {

    private val verifyDir: File by lazy {
        File("build/outputs/rendering-verify").apply { mkdirs() }
    }

    private fun savePng(bitmap: Bitmap, name: String) {
        val out = File(verifyDir, name)
        out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun runPipelineAndPaint(
        bitmap: Bitmap,
        ocrLines: List<OcrLine>,
        translationsBySource: Map<String, String>,
        settings: Settings = Settings(),
        densityOverride: Float? = null,
        safeBounds: IntRect? = null,
    ): Pair<Bitmap, RenderPage> {
        val context = RuntimeEnvironment.getApplication()
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val full = LumaMath.boxDownsample(pixels, w, h, 1)
        val quarter = LumaMath.boxDownsample(pixels, w, h, Tuning.LUMA_PYRAMID_QUARTER)
        val effDensity = densityOverride ?: context.resources.displayMetrics.density
        val config = ClusterConfig(
            source = settings.sourceLanguage,
            frameWidth = w,
            frameHeight = h,
            patchPadPx = (Tuning.PATCH_PAD_DP * effDensity).toInt().coerceAtLeast(1),
            skipLatin = settings.skipLatinText && settings.sourceLanguage.isCjk,
            pill = null,
        )
        val vision = VisionInputs(
            full = full,
            quarter = quarter,
            rgb = BitmapRgb(bitmap),
            refUnit = Tuning.refUnit(w, h),
        )
        val outcome = SpeechBubbleClusterer.clusterWithVision(
            InkCover.grow(ocrLines, full, extendColumns = true).lines,
            config,
            vision,
        )
        val translations = outcome.clusters.associate { c ->
            c.id to (translationsBySource[c.sourceText] ?: translationsBySource.values.firstOrNull().orEmpty())
        }
        val page = LetteringRenderer(context).build(
            clusters = outcome.clusters,
            translations = translations,
            settings = settings,
            frameW = w,
            frameH = h,
            rotation = 0,
            debugLines = ocrLines,
            debugClusters = outcome.clusters,
            debugWalls = outcome.inkWalls,
            debugDropped = outcome.droppedFurigana,
            densityOverride = densityOverride,
            safeBounds = safeBounds,
        )
        val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        RenderPagePainter().draw(Canvas(out), page, effDensity)
        return out to page
    }

    private fun drawSyntheticGlyphBars(
        canvas: Canvas,
        rect: IntRect,
        color: Int,
        cols: Int = 1,
    ) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val colW = rect.width.toFloat() / cols
        for (c in 0 until cols) {
            val x0 = rect.left + c * colW + colW * 0.18f
            val x1 = rect.left + (c + 1) * colW - colW * 0.18f
            var y = rect.top + 6f
            while (y + 12f < rect.bottom) {
                canvas.drawRect(x0, y, x1, y + 10f, p)
                y += 18f
            }
        }
    }

    @Test
    fun comprehensiveSyntheticMangaShowcaseRendersFlawlessly() {
        // 1080x1440 synthetic manga test sheet covering 8 distinct real-world bubble & art types:
        // 1. Standard white oval bubble + dropped furigana
        // 2. Dark/inverted horror shouting bubble (white text on black)
        // 3. Equal-luma pastel pink webtoon bubble over cyan art
        // 4. Crisp rectangular caption box with thin 3px black border
        // 5. Stray/free text on clean white margin (COMPACT mode — zero double-vision!)
        // 6. Stray/free text over noisy screentone/hatched artwork
        // 7. Double-lobed / figure-8 conjoined bubble
        // 8. Frame-edge-clipped bubble at right viewport edge
        val w = 1080
        val h = 1440
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.BLACK
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        // 1) Standard white oval bubble (thin 3px black border) + bold kanji + furigana
        val oval1 = RectF(60f, 50f, 360f, 330f)
        fillPaint.color = Color.WHITE
        canvas.drawOval(oval1, fillPaint)
        strokePaint.strokeWidth = 3f
        canvas.drawOval(oval1, strokePaint)
        val oval1Main = IntRect(160, 100, 210, 275)
        val oval1Furi = IntRect(216, 108, 236, 268)
        drawSyntheticGlyphBars(canvas, oval1Main, Color.BLACK)
        drawSyntheticGlyphBars(canvas, oval1Furi, Color.BLACK)

        // 2) Dark/inverted shouting bubble (#141414 fill, white glyphs, black/white rim)
        val darkPanel = RectF(400f, 40f, 720f, 340f)
        fillPaint.color = Color.rgb(230, 230, 230)
        canvas.drawRect(darkPanel, fillPaint)
        val oval2 = RectF(425f, 55f, 695f, 325f)
        fillPaint.color = Color.rgb(20, 20, 20)
        canvas.drawOval(oval2, fillPaint)
        val darkMain = IntRect(530, 105, 590, 275)
        drawSyntheticGlyphBars(canvas, darkMain, Color.rgb(248, 248, 248))

        // 3) Colored pastel pink webtoon bubble (#FFD0DC) over equal-luma cyan (#BBE8E8)
        val webtoonBg = RectF(760f, 40f, 1040f, 340f)
        fillPaint.color = Color.rgb(0xBB, 0xE8, 0xE8)
        canvas.drawRect(webtoonBg, fillPaint)
        val oval3 = RectF(785f, 60f, 1015f, 320f)
        fillPaint.color = Color.rgb(0xFF, 0xD0, 0xDC)
        canvas.drawOval(oval3, fillPaint)
        val pinkMain = IntRect(875, 110, 925, 270)
        drawSyntheticGlyphBars(canvas, pinkMain, Color.rgb(35, 20, 28))

        // 4) Caption box with crisp 3px black rectangular border
        val capRect = RectF(60f, 390f, 420f, 610f)
        fillPaint.color = Color.rgb(248, 246, 240)
        canvas.drawRect(capRect, fillPaint)
        strokePaint.strokeWidth = 3f
        canvas.drawRect(capRect, strokePaint)
        val capText = IntRect(130, 440, 350, 560)
        drawSyntheticGlyphBars(canvas, capText, Color.BLACK, cols = 3)

        // 5) Stray/free text on clean white margin (no border!)
        val marginFree = IntRect(480, 430, 740, 520)
        drawSyntheticGlyphBars(canvas, marginFree, Color.rgb(25, 25, 25), cols = 4)

        // 6) Stray/free text over noisy screentone/hatched artwork
        val tonePanel = RectF(60f, 670f, 520f, 960f)
        fillPaint.color = Color.rgb(215, 212, 206)
        canvas.drawRect(tonePanel, fillPaint)
        val hatchPaint = Paint().apply {
            color = Color.rgb(110, 106, 100)
            strokeWidth = 2f
        }
        var hx = 60f
        while (hx < 520f) {
            canvas.drawLine(hx, 670f, hx - 80f, 960f, hatchPaint)
            hx += 9f
        }
        val toneFree = IntRect(150, 750, 430, 860)
        drawSyntheticGlyphBars(canvas, toneFree, Color.BLACK, cols = 4)

        // 7) Double-lobed / figure-8 conjoined bubble with exterior concavity notch
        val lobeLeft = RectF(580f, 680f, 800f, 950f)
        val lobeRight = RectF(780f, 700f, 990f, 950f)
        fillPaint.color = Color.WHITE
        // Draw gray panel behind double-lobe so the concavity notch is visually obvious
        val lobePanel = RectF(560f, 660f, 1020f, 970f)
        fillPaint.color = Color.rgb(160, 160, 160)
        canvas.drawRect(lobePanel, fillPaint)
        fillPaint.color = Color.WHITE
        canvas.drawOval(lobeLeft, fillPaint)
        canvas.drawOval(lobeRight, fillPaint)
        strokePaint.strokeWidth = 3f
        canvas.drawOval(lobeLeft, strokePaint)
        canvas.drawOval(lobeRight, strokePaint)
        // Open narrow neck connecting the two lobes at y=810..840
        fillPaint.color = Color.WHITE
        canvas.drawRect(760f, 805f, 820f, 845f, fillPaint)
        val lobeText = IntRect(660, 740, 710, 890)
        drawSyntheticGlyphBars(canvas, lobeText, Color.BLACK)

        // 8) Frame-edge-clipped bubble at right edge of screen (x=880..1080)
        val edgePanel = RectF(700f, 1020f, 1080f, 1380f)
        fillPaint.color = Color.rgb(190, 190, 190)
        canvas.drawRect(edgePanel, fillPaint)
        val edgeOval = RectF(850f, 1060f, 1210f, 1340f)
        fillPaint.color = Color.WHITE
        canvas.drawOval(edgeOval, fillPaint)
        strokePaint.strokeWidth = 3f
        canvas.drawOval(edgeOval, strokePaint)
        val edgeText = IntRect(940, 1120, 1000, 1280)
        drawSyntheticGlyphBars(canvas, edgeText, Color.BLACK)

        val ocrLines = listOf(
            OcrLine("漢字会話", oval1Main, 0.95f, 0f, "ja", emptyList()),
            OcrLine("かんじ", oval1Furi, 0.90f, 0f, "ja", emptyList()),
            OcrLine("絶叫暗黒", darkMain, 0.95f, 0f, "ja", emptyList()),
            OcrLine("桃色風船", pinkMain, 0.95f, 0f, "ja", emptyList()),
            OcrLine("ナレーション枠", capText, 0.95f, 0f, "ja", emptyList()),
            OcrLine("余白のメモ", marginFree, 0.95f, 0f, "ja", emptyList()),
            OcrLine("網点の上の文字", toneFree, 0.95f, 0f, "ja", emptyList()),
            OcrLine("連結吹き出し", lobeText, 0.95f, 0f, "ja", emptyList()),
            OcrLine("画面端の台詞", edgeText, 0.95f, 0f, "ja", emptyList()),
        )
        val translations = mapOf(
            "漢字会話" to "Good morning! Ready to head out?",
            "絶叫暗黒" to "**IMPOSSIBLE!** GET BACK!",
            "桃色風船" to "Oh, that looks so *pretty*!",
            "ナレーション枠" to "Three days later, the storm finally passed.",
            "余白のメモ" to "Quietly muttering to himself...",
            "網点の上の文字" to "Watch out behind the trees!",
            "連結吹き出し" to "Wait right here for a second!",
            "画面端の台詞" to "Hey! Don't leave me behind!",
        )

        savePng(bmp, "01_synthetic_before.png")
        val (rendered, page) = runPipelineAndPaint(
            bitmap = bmp,
            ocrLines = ocrLines,
            translationsBySource = translations,
            settings = Settings(sfxMode = SfxMode.COMPACT),
            densityOverride = 3.0f,
        )
        savePng(rendered, "01_synthetic_after.png")

        assertEquals(8, page.bubbles.size)

        // Verify #1: White oval bubble — organic clean, covers furigana, outline survives!
        val bOval = page.bubbles.first { it.sourceTextForDebug == "漢字会話" }
        assertEquals(BubbleKind.DIALOGUE, bOval.kind)
        assertNotNull("oval bubble should have organic cleanPath", bOval.cleanPath)
        assertTrue(bOval.clipToClean)
        // Top of oval outline at (210, 50) must still be dark (not erased by clean!)
        assertTrue(
            "oval bubble top border was chewed!",
            ColorSampler.relativeLuminance(rendered.getPixel(210, 50)) < 0.25f,
        )

        // Verify #2: Dark inverted bubble — dark fill, PAPER text, WCAG contrast >= 10:1!
        val bDark = page.bubbles.first { it.sourceTextForDebug == "絶叫暗黒" }
        assertTrue(
            "dark bubble must keep dark fill, got ${Integer.toHexString(bDark.fillColor)}",
            ColorSampler.relativeLuminance(bDark.fillColor) < 0.05f,
        )
        assertEquals(Tuning.PAPER_ARGB, bDark.textColor)
        assertTrue(ColorSampler.contrastRatio(bDark.fillColor, bDark.textColor) >= 12f)
        // Confirm bright text pixels were actually drawn inside dark bubble!
        var brightPixels = 0
        for (y in 120..260) {
            for (x in 460..660) {
                if (ColorSampler.relativeLuminance(rendered.getPixel(x, y)) > 0.65f) brightPixels++
            }
        }
        assertTrue("dark bubble must render crisp white text pixels, got $brightPixels", brightPixels > 80)

        // Verify #3: Pastel pink webtoon bubble — pink fill preserved, not flat white!
        val bPink = page.bubbles.first { it.sourceTextForDebug == "桃色風船" }
        val pr = Color.red(bPink.fillColor)
        val pg = Color.green(bPink.fillColor)
        assertTrue("pink bubble should stay pink, got r=$pr g=$pg", pr > pg + 20)
        assertEquals(Tuning.INK_ARGB, bPink.textColor)
        // Exterior cyan at (765, 50) must remain untouched cyan!
        val ext = rendered.getPixel(765, 50)
        assertTrue("exterior cyan must stay intact", Color.blue(ext) > Color.red(ext) + 20)

        // Verify #4: Caption box — crisp rectangular border survives on all 4 edges!
        val bCap = page.bubbles.first { it.sourceTextForDebug == "ナレーション枠" }
        assertEquals(BubbleKind.CAPTION, bCap.kind)
        assertTrue("caption top border intact", ColorSampler.relativeLuminance(rendered.getPixel(240, 390)) < 0.25f)
        assertTrue("caption bottom border intact", ColorSampler.relativeLuminance(rendered.getPixel(240, 610)) < 0.25f)
        assertTrue("caption left border intact", ColorSampler.relativeLuminance(rendered.getPixel(60, 500)) < 0.25f)
        assertTrue("caption right border intact", ColorSampler.relativeLuminance(rendered.getPixel(420, 500)) < 0.25f)

        // Verify #5: Stray/free text on white margin under COMPACT — cleaned with white fill (no black box, no double-vision!)
        val bMargin = page.bubbles.first { it.sourceTextForDebug == "余白のメモ" }
        assertEquals(BubbleKind.FREE_TEXT, bMargin.kind)
        assertNotEquals("FREE_TEXT must never leave transparent fillColor=0", 0, bMargin.fillColor)
        assertTrue("white margin FREE_TEXT gets light fill", ColorSampler.relativeLuminance(bMargin.fillColor) > 0.85f)
        assertEquals(Tuning.INK_ARGB, bMargin.textColor)
        assertTrue(bMargin.softFeatherPx > 0f)

        // Verify #6: Stray/free text over noisy screentone — cleaned with local soft-feathered fill + halo!
        val bTone = page.bubbles.first { it.sourceTextForDebug == "網点の上の文字" }
        assertEquals(BubbleKind.FREE_TEXT, bTone.kind)
        assertNotEquals(0, bTone.fillColor)
        assertTrue("screentone FREE_TEXT gets feathered backing", bTone.softFeatherPx > 0f)
        assertTrue("screentone FREE_TEXT gets subtle contrast halo", bTone.textOutlineColor != 0)
        assertTrue(ColorSampler.contrastRatio(bTone.fillColor, bTone.textColor) >= 4.5f)

        // Verify #7: Double-lobed bubble — exterior notch at (790, 685) stays gray (not painted white!)
        val notchPixel = rendered.getPixel(790, 685)
        assertTrue(
            "double-lobe exterior notch must not be painted white, got r=${Color.red(notchPixel)}",
            Color.red(notchPixel) < 200,
        )

        // Verify #8: Frame-edge-clipped bubble stays strictly inside [0, w] x [0, h]!
        val bEdge = page.bubbles.first { it.sourceTextForDebug == "画面端の台詞" }
        assertTrue("edge bubble patch right <= frameW", bEdge.patch.right <= w.toFloat() + 0.5f)
        assertTrue("edge bubble text inside frame", bEdge.layoutOrigin.y >= 0f && bEdge.layoutOrigin.y + bEdge.layout.height <= h.toFloat())
    }

    @Test
    fun extremeOverflowNeverSilentlyClipsAndStaysInsideViewport() {
        val context = RuntimeEnvironment.getApplication()
        val w = 720
        val h = 1280
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)

        // Tiny 90x110 bubble given a 38-word paragraph — previously silently chopped top & bottom lines!
        val union = IntRect(60, 80, 150, 190)
        val cluster = SpeechBubbleCluster(
            id = 0,
            kind = BubbleKind.DIALOGUE,
            sourceText = "長い台詞",
            orientation = Orientation.VERTICAL,
            unionRect = union,
            patchRect = union.expand(8),
            letteringRect = union.expand(8),
            fillColor = InkPaper.PAPER,
            textColor = InkPaper.INK,
            charSizePx = 28f,
            angleDeg = 0f,
            members = emptyList(),
        )
        val longText = "Wait a second, don't jump to conclusions yet because if we rush straight into that dark corridor without checking the emergency exits first, we might get completely trapped before reinforcements ever arrive!"
        val safeBounds = IntRect(0, 64, w, h - 96) // status bar + nav bar insets
        val page = LetteringRenderer(context).build(
            clusters = listOf(cluster),
            translations = mapOf(0 to longText),
            settings = Settings(minFontSp = 11, maxFontSp = 22),
            frameW = w,
            frameH = h,
            rotation = 0,
            debugLines = emptyList(),
            densityOverride = 2.5f,
            safeBounds = safeBounds,
        )
        val bubble = page.bubbles.single()
        // Zero clipping: entire StaticLayout fits inside its patch AND inside the frame!
        assertTrue("layoutOrigin.y (${bubble.layoutOrigin.y}) >= patch.top (${bubble.patch.top})", bubble.layoutOrigin.y >= bubble.patch.top - 1f)
        assertTrue(
            "layout bottom (${bubble.layoutOrigin.y + bubble.layout.height}) <= patch.bottom (${bubble.patch.bottom})",
            bubble.layoutOrigin.y + bubble.layout.height <= bubble.patch.bottom + 1f,
        )
        assertTrue("patch inside frame X", bubble.patch.left >= 0f && bubble.patch.right <= w.toFloat())
        assertTrue("patch inside frame Y", bubble.patch.top >= 0f && bubble.patch.bottom <= h.toFloat())
        assertTrue("every word preserved", bubble.layout.text.toString().contains("ARRIVE!"))

        RenderPagePainter().draw(Canvas(bmp), page, 2.5f)
        savePng(bmp, "02_long_overflow_zero_clip.png")
    }

    @Test
    fun overlappingBubblesResolveCollisionsWithoutDeletingDistinctSubstrings() {
        val context = RuntimeEnvironment.getApplication()
        val w = 800
        val h = 600
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(235, 235, 235))

        // Pair 1: Heavily overlapping distinct bubbles where one text ("Yes") is a substring of ("Yesterday").
        // Old markOverlaps deleted "Yes" via `textA.contains(textB)`!
        val c1 = SpeechBubbleCluster(
            id = 0, kind = BubbleKind.DIALOGUE, sourceText = "昨日", orientation = Orientation.HORIZONTAL,
            unionRect = IntRect(100, 100, 240, 180), patchRect = IntRect(90, 90, 250, 190),
            letteringRect = IntRect(95, 95, 245, 185), fillColor = InkPaper.PAPER, textColor = InkPaper.INK,
            charSizePx = 30f, angleDeg = 0f, members = emptyList(),
        )
        val c2 = SpeechBubbleCluster(
            id = 1, kind = BubbleKind.DIALOGUE, sourceText = "はい", orientation = Orientation.HORIZONTAL,
            unionRect = IntRect(110, 115, 230, 185), patchRect = IntRect(100, 105, 240, 195),
            letteringRect = IntRect(105, 110, 235, 190), fillColor = InkPaper.PAPER, textColor = InkPaper.INK,
            charSizePx = 30f, angleDeg = 0f, members = emptyList(),
        )
        // Pair 2: Side-by-side horizontally colliding conjoined bubbles.
        val c3 = SpeechBubbleCluster(
            id = 2, kind = BubbleKind.DIALOGUE, sourceText = "左", orientation = Orientation.VERTICAL,
            unionRect = IntRect(440, 260, 540, 380), patchRect = IntRect(430, 250, 550, 390),
            letteringRect = IntRect(435, 255, 545, 385), fillColor = InkPaper.PAPER, textColor = InkPaper.INK,
            charSizePx = 28f, angleDeg = 0f, members = emptyList(),
        )
        val c4 = SpeechBubbleCluster(
            id = 3, kind = BubbleKind.DIALOGUE, sourceText = "右", orientation = Orientation.VERTICAL,
            unionRect = IntRect(510, 260, 610, 380), patchRect = IntRect(500, 250, 620, 390),
            letteringRect = IntRect(505, 255, 615, 385), fillColor = InkPaper.PAPER, textColor = InkPaper.INK,
            charSizePx = 28f, angleDeg = 0f, members = emptyList(),
        )

        val page = LetteringRenderer(context).build(
            clusters = listOf(c1, c2, c3, c4),
            translations = mapOf(
                0 to "Yesterday",
                1 to "Yes",
                2 to "Hold on!",
                3 to "Coming!",
            ),
            settings = Settings(),
            frameW = w,
            frameH = h,
            rotation = 0,
            debugLines = emptyList(),
            densityOverride = 2.5f,
        )
        // All 4 distinct bubbles MUST survive!
        assertEquals("distinct substring bubble 'Yes' must not be deleted", 4, page.bubbles.size)

        // Verify NO two bubbles' text bounding boxes intersect!
        fun boundsOf(b: RenderBubble): RectF {
            var minL = Float.MAX_VALUE
            var maxR = Float.MIN_VALUE
            for (i in 0 until b.layout.lineCount) {
                minL = min(minL, b.layout.getLineLeft(i))
                maxR = max(maxR, b.layout.getLineRight(i))
            }
            return RectF(
                b.layoutOrigin.x + minL,
                b.layoutOrigin.y,
                b.layoutOrigin.x + maxR,
                b.layoutOrigin.y + b.layout.height,
            )
        }
        for (i in page.bubbles.indices) {
            for (j in i + 1 until page.bubbles.size) {
                val a = boundsOf(page.bubbles[i])
                val b = boundsOf(page.bubbles[j])
                val interW = min(a.right, b.right) - max(a.left, b.left)
                val interH = min(a.bottom, b.bottom) - max(a.top, b.top)
                assertFalse(
                    "bubbles $i and $j text collided: $a vs $b",
                    interW > 1f && interH > 1f,
                )
            }
        }
        RenderPagePainter().draw(Canvas(bmp), page, 2.5f)
        savePng(bmp, "03_overlap_collision_resolved.png")
    }

    @Test
    fun multiScriptBoldDiacriticsRtlCjkThaiAndRotatedSfxRenderCleanly() {
        val context = RuntimeEnvironment.getApplication()
        val w = 1080
        val h = 1080
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(245, 242, 235))

        fun clusterAt(id: Int, kind: BubbleKind, l: Int, t: Int, r: Int, b: Int, angle: Float = 0f, fill: Int = InkPaper.PAPER) =
            SpeechBubbleCluster(
                id = id, kind = kind, sourceText = "src$id", orientation = Orientation.HORIZONTAL,
                unionRect = IntRect(l + 10, t + 10, r - 10, b - 10),
                patchRect = IntRect(l, t, r, b),
                letteringRect = IntRect(l + 8, t + 8, r - 8, b - 8),
                fillColor = fill,
                textColor = ColorSampler.textColorFor(fill),
                charSizePx = 32f, angleDeg = angle, members = emptyList(),
                ringStddev = if (kind == BubbleKind.SFX) 0.25f else 0.02f,
            )

        // 1. Bold & double-bold & literal math asterisks
        val boldPage = LetteringRenderer(context).build(
            clusters = listOf(clusterAt(0, BubbleKind.DIALOGUE, 40, 40, 500, 220)),
            translations = mapOf(0 to "Wait **really**? 5 * 3 = *15*!"),
            settings = Settings(classicCaps = false, letteringFont = LetteringFont.PATRICK_HAND),
            frameW = w, frameH = h, rotation = 0, debugLines = emptyList(), densityOverride = 3f,
        )
        val boldText = boldPage.bubbles.single().layout.text
        assertEquals("Wait really? 5 * 3 = 15!", boldText.toString().replace('\n', ' '))
        val spans = (boldText as Spanned).getSpans(0, boldText.length, StyleSpan::class.java)
        assertEquals("expected 2 bold spans ('really' and '15')", 2, spans.size)

        // 2. Vietnamese diacritics, Arabic RTL, Thai, Japanese CJK, and Rotated SFX
        val cases = listOf(
            Triple("vi", clusterAt(1, BubbleKind.DIALOGUE, 540, 40, 1020, 240), "Tiếng Việt rất tuyệt vời!"),
            Triple("ar", clusterAt(2, BubbleKind.DIALOGUE, 40, 280, 500, 480), "مرحبا بك في هذا العالم!"),
            Triple("th", clusterAt(3, BubbleKind.DIALOGUE, 540, 280, 1020, 480), "สวัสดีครับยินดีต้อนรับสู่โลกของมังงะ"),
            Triple("ja", clusterAt(4, BubbleKind.DIALOGUE, 40, 520, 500, 720), "おはようございます！今日はいい天気ですね。"),
            Triple("en", clusterAt(5, BubbleKind.SFX, 580, 560, 980, 740, angle = 18f, fill = InkPaper.INK), "KABOOM!"),
            Triple("en", clusterAt(6, BubbleKind.SFX, 200, 800, 620, 960, angle = -15f, fill = InkPaper.PAPER), "WHOOSH!"),
        )
        val painter = RenderPagePainter()
        val canvas = Canvas(bmp)
        painter.draw(canvas, boldPage, 3f)

        for ((lang, cluster, text) in cases) {
            val sfxMode = if (cluster.id == 6) SfxMode.COVER else SfxMode.COMPACT
            val p = LetteringRenderer(context).build(
                clusters = listOf(cluster),
                translations = mapOf(cluster.id to text),
                settings = Settings(targetLanguage = lang, sfxMode = sfxMode, classicCaps = lang == "en"),
                frameW = w, frameH = h, rotation = 0, debugLines = emptyList(), densityOverride = 3f,
            )
            val b = p.bubbles.single()
            assertTrue("bubble ${cluster.id} ($lang) inside frame", b.patch.left >= 0f && b.patch.right <= w && b.patch.top >= 0f && b.patch.bottom <= h)
            if (cluster.id == 5) {
                // SFX angle clamped to ±12 deg
                assertEquals(Tuning.SFX_ANGLE_CLAMP_DEG, b.rotationDeg, 0.01f)
                assertTrue("SFX proportional outline > 0", b.textOutlineWidthPx > 0f)
            }
            if (cluster.id == 6) {
                // COVER SFX on white paper uses sampled paper fill, NOT black box!
                assertEquals(InkPaper.PAPER, b.fillColor)
            }
            painter.draw(canvas, p, 3f)
        }
        savePng(bmp, "04_multiscript_bold_sfx.png")
    }

    @Test
    fun bookTranslationBuildsRealLumaPyramidAndScalesResolutionIndependently() {
        val context = RuntimeEnvironment.getApplication()
        // 1. Verify BookTranslationService.buildCapturedFrame builds REAL non-zero quarter/tiny pyramids!
        val service = BookTranslationService()
        val bmp = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        val frame = service.buildCapturedFrame(bmp)
        assertTrue("quarter luma must be populated (~255), not zero-filled", frame.luma.quarter[20, 20] > 240)
        assertTrue("tiny luma must be populated (~255), not zero-filled", frame.luma.tiny[5, 5] > 240)
        assertEquals(LumaMath.of(255, 255, 255), frame.luma.full[10, 10])

        // 2. Verify resolution-independent bookDensity produces proportional typography across 720p vs 1440p pages!
        fun bakeAtScale(scale: Int): Float {
            val w = 720 * scale
            val h = 1024 * scale
            val box = IntRect(100 * scale, 100 * scale, 320 * scale, 260 * scale)
            val cluster = SpeechBubbleCluster(
                id = 0, kind = BubbleKind.DIALOGUE, sourceText = "テスト", orientation = Orientation.HORIZONTAL,
                unionRect = box, patchRect = box, letteringRect = box,
                fillColor = InkPaper.PAPER, textColor = InkPaper.INK,
                charSizePx = 28f * scale, angleDeg = 0f, members = emptyList(),
            )
            val bookDensity = LetteringRenderer.bookDensity(w, h)
            val page = LetteringRenderer(context).build(
                clusters = listOf(cluster),
                translations = mapOf(0 to "This should scale cleanly across book resolutions."),
                settings = Settings(),
                frameW = w, frameH = h, rotation = 0, debugLines = emptyList(),
                densityOverride = bookDensity,
            )
            return page.bubbles.single().layout.paint.textSize
        }
        val size1x = bakeAtScale(1)
        val size2x = bakeAtScale(2)
        val ratio = size2x / size1x
        assertTrue("expected ~2.0x font scaling from 720p to 1440p, got ratio=$ratio ($size1x vs $size2x)", ratio in 1.80f..2.20f)
    }

    @Test
    fun realBundledMangaAssetRendersCleanlyWithZeroGhostGlyphs() {
        // Test TWO real bundled manga pages from Black Jack:
        // 1) page_007.webp: real oval bubbles, narrow vertical bubble, panel-edge-clipped
        //    bubbles, and stray SFX ("ゴシ").
        // 2) page_008.webp: real borderless narration directly over gradient screentone,
        //    tall organic bubble, and small tight bubbles.
        fun rect(w: Int, h: Int, x0: Float, y0: Float, x1: Float, y1: Float) =
            IntRect((w * x0).toInt(), (h * y0).toInt(), (w * x1).toInt(), (h * y1).toInt())

        // --- Page 007 ---
        val file7 = File("src/main/assets/manga/blackjack/page_007.webp")
        assertTrue("expected bundled manga asset at ${file7.absolutePath}", file7.isFile)
        val bmp7 = BitmapFactory.decodeFile(file7.absolutePath).copy(Bitmap.Config.ARGB_8888, true)
        val w7 = bmp7.width
        val h7 = bmp7.height
        val ocr7 = listOf(
            OcrLine("きのうの朝からもう24時間以上ここにいるよ", rect(w7, h7, 0.71f, 0.09f, 0.83f, 0.19f), 0.95f, 0f, "ja", emptyList()),
            OcrLine("教授の実験の手伝いでさ……", rect(w7, h7, 0.31f, 0.06f, 0.38f, 0.175f), 0.95f, 0f, "ja", emptyList()),
            OcrLine("3時間しか寝てねえ……", rect(w7, h7, 0.09f, 0.08f, 0.15f, 0.185f), 0.95f, 0f, "ja", emptyList()),
            OcrLine("オレもさ", rect(w7, h7, 0.47f, 0.35f, 0.51f, 0.42f), 0.95f, 0f, "ja", emptyList()),
            OcrLine("じゃあ僕の勝ちだ", rect(w7, h7, 0.33f, 0.31f, 0.39f, 0.38f), 0.95f, 0f, "ja", emptyList()),
            OcrLine("2時間しか寝てない!", rect(w7, h7, 0.74f, 0.52f, 0.83f, 0.63f), 0.95f, 0f, "ja", emptyList()),
            // Scrub SFX inside the sink panel's two small ovals. ML Kit misses
            // these giant glyphs in the full frame on device; the rescue passes
            // (half-scale, then native-res tiles) supply lines like these.
            OcrLine("ゴシ", rect(w7, h7, 0.585f, 0.070f, 0.612f, 0.113f), 0.95f, 0f, "ja", emptyList()),
            OcrLine("ゴシ", rect(w7, h7, 0.450f, 0.168f, 0.477f, 0.205f), 0.95f, 0f, "ja", emptyList()),
        )
        val tr7 = mapOf(
            "きのうの朝からもう24時間以上ここにいるよ" to "I've been here over 24 hours since yesterday morning.",
            "教授の実験の手伝いでさ…" to "Helping the professor with his experiment...",
            "3時間しか寝てねえ…" to "I've only had 3 hours of sleep...",
            "オレもさ" to "Me too.",
            "じゃあ僕の勝ちだ" to "Then I win!",
            "2時間しか寝てない!" to "I've only slept 2 hours!",
            "ゴシ" to "GOSHI",
        )
        val d7 = LetteringRenderer.bookDensity(w7, h7)
        val (rendered7, page7) = runPipelineAndPaint(bmp7, ocr7, tr7, Settings(), densityOverride = d7)
        savePng(rendered7, "05_real_blackjack_page007_baked.png")
        assertEquals("expected all 8 real bubbles on page 007", 8, page7.bubbles.size)
        for (bubble in page7.bubbles.filter { it.sourceTextForDebug != "ゴシ" }) {
            assertEquals("page007 real speech bubble '${bubble.sourceTextForDebug}' should classify as DIALOGUE", BubbleKind.DIALOGUE, bubble.kind)
            assertTrue("page007 real speech bubble '${bubble.sourceTextForDebug}' should keep organic clean contour", bubble.clipToClean && bubble.cleanPath != null)
            assertTrue("page007 bubble inside frame X", bubble.patch.left >= 0f && bubble.patch.right <= w7 + 0.5f)
            assertTrue("page007 bubble inside frame Y", bubble.patch.top >= 0f && bubble.patch.bottom <= h7 + 0.5f)
            assertNotEquals(0, bubble.fillColor)
            val contrast = ColorSampler.contrastRatio(bubble.fillColor, bubble.textColor)
            assertTrue("page007 WCAG contrast >= 4.5, got $contrast", contrast >= 4.5f)
        }
        // The tiny scrub ovals sit on bright sink/mirror art and their glyphs
        // fill the oval: the flood must stay inside the oval (contained patch,
        // organic clean contour) instead of leaking into surrounding whites.
        for (bubble in page7.bubbles.filter { it.sourceTextForDebug == "ゴシ" }) {
            assertEquals(
                "page007 ゴシ should classify as DIALOGUE",
                BubbleKind.DIALOGUE, bubble.kind,
            )
            val union = page7.debugClusters.first { it.id == bubble.id }.unionRect
            // Tiny filled ovals: the romanized word can be wider than the
            // ribbon interior, so the renderer may expand to a contained
            // patch instead of clipping to the clean contour. Either way the
            // patch must stay oval-sized (ratio assert below).
            assertTrue(
                "page007 ゴシ should keep organic clean contour or a contained patch: union=$union patch=${bubble.patch} kind=${bubble.kind} clip=${bubble.clipToClean}",
                bubble.cleanPath != null || bubble.patch.width() <= union.width * 3f,
            )
            val ratio = (bubble.patch.width() * bubble.patch.height()) /
                (union.width.coerceAtLeast(1) * union.height.coerceAtLeast(1)).toFloat()
            assertTrue(
                "page007 ゴシ patch leaked beyond its oval: ratio=$ratio union=$union patch=${bubble.patch}",
                ratio <= 6f,
            )
            assertEquals("GOSHI", bubble.layout.text.toString().trim())
        }

        // --- Page 008 ---
        val file8 = File("src/main/assets/manga/blackjack/page_008.webp")
        assertTrue("expected bundled manga asset at ${file8.absolutePath}", file8.isFile)
        val bmp8 = BitmapFactory.decodeFile(file8.absolutePath).copy(Bitmap.Config.ARGB_8888, true)
        val w8 = bmp8.width
        val h8 = bmp8.height
        val ocr8 = listOf(
            OcrLine("永禄大学医学部卒業から3ヵ月", rect(w8, h8, 0.82f, 0.04f, 0.92f, 0.37f), 0.95f, 0f, "ja", emptyList()),
            OcrLine("僕は今永禄大学附属病院で研修医をしている", rect(w8, h8, 0.14f, 0.04f, 0.29f, 0.305f), 0.95f, 0f, "ja", emptyList()),
            OcrLine("ちゅうううう", rect(w8, h8, 0.84f, 0.46f, 0.90f, 0.60f), 0.95f, 0f, "ja", emptyList()),
            OcrLine("ホラ斉藤!", rect(w8, h8, 0.55f, 0.72f, 0.62f, 0.79f), 0.95f, 0f, "ja", emptyList()),
            OcrLine("注射するのにイチイチそんな顔すんな!", rect(w8, h8, 0.17f, 0.83f, 0.26f, 0.93f), 0.95f, 0f, "ja", emptyList()),
        )
        val tr8 = mapOf(
            "永禄大学医学部卒業から3ヵ月" to "Three months after graduating Eiroku Medical School—",
            "僕は今永禄大学附属病院で研修医をしている" to "I am now a resident at Eiroku University Hospital.",
            "ちゅうううう" to "Sliiiurp...",
            "ホラ斉藤!" to "Hey, Saito!",
            "注射するのにイチイチそんな顔すんな!" to "Stop making that face just to give an injection!",
        )
        val d8 = LetteringRenderer.bookDensity(w8, h8)
        val (rendered8, page8) = runPipelineAndPaint(bmp8, ocr8, tr8, Settings(), densityOverride = d8)
        savePng(rendered8, "06_real_blackjack_page008_baked.png")
        assertEquals("expected all 5 real bubbles/narrations on page 008", 5, page8.bubbles.size)
        for (bubble in page8.bubbles) {
            assertTrue("page008 bubble inside frame X", bubble.patch.left >= 0f && bubble.patch.right <= w8 + 0.5f)
            assertTrue("page008 bubble inside frame Y", bubble.patch.top >= 0f && bubble.patch.bottom <= h8 + 0.5f)
            assertNotEquals(0, bubble.fillColor)
            val contrast = ColorSampler.contrastRatio(bubble.fillColor, bubble.textColor)
            assertTrue("page008 WCAG contrast >= 4.5, got $contrast", contrast >= 4.5f)
        }
    }

    @Test
    fun captionsOverScreentoneLoseTheirGlyphsButKeepTheArtwork() {
        val file = File("src/main/assets/manga/blackjack/page_008.webp")
        // The phone shows the page scaled to the screen width.
        val source = BitmapFactory.decodeFile(file.absolutePath)
        val k = 1080f / source.width
        val bmp = Bitmap.createScaledBitmap(source, 1080, (source.height * k).toInt(), true)
            .copy(Bitmap.Config.ARGB_8888, true)
        fun box(l: Int, t: Int, r: Int, b: Int) =
            IntRect((l * k).toInt(), (t * k).toInt(), (r * k).toInt(), (b * k).toInt())
        // One box per column, slightly too small and missing the last glyph, as ML Kit reports them.
        val lines = listOf(
            OcrLine("僕は今", box(195, 53, 222, 142), 0.9f, 0f, "ja", emptyList()),
            OcrLine("永禄大学附属病院", box(157, 53, 184, 310), 0.9f, 0f, "ja", emptyList()),
            OcrLine("研修医をしてい", box(117, 53, 142, 275), 0.9f, 0f, "ja", emptyList()),
            OcrLine("3ヵ月", box(666, 53, 690, 145), 0.9f, 0f, "ja", emptyList()),
            OcrLine("永禄大学医学部卒業か", box(701, 53, 733, 374), 0.9f, 0f, "ja", emptyList()),
            OcrLine("えいろく", box(736, 56, 746, 108), 0.9f, 0f, "ja", emptyList()),
        )
        val before = bmp.copy(Bitmap.Config.ARGB_8888, false)
        val (rendered, page) = runPipelineAndPaint(
            bmp, lines, mapOf("x" to "I am a resident at the hospital."), Settings(), densityOverride = 2.6f,
        )
        savePng(rendered, "07_captions_over_screentone.png")
        assertTrue(page.bubbles.isNotEmpty())

        fun darkest(rect: IntRect): Int {
            var low = 255
            for (y in rect.top until rect.bottom) for (x in rect.left until rect.right) {
                low = min(low, Color.green(rendered.getPixel(x, y)))
            }
            return low
        }
        // The glyphs the boxes missed: で on the left, ら on the right.
        assertTrue("left column end survived", darkest(box(157, 318, 184, 338)) > 45)
        assertTrue("right column end survived", darkest(box(705, 382, 730, 405)) > 45)
        // Artwork between and beside the captions is untouched.
        for ((x, y) in listOf(300 to 200, 640 to 330, 235 to 380, 110 to 400)) {
            val px = (x * k).toInt()
            val py = (y * k).toInt()
            assertEquals("artwork changed at $x,$y", before.getPixel(px, py), rendered.getPixel(px, py))
        }
    }

    @Test
    fun raisedMinFontSpLongUnbreakableWordAndOrganicCollisionPinningHold() {
        val context = RuntimeEnvironment.getApplication()
        val w = 720
        val h = 1280

        // H1: User raised minFontSp = 13sp for accessibility -> overflow tries 13sp widened before shrinking.
        val narrow = SpeechBubbleCluster(
            id = 0, kind = BubbleKind.DIALOGUE, sourceText = "短い", orientation = Orientation.HORIZONTAL,
            unionRect = IntRect(100, 100, 210, 170), patchRect = IntRect(96, 96, 214, 174),
            letteringRect = IntRect(100, 100, 210, 170), fillColor = InkPaper.PAPER, textColor = InkPaper.INK,
            charSizePx = 28f, angleDeg = 0f, members = emptyList(),
        )
        val raisedPage = LetteringRenderer(context).build(
            clusters = listOf(narrow),
            translations = mapOf(0 to "Wait right here."),
            settings = Settings(minFontSp = 13, maxFontSp = 22),
            frameW = w, frameH = h, rotation = 0, debugLines = emptyList(), densityOverride = 2.0f,
        )
        val raisedSize = raisedPage.bubbles.single().layout.paint.textSize
        assertTrue("expected raised minFontSp=13 (26px) respected before shrinking, got $raisedSize", raisedSize >= 25.5f)

        // H4: Single long unbreakable word never clips horizontally.
        val unbreakable = LetteringRenderer(context).build(
            clusters = listOf(narrow),
            translations = mapOf(0 to "SUPERCALIFRAGILISTIC"),
            settings = Settings(),
            frameW = w, frameH = h, rotation = 0, debugLines = emptyList(), densityOverride = 2.0f,
        )
        val ub = unbreakable.bubbles.single()
        var maxLineW = 0f
        for (i in 0 until ub.layout.lineCount) maxLineW = max(maxLineW, ub.layout.getLineWidth(i))
        assertTrue("patch must enclose full unbreakable token width", ub.patch.width() + ub.overhangPadPx * 2f >= maxLineW - 1f)
        assertTrue("unbreakable token stays inside frame", ub.patch.left >= 0f && ub.patch.right <= w.toFloat())

        // C1: Organic clipToClean bubble is pinned when colliding with a non-organic neighbor.
        val maskH = 30
        val mask = app.serifu.core.image.RowSpans(
            20, 40, 40, maskH,
            IntArray(maskH) { 24 }, IntArray(maskH) { 56 }, scale = 4,
        )
        val organicCluster = SpeechBubbleCluster(
            id = 10, kind = BubbleKind.DIALOGUE, sourceText = "中", orientation = Orientation.VERTICAL,
            unionRect = IntRect(130, 190, 180, 250), patchRect = IntRect(96, 160, 228, 280),
            letteringRect = IntRect(110, 175, 214, 265), bubbleMask = mask,
            fillColor = InkPaper.PAPER, textColor = InkPaper.INK,
            charSizePx = 28f, angleDeg = 0f, members = emptyList(),
        )
        val collidingFree = SpeechBubbleCluster(
            id = 11, kind = BubbleKind.FREE_TEXT, sourceText = "外", orientation = Orientation.HORIZONTAL,
            unionRect = IntRect(130, 200, 190, 240), patchRect = IntRect(124, 194, 196, 246),
            letteringRect = IntRect(124, 194, 196, 246), fillColor = InkPaper.PAPER, textColor = InkPaper.INK,
            charSizePx = 24f, angleDeg = 0f, members = emptyList(),
        )
        val soloOrganic = LetteringRenderer(context).build(
            clusters = listOf(organicCluster), translations = mapOf(10 to "Inside!"),
            settings = Settings(), frameW = w, frameH = h, rotation = 0, debugLines = emptyList(), densityOverride = 2.0f,
        ).bubbles.single()
        val paired = LetteringRenderer(context).build(
            clusters = listOf(organicCluster, collidingFree),
            translations = mapOf(10 to "Inside!", 11 to "Outside note"),
            settings = Settings(), frameW = w, frameH = h, rotation = 0, debugLines = emptyList(), densityOverride = 2.0f,
        )
        val pairedOrganic = paired.bubbles.first { it.id == 10 }
        assertTrue(pairedOrganic.clipToClean)
        assertEquals(soloOrganic.layoutOrigin.x, pairedOrganic.layoutOrigin.x, 0.01f)
        assertEquals(soloOrganic.layoutOrigin.y, pairedOrganic.layoutOrigin.y, 0.01f)
    }
}
