package app.serifu.core.layout

import java.util.Locale

/**
 * Pure-JVM emphasis parser for manga lettering (`*bold*` and `**bold**`).
 *
 * Uses flanking rules so literal math or stray asterisks (`5 * 3`, `a * b`,
 * unmatched `*`) remain untouched, while paired emphasis (`*really*`,
 * `**NO!**`, `*sigh*`) strips delimiters cleanly and records exact character
 * ranges BEFORE line-breaking so width measurement never counts `*` glyphs.
 */
data class StyledText(
    val plain: String,
    val boldRanges: List<IntRange>,
) {
    /**
     * Maps bold ranges from this paragraph onto a line-broken string whose lines
     * came from splitting/joining [plain] on whitespace or line breaks.
     */
    fun remapToBroken(broken: String): List<IntRange> {
        if (boldRanges.isEmpty() || broken.isEmpty()) return emptyList()
        val isBold = BooleanArray(plain.length)
        for (range in boldRanges) {
            val lo = range.first.coerceIn(0, plain.length - 1)
            val hi = range.last.coerceIn(0, plain.length - 1)
            for (i in lo..hi) isBold[i] = true
        }
        val mapped = BooleanArray(broken.length)
        var pi = 0
        for (bi in broken.indices) {
            val bc = broken[bi]
            if (bc == '\n' || bc.isWhitespace()) {
                // Advance past corresponding whitespace in plain if aligned.
                while (pi < plain.length && plain[pi].isWhitespace()) pi++
                // Preserve bold across spaces strictly inside a bold span.
                if (bi > 0 && mapped[bi - 1] && pi < plain.length && isBold[pi]) {
                    mapped[bi] = true
                }
                continue
            }
            while (pi < plain.length && plain[pi].isWhitespace()) pi++
            if (pi < plain.length && plain[pi] == bc) {
                mapped[bi] = isBold[pi]
                pi++
            }
        }
        val result = ArrayList<IntRange>()
        var start = -1
        for (i in mapped.indices) {
            if (mapped[i] && start < 0) {
                start = i
            } else if (!mapped[i] && start >= 0) {
                // Trim trailing newline from bold span.
                var end = i - 1
                while (end >= start && broken[end] == '\n') end--
                if (end >= start) result.add(start..end)
                start = -1
            }
        }
        if (start >= 0) {
            var end = mapped.lastIndex
            while (end >= start && broken[end] == '\n') end--
            if (end >= start) result.add(start..end)
        }
        return result
    }

    companion object {
        fun parse(raw: String, classicCaps: Boolean = false): StyledText {
            val text = if (classicCaps) raw.uppercase(Locale.ENGLISH) else raw
            if ('*' !in text) return StyledText(text, emptyList())
            val out = StringBuilder(text.length)
            val ranges = ArrayList<IntRange>()
            var i = 0
            val n = text.length
            while (i < n) {
                if (text[i] != '*') {
                    out.append(text[i])
                    i++
                    continue
                }
                // Count contiguous asterisks starting at i.
                var run = 0
                while (i + run < n && text[i + run] == '*') run++
                // Only support * (1) and ** (2) emphasis; 3+ or flanking-whitespace stay literal.
                if (run > 2) {
                    out.append(text, i, i + run)
                    i += run
                    continue
                }
                val contentStart = i + run
                if (contentStart >= n || text[contentStart].isWhitespace()) {
                    out.append(text, i, i + run)
                    i += run
                    continue
                }
                // Find matching closing run of the same length (not preceded by whitespace,
                // and not crossing a newline).
                val close = findClosing(text, contentStart, run)
                if (close < 0 || close == contentStart) {
                    out.append(text, i, i + run)
                    i += run
                    continue
                }
                val boldStart = out.length
                out.append(text, contentStart, close)
                val boldEnd = out.length - 1
                if (boldEnd >= boldStart) {
                    ranges.add(boldStart..boldEnd)
                }
                i = close + run
            }
            return StyledText(out.toString(), ranges)
        }

        private fun findClosing(text: String, from: Int, run: Int): Int {
            val n = text.length
            var idx = from
            while (idx <= n - run) {
                val c = text[idx]
                if (c == '\n') return -1
                if (c == '*') {
                    var foundRun = 0
                    while (idx + foundRun < n && text[idx + foundRun] == '*') foundRun++
                    if (foundRun >= run && idx > from && !text[idx - 1].isWhitespace()) {
                        return idx
                    }
                    idx += foundRun
                    continue
                }
                idx++
            }
            return -1
        }
    }
}
