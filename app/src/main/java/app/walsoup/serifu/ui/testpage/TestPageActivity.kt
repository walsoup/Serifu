package app.walsoup.serifu.ui.testpage

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.walsoup.serifu.R
import app.walsoup.serifu.SerifuApp
import app.serifu.core.coordinator.Event
import app.serifu.core.model.SourceLanguage
import app.serifu.core.model.TriggerMode
import app.walsoup.serifu.ml.LanguageModelManager
import app.walsoup.serifu.service.EventRouter
import app.walsoup.serifu.service.SerifuAccessibilityService
import app.walsoup.serifu.settings.Settings
import app.walsoup.serifu.ui.components.ActionButton
import app.walsoup.serifu.ui.components.ActionStyle
import app.walsoup.serifu.ui.components.ExpressiveScreen
import app.walsoup.serifu.ui.components.Hairline
import app.walsoup.serifu.ui.components.Pill
import app.walsoup.serifu.ui.components.Serifu
import app.walsoup.serifu.ui.components.SerifuConfirmDialog
import app.walsoup.serifu.ui.components.SerifuProgressBar
import app.walsoup.serifu.ui.components.targetName
import app.walsoup.serifu.ui.theme.ExpressiveSerifuTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class TestPageActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val startBottom = intent.getBooleanExtra(EXTRA_START_BOTTOM, false)
        val finishSetup = intent.getBooleanExtra(EXTRA_FINISH_SETUP, false)
        val requestedLanguage = when (intent.getStringExtra(EXTRA_LANGUAGE)) {
            "ja" -> SourceLanguage.JA
            "ko" -> SourceLanguage.KO
            "zh" -> SourceLanguage.ZH
            else -> null
        }

        setContent {
            ExpressiveSerifuTheme {
                ReaderPage(
                    startBottom = startBottom,
                    requestedLanguage = requestedLanguage,
                    finishSetup = finishSetup,
                    onBack = { finish() },
                    onEnableAccessibility = { SerifuApp.openAccessibilitySettings(this) },
                    onFinishSetup = {
                        setResult(Activity.RESULT_OK)
                        finish()
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (application as? SerifuApp)?.let { app ->
            app.checkAccessibilityService()
            app.readerPresence.value = EventRouter.State(
                foregroundPackage = packageName,
                obscured = false,
                reader = true,
            )
        }
        val service = SerifuAccessibilityService.instance
        if (service != null && service.coordinator != null) {
            val serifuApp = application as? SerifuApp
            service.coordinator?.pushSettings(serifuApp?.settingsRepository?.settings?.value ?: Settings())
            service.coordinator?.onScreenOn()
            service.coordinator?.send(Event.ForegroundChanged(isReader = true))
        }
    }

    override fun onPause() {
        super.onPause()
        (application as? SerifuApp)?.let { app ->
            app.readerPresence.value = app.readerPresence.value.copy(reader = false)
        }
    }

    companion object {
        const val EXTRA_START_BOTTOM = "serifu.startBottom"
        const val EXTRA_LANGUAGE = "serifu.language"
        const val EXTRA_FINISH_SETUP = "serifu.extra.FINISH_SETUP"
    }
}

private const val TEST_PAGE_SCROLL_SOURCE = "testpage"
private const val COORDINATOR_POLL_MS = 250L

/** The stick comic is drawn in these. Readers of anything else get the Japanese page. */
private val SAMPLE_LANGUAGES = listOf(SourceLanguage.JA, SourceLanguage.KO, SourceLanguage.ZH)

private fun coordinatorConnected(): Boolean = SerifuAccessibilityService.instance?.coordinator != null

/**
 * The overlay takes the language it reads from settings, so trying a sample has to change it
 * there. This remembers what the user had and puts it back when the page is left.
 */
private class BorrowedLanguage(private val app: SerifuApp?) {
    /** The user's own language while a sample stands in for it, else null. */
    var own by mutableStateOf<SourceLanguage?>(null)
        private set
    private var sample: SourceLanguage? = null

    suspend fun borrow(language: SourceLanguage, alsoChange: (Settings) -> Settings = { it }) {
        val repository = app?.settingsRepository ?: return
        if (own == null) own = repository.settings.value?.sourceLanguage
        sample = language
        repository.update { alsoChange(it.copy(sourceLanguage = language)) }
    }

    fun giveBack() {
        val serifu = app ?: return
        val back = own ?: return
        val lent = sample
        own = null
        sample = null
        serifu.appScope.launch {
            // Another language picked in the meantime is the user's choice and stays.
            serifu.settingsRepository.update {
                if (it.sourceLanguage == lent) it.copy(sourceLanguage = back) else it
            }
        }
    }
}

@Composable
internal fun ReaderPage(
    startBottom: Boolean,
    requestedLanguage: SourceLanguage?,
    onBack: () -> Unit,
    onEnableAccessibility: () -> Unit,
    finishSetup: Boolean = false,
    onFinishSetup: () -> Unit = {},
) {
    val context = LocalContext.current
    val app = context.applicationContext as? SerifuApp
    val scope = rememberCoroutineScope()
    val settingsState by (app?.settingsRepository?.settings ?: MutableStateFlow(Settings()))
        .collectAsState(initial = Settings())
    val settings = settingsState ?: Settings()
    val isServiceActive by (app?.isServiceActive ?: MutableStateFlow(true))
        .collectAsState(initial = true)
    val downloadedCodes by LanguageModelManager.downloadedCodes.collectAsState()
    val inProgressCodes by LanguageModelManager.inProgressCodes.collectAsState()
    LaunchedEffect(Unit) {
        LanguageModelManager.refreshDownloaded()
    }
    // The hide/show hint lives in a toast shown once, not in a permanent header row.
    val sampleToolbarTip = stringResource(R.string.sample_toolbar_tip)
    var tipToastShown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!tipToastShown) {
            tipToastShown = true
            Toast.makeText(context, sampleToolbarTip, Toast.LENGTH_LONG).show()
        }
    }
    val borrowed = remember { BorrowedLanguage(app) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { borrowed.giveBack() }
    var viewMode by rememberSaveable {
        // The manga is Japanese, so whoever reads Korean or Chinese starts on the stick comic.
        val reading = app?.settingsRepository?.settings?.value?.sourceLanguage
        val otherScript = reading == SourceLanguage.KO || reading == SourceLanguage.ZH
        mutableStateOf(
            if (requestedLanguage != null || startBottom || otherScript) {
                MangaViewMode.STICK_SAMPLE
            } else {
                MangaViewMode.BLACK_JACK
            },
        )
    }
    val mangaListState = rememberLazyListState()
    // A requested language (the pipeline test) wins. Otherwise follow the user's script,
    // and a pill choice sticks for this page without rewriting settings on open.
    var chosenLanguage by rememberSaveable { mutableStateOf(requestedLanguage) }
    val selectedLanguage = if (viewMode == MangaViewMode.BLACK_JACK) {
        SourceLanguage.JA
    } else {
        (chosenLanguage ?: borrowed.own ?: settings.sourceLanguage)
            .takeIf { it in SAMPLE_LANGUAGES } ?: SourceLanguage.JA
    }
    var showToolbar by rememberSaveable { mutableStateOf(true) }
    var showCellularConfirm by remember { mutableStateOf(false) }
    var pendingCellularCodes by remember { mutableStateOf(emptySet<String>()) }
    // The service counts as on a moment before it has connected, and nothing else on this
    // page changes when it does.
    val coordinatorReady by produceState(coordinatorConnected(), isServiceActive) {
        value = coordinatorConnected()
        while (isServiceActive && !value) {
            kotlinx.coroutines.delay(COORDINATOR_POLL_MS)
            value = coordinatorConnected()
        }
    }
    val neededCodes = listOf(selectedLanguage.tag, settings.targetLanguage).distinct()
    val missingCodes = neededCodes.filter { it !in downloadedCodes }
    val downloading = neededCodes.any { it in inProgressCodes }
    val usingMlKit = settings.activeEngine.usingMlKit
    val c = Serifu.colors
    val scroll = rememberScrollState()
    // Compose sample pages do not reliably emit TYPE_VIEW_SCROLLED while window
    // content retrieval is off, so pixel deltas go through trackScroll (not
    // hideForGesture). The coordinator source lock drops duplicate a11y deltas.
    LaunchedEffect(Unit) {
        var last = scroll.value
        snapshotFlow { scroll.value }.collect { value ->
            val dy = value - last
            last = value
            if (dy != 0) {
                SerifuAccessibilityService.instance?.coordinator?.trackScroll(0, dy, TEST_PAGE_SCROLL_SOURCE)
            }
        }
    }
    LaunchedEffect(Unit) {
        var lastIndex = mangaListState.firstVisibleItemIndex
        var lastOffset = mangaListState.firstVisibleItemScrollOffset
        snapshotFlow {
            mangaListState.firstVisibleItemIndex to mangaListState.firstVisibleItemScrollOffset
        }.collect { (index, offset) ->
            val itemSize = mangaListState.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 0
            val dy = (index - lastIndex) * itemSize + (offset - lastOffset)
            lastIndex = index
            lastOffset = offset
            if (dy != 0) {
                SerifuAccessibilityService.instance?.coordinator?.trackScroll(0, dy, TEST_PAGE_SCROLL_SOURCE)
            }
        }
    }
    if (startBottom) {
        LaunchedEffect(Unit) {
            repeat(20) {
                kotlinx.coroutines.delay(200)
                val max = scroll.maxValue
                if (max > 0) {
                    scroll.scrollTo(max)
                    return@LaunchedEffect
                }
            }
        }
    }
    val onTranslate: () -> Unit = {
        val service = SerifuAccessibilityService.instance
        if (isServiceActive && service?.coordinator != null) {
            showToolbar = false
            scope.launch {
                borrowed.borrow(selectedLanguage) { current ->
                    if (current.mode == TriggerMode.OFF) current.copy(mode = TriggerMode.MANUAL) else current
                }
                kotlinx.coroutines.delay(350)
                service.coordinator?.onPillTap()
            }
        } else if (!isServiceActive) {
            onEnableAccessibility()
        }
    }

    if (showCellularConfirm) {
        val cellularMb = pendingCellularCodes.sumOf { code ->
            LanguageModelManager.ALL_PACKS.firstOrNull { it.code == code }?.sizeMb ?: 30
        }
        SerifuConfirmDialog(
            title = stringResource(R.string.sample_cellular_title, cellularMb),
            text = stringResource(R.string.sample_cellular_body),
            confirmLabel = stringResource(R.string.download),
            onConfirm = {
                showCellularConfirm = false
                if (app != null) {
                    LanguageModelManager.startDownload(app.appScope, pendingCellularCodes, false, context)
                }
            },
            onDismiss = { showCellularConfirm = false },
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)),
    ) {
        AnimatedVisibility(
            visible = showToolbar,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(c.bg)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(48.dp)
                            .clickable(role = Role.Button, onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_back),
                            contentDescription = stringResource(R.string.back),
                            tint = c.primary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (viewMode == MangaViewMode.BLACK_JACK) {
                                stringResource(R.string.sample_blackjack_title)
                            } else {
                                chapterTitle(selectedLanguage)
                            },
                            style = Serifu.type.headline.copy(fontSize = 17.sp),
                            color = c.text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (viewMode == MangaViewMode.BLACK_JACK) {
                                stringResource(R.string.sample_blackjack_subtitle)
                            } else {
                                selectedLanguage.englishName
                            },
                            style = Serifu.type.caption,
                            color = c.textSecondary,
                            maxLines = 1,
                        )
                    }
                }

                if (!isServiceActive) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.sample_a11y_off),
                        style = Serifu.type.caption,
                        color = c.primaryText,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                } else {
                    if (!coordinatorReady) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.sample_service_starting),
                            style = Serifu.type.caption,
                            color = c.primaryText,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    } else if (usingMlKit && downloading) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.sample_downloading_hint, selectedLanguage.englishName),
                            style = Serifu.type.caption,
                            color = c.primaryText,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                        SerifuProgressBar(progress = null)
                    } else if (usingMlKit && missingCodes.isNotEmpty() && app != null) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.sample_missing_pack_hint,
                                    selectedLanguage.englishName,
                                    targetName(settings.targetLanguage),
                                ),
                                style = Serifu.type.caption,
                                color = c.primaryText,
                                modifier = Modifier.weight(1f),
                            )
                            Pill(
                                text = stringResource(R.string.sample_open_languages),
                                selected = true,
                                onClick = {
                                    val codes = missingCodes.toSet()
                                    if (settings.wifiOnlyDownloads &&
                                        !LanguageModelManager.isOnWifi(context)
                                    ) {
                                        pendingCellularCodes = codes
                                        showCellularConfirm = true
                                    } else {
                                        LanguageModelManager.startDownload(
                                            app.appScope,
                                            codes,
                                            settings.wifiOnlyDownloads,
                                            context,
                                        )
                                    }
                                },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Pill(
                        text = stringResource(R.string.sample_mode_manga),
                        selected = viewMode == MangaViewMode.BLACK_JACK,
                        onClick = { viewMode = MangaViewMode.BLACK_JACK },
                    )
                    Pill(
                        text = stringResource(R.string.sample_mode_stick),
                        selected = viewMode == MangaViewMode.STICK_SAMPLE,
                        onClick = {
                            viewMode = MangaViewMode.STICK_SAMPLE
                        },
                    )
                    if (viewMode == MangaViewMode.STICK_SAMPLE) {
                        SAMPLE_LANGUAGES.forEach { lang ->
                            Pill(
                                text = lang.tag.uppercase(),
                                selected = selectedLanguage == lang,
                                onClick = {
                                    chosenLanguage = lang
                                    val service = SerifuAccessibilityService.instance
                                    if (isServiceActive && service?.coordinator != null) {
                                        scope.launch {
                                            showToolbar = false
                                            scroll.scrollTo(0)
                                            borrowed.borrow(lang)
                                            kotlinx.coroutines.delay(400)
                                            service.coordinator?.onPillTap()
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        when (viewMode) {
            MangaViewMode.BLACK_JACK -> {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    MangaReader(
                        modifier = Modifier.fillMaxSize(),
                        lazyListState = mangaListState,
                        onPageClick = { showToolbar = !showToolbar },
                    )
                }
            }
            MangaViewMode.STICK_SAMPLE -> {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { showToolbar = !showToolbar }
                        .verticalScroll(scroll),
                ) {
                    Crossfade(targetState = selectedLanguage, label = "sample_page") { lang ->
                        SamplePage(
                            language = lang,
                            // Start the page below the header so the opening bubble clears it.
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            onClick = { showToolbar = !showToolbar },
                        )
                    }
                }
            }
        }

        // Thumb zone: the page action, the boxes toggle, and a compact page readout.
        // It hides with the header when the page is tapped.
        AnimatedVisibility(
            visible = showToolbar,
            enter = expandVertically(expandFrom = Alignment.Bottom) + fadeIn(),
            exit = shrinkVertically(shrinkTowards = Alignment.Bottom) + fadeOut(),
        ) {
            val pageCount = if (viewMode == MangaViewMode.BLACK_JACK) BLACK_JACK_PAGES.size else 1
            val topPage = if (viewMode == MangaViewMode.BLACK_JACK) {
                (mangaListState.firstVisibleItemIndex + 1).coerceIn(1, BLACK_JACK_PAGES.size)
            } else {
                1
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(c.bg)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Hairline()
                if (finishSetup) {
                    ActionButton(
                        text = stringResource(R.string.sample_done_finish_setup),
                        onClick = onFinishSetup,
                        style = ActionStyle.Ghost,
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ActionButton(
                        text = if (isServiceActive) {
                            stringResource(R.string.sample_translate)
                        } else {
                            stringResource(R.string.sample_enable)
                        },
                        onClick = onTranslate,
                        style = ActionStyle.Primary,
                        modifier = Modifier.weight(1f),
                    )
                    ShowBoxesToggle(
                        checked = settings.debugOverlay,
                        onCheckedChange = {
                            scope.launch {
                                app?.settingsRepository?.update { it.copy(debugOverlay = !it.debugOverlay) }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "$topPage / $pageCount",
                        style = Serifu.type.monoSmall,
                        color = c.textSecondary,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

/** Dark outlined toggle for the debug boxes overlay. Never a solid pill. */
@Composable
private fun ShowBoxesToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Serifu.colors
    val shape = RoundedCornerShape(Serifu.radiusControl)
    Box(
        modifier
            .heightIn(min = 52.dp)
            .clip(shape)
            .background(if (checked) c.surfaceAlt else Color.Transparent)
            .border(1.5.dp, c.text, shape)
            .toggleable(value = checked, role = Role.Checkbox) { onCheckedChange(it) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.sample_show_boxes),
            style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold),
            color = c.text,
            maxLines = 1,
        )
    }
}

@Composable
private fun chapterTitle(language: SourceLanguage): String = stringResource(
    when (language) {
        SourceLanguage.JA -> R.string.sample_chapter_ja
        SourceLanguage.KO -> R.string.sample_chapter_ko
        SourceLanguage.ZH -> R.string.sample_chapter_zh
        else -> R.string.sample_chapter_ja
    },
)
