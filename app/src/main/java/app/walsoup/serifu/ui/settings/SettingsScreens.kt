package app.walsoup.serifu.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import app.walsoup.serifu.settings.ApiPreset
import app.walsoup.serifu.ui.components.SerifuIcons
import app.serifu.core.model.OnDeviceEngine
import app.serifu.core.model.QualityMode
import app.serifu.core.model.ReasoningEffort
import app.serifu.core.translate.ModelRoute
import app.serifu.bergamot.BergamotNative
import app.walsoup.serifu.ui.testpage.TestPageActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.walsoup.serifu.R
import app.walsoup.serifu.SerifuApp
import app.serifu.core.Tuning
import app.serifu.core.model.LetteringFont
import app.serifu.core.model.PillSide
import app.serifu.core.model.SfxMode
import app.serifu.core.model.SourceLanguage
import app.serifu.core.model.TargetLanguage
import androidx.compose.foundation.verticalScroll
import app.walsoup.serifu.ml.BergamotInstalledModel
import app.walsoup.serifu.ml.BergamotModelManager
import app.walsoup.serifu.ml.DownloadError
import app.walsoup.serifu.ml.NetworkStatus
import app.walsoup.serifu.ui.components.label
import app.walsoup.serifu.ml.LanguageModelManager
import app.walsoup.serifu.ml.LanguagePack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.walsoup.serifu.overlay.SerifuFonts
import app.walsoup.serifu.settings.ActiveEngine
import app.walsoup.serifu.settings.KnownReaders
import app.walsoup.serifu.ui.components.LaunchableApp
import app.walsoup.serifu.ui.components.MangaPanel
import app.walsoup.serifu.ui.components.SpeechBubblePreview
import app.walsoup.serifu.ui.components.bytesToMb
import app.walsoup.serifu.ui.components.mlKitPackBytes
import app.walsoup.serifu.ui.components.mlKitPackMb
import app.walsoup.serifu.ui.components.rememberBergamotRoute
import app.walsoup.serifu.ui.components.rememberBergamotUnsupportedTargets
import app.walsoup.serifu.ui.components.rememberLaunchableApps
import app.walsoup.serifu.ui.home.HomeViewModel
import app.walsoup.serifu.ui.components.ActionButton
import app.walsoup.serifu.ui.components.ActionStyle
import app.walsoup.serifu.ui.components.BrandLockup
import app.walsoup.serifu.ui.components.ExpressiveButtonGroup
import app.walsoup.serifu.ui.components.ExpressiveScreen
import app.walsoup.serifu.ui.components.SerifuConfirmDialog
import app.walsoup.serifu.ui.components.SerifuProgressBar
import app.walsoup.serifu.ui.components.SerifuSlider
import app.walsoup.serifu.ui.components.StatusBadge
import app.walsoup.serifu.ui.components.bergamotDisplayName
import app.walsoup.serifu.ui.components.fullName
import app.walsoup.serifu.ui.components.shortName
import app.walsoup.serifu.ui.components.targetName
import app.walsoup.serifu.ui.components.LightPalette
import app.walsoup.serifu.ui.components.GroupLabel
import app.walsoup.serifu.ui.components.Hairline
import app.walsoup.serifu.ui.components.Pill
import app.walsoup.serifu.ui.components.SectionTitle
import app.walsoup.serifu.ui.components.Serifu
import app.walsoup.serifu.ui.components.SerifuSwitch
import app.walsoup.serifu.ui.components.SerifuTextField
import app.walsoup.serifu.ui.components.SettingLine
import app.walsoup.serifu.ui.components.SwitchLine
import app.walsoup.serifu.ui.components.TopBar
import app.walsoup.serifu.ui.components.rememberTick
import app.walsoup.serifu.ui.versionName

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguagesScreen(
    viewModel: HomeViewModel,
    onBack: () -> Unit,
    onOpenEngine: () -> Unit = {},
    scrollState: ScrollState = rememberScrollState(),
) {
    ExpressiveScreen {
        LanguagesContent(viewModel, onBack, onOpenEngine, scrollState)
    }
}

