package app.serifu.core.vision

import app.serifu.core.Tuning
import app.serifu.core.geometry.IntRect
import app.serifu.core.image.LumaImage
import app.serifu.core.image.RowSpans
import app.serifu.core.model.BubbleKind
import kotlin.math.sqrt

/**
 * Bubble classification (plan.md 10.8): enclosed dialogue, rectangular
 * caption boxes, sound effects on the art, and free text.
 */
object BubbleClassifier {
    fun classify(
        mask: RowSpans?,
        ringStddev: Float,
        rotated: Boolean,
        charSizePx: Float,
        medianCharSizePx: Float,
        orientation: Orientation,
    ): BubbleKind {
        if (rotated) return BubbleKind.SFX
        // Rectangular caption boxes (both vertical Japanese narration boxes and
        // horizontal boxes) have a near-solid interior mask. Check before
        // orientation shortcuts so vertical narration boxes keep crisp borders.
        if (mask != null && mask.fillRatio() > Tuning.CAPTION_FILL_RATIO) {
            return BubbleKind.CAPTION
        }
        // A valid enclosed interior mask with clean interior proves this text
        // lives inside a speech balloon (even for large shouting dialogue).
        if (mask != null && ringStddev < Tuning.SFX_RING_STDDEV_MIN) return BubbleKind.DIALOGUE
        val giantSfx = medianCharSizePx > 0f && charSizePx > Tuning.SFX_SIZE_FACTOR * medianCharSizePx
        if (giantSfx) return BubbleKind.SFX
        if (mask != null) return BubbleKind.DIALOGUE
        // No enclosing mask (open/borderless text, panel margins, or art-overlaid notes).
        if (orientation == Orientation.VERTICAL) {
            // Upright vertical text on clean uniform paper (open/borderless speech
            // balloon) stays DIALOGUE; upright text directly over textured art,
            // screentone, or hatching routes to FREE_TEXT so it gets adaptive
            // local backing instead of pretending to be an enclosed balloon.
            return if (ringStddev < Tuning.DIALOGUE_RING_STDDEV_MAX) {
                BubbleKind.DIALOGUE
            } else {
                BubbleKind.FREE_TEXT
            }
        }
        if (ringStddev >= Tuning.SFX_RING_STDDEV_MIN) return BubbleKind.SFX
        return BubbleKind.FREE_TEXT
    }

    /** Luma standard deviation on a 3 px ring outside [unionFrame], normalised 0–1. */
    fun ringStddev(quarter: LumaImage, unionFrame: IntRect, scale: Int = Tuning.LUMA_PYRAMID_QUARTER): Float {
        val union = IntRect(
            unionFrame.left / scale,
            unionFrame.top / scale,
            (unionFrame.right + scale - 1) / scale,
            (unionFrame.bottom + scale - 1) / scale,
        )
        val ring = Tuning.SAMPLE_RING_PX
        var count = 0
        var mean = 0.0
        for (y in union.top - ring until union.bottom + ring) {
            if (y !in 0 until quarter.height) continue
            val interiorY = y in union.top until union.bottom
            for (x in union.left - ring until union.right + ring) {
                if (x !in 0 until quarter.width) continue
                if (interiorY && x in union.left until union.right) continue
                mean += quarter[x, y] / 255.0
                count++
            }
        }
        if (count == 0) return 0f
        mean /= count
        var variance = 0.0
        for (y in union.top - ring until union.bottom + ring) {
            if (y !in 0 until quarter.height) continue
            val interiorY = y in union.top until union.bottom
            for (x in union.left - ring until union.right + ring) {
                if (x !in 0 until quarter.width) continue
                if (interiorY && x in union.left until union.right) continue
                val d = quarter[x, y] / 255.0 - mean
                variance += d * d
            }
        }
        return sqrt(variance / count).toFloat()
    }
}
