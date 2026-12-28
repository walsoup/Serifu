package app.serifu.core.layout

import java.text.BreakIterator
import java.util.Locale
import kotlin.math.abs

/**
 * Line breaks for a speech balloon. Words stay whole, short function words
 * don't end a line, and a one-word last line is pulled up when it fits.
 *
 * Supports:
 * - CJK (`ja`, `zh`) and spaceless Southeast Asian scripts (`th`, `lo`, `km`, `my`)
 *   using grapheme-cluster boundaries (`BreakIterator`) so surrogate pairs,
 *   emoji, and combining diacritics are never split across lines.
 * - Basic CJK kinsoku rules (no leading closing punctuation, no trailing opening brackets).
 * - Breakable compound delimiters (`-`, `—`, `–`, `/`) when a single token exceeds width.
 * - Variable per-line widths via [linesForWidths] for oval/diamond balloon shaping.
 */
object BalloonBreak {
    private val whitespace = Regex("[\\s\\u00A0]+")
    private val keepWithNext = setOf(
        "a", "an", "the", "to", "of", "and", "or", "but", "in", "on", "at", "for",
        "nor", "as", "if", "so", "by", "my", "your", "i",
    )

    // Characters forbidden at the start of a CJK line (gyōtō kinsoku).
    private val kinsokuNoStart = setOf(
        '。', '、', '，', '．', '！', '？', '!', '?', '」', '』', '）', '］', '】',
        '》', '〉', ')', ']', '}', 'ー', '～', '：', '；',
        'ぁ', 'ぃ', 'ぅ', 'ぇ', 'ぉ', 'ァ', 'ィ', 'ゥ', 'ェ', 'ォ',
        'っ', 'ゃ', 'ゅ', 'ょ', 'ッ', 'ャ', 'ュ', 'ョ', '…', '・',
    )

    // Characters forbidden at the end of a CJK line (gyōmatsu kinsoku).
    private val kinsokuNoEnd = setOf(
        '「', '『', '（', '［', '【', '《', '〈', '(', '[', '{',
    )

    fun lines(
        text: String,
        maxWidth: Float,
        measure: (String) -> Float,
        cjk: Boolean = false,
    ): List<String> {
        val charPack = cjk || isSpacelessScript(text)
        if (text.contains('\n')) {
            return text.split('\n').flatMap { part ->
                if (part.isBlank()) emptyList() else breakParagraph(part, { maxWidth }, measure, charPack)
            }
        }
        return breakParagraph(text, { maxWidth }, measure, charPack)
    }

    /**
     * Breaks [text] with a per-line width budget [widthForLine] (e.g., narrower
     * top and bottom lines inside an oval or diamond speech balloon).
     */
    fun linesForWidths(
        text: String,
        widthForLine: (lineIndex: Int) -> Float,
        measure: (String) -> Float,
        cjk: Boolean = false,
    ): List<String> {
        val charPack = cjk || isSpacelessScript(text)
        if (text.contains('\n')) {
            val out = mutableListOf<String>()
            for (part in text.split('\n')) {
                if (part.isBlank()) continue
                val offset = out.size
                out.addAll(breakParagraph(part, { i -> widthForLine(offset + i) }, measure, charPack))
            }
            return out
        }
        return breakParagraph(text, widthForLine, measure, charPack)
    }

    /** True for scripts that do not use ASCII spaces between words (Thai, Lao, Khmer, Myanmar). */
    fun isSpacelessScript(text: String): Boolean {
        var spacelessChars = 0
        var totalLetters = 0
        for (c in text) {
            if (Character.isLetter(c)) {
                totalLetters++
                val code = c.code
                if (code in 0x0E00..0x0E7F || // Thai
                    code in 0x0E80..0x0EFF || // Lao
                    code in 0x1780..0x17FF || // Khmer
                    code in 0x1000..0x109F    // Myanmar
                ) {
                    spacelessChars++
                }
            }
        }
        return totalLetters > 0 && spacelessChars * 2 >= totalLetters
    }

    private fun breakParagraph(
        text: String,
        widthForLine: (Int) -> Float,
        measure: (String) -> Float,
        charPack: Boolean,
    ): List<String> {
        val sep = if (charPack) "" else " "
        val baseWidth = widthForLine(0)
        val rawWords = if (charPack) {
            tokenizeGraphemes(text)
        } else {
            text.trim().split(whitespace).filter { it.isNotEmpty() }
        }
        if (rawWords.isEmpty()) return emptyList()
        val whole = rawWords.joinToString(sep)
        if (baseWidth <= 0f || measure(whole) <= baseWidth) return listOf(whole)

        // Split overly long compound tokens on natural break points (-, —, –, /) only
        // when the whole token cannot fit on a single line.
        val words = if (charPack) rawWords else expandOversizedCompounds(rawWords, baseWidth, measure)

        val packed = pack(words, widthForLine, measure, charPack)
        val balanced = balance(packed, widthForLine, measure, charPack)
        return balanced.map { it.joinToString(sep).trim() }.filter { it.isNotEmpty() }
    }

    private fun tokenizeGraphemes(text: String): List<String> {
        val segments = text.trim().split(whitespace).filter { it.isNotEmpty() }
        val result = ArrayList<String>(text.length)
        val iter = BreakIterator.getCharacterInstance(Locale.ROOT)
        for ((index, segment) in segments.withIndex()) {
            if (index > 0) result.add(" ")
            iter.setText(segment)
            var start = iter.first()
            var end = iter.next()
            while (end != BreakIterator.DONE) {
                result.add(segment.substring(start, end))
                start = end
                end = iter.next()
            }
        }
        return result
    }

