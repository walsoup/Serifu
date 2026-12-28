package app.walsoup.serifu.ui.book

import android.content.res.Resources
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.walsoup.serifu.R
import app.walsoup.serifu.book.BookExporter
import app.walsoup.serifu.book.BookJob
import app.walsoup.serifu.book.BookJobStatus
import app.walsoup.serifu.book.BookJobStore
import app.walsoup.serifu.ui.components.ActionButton
import app.walsoup.serifu.ui.components.ActionStyle
import app.walsoup.serifu.ui.components.ExpressiveScreen
import app.walsoup.serifu.ui.components.Hairline
import app.walsoup.serifu.ui.components.Serifu
import app.walsoup.serifu.ui.components.SerifuProgressBar
import app.walsoup.serifu.ui.components.TopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val BOOK_PAGE_CONTENT_TYPE = "book-page"
private const val JOB_POLL_INTERVAL_MS = 1500L

/** Only guards layout against degenerate images; webtoon strips are legitimately very tall. */
private const val MIN_PAGE_RATIO = 0.02f

/** Stands in for a page whose real shape is not known yet. */
private const val UNKNOWN_PAGE_RATIO = 0.7f

private fun pageRatio(bitmap: Bitmap): Float =
    (bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()).coerceIn(MIN_PAGE_RATIO, 3f)

/** One export at a time, so a second tap cannot save the book twice. Outlives a rotation. */
internal class BookExportModel : ViewModel() {
    var running by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    /** [export] writes the files off the main thread and returns what to tell the user. */
    fun start(export: () -> String) {
        if (running) return
        running = true
        viewModelScope.launch {
            message = withContext(Dispatchers.IO) { export() }
            running = false
        }
    }
}

private fun cbzMessage(resources: Resources, saved: Int, total: Int): String = when (saved) {
    0 -> resources.getString(R.string.book_export_failed)
    total -> resources.getString(R.string.book_export_done)
    else -> resources.getString(R.string.book_export_partial, saved, total)
}

private fun galleryMessage(resources: Resources, saved: Int): String =
    if (saved == 0) {
        resources.getString(R.string.book_export_failed)
    } else {
        resources.getQuantityString(R.plurals.book_gallery_done, saved, saved)
    }

@Composable
fun BookReaderScreen(
    bookId: String,
    onBack: () -> Unit,
) {
    ExpressiveScreen { BookReaderContent(bookId, onBack) }
}

@Composable
private fun BookReaderContent(
    bookId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val resources = LocalResources.current
    val c = Serifu.colors
    val t = Serifu.type
    val store = remember(context) { BookJobStore(File(context.filesDir, "books")) }
    val exports: BookExportModel = viewModel { BookExportModel() }
    val pageCache = remember { PageDisplayCache() }
    DisposableEffect(pageCache, bookId) {
        onDispose { pageCache.evictAll() }
    }
    val job by produceState<BookJob?>(initialValue = null, bookId, store) {
        value = withContext(Dispatchers.IO) { store.load(bookId) }
        // Live translation progress: while the translation service is running
        // this job, poll its file on Dispatchers.IO. A change in
        // `completedPages` recomposes the reader and flips finished pages to
        // their translated files. Terminal jobs cannot advance in the
        // background, so polling stops instead of spinning for the reader's
        // whole lifetime.
        while (isActive) {
            val current = value
            if (current != null &&
                current.status != BookJobStatus.RUNNING &&
                current.status != BookJobStatus.QUEUED
            ) {
                break
            }
            delay(JOB_POLL_INTERVAL_MS)
            val refreshed = withContext(Dispatchers.IO) { store.load(bookId) }
            if (refreshed != value) value = refreshed
        }
    }
    // Keyed by stable pageName, not list index, so reloads/reorders cannot
    // mislabel which pages are showing their original.
    var originals by rememberSaveable { mutableStateOf(emptySet<String>()) }
    // Shapes of the pages seen so far. A placeholder with the real height keeps the list
    // from jumping, and keeps the place in a long strip through a rotation.
    val ratios = rememberSaveable { HashMap<String, Float>() }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(exports.message) {
        exports.message?.let { message ->
            snackbar.showSnackbar(message)
            exports.message = null
        }
    }

    val exportCbzLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.comicbook+zip"),
    ) { uri ->
        if (uri != null) {
            exports.start {
                // Read again: after a rotation in the picker this screen has no job yet.
                val current = store.load(bookId)
                val saved = if (current == null) 0 else BookExporter.exportCbz(appContext, current, store, uri)
                cbzMessage(resources, saved, current?.totalPages ?: 0)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
            .safeDrawingPadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopBar(
                onBack = onBack,
                title = job?.title ?: stringResource(R.string.book_library_title),
            )
            val loaded = job
            if (loaded != null) {
                val inDirPath = remember(store, loaded.id) { store.inDir(loaded.id).absolutePath }
                val outDirPath = remember(store, loaded.id) { store.outDir(loaded.id).absolutePath }
                LazyColumn(modifier = Modifier.weight(1f)) {
                    // Scrolls away with the pages, so reading gets the whole screen.
                    item(key = "actions", contentType = "actions") {
                        BookActions(
                            enabled = loaded.completedCount > 0,
                            running = exports.running,
                            onExportCbz = { exportCbzLauncher.launch("${loaded.title}.cbz") },
                            onSaveToGallery = {
                                exports.start {
                                    galleryMessage(resources, BookExporter.saveToGallery(appContext, loaded, store))
                                }
                            },
                        )
                    }
                    itemsIndexed(
                        items = loaded.pageNames,
                        // Books imported before 1.0.0 can hold two pages with one name.
                        key = { index, name -> "$index|$name" },
                        contentType = { _, _ -> BOOK_PAGE_CONTENT_TYPE },
                    ) { index, pageName ->
                        BookPageItem(
                            inDirPath = inDirPath,
                            outDirPath = outDirPath,
                            pageName = pageName,
                            pageLabel = stringResource(R.string.book_reader_page, index + 1, loaded.totalPages),
                            showingOriginal = pageName in originals,
                            // In-memory job state, not a File.exists() check:
                            // this is what flips a page to its translated file
                            // when live translation finishes while reading.
                            translatedAvailable = index in loaded.completedPages,
                            cache = pageCache,
                            ratios = ratios,
                            onToggle = {
                                originals = if (pageName in originals) originals - pageName else originals + pageName
                            },
                        )
                    }
                }
            } else {
                // Loading placeholder while produceState loads the job, so
                // opening the reader does not flash a blank body.
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = c.primary)
                }
            }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(Serifu.margin),
        ) { data ->
            Snackbar(
                containerColor = c.text,
                contentColor = c.bg,
                shape = RoundedCornerShape(Serifu.radiusControl),
            ) {
                Text(data.visuals.message, style = t.body, color = c.bg)
            }
        }
    }
}

