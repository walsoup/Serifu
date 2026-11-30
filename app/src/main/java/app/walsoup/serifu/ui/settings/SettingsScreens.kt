package app.walsoup.serifu.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.delay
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
import androidx.compose.ui.res.pluralStringResource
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
import app.walsoup.serifu.ui.components.rememberBergamotRoute
import app.walsoup.serifu.ui.components.rememberBergamotUnsupportedTargets
import app.walsoup.serifu.ui.components.rememberLaunchableApps
import app.walsoup.serifu.ui.home.HomeViewModel
import app.walsoup.serifu.ui.design.ActionButton
import app.walsoup.serifu.ui.design.ActionStyle
import app.walsoup.serifu.ui.design.BrandLockup
import app.walsoup.serifu.ui.design.SerifuConfirmDialog
import app.walsoup.serifu.ui.design.SerifuProgressBar
import app.walsoup.serifu.ui.design.SerifuSlider
import app.walsoup.serifu.ui.design.StatusBadge
import app.walsoup.serifu.ui.design.bergamotDisplayName
import app.walsoup.serifu.ui.design.fullName
import app.walsoup.serifu.ui.design.label
import app.walsoup.serifu.ui.design.shortName
import app.walsoup.serifu.ui.design.targetName
import app.walsoup.serifu.ui.design.LightPalette
import app.walsoup.serifu.ui.design.GroupLabel
import app.walsoup.serifu.ui.design.Hairline
import app.walsoup.serifu.ui.design.Pill
import app.walsoup.serifu.ui.design.SectionTitle
import app.walsoup.serifu.ui.design.Serifu
import app.walsoup.serifu.ui.design.SerifuSwitch
import app.walsoup.serifu.ui.design.SerifuTextField
import app.walsoup.serifu.ui.design.SettingLine
import app.walsoup.serifu.ui.design.SwitchLine
import app.walsoup.serifu.ui.design.TopBar
import app.walsoup.serifu.ui.versionName

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguagesScreen(
    viewModel: HomeViewModel,
    onBack: () -> Unit,
    onOpenEngine: () -> Unit = {},
    scrollState: ScrollState = rememberScrollState(),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val c = Serifu.colors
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
    val neededMlKitMb = allPacks.filter { it.code in needed }.sumOf { it.sizeMb }
    val installedMlKitPacks = allPacks.filter { it.code in downloadedCodes }
    val installedMlKitMb = installedMlKitPacks.sumOf { it.sizeMb }
    val bergamotOnPhoneMb = ((bergamotInstalled.sumOf { it.bytes } + 512L * 1024L) / (1024L * 1024L)).toInt()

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

    val activeEngineLabel = when (settings.activeEngine.kind) {
        ActiveEngine.Kind.ML_KIT -> stringResource(R.string.engine_tag_mlkit)
        ActiveEngine.Kind.BERGAMOT -> stringResource(R.string.engine_tag_bergamot)
        ActiveEngine.Kind.API_ONLY, ActiveEngine.Kind.API_PROGRESSIVE -> stringResource(R.string.engine_api)
    }

    pendingDelete?.let { pack ->
        SerifuConfirmDialog(
            title = stringResource(R.string.delete_mlkit_title, pack.name),
            text = stringResource(R.string.delete_mlkit_body, pack.name),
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
    pendingRouteDelete?.let { route ->
        val halfMb: (String, String, String, Int) -> Int = { from, to, arch, fallback ->
            bergamotInstalled.firstOrNull { it.from == from && it.to == to && it.architecture == arch }
                ?.sizeMb ?: fallback
        }
        val (title, body) = when (route) {
            is ModelRoute.Direct -> {
                val from = bergamotDisplayName(route.model.from)
                val to = bergamotDisplayName(route.model.to)
                val mb = halfMb(route.model.from, route.model.to, route.model.architecture, route.model.sizeMb)
                stringResource(R.string.delete_bergamot_single_title, from, to) to
                    stringResource(R.string.delete_bergamot_single_body, from, to, mb)
            }
            is ModelRoute.Pivot -> {
                @Composable
                fun halfItem(from: String, to: String, arch: String, fallback: Int): String {
                    val mb = halfMb(from, to, arch, fallback)
                    return stringResource(
                        R.string.delete_bergamot_half_item,
                        bergamotDisplayName(from),
                        bergamotDisplayName(to),
                        mb,
                    )
                }
                stringResource(R.string.delete_bergamot_pivot_title, sourceName, targetLabel) to
                    stringResource(
                        R.string.delete_bergamot_pivot_body,
                        halfItem(route.first.from, route.first.to, route.first.architecture, route.first.sizeMb),
                        halfItem(route.second.from, route.second.to, route.second.architecture, route.second.sizeMb),
                    )
            }
        }
        SerifuConfirmDialog(
            title = title,
            text = body,
            confirmLabel = stringResource(R.string.delete),
            onConfirm = {
                coroutineScope.launch {
                    when (route) {
                        is ModelRoute.Direct -> app.bergamotModels.deletePair(
                            route.model.from,
                            route.model.to,
                            route.model.architecture,
                        )
                        is ModelRoute.Pivot -> {
                            app.bergamotModels.deletePair(
                                route.first.from,
                                route.first.to,
                                route.first.architecture,
                            )
                            app.bergamotModels.deletePair(
                                route.second.from,
                                route.second.to,
                                route.second.architecture,
                            )
                        }
                    }
                }
                pendingRouteDelete = null
            },
            onDismiss = { pendingRouteDelete = null },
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

        GroupLabel(stringResource(R.string.lang_from_label))
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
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
            emphasis = true,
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
            subtitle = stringResource(R.string.wifi_subtitle),
        )
        Spacer(Modifier.height(8.dp))

        if (!bergamotActive) {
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
                                text = "$sourceName \u2192 $targetLabel",
                                style = Serifu.type.body,
                                color = c.text,
                            )
                            StatusBadge(text = stringResource(R.string.lang_active_badge))
                        }
                        Spacer(Modifier.height(2.dp))
                        val subtitle = when {
                            downloadingNeeded.isNotEmpty() -> stringResource(R.string.pack_downloading)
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
                            color = if (neededError != null || downloadingNeeded.isNotEmpty()) {
                                c.primaryText
                            } else {
                                c.textSecondary
                            },
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    when {
                        downloadingNeeded.isNotEmpty() -> Pill(
                            text = stringResource(R.string.download_cancel),
                            selected = false,
                            onClick = {
                                LanguageModelManager.cancelDownload(downloadingNeeded.map { it.code }.toSet())
                            },
                        )
                        neededError != null || missingNeeded.isNotEmpty() -> Pill(
                            text = stringResource(
                                if (neededError != null) R.string.download_retry else R.string.download,
                            ),
                            selected = true,
                            onClick = {
                                LanguageModelManager.startDownload(
                                    app.appScope,
                                    missingNeeded.map { it.code }.toSet(),
                                    settings.wifiOnlyDownloads,
                                    context,
                                )
                            },
                        )
                    }
                }
            }
            Hairline()
        } else {
            val route = resolvedRoute.route
            val routeKeys = route?.let { app.bergamotModels.routeStorageKeys(it) }.orEmpty()
            val routeReady = route != null && routeKeys.isNotEmpty() && routeKeys.all { it in bergamotReadyKeys }
            val routeDownloading = routeKeys.any { it in bergamotInProgress }
            val routeAgg = route?.let { app.bergamotModels.routeProgress(it, bergamotProgress, bergamotReadyKeys) }
            val routeError = routeKeys.firstNotNullOfOrNull { bergamotErrors[it] }
            val activeLeg = if (route is ModelRoute.Pivot && routeDownloading) {
                val legs = listOf(route.first, route.second)
                val idx = routeKeys.indexOfFirst { it in bergamotInProgress || bergamotProgress[it] != null }
                    .coerceAtLeast(0)
                idx to legs[idx]
            } else {
                null
            }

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
                                text = "$sourceName \u2192 $targetLabel",
                                style = Serifu.type.body,
                                color = c.text,
                            )
                            StatusBadge(text = stringResource(R.string.lang_active_badge))
                        }
                        Spacer(Modifier.height(2.dp))
                        val subtitle = when {
                            !BergamotNative.available -> stringResource(R.string.engine_bergamot_native_missing)
                            resolvedRoute.loading -> stringResource(R.string.lang_model_resolving)
                            route == null -> stringResource(R.string.lang_bergamot_unsupported, sourceName, targetLabel)
                            routeDownloading && activeLeg != null -> {
                                val (idx, leg) = activeLeg
                                val downMb = routeAgg?.downloadedBytes?.div(1024L * 1024L)?.toInt() ?: 0
                                val totalMb = routeAgg?.let {
                                    ((it.totalBytes + 512L * 1024L) / (1024L * 1024L)).toInt().coerceAtLeast(1)
                                } ?: route?.sizeMb ?: 1
                                val legName = "${bergamotDisplayName(leg.from)} \u2192 ${bergamotDisplayName(leg.to)}"
                                stringResource(
                                    R.string.lang_model_pivot_progress,
                                    idx + 1,
                                    2,
                                    legName,
                                    "$downMb / $totalMb MB",
                                )
                            }
                            routeDownloading -> stringResource(R.string.pack_downloading)
                            routeError != null -> routeError.label()
                            routeReady -> stringResource(R.string.lang_model_on_phone, route.sizeMb)
                            route is ModelRoute.Pivot -> stringResource(
                                R.string.lang_model_pivot_download_size,
                                route.sizeMb,
                            )
                            else -> stringResource(R.string.lang_model_download_size, route.sizeMb)
                        }
                        Text(
                            text = subtitle,
                            style = Serifu.type.caption,
                            color = if (routeError != null || routeDownloading) c.primaryText else c.textSecondary,
                        )
                    }
                    if (BergamotNative.available && route != null) {
                        Spacer(Modifier.width(12.dp))
                        when {
                            routeDownloading -> Pill(
                                text = stringResource(R.string.download_cancel),
                                selected = false,
                                onClick = { app.bergamotModels.cancelRouteDownload(route) },
                            )
                            routeReady -> Pill(
                                text = stringResource(R.string.delete),
                                selected = false,
                                onClick = { pendingRouteDelete = route },
                            )
                            routeError != null -> Pill(
                                text = stringResource(R.string.download_retry),
                                selected = true,
                                onClick = {
                                    app.bergamotModels.startDownloadRoute(app.appScope, route, settings.wifiOnlyDownloads)
                                },
                            )
                            else -> Pill(
                                text = stringResource(R.string.download),
                                selected = true,
                                onClick = {
                                    app.bergamotModels.startDownloadRoute(app.appScope, route, settings.wifiOnlyDownloads)
                                },
                            )
                        }
                    } else if (!resolvedRoute.loading && route == null) {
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
                    val fraction = routeAgg?.takeIf { it.totalBytes > 0L }?.let {
                        (it.downloadedBytes.toFloat() / it.totalBytes.toFloat()).coerceIn(0f, 1f)
                    }
                    SerifuProgressBar(progress = if (routeDownloading) fraction else null)
                }
                if (settings.quality != QualityMode.BEST_ONLY) {
                    Spacer(Modifier.height(8.dp))
                    Hairline()
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val fallbackSubtitle = when {
                            downloadingNeeded.isNotEmpty() -> stringResource(R.string.lang_fallback_downloading)
                            neededError != null -> neededError.label()
                            missingNeeded.isNotEmpty() -> stringResource(
                                R.string.lang_fallback_missing,
                                missingNeeded.sumOf { it.sizeMb },
                            )
                            else -> stringResource(R.string.lang_fallback_ready)
                        }
                        Text(
                            text = fallbackSubtitle,
                            style = Serifu.type.caption,
                            color = c.textSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        when {
                            downloadingNeeded.isNotEmpty() -> Pill(
                                text = stringResource(R.string.download_cancel),
                                selected = false,
                                onClick = {
                                    LanguageModelManager.cancelDownload(
                                        downloadingNeeded.map { it.code }.toSet(),
                                    )
                                },
                            )
                            missingNeeded.isNotEmpty() -> Pill(
                                text = stringResource(R.string.lang_fallback_download_action),
                                selected = true,
                                onClick = {
                                    LanguageModelManager.startDownload(
                                        app.appScope,
                                        missingNeeded.map { it.code }.toSet(),
                                        settings.wifiOnlyDownloads,
                                        context,
                                    )
                                },
                            )
                        }
                    }
                }
            }
            Hairline()
        }

        if (bergamotInstalled.isNotEmpty() || installedMlKitPacks.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            GroupLabel(stringResource(R.string.lang_downloaded_title))
            Spacer(Modifier.height(4.dp))
            val storageHeader = when {
                bergamotInstalled.isNotEmpty() && installedMlKitPacks.isNotEmpty() ->
                    pluralStringResource(
                        R.plurals.lang_storage_mixed,
                        installedMlKitPacks.size,
                        bergamotOnPhoneMb,
                        installedMlKitPacks.size,
                    )
                bergamotInstalled.isNotEmpty() -> stringResource(
                    R.string.lang_storage_bergamot_only,
                    bergamotOnPhoneMb,
                )
                else -> pluralStringResource(
                    R.plurals.lang_storage_mlkit_only,
                    installedMlKitPacks.size,
                    installedMlKitPacks.size,
                    installedMlKitMb,
                )
            }
            Text(
                text = storageHeader,
                style = Serifu.type.monoSmall,
                color = c.textSecondary,
            )
            Spacer(Modifier.height(6.dp))
            Hairline()
            bergamotInstalled.forEach { model ->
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
                                if (model.architecture == "tiny") {
                                    R.string.lang_downloaded_bergamot_unused_meta
                                } else {
                                    R.string.lang_downloaded_bergamot_meta
                                },
                                model.sizeMb,
                            ),
                            style = Serifu.type.monoSmall,
                            color = c.textSecondary,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Pill(
                        text = stringResource(R.string.delete),
                        selected = false,
                        onClick = { pendingBergamotDelete = model },
                    )
                }
                Hairline()
            }
            installedMlKitPacks.forEach { pack ->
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
                                "${pack.name} \u00B7 ${pack.nativeName}"
                            },
                            style = Serifu.type.body,
                            color = c.text,
                        )
                        Text(
                            text = stringResource(R.string.lang_downloaded_mlkit_meta, pack.sizeMb),
                            style = Serifu.type.monoSmall,
                            color = c.textSecondary,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Pill(
                        text = stringResource(R.string.delete),
                        selected = false,
                        onClick = { pendingDelete = pack },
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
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
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val apps = rememberLaunchableApps()
    var query by remember { mutableStateOf("") }
    val c = Serifu.colors
    val shown = apps.filter {
        query.isBlank() || it.label.contains(query, ignoreCase = true) || it.packageName.contains(query, ignoreCase = true)
    }.sortedWith(compareByDescending<LaunchableApp> { it.packageName in KnownReaders.packages }.thenBy { it.label.lowercase() })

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
        SerifuTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = stringResource(R.string.find_app),
        )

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
                    Text(app.packageName, style = Serifu.type.monoTiny, color = c.textSecondary)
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
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val c = Serifu.colors
    val sampleFont = SerifuFonts.lettering(settings.letteringFont)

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

        // Manga Speech Bubble Preview
        MangaPanel(
            containerColor = LightPalette.bg,
            borderColor = LightPalette.text.copy(alpha = 0.85f),
        ) {
            SpeechBubblePreview(
                text = if (settings.classicCaps && settings.targetLanguage == "en") {
                    stringResource(R.string.lettering_sample).uppercase()
                } else {
                    stringResource(R.string.lettering_sample)
                },
                fontFamily = sampleFont,
                fontLabel = "${settings.letteringFont.fullName} · ${settings.minFontSp}-${settings.maxFontSp} sp",
            )
        }

        SectionTitle(stringResource(R.string.font_label))
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                stringResource(R.string.patrick_note),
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

        SectionTitle(stringResource(R.string.font_size_range))
        SerifuSlider(
            label = stringResource(R.string.font_size_min),
            valueText = stringResource(R.string.min_size, settings.minFontSp),
            value = settings.minFontSp.toFloat(),
            range = Tuning.MIN_FONT_SP_FLOOR.toFloat()..Tuning.MIN_FONT_SP_CEILING.toFloat(),
            steps = Tuning.MIN_FONT_SP_CEILING - Tuning.MIN_FONT_SP_FLOOR - 1,
            onChange = { value -> viewModel.update { it.copy(minFontSp = value.toInt()) } },
        )
        SerifuSlider(
            label = stringResource(R.string.font_size_max),
            valueText = stringResource(R.string.max_size, settings.maxFontSp),
            value = settings.maxFontSp.toFloat(),
            range = Tuning.MAX_FONT_SP_FLOOR.toFloat()..Tuning.MAX_FONT_SP_CEILING.toFloat(),
            steps = Tuning.MAX_FONT_SP_CEILING - Tuning.MAX_FONT_SP_FLOOR - 1,
            onChange = { value -> viewModel.update { it.copy(maxFontSp = value.toInt()) } },
        )

        SectionTitle(stringResource(R.string.sfx_label))
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SfxMode.entries.forEach { mode ->
                Pill(
                    text = mode.label,
                    selected = settings.sfxMode == mode,
                    onClick = { viewModel.update { it.copy(sfxMode = mode) } },
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun BehaviourScreen(viewModel: HomeViewModel, onBack: () -> Unit) {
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
        TopBar(onBack = onBack, title = stringResource(R.string.behaviour_title))

        SectionTitle(stringResource(R.string.behaviour_group_translation))
        SerifuSlider(
            label = stringResource(R.string.settle_debounce),
            valueText = stringResource(R.string.settle_label, settings.settleDelayMs),
            value = settings.settleDelayMs.toFloat(),
            range = Tuning.SETTLE_DELAY_MIN_MS.toFloat()..Tuning.SETTLE_DELAY_MAX_MS.toFloat(),
            steps = (Tuning.SETTLE_DELAY_MAX_MS - Tuning.SETTLE_DELAY_MIN_MS) / Tuning.SETTLE_DELAY_STEP_MS - 1,
            onChange = { value -> viewModel.update { it.copy(settleDelayMs = Tuning.snapSettleDelay(value.toInt())) } },
            subtitle = stringResource(R.string.settle_subtitle),
        )
        SwitchLine(
            label = stringResource(R.string.honorifics),
            checked = settings.keepHonorifics,
            onCheckedChange = { checked -> viewModel.update { it.copy(keepHonorifics = checked) } },
            subtitle = stringResource(R.string.honorifics_subtitle),
        )
        SwitchLine(
            label = stringResource(R.string.skip_latin),
            checked = settings.skipLatinText,
            onCheckedChange = { checked -> viewModel.update { it.copy(skipLatinText = checked) } },
            subtitle = stringResource(R.string.skip_latin_subtitle),
        )

        SectionTitle(stringResource(R.string.behaviour_group_pill))
        GroupLabel(stringResource(R.string.pill_edge_label))
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PillSide.entries.forEach { side ->
                Pill(
                    text = stringResource(
                        if (side == PillSide.START) R.string.pill_edge_left else R.string.pill_edge_right,
                    ),
                    selected = settings.pillSide == side,
                    onClick = { viewModel.update { it.copy(pillSide = side) } },
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        SerifuSlider(
            label = stringResource(R.string.pill_opacity),
            valueText = stringResource(R.string.pill_alpha, (settings.pillIdleAlpha * 100).toInt()),
            value = settings.pillIdleAlpha,
            range = Tuning.PILL_IDLE_ALPHA_MIN..Tuning.PILL_IDLE_ALPHA_MAX,
            steps = 6,
            onChange = { value -> viewModel.update { it.copy(pillIdleAlpha = value) } },
            subtitle = stringResource(R.string.pill_opacity_subtitle),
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
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val c = Serifu.colors
    // Engine owns mode, on-device choice, and AI provider only. All downloads,
    // deletes, and installed-model lists live on Languages.
    val usingApi = settings.activeEngine.usesApi
    val showOnDevice = settings.quality != QualityMode.BEST_ONLY

    Column(
        Modifier
            .fillMaxSize()
            .background(Serifu.colors.bg)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Serifu.margin),
    ) {
        TopBar(onBack = onBack, title = stringResource(R.string.engine_title))
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.engine_body),
            style = Serifu.type.bodySecondary,
            color = c.textSecondary,
        )

        SectionTitle(stringResource(R.string.engine_section_mode))
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Pill(
                text = stringResource(R.string.engine_mode_on_device),
                selected = settings.quality == QualityMode.FAST,
                onClick = { viewModel.update { it.copy(quality = QualityMode.FAST) } },
                modifier = Modifier.fillMaxWidth(),
            )
            Pill(
                text = stringResource(R.string.engine_mode_progressive),
                selected = settings.quality == QualityMode.BEST_PROGRESSIVE,
                onClick = { viewModel.update { it.copy(quality = QualityMode.BEST_PROGRESSIVE) } },
                modifier = Modifier.fillMaxWidth(),
            )
            Pill(
                text = stringResource(R.string.engine_mode_ai_only),
                selected = settings.quality == QualityMode.BEST_ONLY,
                onClick = { viewModel.update { it.copy(quality = QualityMode.BEST_ONLY) } },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(
                when (settings.quality) {
                    QualityMode.FAST -> R.string.engine_mode_on_device_desc
                    QualityMode.BEST_PROGRESSIVE -> R.string.engine_mode_progressive_desc
                    QualityMode.BEST_ONLY -> R.string.engine_mode_ai_only_desc
                },
            ),
            style = Serifu.type.caption,
            color = c.textSecondary,
        )

        if (showOnDevice) {
            SectionTitle(stringResource(R.string.engine_section_on_device))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Pill(
                    text = stringResource(R.string.engine_name_bergamot),
                    selected = settings.onDeviceEngine == OnDeviceEngine.BERGAMOT,
                    onClick = { viewModel.update { it.copy(onDeviceEngine = OnDeviceEngine.BERGAMOT) } },
                    modifier = Modifier.weight(1f),
                )
                Pill(
                    text = stringResource(R.string.engine_name_mlkit),
                    selected = settings.onDeviceEngine == OnDeviceEngine.MLKIT,
                    onClick = { viewModel.update { it.copy(onDeviceEngine = OnDeviceEngine.MLKIT) } },
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(
                    when (settings.onDeviceEngine) {
                        OnDeviceEngine.BERGAMOT -> R.string.engine_bergamot_desc
                        OnDeviceEngine.MLKIT -> R.string.engine_mlkit_desc
                    },
                ),
                style = Serifu.type.caption,
                color = c.textSecondary,
            )
        }

        if (usingApi) {
            SectionTitle(stringResource(R.string.engine_section_ai))
            Spacer(Modifier.height(12.dp))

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

            val preset = ApiPreset.detect(localEndpoint)
            GroupLabel(stringResource(R.string.engine_api_presets_label))
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Pill(
                    text = stringResource(R.string.engine_api_preset_openai),
                    selected = preset == ApiPreset.OPENAI,
                    onClick = {
                        localEndpoint = "https://api.openai.com/v1/chat/completions"
                        if (localModel.isBlank() || localModel.contains("llama", ignoreCase = true) || localModel.contains("/")) {
                            localModel = "gpt-4o-mini"
                        }
                    },
                )
                Pill(
                    text = stringResource(R.string.engine_api_preset_gemini),
                    selected = preset == ApiPreset.GEMINI,
                    onClick = {
                        localEndpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"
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
            var showCustomEndpoint by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(preset) {
                if (preset == ApiPreset.CUSTOM || preset == ApiPreset.LOCAL) showCustomEndpoint = true
            }
            Spacer(Modifier.height(8.dp))

            SettingLine(
                label = stringResource(R.string.engine_api_custom_endpoint_toggle),
                value = stringResource(
                    if (showCustomEndpoint) R.string.disclosure_hide else R.string.disclosure_show,
                ),
                showChevron = false,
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
            Spacer(Modifier.height(12.dp))

            GroupLabel(stringResource(R.string.ai_api_key_label))
            Spacer(Modifier.height(4.dp))
            SerifuTextField(
                value = localKey,
                onValueChange = { localKey = it },
                placeholder = stringResource(R.string.ai_api_key_placeholder),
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
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.ai_api_key_caption),
                style = Serifu.type.caption,
                color = c.textSecondary,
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

            Spacer(Modifier.height(14.dp))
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
        }
        Spacer(Modifier.height(24.dp))
    }
}


@Composable
fun DebugScreen(viewModel: HomeViewModel, onBack: () -> Unit) {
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