@Composable
private fun LanguagesContent(
    viewModel: HomeViewModel,
    onBack: () -> Unit,
    onOpenEngine: () -> Unit,
    scrollState: ScrollState,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val c = Serifu.colors
    val readyGreen = readyGreen()
    val context = LocalContext.current
    val app = context.applicationContext as SerifuApp
    val downloadedCodes by LanguageModelManager.downloadedCodes.collectAsStateWithLifecycle()
    val inProgressCodes by LanguageModelManager.inProgressCodes.collectAsStateWithLifecycle()
    val mlKitErrors by LanguageModelManager.errors.collectAsStateWithLifecycle()
    val bergamotInstalled by app.bergamotModels.installed.collectAsStateWithLifecycle()
    val bergamotReadyKeys by app.bergamotModels.readyKeys.collectAsStateWithLifecycle()
    val bergamotInProgress by app.bergamotModels.inProgressKeys.collectAsStateWithLifecycle()
    val bergamotProgress by app.bergamotModels.downloadProgress.collectAsStateWithLifecycle()
    val bergamotErrors by app.bergamotModels.downloadErrors.collectAsStateWithLifecycle()

    var pendingDelete by remember { mutableStateOf<LanguagePack?>(null) }
    var pendingBergamotDelete by remember { mutableStateOf<BergamotInstalledModel?>(null) }
    var pendingRouteDelete by remember { mutableStateOf<ModelRoute?>(null) }
    var pendingCellular by remember { mutableStateOf<CellularRequest?>(null) }
    var pickingTarget by rememberSaveable { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        LanguageModelManager.refreshDownloaded()
        withContext(Dispatchers.IO) { app.bergamotModels.refreshInstalled() }
    }

    val sourceName = settings.sourceLanguage.englishName
    val targetLabel = targetName(settings.targetLanguage)
    val bergamotActive = settings.onDeviceEngine == OnDeviceEngine.BERGAMOT
    val needed = remember(settings.sourceLanguage, settings.targetLanguage) {
        setOf(settings.sourceLanguage.tag, settings.targetLanguage)
    }
    val allPacks = remember(settings.targetLanguage, needed) {
        val base = if (LanguageModelManager.ALL_PACKS.any { it.code == settings.targetLanguage }) {
            LanguageModelManager.ALL_PACKS
        } else {
            val lang = TargetLanguage.fromTag(settings.targetLanguage)
            LanguageModelManager.ALL_PACKS + LanguagePack(
                code = lang.tag,
                name = lang.englishName,
                nativeName = lang.englishName,
                isSource = false,
            )
        }
        base.sortedByDescending { it.code in needed }
    }
    val missingNeeded = allPacks.filter { it.code in needed && it.code !in downloadedCodes && it.code !in inProgressCodes }
    val downloadingNeeded = allPacks.filter { it.code in needed && it.code in inProgressCodes }
    val neededError = needed.firstNotNullOfOrNull { mlKitErrors[it] }
    val mlKitOnDisk = remember(downloadedCodes) { LanguageModelManager.installedBytes(context) }
    val neededMlKitMb = bytesToMb(needed.sumOf { code -> mlKitPackBytes(code, mlKitOnDisk) })
    val installedMlKitPacks = allPacks.filter { it.code in downloadedCodes }
    val installedMlKitBytes = downloadedCodes.sumOf { code -> mlKitPackBytes(code, mlKitOnDisk) }
    val bergamotInstalledBytes = bergamotInstalled.sumOf { it.bytes }

    val resolvedRoute = rememberBergamotRoute(
        bergamotModels = app.bergamotModels,
        sourceTag = settings.sourceLanguage.tag,
        targetTag = settings.targetLanguage,
        variant = settings.bergamotVariant,
    )
    val unsupportedTargets = rememberBergamotUnsupportedTargets(
        bergamotModels = app.bergamotModels,
        sourceTag = settings.sourceLanguage.tag,
        enabled = bergamotActive,
    )

    val route = resolvedRoute.route
    val routeKeys = route?.let { app.bergamotModels.routeStorageKeys(it) }.orEmpty()
    val routeDownloading = routeKeys.any { it in bergamotInProgress }
    val routeAgg = route?.let { app.bergamotModels.routeProgress(it, bergamotProgress, bergamotReadyKeys) }
    val routeError = routeKeys.firstNotNullOfOrNull { bergamotErrors[it] }
    val routeReady = route != null && routeKeys.isNotEmpty() && routeKeys.all { it in bergamotReadyKeys }
    val routeOnPhoneMb = route?.let { onDiskRouteMb(app.bergamotModels, bergamotInstalled, it) } ?: 0
    val mlKitActiveDownloading = !bergamotActive && downloadingNeeded.isNotEmpty()

    val activeEngineLabel = when (settings.activeEngine.kind) {
        ActiveEngine.Kind.ML_KIT -> stringResource(R.string.engine_tag_mlkit)
        ActiveEngine.Kind.BERGAMOT -> stringResource(R.string.engine_tag_bergamot)
        ActiveEngine.Kind.API_ONLY, ActiveEngine.Kind.API_PROGRESSIVE -> stringResource(R.string.engine_api)
    }

    // Downloads started off Wi-Fi with Wi-Fi-only on ask once, then run that
    // single download with wifiOnly = false instead of failing it.
    fun startOrConfirmWifi(sizeMb: Int, start: (wifiOnly: Boolean) -> Unit) {
        if (settings.wifiOnlyDownloads && !NetworkStatus.isUnmetered(context)) {
            pendingCellular = CellularRequest(sizeMb.coerceAtLeast(1)) { start(false) }
        } else {
            start(settings.wifiOnlyDownloads)
        }
    }

    pendingDelete?.let { pack ->
        val isActivePack = pack.code in needed && (!bergamotActive || !routeReady)
        SerifuConfirmDialog(
            title = if (isActivePack) {
                stringResource(R.string.pass_delete_active_title)
            } else {
                stringResource(R.string.delete_mlkit_title, pack.name)
            },
            text = if (isActivePack) {
                stringResource(R.string.pass_delete_active_mlkit_body, pack.name, sourceName, targetLabel)
            } else {
                stringResource(R.string.delete_mlkit_body, pack.name)
            },
            confirmLabel = stringResource(R.string.delete),
            onConfirm = {
                coroutineScope.launch { LanguageModelManager.deletePack(pack.code) }
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null },
        )
    }
    pendingBergamotDelete?.let { model ->
        SerifuConfirmDialog(
            title = stringResource(
                R.string.delete_bergamot_single_title,
                bergamotDisplayName(model.from),
                bergamotDisplayName(model.to),
            ),
            text = stringResource(
                R.string.delete_bergamot_single_body,
                bergamotDisplayName(model.from),
                bergamotDisplayName(model.to),
                model.sizeMb,
            ),
            confirmLabel = stringResource(R.string.delete),
            onConfirm = {
                coroutineScope.launch { app.bergamotModels.deletePair(model.from, model.to, model.architecture) }
                pendingBergamotDelete = null
            },
            onDismiss = { pendingBergamotDelete = null },
        )
    }
    pendingRouteDelete?.let { doomed ->
        SerifuConfirmDialog(
            title = stringResource(R.string.pass_delete_active_title),
            text = stringResource(R.string.pass_delete_active_body, sourceName, targetLabel),
            confirmLabel = stringResource(R.string.delete),
            onConfirm = {
                coroutineScope.launch {
                    when (doomed) {
                        is ModelRoute.Direct -> app.bergamotModels.deletePair(
                            doomed.model.from,
                            doomed.model.to,
                            doomed.model.architecture,
                        )
                        is ModelRoute.Pivot -> {
                            app.bergamotModels.deletePair(
                                doomed.first.from,
                                doomed.first.to,
                                doomed.first.architecture,
                            )
                            app.bergamotModels.deletePair(
                                doomed.second.from,
                                doomed.second.to,
                                doomed.second.architecture,
                            )
                        }
                    }
                }
                pendingRouteDelete = null
            },
            onDismiss = { pendingRouteDelete = null },
        )
    }
    pendingCellular?.let { request ->
        SerifuConfirmDialog(
            title = stringResource(R.string.pass_cellular_title, request.sizeMb),
            text = stringResource(R.string.pass_cellular_body),
            confirmLabel = stringResource(R.string.download),
            onConfirm = {
                request.start()
                pendingCellular = null
            },
            onDismiss = { pendingCellular = null },
        )
    }

    if (pickingTarget) {
        TargetLanguageSheet(
            selectedTag = settings.targetLanguage,
            onSelect = { tag ->
                viewModel.update { it.copy(targetLanguage = tag) }
                pickingTarget = false
            },
            onDismiss = { pickingTarget = false },
            bergamotBadges = settings.onDeviceEngine == OnDeviceEngine.BERGAMOT,
            unsupportedTags = unsupportedTargets,
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .systemBarsPadding()
            .verticalScroll(scrollState)
            .padding(horizontal = Serifu.margin),
    ) {
        TopBar(onBack = onBack, title = stringResource(R.string.languages_title))
        Spacer(Modifier.height(12.dp))

        GroupLabel(stringResource(R.string.pass_source_language))
        Spacer(Modifier.height(8.dp))
        EdgeFadeScroller {
            SourceLanguage.entries.forEach { lang ->
                Pill(
                    text = lang.englishName,
                    selected = settings.sourceLanguage == lang,
                    onClick = { viewModel.update { it.copy(sourceLanguage = lang) } },
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Hairline()
        SettingLine(
            label = stringResource(R.string.lang_to_label),
            value = targetLabel,
            emphasis = false,
            onClick = { pickingTarget = true },
        )
        SettingLine(
            label = stringResource(R.string.lang_engine_label),
            value = activeEngineLabel,
            onClick = onOpenEngine,
        )

        SectionTitle(stringResource(R.string.lang_offline_models))
        SwitchLine(
            label = stringResource(R.string.wifi_only),
            checked = settings.wifiOnlyDownloads,
            onCheckedChange = { checked -> viewModel.update { it.copy(wifiOnlyDownloads = checked) } },
        )
        Spacer(Modifier.height(8.dp))

        if (!bergamotActive) {
            val retryCodes = missingNeeded.map { it.code }.toSet().ifEmpty { needed }
            val retryMb = missingNeeded.sumOf { it.sizeMb }.takeIf { it > 0 } ?: neededMlKitMb
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "$sourceName → $targetLabel",
                                style = Serifu.type.body,
                                color = c.text,
                            )
                            val mlKitReady = missingNeeded.isEmpty() && neededError == null && !mlKitActiveDownloading
                            StatusBadge(
                                text = stringResource(
                                    when {
                                        mlKitActiveDownloading -> R.string.pass_downloading_badge
                                        mlKitReady -> R.string.lang_active_badge
                                        else -> R.string.pass_needed_badge
                                    },
                                ),
                                highlighted = mlKitActiveDownloading,
                                warning = !mlKitActiveDownloading && !mlKitReady,
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        val subtitle = when {
                            mlKitActiveDownloading -> stringResource(R.string.pack_downloading)
                            neededError != null -> neededError.label()
                            missingNeeded.isNotEmpty() -> stringResource(
                                R.string.lang_model_download_size_approx,
                                missingNeeded.sumOf { it.sizeMb },
                            )
                            else -> stringResource(R.string.lang_model_ready_mlkit, neededMlKitMb)
                        }
                        Text(
                            text = subtitle,
                            style = Serifu.type.caption,
                            color = when {
                                neededError != null || mlKitActiveDownloading -> c.primaryText
                                missingNeeded.isEmpty() -> readyGreen
                                else -> c.textSecondary
                            },
                        )
                    }
                    // No Delete on the active card: pack deletes live on the
                    // Downloaded rows below, so a finished download never
                    // morphs Cancel into Delete under the finger.
                    if (neededError != null || missingNeeded.isNotEmpty()) {
                        Spacer(Modifier.width(12.dp))
                        Pill(
                            text = stringResource(
                                if (neededError != null) R.string.download_retry else R.string.download,
                            ),
                            selected = true,
                            onClick = {
                                startOrConfirmWifi(retryMb) { wifiOnly ->
                                    LanguageModelManager.startDownload(
                                        app.appScope,
                                        retryCodes,
                                        wifiOnly,
                                        context,
                                    )
                                }
                            },
                        )
                    }
                }
                if (mlKitActiveDownloading) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f)) {
                            SerifuProgressBar(progress = null)
                        }
                        CancelXButton(
                            onClick = {
                                LanguageModelManager.cancelDownload(downloadingNeeded.map { it.code }.toSet())
                            },
                        )
                    }
                }
            }
            Hairline()
        } else {
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "$sourceName → $targetLabel",
                                style = Serifu.type.body,
                                color = c.text,
                            )
                            val routeUnavailable = !BergamotNative.available || (!resolvedRoute.loading && route == null)
                            StatusBadge(
                                text = stringResource(
                                    when {
                                        routeDownloading -> R.string.pass_downloading_badge
                                        routeReady -> R.string.lang_active_badge
                                        routeUnavailable -> R.string.pass_unavailable_badge
                                        else -> R.string.pass_needed_badge
                                    },
                                ),
                                highlighted = routeDownloading,
                                warning = !routeDownloading && !routeReady && !resolvedRoute.loading,
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        when {
                            !BergamotNative.available -> Text(
                                text = stringResource(R.string.engine_bergamot_native_missing),
                                style = Serifu.type.caption,
                                color = c.primaryText,
                            )
                            resolvedRoute.loading -> Text(
                                text = stringResource(R.string.lang_model_resolving),
                                style = Serifu.type.caption,
                                color = c.textSecondary,
                            )
                            route == null -> Text(
                                text = stringResource(R.string.lang_bergamot_unsupported, sourceName, targetLabel),
                                style = Serifu.type.caption,
                                color = c.primaryText,
                            )
                            routeDownloading -> {
                                val agg = routeAgg
                                if (agg != null && agg.totalBytes > 0L) {
                                    val downMb = (agg.downloadedBytes / (1024L * 1024L)).toInt()
                                    val totalMb = ((agg.totalBytes + 512L * 1024L) / (1024L * 1024L)).toInt().coerceAtLeast(1)
                                    val pct = ((agg.downloadedBytes * 100L) / agg.totalBytes).toInt().coerceIn(0, 100)
                                    Text(
                                        text = stringResource(R.string.pass_progress_bytes, downMb, totalMb, pct),
                                        style = Serifu.type.monoSmall,
                                        color = c.primaryText,
                                    )
                                } else {
                                    Text(
                                        text = stringResource(R.string.pack_downloading),
                                        style = Serifu.type.caption,
                                        color = c.primaryText,
                                    )
                                }
                            }
                            routeError != null -> Text(
                                text = routeError.label(),
                                style = Serifu.type.caption,
                                color = c.primaryText,
                            )
                            routeReady -> Text(
                                text = stringResource(R.string.lang_model_on_phone, routeOnPhoneMb),
                                style = Serifu.type.caption,
                                color = readyGreen,
                            )
                            route is ModelRoute.Pivot -> Text(
                                text = stringResource(R.string.lang_model_pivot_download_size, route.sizeMb),
                                style = Serifu.type.caption,
                                color = c.textSecondary,
                            )
                            else -> Text(
                                text = stringResource(R.string.lang_model_download_size, route.sizeMb),
                                style = Serifu.type.caption,
                                color = c.textSecondary,
                            )
                        }
                    }
                    // Cancel lives on the progress line below, Delete on the
                    // title row: the two never share a hit target, so a
                    // download finishing mid-tap cannot become a delete.
                    if (BergamotNative.available && route != null && !routeDownloading) {
                        Spacer(Modifier.width(12.dp))
                        when {
                            routeReady -> TrashButton(
                                onClick = { pendingRouteDelete = route },
                                contentDescription = stringResource(R.string.delete),
                                tint = c.primaryText,
                            )
                            routeError != null -> Pill(
                                text = stringResource(R.string.download_retry),
                                selected = true,
                                onClick = {
                                    startOrConfirmWifi(route.sizeMb) { wifiOnly ->
                                        app.bergamotModels.startDownloadRoute(app.appScope, route, wifiOnly)
                                    }
                                },
                            )
                            else -> Pill(
                                text = stringResource(R.string.download),
                                selected = true,
                                onClick = {
                                    startOrConfirmWifi(route.sizeMb) { wifiOnly ->
                                        app.bergamotModels.startDownloadRoute(app.appScope, route, wifiOnly)
                                    }
                                },
                            )
                        }
                    } else if (BergamotNative.available && !resolvedRoute.loading && route == null) {
                        Spacer(Modifier.width(12.dp))
                        Pill(
                            text = stringResource(R.string.lang_switch_to_mlkit),
                            selected = true,
                            onClick = { viewModel.update { it.copy(onDeviceEngine = OnDeviceEngine.MLKIT) } },
                        )
                    }
                }
                if (resolvedRoute.loading || routeDownloading) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f)) {
                            val fraction = routeAgg?.takeIf { it.totalBytes > 0L }?.let {
                                (it.downloadedBytes.toFloat() / it.totalBytes.toFloat()).coerceIn(0f, 1f)
                            }
                            SerifuProgressBar(progress = if (routeDownloading) fraction else null)
                        }
                        if (routeDownloading && route != null) {
                            CancelXButton(onClick = { app.bergamotModels.cancelRouteDownload(route) })
                        }
                    }
                }
                if (settings.quality != QualityMode.BEST_ONLY) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val fallbackReady = missingNeeded.isEmpty() && downloadingNeeded.isEmpty() && neededError == null
                        val fallbackSubtitle = when {
                            downloadingNeeded.isNotEmpty() -> stringResource(R.string.lang_fallback_downloading)
                            neededError != null -> neededError.label()
                            missingNeeded.isNotEmpty() -> stringResource(
                                R.string.lang_fallback_missing,
                                missingNeeded.sumOf { it.sizeMb },
                            )
                            !routeReady -> stringResource(R.string.pass_fallback_active_ready)
                            else -> stringResource(R.string.lang_fallback_ready)
                        }
                        Text(
                            text = fallbackSubtitle,
                            style = Serifu.type.caption,
                            color = when {
                                fallbackReady -> readyGreen
                                missingNeeded.isNotEmpty() -> c.textSecondary
                                else -> c.primaryText
                            },
                            modifier = Modifier.weight(1f),
                        )
                        when {
                            downloadingNeeded.isNotEmpty() -> CancelXButton(
                                onClick = {
                                    LanguageModelManager.cancelDownload(
                                        downloadingNeeded.map { it.code }.toSet(),
                                    )
                                },
                            )
                            missingNeeded.isNotEmpty() -> Box(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clickable(role = Role.Button) {
                                        startOrConfirmWifi(missingNeeded.sumOf { it.sizeMb }) { wifiOnly ->
                                            LanguageModelManager.startDownload(
                                                app.appScope,
                                                missingNeeded.map { it.code }.toSet(),
                                                wifiOnly,
                                                context,
                                            )
                                        }
                                    }
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.download),
                                    style = Serifu.type.caption.copy(fontWeight = FontWeight.Bold),
                                    color = c.text,
                                )
                            }
                        }
                    }
                }
            }
            Hairline()
        }

        // The active Bergamot route already has its own Delete above: keep its
        // legs out of this list so the pair never shows twice. ML Kit packs
        // keep their single per-pack Delete here in both modes, since the
        // active card deliberately has no Delete slot.
        val activeBergamotKeys = if (bergamotActive) routeKeys.toSet() else emptySet()
        val shownBergamot = bergamotInstalled.filter { model ->
            app.bergamotModels.storageKey(model.from, model.to, model.architecture) !in activeBergamotKeys
        }
        val shownMlKit = installedMlKitPacks
        val storageCounts = when {
            bergamotInstalled.isNotEmpty() && installedMlKitPacks.isNotEmpty() -> stringResource(
                R.string.pass_storage_both,
                bergamotInstalled.size,
                installedMlKitPacks.size,
            )
            bergamotInstalled.isNotEmpty() -> stringResource(
                R.string.pass_storage_bergamot,
                bergamotInstalled.size,
            )
            installedMlKitPacks.isNotEmpty() -> stringResource(
                R.string.pass_storage_mlkit,
                installedMlKitPacks.size,
            )
            else -> null
        }

        if (storageCounts != null) {
            Spacer(Modifier.height(16.dp))
            GroupLabel(stringResource(R.string.lang_downloaded_title))
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    R.string.pass_storage_summary,
                    bytesToMb(bergamotInstalledBytes + installedMlKitBytes),
                    storageCounts,
                ),
                style = Serifu.type.caption,
                color = c.textSecondary,
            )
            Spacer(Modifier.height(6.dp))
            if (shownBergamot.isNotEmpty() || shownMlKit.isNotEmpty()) {
                Hairline()
            }
            shownBergamot.forEach { model ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(
                                R.string.lang_downloaded_bergamot_row,
                                bergamotDisplayName(model.from),
                                bergamotDisplayName(model.to),
                            ),
                            style = Serifu.type.body,
                            color = c.text,
                        )
                        Text(
                            text = stringResource(
                                if (app.bergamotModels.isUnusedLite(model)) {
                                    R.string.lang_downloaded_bergamot_unused_meta
                                } else {
                                    R.string.lang_downloaded_bergamot_meta
                                },
                                model.sizeMb,
                            ),
                            style = Serifu.type.caption,
                            color = c.textSecondary,
                        )
                    }
                    TrashButton(
                        onClick = { pendingBergamotDelete = model },
                        contentDescription = stringResource(R.string.delete),
                    )
                }
                Hairline()
            }
            shownMlKit.forEach { pack ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (pack.nativeName == pack.name) {
                                pack.name
                            } else {
                                "${pack.name} · ${pack.nativeName}"
                            },
                            style = Serifu.type.body,
                            color = c.text,
                        )
                        Text(
                            text = stringResource(R.string.lang_downloaded_mlkit_meta, mlKitPackMb(pack.code, mlKitOnDisk)),
                            style = Serifu.type.caption,
                            color = c.textSecondary,
                        )
                    }
                    TrashButton(
                        onClick = { pendingDelete = pack },
                        contentDescription = stringResource(R.string.delete),
                    )
                }
                Hairline()
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TargetLanguageSheet(
    selectedTag: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    bergamotBadges: Boolean,
    unsupportedTags: Set<String>,
) {
    val c = Serifu.colors
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = remember(query) {
        if (query.isBlank()) {
            TargetLanguage.all
        } else {
            TargetLanguage.all.filter {
                it.englishName.contains(query, ignoreCase = true) ||
                    it.tag.contains(query, ignoreCase = true)
            }
        }
    }
    val chips = remember(bergamotBadges, unsupportedTags) {
        if (!bergamotBadges) {
            LanguageModelManager.POPULAR_TARGET_PACKS
        } else {
            LanguageModelManager.POPULAR_TARGET_PACKS.filter { it.code !in unsupportedTags }
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surface,
        contentColor = c.text,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Serifu.margin)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = stringResource(R.string.lang_target_sheet_title),
                style = Serifu.type.headline,
                color = c.text,
            )
            Spacer(Modifier.height(12.dp))
            SerifuTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(R.string.target_search_placeholder),
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(
                                painter = painterResource(SerifuIcons.Close),
                                contentDescription = stringResource(R.string.close),
                                tint = c.textSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                } else null,
            )
            if (query.isBlank()) {
                Spacer(Modifier.height(12.dp))
                EdgeFadeScroller {
                    chips.forEach { pack ->
                        Pill(
                            text = pack.name,
                            selected = selectedTag == pack.code,
                            onClick = { onSelect(pack.code) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Hairline()
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
            ) {
                items(filtered, key = { it.tag }) { language ->
                    val selected = selectedTag == language.tag
                    val mlKitOnly = bergamotBadges && !selected && language.tag in unsupportedTags
                    SettingLine(
                        label = language.englishName,
                        value = when {
                            selected -> stringResource(R.string.active_value)
                            mlKitOnly -> stringResource(R.string.target_mlkit_only_badge)
                            else -> language.tag
                        },
                        emphasis = selected,
                        mono = !selected && !mlKitOnly,
                        showChevron = false,
                        onClick = { onSelect(language.tag) },
                    )
                }
            }
        }
    }
}

@Composable
fun ReadersScreen(viewModel: HomeViewModel, onBack: () -> Unit) {
    ExpressiveScreen { ReadersContent(viewModel, onBack) }
}

@Composable
private fun ReadersContent(viewModel: HomeViewModel, onBack: () -> Unit) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val apps = rememberLaunchableApps()
    var query by remember { mutableStateOf("") }
    val c = Serifu.colors
    val shown = remember(apps, query) {
        val pool = if (query.isBlank()) {
            apps.filterNot { KnownReaders.isDenied(it.packageName) }
        } else {
            apps
        }
        pool.filter {
            query.isBlank() || it.label.contains(query, ignoreCase = true) || it.packageName.contains(query, ignoreCase = true)
        }.sortedWith(compareByDescending<LaunchableApp> { it.packageName in KnownReaders.packages }.thenBy { it.label.lowercase() })
    }
    val ambiguousLabels = remember(apps) { KnownReaders.labelsThatNeedPackageId(apps.map { it.label }) }

    Column(
        Modifier
            .fillMaxSize()
            .background(Serifu.colors.bg)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Serifu.margin),
    ) {
        TopBar(onBack = onBack, title = stringResource(R.string.readers_title))
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.readers_body),
            style = Serifu.type.bodySecondary,
            color = c.textSecondary,
        )
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = SearchGlyph,
                contentDescription = null,
                tint = c.muted,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                SerifuTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = stringResource(R.string.find_app),
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = { query = "" }) {
                                Icon(
                                    painter = painterResource(SerifuIcons.Close),
                                    contentDescription = stringResource(R.string.close),
                                    tint = c.textSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    } else null,
                )
            }
        }

        SectionTitle(stringResource(R.string.installed_apps))
        if (shown.isEmpty()) {
            Text(stringResource(R.string.no_apps_match), style = Serifu.type.caption, color = c.textSecondary)
        }
        shown.forEach { app ->
            val selected = app.packageName in settings.readerPackages
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .toggleable(
                        value = selected,
                        role = Role.Checkbox,
                        onValueChange = { isChecked ->
                            viewModel.update { current ->
                                val next = current.readerPackages.toMutableSet()
                                if (isChecked) next.add(app.packageName) else next.remove(app.packageName)
                                current.copy(readerPackages = next)
                            }
                        },
                    )
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    bitmap = app.icon,
                    contentDescription = app.label,
                    modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)),
                )
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(app.label, style = Serifu.type.body, color = c.text)
                    if (app.label in ambiguousLabels) {
                        Text(app.packageName, style = Serifu.type.caption, color = c.textSecondary)
                    }
                }
                SerifuSwitch(checked = selected)
            }
            Hairline()
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun LetteringScreen(viewModel: HomeViewModel, onBack: () -> Unit) {
    ExpressiveScreen { LetteringContent(viewModel, onBack) }
}

