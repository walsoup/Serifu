package app.walsoup.serifu.book

/**
 * Natural filename comparator: compares embedded digit runs numerically so
 * `page_2.png` sorts before `page_10.png`.
 */
object NaturalSort : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var ia = 0
        var ib = 0
        val na = a.length
        val nb = b.length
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
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                ia++
                ib++
            }
        }
        return (na - ia) - (nb - ib)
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
        while (za < endA && a[za] == '0') za++
        var zb = startB
        while (zb < endB && b[zb] == '0') zb++
        val lenA = endA - za
        val lenB = endB - zb
        if (lenA != lenB) return lenA.compareTo(lenB)
        for (i in 0 until lenA) {
            val cmp = a[za + i].compareTo(b[zb + i])
            if (cmp != 0) return cmp
        }
        // Tie-break by total digit run length (e.g., "01" before "1")
        return (endA - startA).compareTo(endB - startB)
    }
}
