package app.serifu.core.vision

import app.serifu.core.geometry.IntRect
import app.serifu.core.image.RowSpans
import app.serifu.core.model.BubbleKind

data class SpeechBubbleCluster(
    val id: Int,
    val kind: BubbleKind,
    val sourceText: String,
    val orientation: Orientation,
    val unionRect: IntRect,
    val patchRect: IntRect,
    val letteringRect: IntRect,
    val bubbleMask: RowSpans? = null,
    val fillColor: Int,
    val textColor: Int,
    val charSizePx: Float,
    val angleDeg: Float,
    val members: List<OcrLine>,
    /** Local background luma standard deviation (0–1) around the text union. */
    val ringStddev: Float = 0f,
    /** Full source glyph coverage box (includes attached dropped furigana). */
    val coverRect: IntRect = unionRect,
    /** 2D harmonic-reconstructed background patch for borderless / FREE_TEXT over gradients or tone. */
    val backgroundPatch: BackgroundPatch? = null,
)
