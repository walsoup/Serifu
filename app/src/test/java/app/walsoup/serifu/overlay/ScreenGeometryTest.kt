package app.walsoup.serifu.overlay

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenGeometryTest {
    private val screen = ScreenGeometry(width = 1080, height = 2400, insetTop = 100, insetBottom = 120)

    @Test
    fun aWindowThatFitsStaysWhereItWasAsked() {
        assertEquals(900, screen.fitY(900, windowHeight = 600))
    }

    @Test
    fun aWindowNearAnEdgeStopsAtTheSystemBars() {
        assertEquals(100, screen.fitY(-40, windowHeight = 600))
        assertEquals("2400 - 120 - 600", 1680, screen.fitY(2300, windowHeight = 600))
    }

    @Test
    fun aWindowTallerThanTheScreenKeepsItsTopVisible() {
        assertEquals(100, screen.fitY(500, windowHeight = 3000))
    }
}
