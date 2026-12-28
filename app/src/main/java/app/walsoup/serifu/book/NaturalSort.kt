package app.walsoup.serifu.book

/**
 * Natural filename comparator: compares embedded digit runs numerically so
 * `page_2.png` sorts before `page_10.png`. Digits count by value, whichever form
 * they are written in, so `第２話` sorts before `第10話`.
 */
object NaturalSort : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var ia = 0
        var ib = 0
        val na = a.length
        val nb = b.length
        // Zero padding ("01" and "1") only decides between names that are otherwise equal.
        var padding = 0
        while (ia < na && ib < nb) {
            val ca = a[ia]
            val cb = b[ib]
            if (ca.isDigit() && cb.isDigit()) {
                val startA = ia
                while (ia < na && a[ia].isDigit()) ia++
                val startB = ib
                while (ib < nb && b[ib].isDigit()) ib++
                val cmp = compareNumericRuns(a, startA, ia, b, startB, ib)
                if (cmp != 0) return cmp
                if (padding == 0) padding = (ia - startA).compareTo(ib - startB)
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                ia++
                ib++
            }
        }
        val rest = (na - ia) - (nb - ib)
        return if (rest != 0) rest else padding
    }

    private fun compareNumericRuns(
        a: String,
        startA: Int,
        endA: Int,
        b: String,
        startB: Int,
        endB: Int,
    ): Int {
        var za = startA
        while (za < endA && digit(a[za]) == 0) za++
        var zb = startB
        while (zb < endB && digit(b[zb]) == 0) zb++
        val lenA = endA - za
        val lenB = endB - zb
        if (lenA != lenB) return lenA.compareTo(lenB)
        for (i in 0 until lenA) {
            val cmp = digit(a[za + i]).compareTo(digit(b[zb + i]))
            if (cmp != 0) return cmp
        }
        return 0
    }

    private fun digit(c: Char): Int = Character.digit(c, 10)
}