@Composable
private fun LetteringContent(viewModel: HomeViewModel, onBack: () -> Unit) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val c = Serifu.colors
    val sampleFont = SerifuFonts.lettering(settings.letteringFont)
    val sfxFont = SerifuFonts.sfx()
    val capsAware: (String) -> String = { raw ->
        if (settings.classicCaps && settings.targetLanguage == "en") raw.uppercase() else raw
    }
    val smallSample = capsAware(stringResource(R.string.pass_lettering_small))
    val largeSample = capsAware(stringResource(R.string.pass_lettering_large))

    Column(
        Modifier
            .fillMaxSize()
            .background(Serifu.colors.bg)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Serifu.margin),
    ) {
        TopBar(onBack = onBack, title = stringResource(R.string.lettering_title))
        Spacer(Modifier.height(8.dp))

        // Min-size and max-size bubbles with short manga dialogue, plus a
        // sample SFX tag set in the SFX face.
        MangaPanel(
            containerColor = LightPalette.bg,
            borderColor = LightPalette.text.copy(alpha = 0.85f),
        ) {
            SpeechBubblePreview(
                text = smallSample,
                fontFamily = sampleFont,
                modifier = Modifier.graphicsLayer {
                    scaleX = 0.78f
                    scaleY = 0.78f
                },
                fontLabel = stringResource(R.string.min_size, settings.minFontSp),
            )
            SpeechBubblePreview(
                text = largeSample,
                fontFamily = sampleFont,
                modifier = Modifier.graphicsLayer {
                    scaleX = 1.08f
                    scaleY = 1.08f
                },
                fontLabel = stringResource(R.string.max_size, settings.maxFontSp),
            )
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .clip(RoundedCornerShape(6.dp))
                    .background(LightPalette.surface)
                    .border(1.5.dp, LightPalette.text, RoundedCornerShape(6.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = stringResource(R.string.pass_sfx_sample),
                    fontFamily = sfxFont,
                    fontSize = 20.sp,
                    color = LightPalette.text,
                )
            }
        }

        SectionTitle(stringResource(R.string.font_label))
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LetteringFont.entries.forEach { font ->
                Pill(
                    text = font.shortName,
                    selected = settings.letteringFont == font,
                    onClick = { viewModel.update { it.copy(letteringFont = font) } },
                )
            }
        }
        if (settings.letteringFont == LetteringFont.PATRICK_HAND) {
            Text(
                stringResource(R.string.pass_patrick_note),
                style = Serifu.type.caption,
                color = c.textSecondary,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        Spacer(Modifier.height(12.dp))
        SwitchLine(
            label = stringResource(R.string.classic_caps),
            checked = settings.classicCaps,
            onCheckedChange = { checked -> viewModel.update { it.copy(classicCaps = checked) } },
            subtitle = stringResource(R.string.caps_subtitle),
        )

        Spacer(Modifier.height(28.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.font_size_range).uppercase(),
                style = Serifu.type.overline,
                color = c.textSecondary,
                modifier = Modifier.weight(1f),
            )
            if (settings.minFontSp != Tuning.MIN_FONT_SP_DEFAULT || settings.maxFontSp != Tuning.MAX_FONT_SP_DEFAULT) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) {
                            viewModel.update {
                                it.copy(
                                    minFontSp = Tuning.MIN_FONT_SP_DEFAULT,
                                    maxFontSp = Tuning.MAX_FONT_SP_DEFAULT,
                                )
                            }
                        }
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.pass_reset),
                        style = Serifu.type.caption,
                        color = c.textSecondary,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        SerifuSlider(
            label = stringResource(R.string.font_size_min),
            valueText = stringResource(R.string.min_size, settings.minFontSp),
            value = settings.minFontSp.toFloat(),
            range = Tuning.MIN_FONT_SP_FLOOR.toFloat()..Tuning.MIN_FONT_SP_CEILING.toFloat(),
            steps = Tuning.MIN_FONT_SP_CEILING - Tuning.MIN_FONT_SP_FLOOR - 1,
            onChange = { value -> viewModel.update { it.copy(minFontSp = value.roundToInt()) } },
        )
        SerifuSlider(
            label = stringResource(R.string.font_size_max),
            valueText = stringResource(R.string.max_size, settings.maxFontSp),
            value = settings.maxFontSp.toFloat(),
            range = Tuning.MAX_FONT_SP_FLOOR.toFloat()..Tuning.MAX_FONT_SP_CEILING.toFloat(),
            steps = Tuning.MAX_FONT_SP_CEILING - Tuning.MAX_FONT_SP_FLOOR - 1,
            onChange = { value -> viewModel.update { it.copy(maxFontSp = value.roundToInt()) } },
        )

        SectionTitle(stringResource(R.string.sfx_label))
        Spacer(Modifier.height(8.dp))
        SettingsSegmentedControl(
            titles = SfxMode.entries.map { it.label },
            descriptions = null,
            selectedIndex = SfxMode.entries.indexOf(settings.sfxMode).coerceAtLeast(0),
            onSelect = { index -> viewModel.update { it.copy(sfxMode = SfxMode.entries[index]) } },
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.pass_sfx_explainer),
            style = Serifu.type.caption,
            color = c.textSecondary,
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun BehaviourScreen(viewModel: HomeViewModel, onBack: () -> Unit) {
    ExpressiveScreen { BehaviourContent(viewModel, onBack) }
}

