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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import app.walsoup.serifu.book.BookIngestor
import app.walsoup.serifu.book.BookJobStore
import app.walsoup.serifu.ui.design.ActionButton
import app.walsoup.serifu.ui.design.ActionStyle
import app.walsoup.serifu.ui.design.Hairline
import app.walsoup.serifu.ui.design.Serifu
import app.walsoup.serifu.ui.design.TopBar
import com.walsoup.linen.LinenDimens
import com.walsoup.linen.LinenSnackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun BookReaderScreen(
    bookId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val c = Serifu.colors
    val t = Serifu.type
    val scope = rememberCoroutineScope()
    val store = remember(context) { BookJobStore(File(context.filesDir, "books")) }
    val job = remember(bookId) { store.load(bookId) }
    val showOriginal = remember { mutableStateMapOf<Int, Boolean>() }
    var snackbarMessage by remember { mutableStateOf<String?>(null) }
    val exportDone = stringResource(R.string.book_export_done)
    val galleryDoneFmt = stringResource(R.string.book_gallery_done)

    val exportCbzLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.comicbook+zip"),
    ) { uri ->
        if (uri == null || job == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) { BookExporter.exportCbz(context, job, store, uri) }
            if (ok) {
                snackbarMessage = exportDone
            }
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
            if (job != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LinenDimens.ScreenMargin, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ActionButton(
                        text = stringResource(R.string.book_action_export_cbz),
                        onClick = { exportCbzLauncher.launch("${job.title}.cbz") },
                        style = ActionStyle.Tonal,
                        modifier = Modifier.weight(1f),
                    )
                    ActionButton(
                        text = stringResource(R.string.book_action_save_gallery),
                        onClick = {
                            scope.launch {
                                val count = withContext(Dispatchers.IO) {
                                    BookExporter.saveToGallery(context, job, store)
                                }
                                snackbarMessage = galleryDoneFmt.format(count)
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
                    modifier = Modifier.padding(horizontal = LinenDimens.ScreenMargin, vertical = 4.dp),
                )
                Hairline()

                LazyColumn(modifier = Modifier.weight(1f)) {
                    itemsIndexed(job.pageNames, key = { index, name -> "$index-$name" }) { index, pageName ->
                        val showingOriginal = showOriginal[index] == true
                        val outFile = File(store.outDir(job.id), pageName)
                        val inFile = File(store.inDir(job.id), pageName)
                        val targetFile = if (!showingOriginal && outFile.exists()) outFile else inFile
                        BookPageItem(
                            file = targetFile,
                            showingOriginal = showingOriginal,
                            onToggle = { showOriginal[index] = !showingOriginal },
                        )
                    }
                }
            }
        }

        snackbarMessage?.let { msg ->
            LinenSnackbar(
                message = msg,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(LinenDimens.ScreenMargin),
            )
        }
    }
}

@Composable
private fun BookPageItem(
    file: File,
    showingOriginal: Boolean,
    onToggle: () -> Unit,
) {
    val c = Serifu.colors
    val t = Serifu.type
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = file.absolutePath) {
        value = withContext(Dispatchers.IO) {
            if (file.exists()) BookIngestor.decodeSampledBitmap(file, 1600) else null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle),
    ) {
        val bmp = bitmap
        if (bmp != null) {
            val ratio = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()).coerceIn(0.2f, 3f)
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(ratio),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.7f)
                    .background(c.container),
            )
        }
        if (showingOriginal) {
            Text(
                text = stringResource(R.string.book_reader_original_badge),
                style = t.caption,
                color = c.onPrimary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(10.dp)) // was LinenDimens.PillRadius
                    .background(c.primary)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}
