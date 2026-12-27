package app.serifu.core.vision

import app.serifu.core.geometry.IntRect
import app.serifu.core.image.LumaImage
import app.serifu.core.image.RgbSampler
import app.serifu.core.model.BubbleKind
import app.serifu.core.model.SourceLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpeechBubbleClustererTest {
    private val config = ClusterConfig(
        source = SourceLanguage.JA,
        frameWidth = 1080,
        frameHeight = 1920,
        patchPadPx = 8,
        skipLatin = true,
        pill = null,
    )

    @Test
    fun threeColumnsInOneBubbleBecomeOneClusterInReadingOrder() {
        val lines = listOf(
            line("きくけ", IntRect(80, 20, 120, 220)),
            line("あいう", IntRect(200, 20, 240, 220)),
            line("えおか", IntRect(140, 20, 180, 220)),
        )
        val clusters = SpeechBubbleClusterer.cluster(lines, config)
        assertEquals(1, clusters.size)
        assertEquals("あいうえおかきくけ", clusters.single().sourceText)
        assertEquals(BubbleKind.DIALOGUE, clusters.single().kind)
    }

    @Test
    fun distantBubblesStaySeparateAndJapaneseOrdersRightToLeft() {
        val lines = listOf(
            line("左", IntRect(40, 40, 90, 180)),
            line("右", IntRect(700, 40, 750, 180)),
        )
        val clusters = SpeechBubbleClusterer.cluster(lines, config)
        assertEquals(listOf("右", "左"), clusters.map { it.sourceText })
        assertEquals(listOf(0, 1), clusters.map { it.id })
    }

    @Test
    fun soundEffectSizedGlyphDoesNotJoinDialogue() {
        val lines = listOf(
            line("セリフ", IntRect(40, 400, 80, 640)),
            line("ドン", IntRect(400, 40, 560, 180), angle = 24f),
        )
        val clusters = SpeechBubbleClusterer.cluster(lines, config)
        assertEquals(2, clusters.size)
        assertTrue(clusters.any { it.kind == BubbleKind.SFX && it.sourceText == "ドン" })
        assertTrue(clusters.any { it.kind == BubbleKind.DIALOGUE && it.sourceText == "セリフ" })
    }

    @Test
    fun koreanRowsJoinWithSpacesAndReadTopToBottom() {
        val korean = config.copy(source = SourceLanguage.KO)
        val lines = listOf(
            line("다음", IntRect(40, 200, 180, 250)),
            line("안녕", IntRect(40, 40, 180, 90)),
        )
        val clusters = SpeechBubbleClusterer.cluster(lines, korean)
        assertEquals(listOf("안녕", "다음"), clusters.map { it.sourceText })
    }

    @Test
    fun separatedColumnsSharingSameSpeechBubbleAreMerged() {
        val quarter = LumaImage(270, 480, ByteArray(270 * 480) { 255.toByte() })
        // Center at (100, 75) in quarter coords (400, 300 in frame coords)
        for (deg in 0 until 360) {
            val qx = (100 + 36 * kotlin.math.cos(Math.toRadians(deg.toDouble()))).toInt()
            val qy = (75 + 40 * kotlin.math.sin(Math.toRadians(deg.toDouble()))).toInt()
            for (dy in -1..1) {
                for (dx in -1..1) {
                    val px = (qx + dx).coerceIn(0, 269)
                    val py = (qy + dy).coerceIn(0, 479)
                    quarter.bytes[py * 270 + px] = 0
                }
            }
        }
        val full = LumaImage(1080, 1920, ByteArray(1080 * 1920) { 255.toByte() })
        val mockRgb = object : RgbSampler {
            override val width = 1080
            override val height = 1920
            override fun argb(x: Int, y: Int) = 0xFFFFFFFF.toInt()
        }
        val vision = VisionInputs(
            full = full,
            quarter = quarter,
            rgb = mockRgb,
            refUnit = 1f,
        )
        // Two columns inside this bubble at (400, 300)
        // GapX is 80px > 74px (VERTICAL_GAP_X_FACTOR * 40), so mergesBasic initially rejects merging them
        val lines = listOf(
            line("右側のセリフ", IntRect(440, 200, 480, 400)),
            line("左側", IntRect(320, 200, 360, 360)),
        )
        val outcome = SpeechBubbleClusterer.clusterWithVision(lines, config, vision)
        assertEquals(1, outcome.clusters.size)
        assertEquals("右側のセリフ左側", outcome.clusters.single().sourceText)
    }

    private fun line(text: String, box: IntRect, angle: Float = 0f) =
        OcrLine(text, box, confidence = 0.95f, angleDeg = angle, language = "ja", symbolBoxes = emptyList())

    /** Grey page with white areas outlined where [inside] says so, and hollow square glyphs down each column box. */
    private fun balloonClusters(columns: List<IntRect>, inside: (Int, Int) -> Boolean): List<SpeechBubbleCluster> {
        val size = 1200
        val px = ByteArray(size * size) { i ->
            val x = i % size
            val y = i / size
            val near = (-2..2).any { inside(x + it, y) || inside(x, y + it) }
            (if (inside(x, y)) 255 else if (near) 20 else 180).toByte()
        }
        for (column in columns) {
            for (y in column.top until column.bottom) {
                for (x in column.left until column.right) {
                    val row = (y - column.top) % 24
                    val col = x - column.left
                    if (row < 20 && (row < 3 || row >= 17 || col < 3 || col >= 17)) px[y * size + x] = 20
                }
            }
        }
        val full = LumaImage(size, size, px)
        val quarter = LumaImage(size / 4, size / 4, ByteArray(size * size / 16) { i ->
            var sum = 0
            for (dy in 0..3) for (dx in 0..3) sum += full[i % (size / 4) * 4 + dx, i / (size / 4) * 4 + dy]
            (sum / 16).toByte()
        })
        val rgb = object : RgbSampler {
            override val width = size
            override val height = size
            override fun argb(x: Int, y: Int) = (0xFF shl 24) or (full[x, y] * 0x010101)
        }
        val lines = columns.map { line("あいうえおかきくけこ".take((it.height + 4) / 24), it, 90f) }
        val balloons = BalloonText.find(lines, full, rgb)
        assertEquals(1, balloons.size, "the columns should share one traced balloon")
        val vision = VisionInputs(full, quarter, rgb, 1f, balloons)
        return SpeechBubbleClusterer.clusterWithVision(lines, config.copy(frameWidth = size, frameHeight = size), vision).clusters
    }

    private fun column(left: Int, top: Int, glyphs: Int) = IntRect(left, top, left + 20, top + glyphs * 24 - 4)

    private fun assertMasksApart(clusters: List<SpeechBubbleCluster>) {
        val seen = HashSet<Pair<Int, Int>>()
        for (cluster in clusters) {
            val mask = checkNotNull(cluster.bubbleMask)
            for (row in 0 until mask.height) {
                val spans = mask.segmentsOf(row)
                for (i in 0 until spans.size - 1 step 2) {
                    for (x in spans[i]..spans[i + 1]) assertTrue(seen.add(x to row + mask.y0), "$x,$row is in two masks")
                }
            }
        }
    }

    @Test
    fun textsInOppositeCornersOfOneBoxStayApart() {
        val columns = listOf(column(420, 115, 8), column(390, 115, 8), column(150, 380, 4), column(120, 380, 4))
        val clusters = balloonClusters(columns) { x, y -> x in 100 until 460 && y in 100 until 500 }
        assertEquals(2, clusters.size, "${clusters.map { it.sourceText }}")
        assertTrue(clusters.all { it.members.size == 2 })
        assertMasksApart(clusters)
    }

    @Test
    fun lobesOfAJoinedBalloonStayApart() {
        fun oval(x: Int, y: Int, cx: Int, cy: Int) = (x - cx) * (x - cx) / 4900f + (y - cy) * (y - cy) / 8100f <= 1f
        val columns = listOf(column(330, 180, 5), column(300, 180, 5), column(200, 180, 5), column(170, 180, 5))
        val clusters = balloonClusters(columns) { x, y -> oval(x, y, 195, 240) || oval(x, y, 325, 240) }
        assertEquals(2, clusters.size, "${clusters.map { it.sourceText }}")
        assertTrue(clusters.all { it.members.size == 2 })
        assertMasksApart(clusters)
    }

    @Test
    fun staggeredAndShortColumnsOfOneBalloonStayTogether() {
        val columns = listOf(column(250, 130, 2), column(220, 140, 7), column(190, 220, 3))
        val clusters = balloonClusters(columns) { x, y ->
            (x - 230) * (x - 230) / 8100f + (y - 220) * (y - 220) / 14400f <= 1f
        }
        assertEquals(1, clusters.size, "${clusters.map { it.sourceText }}")
    }
}