@Composable
private fun BehaviourContent(viewModel: HomeViewModel, onBack: () -> Unit) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val c = Serifu.colors

    Column(
        Modifier
            .fillMaxSize()
            .background(Serifu.colors.bg)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Serifu.margin),
    ) {
        TopBar(onBack = onBack, title = stringResource(R.string.pass_behavior_title))

        SectionTitle(stringResource(R.string.behaviour_group_translation))
        SerifuSlider(
            label = stringResource(R.string.settle_debounce),
            valueText = stringResource(R.string.pass_ms_value, settings.settleDelayMs),
            value = settings.settleDelayMs.toFloat(),
            range = Tuning.SETTLE_DELAY_MIN_MS.toFloat()..Tuning.SETTLE_DELAY_MAX_MS.toFloat(),
            steps = (Tuning.SETTLE_DELAY_MAX_MS - Tuning.SETTLE_DELAY_MIN_MS) / Tuning.SETTLE_DELAY_STEP_MS - 1,
            onChange = { value -> viewModel.update { it.copy(settleDelayMs = Tuning.snapSettleDelay(value.roundToInt())) } },
            subtitle = stringResource(R.string.pass_settle_subtitle),
        )
        SliderEndpoints(
            start = stringResource(R.string.pass_ms_value, Tuning.SETTLE_DELAY_MIN_MS),
            end = stringResource(R.string.pass_ms_value, Tuning.SETTLE_DELAY_MAX_MS),
        )
        val honorificsEnabled = settings.sourceLanguage == SourceLanguage.JA
        Box(Modifier.alpha(if (honorificsEnabled) 1f else 0.38f)) {
            SwitchLine(
                label = stringResource(R.string.honorifics),
                checked = settings.keepHonorifics,
                onCheckedChange = { checked ->
                    if (honorificsEnabled) viewModel.update { it.copy(keepHonorifics = checked) }
                },
                subtitle = stringResource(R.string.pass_honorifics_subtitle),
            )
        }
        SwitchLine(
            label = stringResource(R.string.skip_latin),
            checked = settings.skipLatinText,
            onCheckedChange = { checked -> viewModel.update { it.copy(skipLatinText = checked) } },
            subtitle = stringResource(R.string.pass_skip_latin_subtitle),
        )

        SectionTitle(stringResource(R.string.behaviour_group_pill))
        GroupLabel(stringResource(R.string.pill_edge_label))
        Spacer(Modifier.height(8.dp))
        SettingsSegmentedControl(
            titles = listOf(
                stringResource(R.string.pill_edge_left),
                stringResource(R.string.pill_edge_right),
            ),
            descriptions = null,
            selectedIndex = if (settings.pillSide == PillSide.START) 0 else 1,
            onSelect = { index ->
                viewModel.update { it.copy(pillSide = if (index == 0) PillSide.START else PillSide.END) }
            },
        )
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                SerifuSlider(
                    label = stringResource(R.string.pill_opacity),
                    valueText = stringResource(R.string.pass_pct_value, (settings.pillIdleAlpha * 100).roundToInt()),
                    value = settings.pillIdleAlpha,
                    range = Tuning.PILL_IDLE_ALPHA_MIN..Tuning.PILL_IDLE_ALPHA_MAX,
                    steps = 6,
                    onChange = { value -> viewModel.update { it.copy(pillIdleAlpha = value) } },
                )
            }
            PillSwatch(alpha = settings.pillIdleAlpha)
        }
        SliderEndpoints(
            start = stringResource(R.string.pass_pct_value, (Tuning.PILL_IDLE_ALPHA_MIN * 100).roundToInt()),
            end = stringResource(R.string.pass_pct_value, (Tuning.PILL_IDLE_ALPHA_MAX * 100).roundToInt()),
        )
        SwitchLine(
            label = stringResource(R.string.haptics),
            checked = settings.haptics,
            onCheckedChange = { checked -> viewModel.update { it.copy(haptics = checked) } },
            subtitle = stringResource(R.string.haptics_subtitle),
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun EngineScreen(
    viewModel: HomeViewModel,
    onBack: () -> Unit,
    onOpenLanguages: () -> Unit = {},
) {
    ExpressiveScreen { EngineContent(viewModel, onBack, onOpenLanguages) }
}

@Composable
private fun EngineContent(
    viewModel: HomeViewModel,
    onBack: () -> Unit,
    onOpenLanguages: () -> Unit,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val c = Serifu.colors
    val readyGreen = readyGreen()
    val context = LocalContext.current
    val app = context.applicationContext as SerifuApp
    val downloadedCodes by LanguageModelManager.downloadedCodes.collectAsStateWithLifecycle()
    val bergamotReadyKeys by app.bergamotModels.readyKeys.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        LanguageModelManager.refreshDownloaded()
        withContext(Dispatchers.IO) { app.bergamotModels.refreshInstalled() }
    }
    // Engine owns mode, on-device choice, and AI provider only. All downloads,
    // deletes, and installed-model lists live on Languages.
    val usingApi = settings.activeEngine.usesApi
    val showOnDevice = settings.quality != QualityMode.BEST_ONLY
    val bergamotSelected = showOnDevice && settings.onDeviceEngine == OnDeviceEngine.BERGAMOT
    val resolvedRoute = if (bergamotSelected) {
        rememberBergamotRoute(
            bergamotModels = app.bergamotModels,
            sourceTag = settings.sourceLanguage.tag,
            targetTag = settings.targetLanguage,
            variant = settings.bergamotVariant,
        )
    } else {
        null
    }
    val neededMlKit = remember(settings.sourceLanguage, settings.targetLanguage) {
        setOf(settings.sourceLanguage.tag, settings.targetLanguage)
    }
    val mlKitReady = neededMlKit.all { it in downloadedCodes }
    val bergamotReady = remember(resolvedRoute, bergamotReadyKeys) {
        val route = resolvedRoute?.route
        route != null && app.bergamotModels.isRouteReady(route)
    }
    val offlineReady = if (bergamotSelected) bergamotReady else mlKitReady
    val apiNeedsKey = settings.activeEngine.needsApiKey

    val sourceName = settings.sourceLanguage.englishName
    val targetLabel = targetName(settings.targetLanguage)
    val onDeviceName = stringResource(
        if (settings.onDeviceEngine == OnDeviceEngine.BERGAMOT) {
            R.string.engine_name_bergamot
        } else {
            R.string.engine_name_mlkit
        },
    )
    val engineName = when (settings.quality) {
        QualityMode.BEST_ONLY -> settings.aiModel.trim().ifBlank { stringResource(R.string.pass_engine_ai_engine) }
        QualityMode.BEST_PROGRESSIVE -> stringResource(R.string.pass_engine_hybrid_engine, onDeviceName)
        QualityMode.FAST -> onDeviceName
    }
    val engineReady = when (settings.quality) {
        QualityMode.BEST_ONLY -> !apiNeedsKey
        QualityMode.BEST_PROGRESSIVE -> !apiNeedsKey && offlineReady
        QualityMode.FAST -> offlineReady
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Serifu.colors.bg)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Serifu.margin),
    ) {
        TopBar(onBack = onBack, title = stringResource(R.string.engine_title))

        SectionTitle(stringResource(R.string.engine_section_mode))
        val modeDescriptions = listOf(
            stringResource(R.string.pass_mode_ondevice_desc),
            stringResource(R.string.pass_mode_progressive_desc),
            stringResource(R.string.pass_mode_aionly_desc),
        )
        val modeIndex = when (settings.quality) {
            QualityMode.FAST -> 0
            QualityMode.BEST_PROGRESSIVE -> 1
            QualityMode.BEST_ONLY -> 2
        }
        ExpressiveButtonGroup(
            labels = listOf(
                stringResource(R.string.engine_mode_on_device),
                // Compact enough for a three-up button group; the selected mode's
                // full sentence sits directly below.
                "Hybrid",
                stringResource(R.string.engine_mode_ai_only),
            ),
            selectedIndex = modeIndex,
            onSelect = { index ->
                viewModel.update {
                    it.copy(
                        quality = when (index) {
                            0 -> QualityMode.FAST
                            1 -> QualityMode.BEST_PROGRESSIVE
                            else -> QualityMode.BEST_ONLY
                        },
                    )
                }
            },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = modeDescriptions[modeIndex],
            style = Serifu.type.caption,
            color = c.textSecondary,
        )
        Spacer(Modifier.height(8.dp))
        val statusCaption = when {
            engineReady -> stringResource(R.string.pass_engine_saved_caption, sourceName, targetLabel, engineName)
            apiNeedsKey -> stringResource(R.string.pass_engine_missing_key_caption, engineName)
            else -> stringResource(R.string.pass_engine_missing_model_caption, sourceName, targetLabel)
        }
        val statusColor = when {
            engineReady -> readyGreen
            apiNeedsKey -> c.primaryText
            else -> c.textSecondary
        }
        Text(
            text = statusCaption,
            style = Serifu.type.caption,
            color = statusColor,
            modifier = if (!engineReady && !apiNeedsKey) {
                Modifier.clickable(onClick = onOpenLanguages)
            } else {
                Modifier
            },
        )

        if (showOnDevice) {
            SectionTitle(stringResource(R.string.engine_section_on_device))
            val onDeviceDescriptions = listOf(
                stringResource(R.string.pass_bergamot_tradeoff),
                stringResource(R.string.pass_mlkit_tradeoff),
            )
            val onDeviceIndex = if (settings.onDeviceEngine == OnDeviceEngine.BERGAMOT) 0 else 1
            ExpressiveButtonGroup(
                labels = listOf(
                    stringResource(R.string.engine_name_bergamot),
                    stringResource(R.string.engine_name_mlkit),
                ),
                selectedIndex = onDeviceIndex,
                onSelect = { index ->
                    viewModel.update {
                        it.copy(
                            onDeviceEngine = if (index == 0) OnDeviceEngine.BERGAMOT else OnDeviceEngine.MLKIT,
                        )
                    }
                },
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = onDeviceDescriptions[onDeviceIndex],
                style = Serifu.type.caption,
                color = c.textSecondary,
            )
        }

        if (usingApi) {
            var keyFocus by remember { mutableStateOf(false) }
            var modelFocus by remember { mutableStateOf(false) }
            var endpointFocus by remember { mutableStateOf(false) }

            // The key is re-seeded from DataStore; it must not persist in saved instance state.
            var localKey by remember { mutableStateOf(settings.aiApiKey) }
            var localModel by rememberSaveable { mutableStateOf(settings.aiModel) }
            var localEndpoint by rememberSaveable { mutableStateOf(settings.aiEndpoint) }
            var showPassword by remember { mutableStateOf(false) }

            LaunchedEffect(settings.aiApiKey) {
                if (!keyFocus) localKey = settings.aiApiKey
            }
            LaunchedEffect(settings.aiModel) {
                if (!modelFocus) localModel = settings.aiModel
            }
            LaunchedEffect(settings.aiEndpoint) {
                if (!endpointFocus) localEndpoint = settings.aiEndpoint
            }

            LaunchedEffect(localKey) {
                delay(300)
                if (localKey != settings.aiApiKey) {
                    viewModel.update { it.copy(aiApiKey = localKey) }
                }
            }
            LaunchedEffect(localModel) {
                delay(300)
                if (localModel != settings.aiModel) {
                    viewModel.update { it.copy(aiModel = localModel) }
                }
            }
            LaunchedEffect(localEndpoint) {
                delay(300)
                if (localEndpoint != settings.aiEndpoint) {
                    viewModel.update { it.copy(aiEndpoint = localEndpoint) }
                }
            }

            // Leaving inside the debounce window must not drop the last edit.
            DisposableEffect(Unit) {
                onDispose {
                    val key = localKey
                    val model = localModel
                    val endpoint = localEndpoint
                    if (key != settings.aiApiKey || model != settings.aiModel || endpoint != settings.aiEndpoint) {
                        viewModel.update { it.copy(aiApiKey = key, aiModel = model, aiEndpoint = endpoint) }
                    }
                }
            }

            val preset = ApiPreset.detect(localEndpoint)
            val keyMissing = preset.requiresApiKey && localKey.isBlank()

            SectionTitle(stringResource(R.string.engine_section_ai))
            if (keyMissing) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = painterResource(SerifuIcons.Warning),
                        contentDescription = null,
                        tint = c.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.pass_api_key_required),
                        style = Serifu.type.caption.copy(fontWeight = FontWeight.Bold),
                        color = c.primaryText,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }

            GroupLabel(stringResource(R.string.engine_api_presets_label))
            Spacer(Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Pill(
                    text = stringResource(R.string.engine_api_preset_openai),
                    selected = preset == ApiPreset.OPENAI,
                    onClick = {
                        localEndpoint = "https://api.openai.com/v1/chat/completions"
                        if (localModel.isBlank() || localModel.contains("llama", ignoreCase = true) || localModel.contains("/") || localModel.startsWith("gemini", ignoreCase = true)) {
                            localModel = "gpt-4o-mini"
                        }
                    },
                )
                Pill(
                    text = stringResource(R.string.engine_api_preset_gemini),
                    selected = preset == ApiPreset.GEMINI,
                    onClick = {
                        localEndpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"
                        localModel = "gemini-2.5-flash"
                    },
                )
                Pill(
                    text = stringResource(R.string.engine_api_preset_openrouter),
                    selected = preset == ApiPreset.OPENROUTER,
                    onClick = {
                        localEndpoint = "https://openrouter.ai/api/v1/chat/completions"
                        localModel = "google/gemini-2.5-flash"
                    },
                )
                Pill(
                    text = stringResource(R.string.engine_api_preset_ollama),
                    selected = preset == ApiPreset.LOCAL,
                    onClick = {
                        localEndpoint = "http://127.0.0.1:11434/v1/chat/completions"
                        localModel = "qwen2.5:7b"
                    },
                )
            }
            if (preset == ApiPreset.GEMINI) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.ai_gemini_model_note),
                    style = Serifu.type.caption,
                    color = c.textSecondary,
                )
            }
            Spacer(Modifier.height(10.dp))

            GroupLabel(stringResource(R.string.ai_api_key_label))
            Spacer(Modifier.height(4.dp))
            SerifuTextField(
                value = localKey,
                onValueChange = { localKey = it },
                placeholder = stringResource(
                    if (preset.requiresApiKey) {
                        R.string.pass_key_placeholder_cloud
                    } else {
                        R.string.pass_key_placeholder_local
                    },
                ),
                modifier = Modifier.onFocusChanged { keyFocus = it.isFocused },
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Next,
                    autoCorrectEnabled = false,
                ),
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (localKey.isNotEmpty()) {
                            IconButton(onClick = {
                                localKey = ""
                                viewModel.update { it.copy(aiApiKey = "") }
                            }) {
                                Icon(
                                    painter = painterResource(SerifuIcons.Close),
                                    contentDescription = stringResource(R.string.cd_clear_key),
                                    tint = c.textSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                painter = painterResource(if (showPassword) SerifuIcons.EyeOff else SerifuIcons.Eye),
                                contentDescription = stringResource(
                                    if (showPassword) R.string.cd_hide_key else R.string.cd_show_key,
                                ),
                                tint = c.textSecondary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                },
            )
            Spacer(Modifier.height(10.dp))

            GroupLabel(stringResource(R.string.ai_model_label))
            Spacer(Modifier.height(4.dp))
            SerifuTextField(
                value = localModel,
                onValueChange = { localModel = it },
                placeholder = stringResource(R.string.ai_model_placeholder),
                modifier = Modifier.onFocusChanged { modelFocus = it.isFocused },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Next,
                    autoCorrectEnabled = false,
                ),
                trailingIcon = if (localModel.isNotEmpty()) {
                    {
                        IconButton(onClick = {
                            localModel = ""
                            viewModel.update { it.copy(aiModel = "") }
                        }) {
                            Icon(
                                painter = painterResource(SerifuIcons.Close),
                                contentDescription = stringResource(R.string.cd_clear_model),
                                tint = c.textSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                } else null,
            )
            Spacer(Modifier.height(10.dp))

            var probing by remember { mutableStateOf(false) }
            var probeResult by remember { mutableStateOf<EngineProbeResult?>(null) }
            val probeScope = rememberCoroutineScope()
            ActionButton(
                text = stringResource(R.string.pass_test_connection),
                onClick = {
                    probeScope.launch {
                        probing = true
                        probeResult = null
                        probeResult = probeEngineConnection(localEndpoint, localKey, localModel)
                        probing = false
                    }
                },
                style = ActionStyle.Ghost,
            )
            Spacer(Modifier.height(6.dp))
            when {
                probing -> Text(
                    text = stringResource(R.string.pass_probe_testing),
                    style = Serifu.type.caption,
                    color = c.textSecondary,
                )
                probeResult is EngineProbeResult.Ok -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.pass_probe_connected) + " · ",
                        style = Serifu.type.caption,
                        color = readyGreen,
                    )
                    Text(
                        text = stringResource(
                            R.string.pass_ms_value,
                            (probeResult as EngineProbeResult.Ok).latencyMs.toInt(),
                        ),
                        style = Serifu.type.monoSmall,
                        color = readyGreen,
                    )
                }
                probeResult is EngineProbeResult.HttpError -> Text(
                    text = stringResource(
                        R.string.pass_probe_http_failed,
                        (probeResult as EngineProbeResult.HttpError).statusCode,
                    ),
                    style = Serifu.type.caption,
                    color = c.primaryText,
                )
                probeResult is EngineProbeResult.Failed -> Text(
                    text = stringResource(R.string.pass_probe_failed),
                    style = Serifu.type.caption,
                    color = c.primaryText,
                )
            }

            Spacer(Modifier.height(10.dp))
            var showCustomEndpoint by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(preset) {
                if (preset == ApiPreset.CUSTOM || preset == ApiPreset.LOCAL) showCustomEndpoint = true
            }
            SettingLine(
                label = stringResource(R.string.engine_api_custom_endpoint_toggle),
                value = probeBaseHost(localEndpoint),
                showChevron = true,
                onClick = { showCustomEndpoint = !showCustomEndpoint },
            )
            if (showCustomEndpoint) {
                Spacer(Modifier.height(10.dp))
                GroupLabel(stringResource(R.string.ai_endpoint_label))
                Spacer(Modifier.height(4.dp))
                SerifuTextField(
                    value = localEndpoint,
                    onValueChange = { localEndpoint = it },
                    placeholder = stringResource(R.string.ai_endpoint_placeholder),
                    modifier = Modifier.onFocusChanged { endpointFocus = it.isFocused },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                        autoCorrectEnabled = false,
                    ),
                    trailingIcon = if (localEndpoint.isNotEmpty()) {
                        {
                            IconButton(onClick = {
                                localEndpoint = ""
                                viewModel.update { it.copy(aiEndpoint = "") }
                            }) {
                                Icon(
                                    painter = painterResource(SerifuIcons.Close),
                                    contentDescription = stringResource(R.string.cd_clear_endpoint),
                                    tint = c.textSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    } else null,
                )
            }

            Spacer(Modifier.height(14.dp))
            GroupLabel(stringResource(R.string.reasoning_effort_label))
            Spacer(Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReasoningEffort.entries.forEach { effort ->
                    Pill(
                        text = effort.label,
                        selected = settings.reasoningEffort == effort,
                        onClick = { viewModel.update { it.copy(reasoningEffort = effort) } },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.pass_reasoning_desc),
                style = Serifu.type.caption,
                color = c.textSecondary,
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** Pending one-shot download approved for mobile data. */
private data class CellularRequest(val sizeMb: Int, val start: () -> Unit)

/** Green accent for positive ready/enabled confirmation. */
@Composable
private fun readyGreen(): Color = Serifu.colors.positive

/**
 * Equal-width single-row segmented control for 2-3 short options. The
 * selected segment gets the selection fill (paper in dark, ink in light);
 * descriptions render inside every option, selected or not.
 */
@Composable
private fun SettingsSegmentedControl(
    titles: List<String>,
    descriptions: List<String?>?,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tick = rememberTick()
    val c = Serifu.colors
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, c.inactive, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        titles.forEachIndexed { index, title ->
            val selected = index == selectedIndex
            val desc = descriptions?.getOrNull(index)
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .background(if (selected) c.text else Color.Transparent)
                    .selectable(selected = selected, role = Role.RadioButton) {
                        tick()
                        onSelect(index)
                    }
                    .padding(horizontal = 6.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = title,
                        style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                        color = if (selected) c.bg else c.text,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (desc != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = desc,
                            style = Serifu.type.caption.copy(fontSize = 11.sp),
                            color = if (selected) c.bg.copy(alpha = 0.78f) else c.textSecondary,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (index < titles.lastIndex) {
                Box(
                    Modifier
                        .width(1.dp)
                        .height(36.dp)
                        .background(c.hairline),
                )
            }
        }
    }
}

/** Horizontal chip row with a 24dp right-edge fade instead of a hard clip. */
@Composable
private fun EdgeFadeScroller(
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val c = Serifu.colors
    Box(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            content()
            Spacer(Modifier.width(20.dp))
        }
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(24.dp)
                    .fillMaxHeight()
                    .background(Brush.horizontalGradient(listOf(Color.Transparent, c.bg))),
            )
        }
    }
}

/** Compact × for cancelling a download; never a capsule matching Delete. */
@Composable
private fun CancelXButton(onClick: () -> Unit) {
    val c = Serifu.colors
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Icon(
            painter = painterResource(SerifuIcons.Close),
            contentDescription = stringResource(R.string.download_cancel),
            tint = c.textSecondary,
            modifier = Modifier.size(16.dp),
        )
    }
}

/** Compact trash icon for a delete that always confirms first. */
@Composable
private fun TrashButton(
    onClick: () -> Unit,
    contentDescription: String,
    tint: Color = Serifu.colors.textSecondary,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Icon(
            imageVector = TrashGlyph,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

private fun strokeGlyph(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            PathParser().parsePathString(path).toNodes(),
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }.build()

private val SearchGlyph: ImageVector =
    strokeGlyph("search", "M4 10.5a6.5 6.5 0 1 1 13 0 6.5 6.5 0 1 1-13 0M15.5 15.5l5 5")

private val TrashGlyph: ImageVector =
    strokeGlyph("trash", "M4.5 6.5h15M9.5 6.5v-2h5v2M6.8 6.5l0.7 13h9l0.7-13M10 10.5v6M14 10.5v6")

/**
 * On-disk size of a Bergamot route: the installed bytes of its legs, not the
 * catalog's archive size. Falls back to the catalog size when the legs are
 * not on the phone (nothing installed yet).
 */
private fun onDiskRouteMb(
    models: BergamotModelManager,
    installed: List<BergamotInstalledModel>,
    route: ModelRoute,
): Int {
    val legs = when (route) {
        is ModelRoute.Direct -> listOf(route.model)
        is ModelRoute.Pivot -> listOf(route.first, route.second)
    }
    val keys = legs.map { models.storageKey(it.from, it.to, it.architecture) }.toSet()
    val bytes = installed
        .filter { models.storageKey(it.from, it.to, it.architecture) in keys }
        .sumOf { it.bytes }
    return if (bytes > 0L) {
        ((bytes + 512L * 1024L) / (1024L * 1024L)).toInt().coerceAtLeast(1)
    } else {
        route.sizeMb
    }
}

/** Subtle slider endpoint labels using the slider's real min and max. */
@Composable
private fun SliderEndpoints(start: String, end: String) {
    val c = Serifu.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = start, style = Serifu.type.monoTiny, color = c.muted)
        Text(text = end, style = Serifu.type.monoTiny, color = c.muted)
    }
}

/** Live floating-pill swatch over a split black-and-white manga strip. */
@Composable
private fun PillSwatch(alpha: Float) {
    val c = Serifu.colors
    val shape = RoundedCornerShape(8.dp)
    val pillShape = RoundedCornerShape(100)
    Box(
        Modifier
            .padding(start = 12.dp)
            .size(width = 52.dp, height = 68.dp)
            .clip(shape)
            .background(Color.White)
            .border(1.dp, c.hairline, shape),
    ) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight().background(Color.Black))
            Box(Modifier.weight(1f).fillMaxHeight().background(Color.White))
        }
        // Matches FloatingControlPillView & onboarding schematic: opaque paper disc,
        // 1dp ink hairline, bold vermilion 日.
        Box(
            Modifier
                .align(Alignment.Center)
                .size(28.dp)
                .alpha(alpha)
                .clip(pillShape)
                .background(LightPalette.bg)
                .border(1.dp, LightPalette.text, pillShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "日",
                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                color = LightPalette.primary,
            )
        }
    }
}