    private fun expandOversizedCompounds(
        words: List<String>,
        maxWidth: Float,
        measure: (String) -> Float,
    ): List<String> {
        var expanded: MutableList<String>? = null
        for (i in words.indices) {
            val w = words[i]
            if (measure(w) <= maxWidth) {
                expanded?.add(w)
                continue
            }
            val parts = splitAtCompoundDelimiters(w)
            if (parts.size <= 1) {
                expanded?.add(w)
                continue
            }
            if (expanded == null) {
                expanded = ArrayList(words.size + parts.size)
                for (k in 0 until i) expanded.add(words[k])
            }
            expanded.addAll(parts)
        }
        return expanded ?: words
    }

    private fun splitAtCompoundDelimiters(word: String): List<String> {
        val out = ArrayList<String>(2)
        var start = 0
        for (i in 0 until word.length - 1) {
            val c = word[i]
            if ((c == '-' || c == '—' || c == '–' || c == '/') && i > start) {
                out.add(word.substring(start, i + 1))
                start = i + 1
            }
        }
        if (start < word.length) out.add(word.substring(start))
        return out
    }

    private fun pack(
        words: List<String>,
        widthForLine: (Int) -> Float,
        measure: (String) -> Float,
        charPack: Boolean,
    ): MutableList<MutableList<String>> {
        val sep = if (charPack) "" else " "
        val lines = mutableListOf<MutableList<String>>()
        var current = mutableListOf<String>()
        var currentText = ""

        fun limit(): Float = widthForLine(lines.size).coerceAtLeast(1f)

        for (word in words) {
            if (current.isEmpty()) {
                current.add(word)
                currentText = word
                continue
            }
            val maxW = limit()
            val trial = if (charPack) currentText + word else "$currentText $word"
            if (measure(trial) <= maxW) {
                current.add(word)
                currentText = trial
                continue
            }
            if (charPack) {
                // CJK kinsoku: "！？" or "。」" moves down as one run with the character it
                // closes, and an opening bracket goes with the text it opens.
                val cut = kinsokuCut(current, word)
                if (cut < current.size) {
                    val carried = (current.subList(cut, current.size) + word).toMutableList()
                    val carriedText = carried.joinToString("")
                    if (measure(carriedText) <= widthForLine(lines.size + 1).coerceAtLeast(1f)) {
                        lines.add(current.subList(0, cut).toMutableList())
                        current = carried
                        currentText = carriedText
                        continue
                    }
                }
            } else {
                val held = current.last()
                if (current.size > 1 && held.lowercase(Locale.ROOT) in keepWithNext) {
                    val nextLimit = widthForLine(lines.size + 1).coerceAtLeast(1f)
                    val carried = mutableListOf(held, word)
                    if (measure(carried.joinToString(" ")) <= nextLimit) {
                        val remaining = current.dropLast(1).toMutableList()
                        // The shortened line must not itself end on a function word.
                        while (remaining.size > 1 && remaining.last().lowercase(Locale.ROOT) in keepWithNext) {
                            val extended = (listOf(remaining.last()) + carried).joinToString(" ")
                            if (measure(extended) > nextLimit) break
                            carried.add(0, remaining.removeAt(remaining.lastIndex))
                        }
                        lines.add(remaining)
                        current = carried
                        currentText = carried.joinToString(" ")
                        continue
                    }
                }
            }
            lines.add(current)
            current = mutableListOf(word)
            currentText = word
        }
        if (current.isNotEmpty()) lines.add(current)
        return lines
    }

    /**
     * Where to end [line] so that neither side of the break is illegal once [next]
     * follows it. [line]'s own size when no earlier break is legal either.
     */
    private fun kinsokuCut(line: List<String>, next: String): Int {
        for (cut in line.size downTo 1) {
            val after = if (cut == line.size) next else line[cut]
            if (mayBreakBetween(line[cut - 1], after)) return cut
        }
        return line.size
    }

    private fun mayBreakBetween(before: String, after: String): Boolean =
        after.firstOrNull() !in kinsokuNoStart && before.firstOrNull() !in kinsokuNoEnd

    private fun balance(
        lines: MutableList<MutableList<String>>,
        widthForLine: (Int) -> Float,
        measure: (String) -> Float,
        charPack: Boolean,
    ): List<List<String>> {
        if (lines.size < 2) return lines
        val sep = if (charPack) "" else " "
        val lastIdx = lines.lastIndex
        val last = lines[lastIdx]
        val prev = lines[lastIdx - 1]
        val lastMaxW = widthForLine(lastIdx).coerceAtLeast(1f)
        while (prev.size > 1 && last.size < prev.size) {
            // Never leave the previous line ending on a function word (even if prev shrinks to 1 word).
            if (!charPack && prev.size >= 2 && prev[prev.size - 2].lowercase(Locale.ROOT) in keepWithNext) break
            // CJK moves a whole unit ("よ！", "「あ") so that no step leaves a mark stranded.
            val cut = if (charPack) kinsokuCut(prev.dropLast(1), prev.last()) else prev.size - 1
            if (charPack && !mayBreakBetween(prev[cut - 1], prev[cut])) break
            val moved = prev.subList(cut, prev.size).toList()
            val trialLast = (moved + last).joinToString(sep)
            if (measure(trialLast) > lastMaxW) break
            val trialPrev = prev.subList(0, cut).joinToString(sep)
            val before = abs(measure(prev.joinToString(sep)) - measure(last.joinToString(sep)))
            val after = abs(measure(trialPrev) - measure(trialLast))
            // A lone last word is always worth joining; anything else has to even the lines out.
            if ((last.size > 1 || moved.size > 1) && after >= before) break
            prev.subList(cut, prev.size).clear()
            last.addAll(0, moved)
        }
        return lines
    }
}
