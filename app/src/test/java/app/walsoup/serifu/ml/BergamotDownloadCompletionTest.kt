package app.walsoup.serifu.ml

import app.serifu.core.model.ModelVariant
import app.serifu.core.translate.ModelFile
import app.serifu.core.translate.ModelFiles
import app.serifu.core.translate.ModelRoute
import com.github.luben.zstd.Zstd
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

/**
 * Regression tests for the Bergamot download-completion crash: a full
 * download -> verify -> ready cycle must finish (including the
 * refreshInstalled() scan in downloadModel's finally block and engine
 * localPaths init for the just-completed model) with no uncaught exception,
 * and edge-case progress/catalog values must never throw.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class BergamotDownloadCompletionTest {
    @Before
    @After
    fun cleanModels() {
        File(RuntimeEnvironment.getApplication().filesDir, "bergamot").deleteRecursively()
    }

    @Test
    fun fullDownloadVerifyReadyCycleCompletesAndMarksPairReady() = runBlocking {
        val fixture = modelFixture(zeroSizes = false)
        val context = RuntimeEnvironment.getApplication()
        val manager = BergamotModelManager(
            context,
            fetchCatalogBody = { error("catalog fetch must not be needed") },
            fetchFileBytes = { url ->
                fixture.compressedByUrl[url] ?: error("unexpected url $url")
            },
        )

        // Must not throw.
        manager.downloadRoute(ModelRoute.Direct(fixture.model), wifiOnly = false)

        assertTrue(manager.isRouteReady(ModelRoute.Direct(fixture.model)))
        val key = manager.storageKey("ja", "en", "tiny")
        assertTrue("readyKeys=${manager.readyKeys.value}", key in manager.readyKeys.value)
        assertEquals(1, manager.installed.value.size)
        assertEquals("1.0", manager.installed.value.single().version)
        assertTrue(manager.downloadErrors.value.isEmpty())
        assertTrue(manager.downloadProgress.value.isEmpty())
        assertTrue(manager.inProgressKeys.value.isEmpty())

        // Engine init for the just-completed model must not throw.
        val paths = manager.localPaths(fixture.model)
        assertTrue(File(paths.modelPath).isFile)
        assertTrue(File(paths.shortlistPath).isFile)
        assertTrue(File(paths.srcVocabPath).isFile)
        assertTrue(File(paths.trgVocabPath).isFile)
        val yaml = manager.buildConfigYaml(paths)
        assertTrue(yaml.contains(paths.modelPath))

        // Offline/local resolution of the just-completed model must not throw.
        val local = manager.localRoute("ja", "en", ModelVariant.LITE)
        assertNotNull(local)
        val localPaths = manager.localPaths((local as ModelRoute.Direct).model)
        assertTrue(File(localPaths.modelPath).isFile)
    }

    @Test
    fun startDownloadRouteCycleCompletesAndMarksPairReady() = runBlocking {
        val fixture = modelFixture(zeroSizes = false)
        val context = RuntimeEnvironment.getApplication()
        val manager = BergamotModelManager(
            context,
            fetchCatalogBody = { error("catalog fetch must not be needed") },
            fetchFileBytes = { url -> fixture.compressedByUrl[url] ?: error("unexpected url $url") },
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val job = manager.startDownloadRoute(scope, ModelRoute.Direct(fixture.model), wifiOnly = false)
        job.join()
        val key = manager.storageKey("ja", "en", "tiny")
        assertTrue("readyKeys=${manager.readyKeys.value} errors=${manager.downloadErrors.value}", key in manager.readyKeys.value)
        assertTrue(manager.isRouteReady(ModelRoute.Direct(fixture.model)))
        assertTrue(manager.downloadErrors.value.isEmpty())
    }

    @Test
    fun completionWithZeroCatalogSizesDoesNotThrow() = runBlocking {
        val fixture = modelFixture(zeroSizes = true)
        val context = RuntimeEnvironment.getApplication()
        val manager = BergamotModelManager(
            context,
            fetchCatalogBody = { error("unused") },
            fetchFileBytes = { url -> fixture.compressedByUrl[url] ?: error("unexpected url $url") },
        )
        manager.downloadRoute(ModelRoute.Direct(fixture.model), wifiOnly = false)
        assertTrue(manager.isRouteReady(ModelRoute.Direct(fixture.model)))
        assertTrue(manager.storageKey("ja", "en", "tiny") in manager.readyKeys.value)
    }

    @Test
    fun completionWithEmptyFileListDoesNotThrow() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val manager = BergamotModelManager(
            context,
            fetchCatalogBody = { error("unused") },
            fetchFileBytes = { error("no files to fetch") },
        )
        val model = ModelFiles(
            from = "ja", to = "en", architecture = "tiny", version = "1.0",
            files = emptyList(), totalBytes = 0L,
        )
        // Must not throw out of downloadModel (its finally refreshes installed).
        manager.downloadRoute(ModelRoute.Direct(model), wifiOnly = false)
        // Progress aggregation over an empty model must not throw either.
        val progress = manager.routeProgress(
            ModelRoute.Direct(model),
            mapOf(
                manager.storageKey("ja", "en", "tiny") to BergamotDownloadProgress(
                    key = manager.storageKey("ja", "en", "tiny"),
                    downloadedBytes = 0L,
                    totalBytes = 0L,
                    currentFileIndex = 0,
                    totalFiles = 0,
                    stage = DownloadStage.VERIFYING,
                ),
            ),
            readyKeys = emptySet(),
        )
        if (progress != null) {
            assertTrue(progress.totalBytes >= 1L)
            assertTrue(progress.downloadedBytes in 0..progress.totalBytes)
            assertTrue(progress.currentFileIndex in 1..progress.totalFiles)
        }
        manager.refreshInstalled()
    }

    @Test
    fun routeProgressWithEdgeValuesNeverThrowsAndStaysInRange() {
        val context = RuntimeEnvironment.getApplication()
        val manager = BergamotModelManager(context)
        val first = ModelFiles(
            from = "ja", to = "en", architecture = "tiny", version = "1",
            files = listOf(
                ModelFile("model.jaen.bin", "model", "m.zst", 0L, "", 0L, ""),
            ),
            totalBytes = 0L,
        )
        val second = ModelFiles(
            from = "en", to = "fr", architecture = "tiny", version = "1",
            files = emptyList(), totalBytes = 0L,
        )
        val route = ModelRoute.Pivot(first, second)
        val keys = manager.routeStorageKeys(route)
        val edgeProgress = mapOf(
            keys[0] to BergamotDownloadProgress(keys[0], -5L, 0L, 0, 0, DownloadStage.VERIFYING),
            keys[1] to BergamotDownloadProgress(keys[1], Long.MAX_VALUE, -1L, Int.MAX_VALUE, 0, DownloadStage.DOWNLOADING),
        )
        val combined = manager.routeProgress(route, edgeProgress, readyKeys = emptySet())
        assertNotNull(combined)
        combined!!
        assertTrue("totalBytes=${combined.totalBytes}", combined.totalBytes >= 1L)
        assertTrue("downloadedBytes=${combined.downloadedBytes}", combined.downloadedBytes in 0..combined.totalBytes)
        assertTrue("currentFileIndex=${combined.currentFileIndex}", combined.currentFileIndex in 1..combined.totalFiles)
    }

    @Test
    fun refreshInstalledToleratesCorruptVersionFile() {
        val context = RuntimeEnvironment.getApplication()
        val dir = File(context.filesDir, "bergamot/ja-en/tiny")
        dir.mkdirs()
        File(dir, "model.jaen.bin").writeText("m")
        File(dir, "lex.jaen.bin").writeText("l")
        File(dir, "vocab.jaen.spm").writeText("v")
        // Invalid UTF-8 in version.txt must not crash the completion scan.
        File(dir, "version.txt").writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x28, 0x00))
        val manager = BergamotModelManager(context)
        // Constructor already ran refreshInstalled(); run it again explicitly.
        manager.refreshInstalled()
        assertEquals(1, manager.installed.value.size)
        assertTrue(manager.storageKey("ja", "en", "tiny") in manager.readyKeys.value)
    }

    @Test
    fun refreshInstalledToleratesVersionDirectoryAndStrayFiles() {
        val context = RuntimeEnvironment.getApplication()
        val dir = File(context.filesDir, "bergamot/ja-en/tiny")
        dir.mkdirs()
        File(dir, "model.jaen.bin").writeText("m")
        File(dir, "lex.jaen.bin").writeText("l")
        File(dir, "vocab.jaen.spm").writeText("v")
        File(dir, "version.txt").mkdirs()
        File(dir, "model.jaen.bin.zst.download").writeText("partial")
        File(dir, "lex.jaen.bin.tmp").writeText("partial")
        val manager = BergamotModelManager(context)
        manager.refreshInstalled()
        assertEquals(1, manager.installed.value.size)
    }

    @Test
    fun refreshInstalledToleratesUnreadableVersionFile() {
        val context = RuntimeEnvironment.getApplication()
        val dir = File(context.filesDir, "bergamot/ja-en/tiny")
        dir.mkdirs()
        File(dir, "model.jaen.bin").writeText("m")
        File(dir, "lex.jaen.bin").writeText("l")
        File(dir, "vocab.jaen.spm").writeText("v")
        val versionFile = File(dir, "version.txt")
        versionFile.writeText("1.0")
        versionFile.setReadable(false)
        try {
            val manager = BergamotModelManager(context, refreshOnInit = false)
            // Must not throw: UI LaunchedEffects call this unguarded.
            manager.refreshInstalled()
            assertTrue(manager.storageKey("ja", "en", "tiny") in manager.readyKeys.value)
        } finally {
            versionFile.setReadable(true)
        }
    }

    @Test
    fun downloadWithVersionPathAsDirectoryStillCompletes() = runBlocking {
        val fixture = modelFixture(zeroSizes = false)
        val context = RuntimeEnvironment.getApplication()
        // Corrupt leftover state: version.txt is a directory.
        File(context.filesDir, "bergamot/ja-en/tiny/version.txt").mkdirs()
        val manager = BergamotModelManager(
            context,
            fetchCatalogBody = { error("unused") },
            fetchFileBytes = { url -> fixture.compressedByUrl[url] ?: error("unexpected url $url") },
        )
        manager.downloadRoute(ModelRoute.Direct(fixture.model), wifiOnly = false)
        assertTrue(manager.isRouteReady(ModelRoute.Direct(fixture.model)))
        assertTrue(manager.storageKey("ja", "en", "tiny") in manager.readyKeys.value)
    }

    @Test
    fun localPathsForIncompleteModelThrowsIllegalStateNotNoSuchElement() {
        val context = RuntimeEnvironment.getApplication()
        val manager = BergamotModelManager(context)
        val incomplete = ModelFiles(
            from = "ja", to = "en", architecture = "tiny", version = "1",
            files = listOf(ModelFile("model.jaen.bin", "model", "m.zst", 1L, "", 1L, "")),
            totalBytes = 1L,
        )
        try {
            manager.localPaths(incomplete)
            fail("expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("ja-en"))
        }
    }

    private data class Fixture(
        val model: ModelFiles,
        val compressedByUrl: Map<String, ByteArray>,
    )

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun modelFixture(zeroSizes: Boolean): Fixture {
        val contents = listOf(
            Triple("model.jaen.bin", "model", "model-content-" + "m".repeat(5000)),
            Triple("lex.jaen.bin", "lex", "lex-content-" + "l".repeat(3000)),
            Triple("vocab.jaen.spm", "vocab", "vocab-content-" + "v".repeat(2000)),
        )
        val compressedByUrl = LinkedHashMap<String, ByteArray>()
        val files = contents.map { (name, type, text) ->
            val plain = text.toByteArray(Charsets.UTF_8)
            val compressed = Zstd.compress(plain)
            val location = "main/$name.zst"
            val file = ModelFile(
                name = name,
                fileType = type,
                location = location,
                compressedSize = if (zeroSizes) 0L else compressed.size.toLong(),
                compressedHash = sha256Hex(compressed),
                decompressedSize = if (zeroSizes) 0L else plain.size.toLong(),
                decompressedHash = sha256Hex(plain),
            )
            compressedByUrl[file.url] = compressed
            file
        }
        val model = ModelFiles(
            from = "ja", to = "en", architecture = "tiny", version = "1.0",
            files = files, totalBytes = if (zeroSizes) 0L else files.sumOf { it.transferBytes },
        )
        return Fixture(model, compressedByUrl)
    }

}