@Composable
fun DebugScreen(viewModel: HomeViewModel, onBack: () -> Unit) {
    ExpressiveScreen { DebugContent(viewModel, onBack) }
}

@Composable
private fun DebugContent(viewModel: HomeViewModel, onBack: () -> Unit) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val app = context.applicationContext as SerifuApp
    val presence by app.readerPresence.collectAsState()
    val timings by app.pipelineTimings.collectAsState()
    val c = Serifu.colors

    Column(
        Modifier
            .fillMaxSize()
            .background(Serifu.colors.bg)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Serifu.margin),
    ) {
        TopBar(onBack = onBack, title = stringResource(R.string.debug_title))

        SectionTitle(stringResource(R.string.diagnostics))
        SwitchLine(
            label = stringResource(R.string.debug_overlay),
            checked = settings.debugOverlay,
            onCheckedChange = { checked -> viewModel.update { it.copy(debugOverlay = checked) } },
            subtitle = stringResource(R.string.debug_overlay_subtitle),
        )
        Spacer(Modifier.height(10.dp))

        GroupLabel(stringResource(R.string.reasoning_effort_label))
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ReasoningEffort.entries.forEach { effort ->
                Pill(
                    text = effort.label,
                    selected = settings.reasoningEffort == effort,
                    onClick = { viewModel.update { it.copy(reasoningEffort = effort) } },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.reasoning_effort_desc),
            style = Serifu.type.caption,
            color = c.textSecondary,
        )

        SectionTitle(stringResource(R.string.window_state))
        Text(
            text = stringResource(R.string.debug_limit),
            style = Serifu.type.bodySecondary,
            color = c.textSecondary,
        )
        Spacer(Modifier.height(8.dp))
        val currentForeground = presence.foregroundPackage?.let {
            stringResource(R.string.foreground_line, it)
        } ?: stringResource(R.string.foreground_none)
        Text(
            text = currentForeground,
            style = Serifu.type.monoSmall,
            color = c.primaryText,
            modifier = Modifier.padding(vertical = 4.dp),
        )
        Spacer(Modifier.height(8.dp))
        val hideLine = if (timings.hideSamples == 0) {
            stringResource(R.string.hide_waiting)
        } else {
            stringResource(R.string.hide_latency, timings.hideUs / 1000, (timings.hideUs % 1000) / 100)
        }
        Text(
            text = hideLine,
            style = Serifu.type.monoSmall,
            color = c.textSecondary,
            modifier = Modifier.padding(vertical = 4.dp),
        )

        SectionTitle(stringResource(R.string.timings))
        Text(
            text = stringResource(
                R.string.timing_total,
                timings.totalMs,
                timings.cacheResult.ifEmpty { stringResource(R.string.timing_cache_miss) },
            ),
            style = Serifu.type.monoSmall,
            color = c.text,
            modifier = Modifier.padding(vertical = 2.dp),
        )
        Text(
            text = stringResource(R.string.timing_capture, timings.captureMs, timings.convertMs),
            style = Serifu.type.monoSmall,
            color = c.textSecondary,
            modifier = Modifier.padding(vertical = 2.dp),
        )
        Text(
            text = stringResource(R.string.timing_fingerprint, timings.fingerprintMs, timings.ocrMs),
            style = Serifu.type.monoSmall,
            color = c.textSecondary,
            modifier = Modifier.padding(vertical = 2.dp),
        )
        Text(
            text = stringResource(R.string.timing_layout, timings.clusterMs, timings.layoutMs),
            style = Serifu.type.monoSmall,
            color = c.textSecondary,
            modifier = Modifier.padding(vertical = 2.dp),
        )
        Text(
            text = stringResource(R.string.timing_mlkit, timings.translateMlKitMs),
            style = Serifu.type.monoSmall,
            color = c.textSecondary,
            modifier = Modifier.padding(vertical = 2.dp),
        )
        Text(
            text = stringResource(R.string.timing_bergamot, timings.translateBergamotMs),
            style = Serifu.type.monoSmall,
            color = c.textSecondary,
            modifier = Modifier.padding(vertical = 2.dp),
        )
        if (timings.selfDiscarded > 0) {
            Text(
                text = stringResource(R.string.timing_self, timings.selfDiscarded),
                style = Serifu.type.monoSmall,
                color = c.primaryText,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        ActionButton(
            text = stringResource(R.string.open_test_page),
            onClick = {
                context.startActivity(Intent(context, TestPageActivity::class.java))
            },
            style = ActionStyle.Primary,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    ExpressiveScreen { AboutContent(onBack) }
}

@Composable
private fun AboutContent(onBack: () -> Unit) {
    val context = LocalContext.current
    val c = Serifu.colors
    var activeLicense by remember { mutableStateOf<String?>(null) }
    val version = remember(context.packageName) { context.versionName() }
    val licenses = remember { context.assets.list("licenses")?.sorted().orEmpty() }

    if (activeLicense != null) {
        val licenseName = activeLicense!!
        val content = remember(licenseName) {
            try {
                context.assets.open("licenses/$licenseName").bufferedReader().use { it.readText() }
            } catch (e: Exception) {
                "Unable to load license: ${e.message}"
            }
        }
        AlertDialog(
            onDismissRequest = { activeLicense = null },
            confirmButton = {
                ActionButton(stringResource(R.string.close), onClick = { activeLicense = null }, style = ActionStyle.Primary)
            },
            title = { Text(licenseLabel(licenseName), style = Serifu.type.title, color = c.text) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(content, style = Serifu.type.monoSmall, color = c.textSecondary)
                }
            },
            shape = RoundedCornerShape(Serifu.radiusSurface),
            containerColor = c.surface,
            tonalElevation = 0.dp,
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Serifu.colors.bg)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Serifu.margin),
    ) {
        TopBar(onBack = onBack, title = stringResource(R.string.about_title))
        Spacer(Modifier.height(8.dp))
        BrandLockup()
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.version_format, version),
            style = Serifu.type.monoSmall,
            color = c.textSecondary,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.about_body),
            style = Serifu.type.bodySecondary,
            color = c.textSecondary,
        )

        SectionTitle(stringResource(R.string.licenses))
        licenses.forEach { name ->
            SettingLine(
                label = licenseLabel(name),
                showChevron = true,
                showHairline = true,
                onClick = { activeLicense = name },
            )
        }

        SectionTitle(stringResource(R.string.developer_label))
        SettingLine(
            label = stringResource(R.string.developer_github_label),
            value = stringResource(R.string.developer_github_value),
            showChevron = true,
            showHairline = true,
            onClick = {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/walsoup"))
                runCatching { context.startActivity(intent) }
            },
        )
        SettingLine(
            label = stringResource(R.string.source_code_label),
            value = stringResource(R.string.source_code_value),
            showChevron = true,
            showHairline = false,
            onClick = {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/walsoup/Serifu"))
                runCatching { context.startActivity(intent) }
            },
        )
        Spacer(Modifier.height(24.dp))
    }
}

private fun licenseLabel(file: String): String = when (file) {
    "OFL-AtkinsonHyperlegible.txt" -> "Atkinson Hyperlegible"
    "OFL-Bangers.txt" -> "Bangers"
    "OFL-ComicNeue.txt" -> "Comic Neue"
    "OFL-DelaGothicOne.txt" -> "Dela Gothic One"
    "OFL-PatrickHand.txt" -> "Patrick Hand"
    "mlkit-terms.txt" -> "ML Kit"
    "bergamot-mpl-2.0.txt" -> "Bergamot Translator (MPL-2.0)"
    "mozilla-translation-models.txt" -> "Mozilla Translation Models"
    else -> file.substringBeforeLast('.')
}
