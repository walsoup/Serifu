package app.walsoup.serifu.ui.book

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.walsoup.serifu.R
import app.walsoup.serifu.SerifuApp
import app.walsoup.serifu.book.BookIngestor
import app.walsoup.serifu.book.BookJob
import app.walsoup.serifu.book.BookJobStatus
import app.walsoup.serifu.book.BookJobStore
import app.walsoup.serifu.book.BookTranslationService
import app.walsoup.serifu.ui.components.ExpressiveScreen
import app.walsoup.serifu.ui.components.Hairline
import app.walsoup.serifu.ui.components.Pill
import app.walsoup.serifu.ui.components.SectionTitle
import app.walsoup.serifu.ui.components.Serifu
import app.walsoup.serifu.ui.components.SerifuConfirmDialog
import app.walsoup.serifu.ui.components.SerifuProgressBar
import app.walsoup.serifu.ui.components.SettingLine
import app.walsoup.serifu.ui.components.TopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val ARCHIVE_TYPES = arrayOf(
    "application/zip",
    "application/vnd.comicbook+zip",
    "application/x-cbz",
    "application/octet-stream",
    "application/pdf",
)

@Composable
fun BookLibraryScreen(
    onBack: () -> Unit,
    onOpenBook: (String) -> Unit,
) {
    ExpressiveScreen { BookLibraryContent(onBack, onOpenBook) }
}

