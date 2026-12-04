package app.walsoup.serifu.overlay

import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.text.StaticLayout
import app.serifu.core.geometry.IntRect
import app.serifu.core.model.BubbleKind
import app.serifu.core.vision.OcrLine
import app.serifu.core.vision.SpeechBubbleCluster

class RenderBubble(
    val id: Int,
    val kind: BubbleKind,
    val patch: RectF,
    val patchCornerPx: Float,
    val fillColor: Int,
    val textColor: Int,
    val layout: StaticLayout,
    val layoutOrigin: PointF,
    val rotationDeg: Float,
    val seamless: Boolean,
    var outlineColor: Int,
    val sourceTextForDebug: String,
    val cleanPath: Path? = null,
    /** Contrasting outline/halo colour around glyphs (SFX and textured FREE_TEXT); 0 = none. */
    val textOutlineColor: Int = 0,
    /** Stroke width in frame pixels for [textOutlineColor]. */
    val textOutlineWidthPx: Float = 0f,
    /** Concentric feathered fade width in frame pixels outside [patch] for seamless art integration. */
    val softFeatherPx: Float = 0f,
    /** When true and [cleanPath] is non-null, clip text to [cleanPath] rather than rectangular [patch]. */
    val clipToClean: Boolean = false,
    /** Extra clip tolerance in frame pixels so italic/handwritten/diacritic overhangs are never sliced. */
    val overhangPadPx: Float = 0f,
    /** Pre-feathered 2D harmonic background bitmap for borderless FREE_TEXT over gradients/screentone. */
    val backgroundBitmap: Bitmap? = null,
    /** When false (gradient-inpainted FREE_TEXT), text may extend cleanly past the tight glyph-cover patch. */
    val clipToPatch: Boolean = true,
)

class RenderPage(
    val bubbles: List<RenderBubble>,
    val frameW: Int,
    val frameH: Int,
    val rotation: Int,
    val sourceLines: List<String>,
    val debugLines: List<OcrLine>,
    val debugClusters: List<SpeechBubbleCluster> = emptyList(),
    val debugWalls: List<Pair<IntRect, IntRect>> = emptyList(),
    val debugDropped: List<OcrLine> = emptyList(),
    /** Effective density baked into this page (0 = fall back to canvas density). */
    val density: Float = 0f,
)
