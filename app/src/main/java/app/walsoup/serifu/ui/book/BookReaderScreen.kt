package app.walsoup.serifu.ui.book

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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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
import app.walsoup.serifu.ui.components.TopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val BOOK_PAGE_CONTENT_TYPE = "book-page"
private const val JOB_POLL_INTERVAL_MS = 1500L
private const val SNACKBAR_MS = 4000L

/** Only guards layout against degenerate images; webtoon strips are legitimately very tall. */
private const val MIN_PAGE_RATIO = 0.02f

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
    val c = Serifu.colors
    val t = Serifu.type
    val scope = rememberCoroutineScope()
    val store = remember(context) { BookJobStore(File(context.filesDir, "books")) }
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
    val showOriginal = remember { mutableStateMapOf<String, Boolean>() }
    var snackbarMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(snackbarMessage) {
        if (snackbarMessage != null) {
            delay(SNACKBAR_MS)
            snackbarMessage = null
        }
    }
    val exportDone = stringResource(R.string.book_export_done)
    val exportFailed = stringResource(R.string.book_export_failed)
    val galleryDoneFmt = stringResource(R.string.book_gallery_done)
    val originalBadge = stringResource(R.string.book_reader_original_badge)

    val exportCbzLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.comicbook+zip"),
    ) { uri ->
        val current = job
        if (uri == null || current == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) { BookExporter.exportCbz(context, current, store, uri) }
            snackbarMessage = if (ok) exportDone else exportFailed
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
            .systemBarsPadding(),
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Serifu.margin, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ActionButton(
                        text = stringResource(R.string.book_action_export_cbz),
                        onClick = { exportCbzLauncher.launch("${loaded.title}.cbz") },
                        style = ActionStyle.Tonal,
                        modifier = Modifier.weight(1f),
                    )
                    ActionButton(
                        text = stringResource(R.string.book_action_save_gallery),
                        onClick = {
                            scope.launch {
                                val count = withContext(Dispatchers.IO) {
                                    BookExporter.saveToGallery(context, loaded, store)
                                }
                                snackbarMessage = if (count > 0) galleryDoneFmt.format(count) else exportFailed
                            }
                        },
                        style = ActionStyle.Tonal,
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    text = stringResource(R.string.book_reader_tap_hint),
                    style = t.caption,
                    color = c.textSecondary,
                    modifier = Modifier.padding(horizontal = Serifu.margin, vertical = 4.dp),
                )
                Hairline()

                LazyColumn(modifier = Modifier.weight(1f)) {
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
                            showingOriginal = showOriginal[pageName] == true,
                            // In-memory job state, not a File.exists() check:
                            // this is what flips a page to its translated file
                            // when live translation finishes while reading.
                            translatedAvailable = index in loaded.completedPages,
                            cache = pageCache,
                            originalBadge = originalBadge,
                            onToggle = { showOriginal[pageName] = !(showOriginal[pageName] == true) },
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

        snackbarMessage?.let { msg ->
            Snackbar(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(Serifu.margin),
                containerColor = c.text,
                contentColor = c.bg,
                shape = RoundedCornerShape(Serifu.radiusControl),
            ) {
                Text(msg, style = t.body, color = c.bg)
            }
        }
    }
}

@Composable
private fun BookPageItem(
    inDirPath: String,
    outDirPath: String,
    pageName: String,
    showingOriginal: Boolean,
    translatedAvailable: Boolean,
    cache: PageDisplayCache,
    originalBadge: String,
    onToggle: () -> Unit,
) {
    val c = Serifu.colors
    val t = Serifu.type
    // File resolution, disk I/O, and decode all happen inside the loader on
    // Dispatchers.IO. produceState restarts it whenever the toggle or the
    // live translation state changes, and cancels the stale load when this
    // item leaves composition or its keys change.
    val bitmap by produceState<Bitmap?>(
        initialValue = null,
        cache,
        inDirPath,
        outDirPath,
        pageName,
        showingOriginal,
        translatedAvailable,
    ) {
        value = loadPageDisplayBitmap(
            inDirPath = inDirPath,
            outDirPath = outDirPath,
            pageName = pageName,
            showingOriginal = showingOriginal,
            translatedAvailable = translatedAvailable,
            cache = cache,
        )
    }
    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle),
    ) {
        val bmp = bitmap
        if (bmp != null && imageBitmap != null) {
            val ratio = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()).coerceIn(MIN_PAGE_RATIO, 3f)
            Image(
                bitmap = imageBitmap,
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(ratio),
            )
        } else {
            // Loading placeholder while the page decodes: a page-shaped
            // surface so the list does not flash blank or jump.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.7f)
                    .background(c.container),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = c.primary)
            }
        }
        if (showingOriginal) {
            Text(
                text = originalBadge,
                style = t.caption,
                color = c.onPrimary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.primary)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}
