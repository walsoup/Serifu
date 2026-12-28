package app.serifu.core.layout

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BalloonBreakTest {
    private fun widthOf(text: String): Float = text.length * 10f

    @Test
    fun aShortLineStaysWhole() {
        assertEquals(listOf("good morning"), BalloonBreak.lines("good morning", 200f, ::widthOf))
    }

    @Test
    fun wordsAreNeverHyphenated() {
        val lines = BalloonBreak.lines("extraordinary circumstances", 80f, ::widthOf)
        assertEquals(listOf("extraordinary", "circumstances"), lines)
        assertTrue(lines.none { '-' in it })
    }

    @Test
    fun aFunctionWordDoesNotSitAlone() {
        val lines = BalloonBreak.lines("walk to the market", 80f, ::widthOf)
        assertTrue(lines.none { it.equals("the", ignoreCase = true) || it.equals("to", ignoreCase = true) })
    }

    @Test
    fun aWidowedLastWordIsPulledUp() {
        assertEquals(
            listOf("hello", "there friend"),
            BalloonBreak.lines("hello there friend", 120f, ::widthOf),
        )
    }

    @Test
    fun balancingNeverLeavesAFunctionWordAtTheEnd() {
        val lines = BalloonBreak.lines("go to the big market today", 120f, ::widthOf)
        val functionWords = setOf("a", "an", "the", "to", "of", "and", "or", "but")
        for (line in lines.dropLast(1)) {
            val lastWord = line.trim().split(" ").last()
            assertTrue(lastWord.lowercase() !in functionWords, "line ends on '$lastWord': $lines")
        }
    }

    @Test
    fun cjkPacksCharactersWithoutSpaces() {
        val text = "おはようございます今日は"
        val lines = BalloonBreak.lines(text, 55f, ::widthOf, cjk = true)
        assertTrue(lines.size > 1, "expected multiple lines, got $lines")
        assertEquals(text, lines.joinToString(""))
        assertTrue(lines.none { ' ' in it })
    }

    @Test
    fun cjkKeepsMidLineSpaces() {
        val lines = BalloonBreak.lines("あ いうえお", 45f, ::widthOf, cjk = true)
        assertEquals("あ いうえお", lines.joinToString(""))
    }

    @Test
    fun cjkClosingMarksStayTogetherWithTheCharacterTheyClose() {
        // "！？" and "。」" are common endings. The first mark fits, the second does not:
        // the whole run moves down with the character before it. The number is the
        // longest run that may not be split, so every wider balloon has a legal layout.
        val cases = mapOf("なんだって！？そんな" to 3, "行くぞ。」と言った" to 3, "えっ……！？まさか" to 6)
        for ((text, longestRun) in cases) {
            for (chars in longestRun..9) {
                val lines = BalloonBreak.lines(text, chars * 10f + 5f, ::widthOf, cjk = true)
                assertEquals(text, lines.joinToString(""))
                assertTrue(lines.all { it.length <= chars }, "a line overflows $chars characters: $lines")
                assertTrue(
                    lines.none { it.first() in "。、！？」…っ" },
                    "a closing mark starts a line at $chars characters: $lines",
                )
            }
        }
    }

    @Test
    fun cjkOpeningBracketsNeverEndALine() {
        val cases = mapOf("彼は「行くぞ」と言った" to 2, "先生「『本』だ」" to 4, "あの（たぶん）人" to 2)
        for ((text, longestRun) in cases) {
            for (chars in longestRun..9) {
                val lines = BalloonBreak.lines(text, chars * 10f + 5f, ::widthOf, cjk = true)
                assertEquals(text, lines.joinToString(""))
                assertTrue(lines.all { it.length <= chars }, "a line overflows $chars characters: $lines")
                assertTrue(
                    lines.none { it.last() in "「『（" },
                    "an opening bracket ends a line at $chars characters: $lines",
                )
            }
        }
    }

    @Test
    fun eveningOutTheLastTwoLinesMovesWholeUnits() {
        fun lines(text: String, chars: Int) = BalloonBreak.lines(text, chars * 10f + 5f, ::widthOf, cjk = true)
        // The bracket travels with the text it opens, so the last line is no widow.
        assertEquals(listOf("行こう", "「あい"), lines("行こう「あい", 5))
        // Here moving the unit would not even anything out. Moving "い" alone would strand "「".
        assertEquals(listOf("ああ「い", "うえ"), lines("ああ「いうえ", 4))
        // A closing mark goes down with the character it closes.
        assertEquals(listOf("そうだ", "よ！え"), lines("そうだよ！え", 5))
        assertEquals(listOf("行こう", "あい"), lines("行こうあい", 4))
    }

    @Test
    fun aRunTooLongForTheBalloonBreaksInsteadOfOverflowing() {
        val text = "えっ……！？まさか"
        for (chars in 2..5) {
            val lines = BalloonBreak.lines(text, chars * 10f + 5f, ::widthOf, cjk = true)
            assertEquals(text, lines.joinToString(""))
            assertTrue(lines.all { it.length <= chars }, "a line overflows $chars characters: $lines")
        }
    }

    @Test
    fun aLineOfNothingButClosingMarksStillBreaks() {
        val text = "！！！！！！！！"
        val lines = BalloonBreak.lines(text, 35f, ::widthOf, cjk = true)
        assertEquals(text, lines.joinToString(""))
        assertTrue(lines.size > 1, "marks with nothing to hold on to must still wrap: $lines")
    }
}
