package app.walsoup.serifu.book

import org.junit.Assert.assertEquals
import org.junit.Test

class NaturalSortTest {
    @Test
    fun `sorts numeric suffixes naturally`() {
        val input = listOf("page_10.png", "page_2.png", "page_1.png", "page_20.png", "page_03.png")
        val sorted = input.sortedWith(NaturalSort)
        assertEquals(
            listOf("page_1.png", "page_2.png", "page_03.png", "page_10.png", "page_20.png"),
            sorted,
        )
    }

    @Test
    fun `sorts mixed case and chapters naturally`() {
        val input = listOf("Ch10_p1.jpg", "ch2_p10.jpg", "ch2_p2.jpg", "ch1_p1.jpg")
        val sorted = input.sortedWith(NaturalSort)
        assertEquals(
            listOf("ch1_p1.jpg", "ch2_p2.jpg", "ch2_p10.jpg", "Ch10_p1.jpg"),
            sorted,
        )
    }

    @Test
    fun `reads full-width digits as numbers`() {
        val input = listOf("第１０話.jpg", "第3話.jpg", "第２話.jpg", "第０１話.jpg")
        assertEquals(
            listOf("第０１話.jpg", "第２話.jpg", "第3話.jpg", "第１０話.jpg"),
            input.sortedWith(NaturalSort),
        )
    }

    @Test
    fun `zero padding does not outrank the page number`() {
        val input = listOf("ch1_p3.jpg", "ch01_p2.jpg", "ch1_p1.jpg", "ch01_p1.jpg")
        assertEquals(
            listOf("ch1_p1.jpg", "ch01_p1.jpg", "ch01_p2.jpg", "ch1_p3.jpg"),
            input.sortedWith(NaturalSort),
        )
    }
}