@Composable
private fun BookLibraryContent(
    onBack: () -> Unit,
    onOpenBook: (String) -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as SerifuApp
    val c = Serifu.colors
    val t = Serifu.type
    val scope = rememberCoroutineScope()
    val store = remember(context) { BookJobStore(File(context.filesDir, "books")) }
    val runningJobId by BookTranslationService.runningJobId.collectAsStateWithLifecycle()

    // Null until the first read, so a full library does not start out as "No books yet".
    var jobs by remember { mutableStateOf<List<BookJob>?>(null) }
    var deleteTarget by remember { mutableStateOf<BookJob?>(null) }

    val importState by app.bookImport.state.collectAsStateWithLifecycle()
    val importing = importState.running
    val notice = importState.notice
    // A notice has done its job once the library is left. Turning the phone is not leaving.
    val activity = LocalActivity.current
    DisposableEffect(app, activity) {
        onDispose {
            if (activity?.isChangingConfigurations != true) app.bookImport.clearNotice()
        }
    }

    suspend fun reload() {
        jobs = withContext(Dispatchers.IO) { store.listAll() }
    }

    // The progress notification carries the Cancel button, and Android 13+ hides it until
    // allowed. Translation runs either way, so the answer is not awaited.
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {}

    fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Asked now and not after the import: by then this screen may be gone.
    fun import(ingest: () -> BookJob?) {
        askForNotifications()
        app.bookImport.start(ingest) { id -> BookTranslationService.start(app, id) }
    }

    fun resume(id: String) {
        app.bookImport.clearNotice()
        askForNotifications()
        BookTranslationService.start(context, id)
    }

    LaunchedEffect(runningJobId, importing) {
        reload()
        while (runningJobId != null) {
            delay(800)
            reload()
        }
    }

    val imagesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) import { BookIngestor.ingestImages(app, uris, store) }
    }

    val folderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri != null) import { BookIngestor.ingestFolder(app, treeUri, store) }
    }

    val archiveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            import {
                when {
                    BookIngestor.isPdfUri(app, uri) -> BookIngestor.ingestPdf(app, uri, store)
                    BookIngestor.isCbzUri(app, uri) -> BookIngestor.ingestCbz(app, uri, store)
                    else -> null
                }
            }
        }
    }

    // Books come in one at a time, so the rows wait while one does.
    fun pick(open: () -> Unit): (() -> Unit)? = if (importing) null else open

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
            .safeDrawingPadding()
            .padding(horizontal = Serifu.margin),
    ) {
        item(key = "header") {
            TopBar(
                onBack = onBack,
                title = stringResource(R.string.book_library_title),
            )
            SectionTitle(stringResource(R.string.book_section_import))
            Hairline()
            SettingLine(
                label = stringResource(R.string.book_import_cbz_pdf),
                value = stringResource(R.string.book_pick_file),
                emphasis = true,
                onClick = pick { archiveLauncher.launch(ARCHIVE_TYPES) },
            )
            SettingLine(
                label = stringResource(R.string.book_import_folder),
                value = stringResource(R.string.book_pick_folder),
                onClick = pick { folderLauncher.launch(null) },
            )
            SettingLine(
                label = stringResource(R.string.book_import_images),
                value = stringResource(R.string.book_pick_pages),
                onClick = pick { imagesLauncher.launch(arrayOf("image/*")) },
            )
            val message = if (importing) R.string.book_importing else notice
            if (message != null) {
                Text(
                    text = stringResource(message),
                    style = t.caption,
                    color = if (notice == R.string.book_import_failed) c.primaryText else c.textSecondary,
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (importing) {
                Spacer(Modifier.height(8.dp))
                SerifuProgressBar(progress = null)
            }
            SectionTitle(stringResource(R.string.book_section_library))
            Hairline()
        }

        if (jobs?.isEmpty() == true) {
            item(key = "empty") {
                Text(
                    text = stringResource(R.string.book_library_empty),
                    style = t.caption,
                    color = c.textSecondary,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            }
        } else {
            items(jobs.orEmpty(), key = { it.id }) { job ->
                // The file can still say RUNNING after the process died; only the service knows.
                val isRunning = runningJobId == job.id
                BookJobRow(
                    job = job,
                    isRunning = isRunning,
                    onOpen = { onOpenBook(job.id) },
                    onCancel = { BookTranslationService.cancel(context) },
                    onResume = { resume(job.id) },
                    onDelete = { deleteTarget = job },
                )
                Hairline()
            }
        }

        item(key = "bottom_spacer") {
            Spacer(Modifier.height(24.dp))
        }
    }

    deleteTarget?.let { target ->
        SerifuConfirmDialog(
            title = stringResource(R.string.book_delete_title),
            text = stringResource(R.string.book_delete_body, target.title),
            confirmLabel = stringResource(R.string.book_action_delete),
            onConfirm = {
                if (runningJobId == target.id) {
                    BookTranslationService.cancel(context)
                }
                deleteTarget = null
                app.bookImport.clearNotice()
                scope.launch {
                    withContext(Dispatchers.IO) { store.delete(target.id) }
                    reload()
                }
            },
            onDismiss = { deleteTarget = null },
        )
    }
}

@Composable
private fun BookJobRow(
    job: BookJob,
    isRunning: Boolean,
    onOpen: () -> Unit,
    onCancel: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
) {
    val c = Serifu.colors
    val t = Serifu.type
    val statusText = when {
        isRunning -> stringResource(R.string.book_status_running, job.completedCount, job.totalPages)
        job.isDone -> pluralStringResource(R.plurals.book_status_done, job.totalPages, job.totalPages)
        job.status == BookJobStatus.FAILED -> stringResource(R.string.book_status_failed, job.completedCount, job.totalPages)
        else -> stringResource(R.string.book_status_paused, job.completedCount, job.totalPages)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                enabled = job.completedCount > 0,
                onClickLabel = stringResource(R.string.book_action_open),
                role = Role.Button,
                onClick = onOpen,
            )
            .padding(vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = job.title,
                    style = t.body,
                    color = c.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = statusText,
                    style = t.monoSmall,
                    color = if (isRunning) c.primaryText else c.textSecondary,
                )
                if (!isRunning && job.status == BookJobStatus.FAILED && job.errorMessage != null) {
                    Text(
                        text = job.errorMessage,
                        style = t.caption,
                        color = c.textSecondary,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isRunning) {
                    Pill(
                        text = stringResource(R.string.book_action_cancel),
                        selected = false,
                        onClick = onCancel,
                    )
                } else if (job.canResume) {
                    Pill(
                        text = stringResource(R.string.book_action_resume),
                        selected = true,
                        onClick = onResume,
                    )
                } else {
                    Pill(
                        text = stringResource(R.string.book_action_open),
                        selected = true,
                        onClick = onOpen,
                    )
                }
                Pill(
                    text = stringResource(R.string.book_action_delete),
                    selected = false,
                    onClick = onDelete,
                )
            }
        }
        if (isRunning && job.totalPages > 0) {
            Spacer(Modifier.height(8.dp))
            SerifuProgressBar(
                progress = (job.completedCount.toFloat() / job.totalPages.toFloat()).coerceIn(0f, 1f),
            )
        }
    }
}
