package app.walsoup.serifu.capture

import android.graphics.Bitmap
import app.serifu.core.image.LumaImage
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Invariant 2 guard: pooled buffers are handed out at most once.
 *
 * [FrameConverter.convert] cannot run under Robolectric (Bitmap.wrapHardwareBuffer
 * returns null there), so this drives the pools through the same internal
 * [FrameConverter.recycleBuffers] entry point production recycling uses, plus
 * reflective access to the private rent methods. If a pool ever returned the
 * same array to two callers, a live frame's bytes would be aliased.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class FrameConverterPoolingTest {

    @Test
    fun rentedBuffersAreDrainedFromPoolSoLiveFramesCannotAlias() {
        val converter = FrameConverter()
        val full = ByteArray(16 * 16)
        val quarter = ByteArray(4 * 4)
        val tiny = ByteArray(1)
        val frame = CapturedFrame(
            bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888),
            luma = LumaPyramid(LumaImage(16, 16, full), LumaImage(4, 4, quarter), LumaImage(1, 1, tiny)),
            rotation = 0,
            systemBars = VerticalInsets(0, 0),
            timestampUptime = 0L,
            secureBlack = false,
            onRecycle = converter::recycleBuffers,
        )
        converter.recycleBuffers(frame)

        val spareFull = pool(converter, "spareFull")
        assertSame(full, rentBytes(converter, spareFull, 16, 16))
        assertNull("second rent must not hand the same array out again", rentBytes(converter, spareFull, 16, 16))

        val spareQuarter = pool(converter, "spareQuarter")
        assertSame(quarter, rentBytes(converter, spareQuarter, 4, 4))
        assertNull("second rent must not hand the same array out again", rentBytes(converter, spareQuarter, 4, 4))

        val spareTiny = pool(converter, "spareTiny")
        assertSame(tiny, rentBytes(converter, spareTiny, 1, 1))
        assertNull("second rent must not hand the same array out again", rentBytes(converter, spareTiny, 1, 1))
    }

    @Test
    fun rentedSumBuffersAreDrainedFromPoolSoBeingReusedNextFrameIsSafe() {
        val converter = FrameConverter()
        val quarterSums = IntArray(4 * 4)
        val tinySums = IntArray(1)
        // Prime the sums pools the way convert() leaves them after a frame.
        recycleInts(converter, quarterSums, tinySums)

        val spareQuarterSums = pool(converter, "spareQuarterSums")
        assertSame(quarterSums, rentInts(converter, spareQuarterSums, 4, 4))
        val second = rentInts(converter, spareQuarterSums, 4, 4)
        assertNotNull(second)
        assertNotSame("pooled sums must be handed out at most once", quarterSums, second)

        val spareTinySums = pool(converter, "spareTinySums")
        assertSame(tinySums, rentInts(converter, spareTinySums, 1, 1))
        assertNotSame(tinySums, rentInts(converter, spareTinySums, 1, 1))
    }

    private fun pool(converter: FrameConverter, name: String): ArrayDeque<*> {
        val field = FrameConverter::class.java.getDeclaredField(name)
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return field.get(converter) as ArrayDeque<*>
    }

    private fun rentBytes(converter: FrameConverter, pool: ArrayDeque<*>, width: Int, height: Int): ByteArray? {
        val method = FrameConverter::class.java.getDeclaredMethod(
            "rent", ArrayDeque::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        )
        method.isAccessible = true
        return method.invoke(converter, pool, width, height) as ByteArray?
    }

    private fun rentInts(converter: FrameConverter, pool: ArrayDeque<*>, width: Int, height: Int): IntArray {
        val method = FrameConverter::class.java.getDeclaredMethod(
            "rentInts", ArrayDeque::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        )
        method.isAccessible = true
        return method.invoke(converter, pool, width, height) as IntArray
    }

    private fun recycleInts(converter: FrameConverter, quarterSums: IntArray, tinySums: IntArray) {
        val method = FrameConverter::class.java.getDeclaredMethod("recycleInts", IntArray::class.java, IntArray::class.java)
        method.isAccessible = true
        method.invoke(converter, quarterSums, tinySums)
    }

}
