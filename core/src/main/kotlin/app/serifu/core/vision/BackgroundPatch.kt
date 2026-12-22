package app.serifu.core.vision

import app.serifu.core.geometry.IntRect

/**
 * Compact 2D harmonic-interpolated background patch for borderless / FREE_TEXT
 * cleaning over gradients, screentones, or shaded artwork.
 *
 * Stored at a tiny grid resolution (typically <= 20x40) and bilinearly upsampled
 * with smoothstep-feathered alpha edges at draw time so borderless text melts
 * seamlessly into shaded panels instead of stamping a flat solid rectangle.
 */
class BackgroundPatch(
    val width: Int,
    val height: Int,
    /** Opaque ARGB grid pixels in row-major order (`width * height`). */
    val pixels: IntArray,
    /** Exact frame-pixel rectangle covered by this patch. */
    val sourceRect: IntRect,
    /** True when the reconstructed background varies noticeably across the patch or isn't plain paper. */
    val isGradient: Boolean,
    /** Representative opaque ARGB color at the center of the reconstructed patch. */
    val centerColor: Int,
    /**
     * Full-resolution ARGB pixels of [sourceRect], opaque only where a source
     * glyph was. Null falls back to painting the whole coarse patch.
     */
    val erased: IntArray? = null,
) {
    fun withErased(pixels: IntArray?): BackgroundPatch =
        BackgroundPatch(width, height, this.pixels, sourceRect, isGradient, centerColor, pixels)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BackgroundPatch) return false
        return width == other.width &&
            height == other.height &&
            sourceRect == other.sourceRect &&
            isGradient == other.isGradient &&
            centerColor == other.centerColor &&
            pixels.contentEquals(other.pixels) &&
            erased.contentEquals(other.erased)
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + sourceRect.hashCode()
        result = 31 * result + isGradient.hashCode()
        result = 31 * result + centerColor
        result = 31 * result + pixels.contentHashCode()
        result = 31 * result + erased.contentHashCode()
        return result
    }
}
