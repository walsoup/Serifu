package app.walsoup.serifu.ui.book

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.walsoup.serifu.R
import app.walsoup.serifu.book.BookIngestor
import app.walsoup.serifu.book.BookJob
import app.walsoup.serifu.book.BookJobStatus
import app.walsoup.serifu.book.BookJobStore
import app.walsoup.serifu.book.BookTranslationService
import app.walsoup.serifu.ui.design.ActionButton
import app.walsoup.serifu.ui.design.ActionStyle
import app.walsoup.serifu.ui.design.Hairline
import app.walsoup.serifu.ui.design.Serifu
import app.walsoup.serifu.ui.design.TopBar
import com.walsoup.linen.ConfirmDialog
import com.walsoup.linen.EmptyState
import com.walsoup.linen.LinenDimens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun BookLibraryScreen(
    onBack: () -> Unit,
    onOpenBook: (String) -> Unit,
) {
    val context = LocalContext.current
    val c = Serifu.colors
    val t = Serifu.type
    val scope = rememberCoroutineScope()
    val store = remember(context) { BookJobStore(File(context.filesDir, "books")) }
    val runningJobId by BookTranslationService.runningJobId.collectAsStateWithLifecycle()

    var jobs by remember { mutableStateOf<List<BookJob>>(emptyList()) }
    var deleteTarget by remember { mutableStateOf<BookJob?>(null) }

    fun reload() {
        jobs = store.listAll()
    }

    LaunchedEffect(Unit) { reload() }
    LaunchedEffect(runningJobId) {
        reload()
        while (runningJobId != null) {
            delay(800)
            reload()
        }
    }

    val imagesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val job = withContext(Dispatchers.IO) { BookIngestor.ingestImages(context, uris, store) }
            if (job != null) {
                BookTranslationService.start(context, job.id)
                reload()
            }
        }
    }

    val folderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val job = withContext(Dispatchers.IO) { BookIngestor.ingestFolder(context, treeUri, store) }
            if (job != null) {
                BookTranslationService.start(context, job.id)
                reload()
            }
        }
    }

    val archiveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val job = withContext(Dispatchers.IO) {
                when {
                    BookIngestor.isPdfUri(context, uri) -> BookIngestor.ingestPdf(context, uri, store)
                    BookIngestor.isCbzUri(context, uri) -> BookIngestor.ingestCbz(context, uri, store)
                    else -> null
                }
            }
            if (job != null) {
                BookTranslationService.start(context, job.id)
                reload()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
            .systemBarsPadding(),
    ) {
        TopBar(
            onBack = onBack,
            title = stringResource(R.string.book_library_title),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LinenDimens.ScreenMargin, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ActionButton(
                text = stringResource(R.string.book_import_images),
                onClick = { imagesLauncher.launch(arrayOf("image/*")) },
                style = ActionStyle.Tonal,
                modifier = Modifier.weight(1f),
            )
            ActionButton(
                text = stringResource(R.string.book_import_folder),
                onClick = { folderLauncher.launch(null) },
                style = ActionStyle.Tonal,
                modifier = Modifier.weight(1f),
            )
            ActionButton(
                text = stringResource(R.string.book_import_cbz_pdf),
                onClick = {
                    archiveLauncher.launch(
                        arrayOf(
                            "application/zip",
                            "application/vnd.comicbook+zip",
                            "application/x-cbz",
                            "application/octet-stream",
                            "application/pdf",
                        ),
                    )
                },
                style = ActionStyle.Primary,
                modifier = Modifier.weight(1f),
            )
        }
        Hairline()

        if (jobs.isEmpty()) {
            EmptyState(
                text = stringResource(R.string.book_library_empty),
                modifier = Modifier.weight(1f),
            )
        } else {
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(jobs, key = { it.id }) { job ->
                    val isRunning = runningJobId == job.id || job.status == BookJobStatus.RUNNING
                    BookJobRow(
                        job = job,
                        isRunning = isRunning,
                        onOpen = { onOpenBook(job.id) },
                        onCancel = { BookTranslationService.cancel(context) },
                        onResume = { BookTranslationService.start(context, job.id) },
                        onDelete = { deleteTarget = job },
                    )
                    Hairline()
                }
            }
        }
    }

    deleteTarget?.let { target ->
        ConfirmDialog(
            title = stringResource(R.string.book_delete_title),
            text = stringResource(R.string.book_delete_body, target.title),
            confirmLabel = stringResource(R.string.book_action_delete),
            onConfirm = {
                if (runningJobId == target.id) {
                    BookTranslationService.cancel(context)
                }
                store.delete(target.id)
                deleteTarget = null
                reload()
            },
            onDismiss = { deleteTarget = null },
            destructive = true,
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
        job.isDone -> stringResource(R.string.book_status_done, job.totalPages)
        job.status == BookJobStatus.FAILED -> stringResource(R.string.book_status_failed, job.completedCount, job.totalPages)
        else -> stringResource(R.string.book_status_paused, job.completedCount, job.totalPages)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = job.completedCount > 0, onClick = onOpen)
            .padding(horizontal = LinenDimens.ScreenMargin, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = job.title,
                style = t.title,
                color = c.text,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = statusText,
                style = t.monoSmall,
                color = if (isRunning) c.primary else c.textSecondary,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (isRunning) {
                ActionButton(
                    text = stringResource(R.string.book_action_cancel),
                    onClick = onCancel,
                    style = ActionStyle.Tonal,
                )
            } else if (job.canResume && !job.isDone) {
                ActionButton(
                    text = stringResource(R.string.book_action_resume),
                    onClick = onResume,
                    style = ActionStyle.Tonal,
                )
            }
            if (job.completedCount > 0) {
                ActionButton(
                    text = stringResource(R.string.book_action_open),
                    onClick = onOpen,
                    style = ActionStyle.Tonal,
                )
            }
            ActionButton(
                text = stringResource(R.string.book_action_delete),
                onClick = onDelete,
                style = ActionStyle.Ghost,
            )
        }
    }
}