@Composable
private fun BookActions(
    enabled: Boolean,
    running: Boolean,
    onExportCbz: () -> Unit,
    onSaveToGallery: () -> Unit,
) {
    val c = Serifu.colors
    val t = Serifu.type
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Serifu.margin, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionButton(
                text = stringResource(R.string.book_action_export_cbz),
                onClick = onExportCbz,
                enabled = enabled && !running,
                style = ActionStyle.Tonal,
                modifier = Modifier.weight(1f),
            )
            ActionButton(
                text = stringResource(R.string.book_action_save_gallery),
                onClick = onSaveToGallery,
                enabled = enabled && !running,
                style = ActionStyle.Tonal,
                modifier = Modifier.weight(1f),
            )
        }
        if (running) {
            SerifuProgressBar(
                progress = null,
                modifier = Modifier.padding(horizontal = Serifu.margin, vertical = 4.dp),
            )
        }
        Text(
            text = stringResource(R.string.book_reader_tap_hint),
            style = t.caption,
            color = c.textSecondary,
            modifier = Modifier.padding(horizontal = Serifu.margin, vertical = 4.dp),
        )
        Hairline()
    }
}

/** What the reader has for one page: its picture, or that the file cannot be shown. */
private class LoadedPage(val bitmap: Bitmap?, val unreadable: Boolean = false)

@Composable
private fun BookPageItem(
    inDirPath: String,
    outDirPath: String,
    pageName: String,
    pageLabel: String,
    showingOriginal: Boolean,
    translatedAvailable: Boolean,
    cache: PageDisplayCache,
    ratios: MutableMap<String, Float>,
    onToggle: () -> Unit,
) {
    val c = Serifu.colors
    val t = Serifu.type
    // File resolution, disk I/O, and decode all happen inside the loader on
    // Dispatchers.IO. produceState restarts it whenever the toggle or the
    // live translation state changes, and cancels the stale load when this
    // item leaves composition or its keys change. A page still in memory shows at once.
    val cached = remember(cache, inDirPath, outDirPath, pageName) {
        cache.get(
            pageDisplayFile(inDirPath, outDirPath, pageName, showingOriginal, translatedAvailable).absolutePath,
        )
    }
    val page by produceState(
        initialValue = LoadedPage(cached),
        cache,
        inDirPath,
        outDirPath,
        pageName,
        showingOriginal,
        translatedAvailable,
    ) {
        val loaded = loadPageDisplayBitmap(
            inDirPath = inDirPath,
            outDirPath = outDirPath,
            pageName = pageName,
            showingOriginal = showingOriginal,
            translatedAvailable = translatedAvailable,
            cache = cache,
        )
        if (loaded != null) ratios[pageName] = pageRatio(loaded)
        value = LoadedPage(loaded, unreadable = loaded == null)
    }
    val bitmap = page.bitmap
    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            // Until a page is translated there is only the original to show.
            .clickable(
                enabled = translatedAvailable,
                onClickLabel = stringResource(
                    if (showingOriginal) R.string.book_reader_show_translation else R.string.book_reader_show_original,
                ),
                role = Role.Button,
                onClick = onToggle,
            ),
    ) {
        if (bitmap != null && imageBitmap != null) {
            Image(
                bitmap = imageBitmap,
                contentDescription = pageLabel,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(pageRatio(bitmap)),
            )
        } else {
            // Loading placeholder while the page decodes: a page-shaped
            // surface so the list does not flash blank or jump.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(ratios[pageName] ?: UNKNOWN_PAGE_RATIO)
                    .background(c.container)
                    .semantics { contentDescription = pageLabel },
                contentAlignment = Alignment.Center,
            ) {
                if (page.unreadable) {
                    Text(
                        text = stringResource(R.string.book_reader_page_unreadable),
                        style = t.body,
                        color = c.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(Serifu.margin),
                    )
                } else {
                    CircularProgressIndicator(color = c.primary)
                }
            }
        }
        val badge = when {
            showingOriginal -> R.string.book_reader_original_badge
            !translatedAvailable -> R.string.book_reader_pending_badge
            else -> null
        }
        if (badge != null) {
            Text(
                text = stringResource(badge),
                style = t.caption,
                color = if (showingOriginal) c.onPrimary else c.textSecondary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (showingOriginal) c.primary else c.container)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}
