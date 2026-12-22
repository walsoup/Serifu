package app.serifu.bergamot

/**
 * Thin JNI facade around bergamot-translator. [available] is false when the
 * native library fails to load, so callers can fall back to ML Kit.
 */
object BergamotNative {
    val available: Boolean = runCatching {
        System.loadLibrary("bergamot_jni")
        true
    }.getOrDefault(false)

    // Text crosses JNI as standard UTF-8 bytes. JNI's own string calls use
    // modified UTF-8, which mangles anything outside the BMP (emoji, rare kanji)
    // on the way in and is undefined for it on the way out.
    external fun nativeLoad(configYaml: String): Long
    external fun nativeTranslate(handle: Long, texts: Array<ByteArray>): Array<ByteArray>
    external fun nativeTranslatePivot(
        firstHandle: Long,
        secondHandle: Long,
        texts: Array<ByteArray>,
    ): Array<ByteArray>
    external fun nativeFree(handle: Long)

    fun load(configYaml: String): Long {
        check(available) { "bergamot_jni is not available" }
        return nativeLoad(configYaml)
    }

    fun translate(handle: Long, texts: Array<String>): Array<String> {
        check(available) { "bergamot_jni is not available" }
        return decode(nativeTranslate(handle, encode(texts)))
    }

    fun translatePivot(first: Long, second: Long, texts: Array<String>): Array<String> {
        check(available) { "bergamot_jni is not available" }
        return decode(nativeTranslatePivot(first, second, encode(texts)))
    }

    fun free(handle: Long) {
        if (!available || handle == 0L) return
        nativeFree(handle)
    }

    private fun encode(texts: Array<String>): Array<ByteArray> =
        Array(texts.size) { texts[it].encodeToByteArray() }

    private fun decode(texts: Array<ByteArray>): Array<String> =
        Array(texts.size) { texts[it].decodeToString() }
}
