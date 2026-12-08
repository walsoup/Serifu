package app.walsoup.serifu.ui.components

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.serifu.bergamot.BergamotNative
import app.serifu.core.model.LetteringFont
import app.serifu.core.model.ModelVariant
import app.serifu.core.model.QualityMode
import app.serifu.core.model.SfxMode
import app.serifu.core.model.TargetLanguage
import app.serifu.core.model.TriggerMode
import app.serifu.core.translate.BergamotCatalog
import app.serifu.core.translate.ModelRoute
import app.walsoup.serifu.R
import app.walsoup.serifu.SerifuApp
import app.walsoup.serifu.ml.BergamotModelManager
import app.walsoup.serifu.ml.DownloadError
import app.walsoup.serifu.ml.DownloadErrorKind
import app.walsoup.serifu.ml.DownloadStage
import app.walsoup.serifu.ml.LanguageModelManager
import app.walsoup.serifu.settings.ActiveEngine
import app.walsoup.serifu.settings.Settings
import app.walsoup.serifu.ui.theme.DelaGothicOne
import app.walsoup.serifu.ui.theme.ExpressiveSerifuTheme
import kotlinx.coroutines.CancellationException

data class ResolvedBergamotRoute(
    val route: ModelRoute? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

@Composable
fun rememberBergamotRoute(
    bergamotModels: BergamotModelManager,
    sourceTag: String,
    targetTag: String,
    variant: ModelVariant,
): ResolvedBergamotRoute {
    var state by remember(sourceTag, targetTag, variant) {
        mutableStateOf(ResolvedBergamotRoute(loading = true))
    }
    LaunchedEffect(sourceTag, targetTag, variant) {
        state = ResolvedBergamotRoute(loading = true)
        state = try {
            val resolved = bergamotModels.resolveRoute(sourceTag, targetTag, variant)
            ResolvedBergamotRoute(route = resolved, loading = false, error = null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            android.util.Log.w("BergamotRoute", "Failed to resolve Bergamot route", t)
            ResolvedBergamotRoute(route = null, loading = false, error = "")
        }
    }
    return state
}

/**
 * Target tags with no Bergamot route out of [sourceTag]. Empty while loading,
 * when disabled, or when the catalog cannot be fetched (badges stay hidden).
 */
@Composable
fun rememberBergamotUnsupportedTargets(
    bergamotModels: BergamotModelManager,
    sourceTag: String,
    enabled: Boolean,
): Set<String> {
    var unsupported by remember(sourceTag, enabled) { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(sourceTag, enabled) {
        if (!enabled) {
            unsupported = null
            return@LaunchedEffect
        }
        unsupported = try {
            val catalog = bergamotModels.catalog()
            val supported = BergamotCatalog.routesForSource(
                catalog,
                sourceTag,
                TargetLanguage.all.map { it.tag },
                ModelVariant.FULL,
            ).map { it.targetTag }.toSet()
            TargetLanguage.all.map { it.tag }
                .filter { it != sourceTag && it !in supported }
                .toSet()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            android.util.Log.w("BergamotSupport", "Failed to list Bergamot targets", t)
            null
        }
    }
    return unsupported.orEmpty()
}

@Composable
fun ActiveModelStatusCard(
    settings: Settings,
    onOpenEngine: () -> Unit,
    onOpenLanguages: () -> Unit,
    modifier: Modifier = Modifier,
    showReadyState: Boolean = true,
    resolvedRoute: ResolvedBergamotRoute? = null,
    /** When false the card reports state without rendering its own fix button. */
    showAction: Boolean = true,
) {
    val context = LocalContext.current
    val app = context.applicationContext as SerifuApp
    val downloadedCodes by LanguageModelManager.downloadedCodes.collectAsStateWithLifecycle()
    val inProgressCodes by LanguageModelManager.inProgressCodes.collectAsStateWithLifecycle()
    val mlKitErrors by LanguageModelManager.errors.collectAsStateWithLifecycle()

    val bergamotReadyKeys by app.bergamotModels.readyKeys.collectAsStateWithLifecycle()
    val bergamotInProgress by app.bergamotModels.inProgressKeys.collectAsStateWithLifecycle()
    val bergamotProgress by app.bergamotModels.downloadProgress.collectAsStateWithLifecycle()
    val bergamotErrors by app.bergamotModels.downloadErrors.collectAsStateWithLifecycle()
    val bergamotInstalled by app.bergamotModels.installed.collectAsStateWithLifecycle()

    val sourceName = settings.sourceLanguage.englishName
    val targetLabel = targetName(settings.targetLanguage)
    val neededCodes = remember(settings.sourceLanguage, settings.targetLanguage) {
        listOf(settings.sourceLanguage.tag, settings.targetLanguage).distinct()
    }
    val missingMlKitCodes = neededCodes.filter { it !in downloadedCodes }
    val mlKitDownloading = neededCodes.any { it in inProgressCodes }
    val mlKitError = neededCodes.firstNotNullOfOrNull { mlKitErrors[it] }
    val mlKitOnDisk = remember(downloadedCodes) { LanguageModelManager.installedBytes(context) }

    val active = settings.activeEngine
    val usingApiOnly = active.apiOnly
    val usingApiProgressive = active.kind == ActiveEngine.Kind.API_PROGRESSIVE
    val usingBergamot = active.usingBergamot
    val apiConfigured = active.apiConfigured
    val readyColor = readyAccent()

    var pendingCellular by remember { mutableStateOf<PendingCellularDownload?>(null) }
    pendingCellular?.let { pending ->
        SerifuConfirmDialog(
            title = stringResource(R.string.home_download_cellular, pending.sizeMb),
            text = stringResource(R.string.home_download_cellular_body),
            confirmLabel = stringResource(R.string.download),
            onConfirm = {
                pendingCellular = null
                pending.start()
            },
            onDismiss = { pendingCellular = null },
        )
    }

    fun startOrConfirm(onWifi: Boolean, sizeMb: Int, start: (wifiOnly: Boolean) -> Unit) {
        if (onWifi) {
            start(settings.wifiOnlyDownloads)
        } else {
            pendingCellular = PendingCellularDownload(sizeMb) { start(false) }
        }
    }

    val storageBergamotCount = bergamotInstalled.size
    val storageBergamotBytes = bergamotInstalled.sumOf { it.bytes }
    val storageMlKitCount = downloadedCodes.size
    val storageMlKitBytes = downloadedCodes.sumOf { code -> mlKitPackBytes(code, mlKitOnDisk) }

    if (usingApiOnly) {
        if (!apiConfigured) {
            StatusCardContainer(attention = true, modifier = modifier) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.model_api_unconfigured),
                        style = Serifu.type.body.copy(fontWeight = FontWeight.SemiBold),
                        color = Serifu.colors.primaryText,
                    )
                    StatusBadge(text = stringResource(R.string.engine_api), warning = true)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.model_api_unconfigured_detail),
                    style = Serifu.type.caption,
                    color = Serifu.colors.textSecondary,
                )
                if (showAction) {
                    Spacer(Modifier.height(12.dp))
                    ActionButton(
                        text = apiSetupCta(settings),
                        onClick = onOpenEngine,
                    )
                }
            }
        } else if (showReadyState) {
            val label = settings.aiModel.trim().ifEmpty { "API" }
            StatusCardContainer(attention = false, modifier = modifier) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.model_api_ready, label),
                        style = Serifu.type.body.copy(fontWeight = FontWeight.SemiBold),
                        color = readyColor,
                    )
                    StatusBadge(text = stringResource(R.string.active_value))
                }
            }
        }
        return
    }

    if (usingBergamot) {
        val routeState = resolvedRoute ?: rememberBergamotRoute(
            bergamotModels = app.bergamotModels,
            sourceTag = settings.sourceLanguage.tag,
            targetTag = settings.targetLanguage,
            variant = settings.bergamotVariant,
        )
        val route = routeState.route
        val routeKeys = remember(route, bergamotReadyKeys) {
            route?.let { app.bergamotModels.routeStorageKeys(it) }.orEmpty()
        }
        val activeProgress = route?.let {
            app.bergamotModels.routeProgress(it, bergamotProgress, bergamotReadyKeys)
        }
        val activeDownloading = routeKeys.any { it in bergamotInProgress } || activeProgress != null
        val activeError = routeKeys.firstNotNullOfOrNull { bergamotErrors[it] }
        val routeReady = remember(route, bergamotReadyKeys) {
            route != null && app.bergamotModels.isRouteReady(route)
        }

        if (activeDownloading && route != null) {
            StatusCardContainer(attention = false, modifier = modifier) {
                val stageText = when (activeProgress?.stage) {
                    DownloadStage.VERIFYING -> stringResource(R.string.model_status_verifying)
                    DownloadStage.CATALOG -> stringResource(R.string.model_status_catalog)
                    else -> stringResource(
                        R.string.model_status_downloading_engine,
                        "$sourceName → $targetLabel",
                        stringResource(R.string.engine_tag_bergamot),
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stageText,
                        style = Serifu.type.body.copy(fontWeight = FontWeight.SemiBold),
                        color = Serifu.colors.text,
                        modifier = Modifier.weight(1f),
                    )
                    StatusBadge(text = stringResource(R.string.home_badge_downloading))
                    CompactCancelButton(onClick = { app.bergamotModels.cancelRouteDownload(route) })
                }
                Spacer(Modifier.height(10.dp))
                val fraction = activeProgress?.takeIf { it.totalBytes > 0L }?.let {
                    (it.downloadedBytes.toFloat() / it.totalBytes.toFloat()).coerceIn(0f, 1f)
                }
                SerifuProgressBar(progress = fraction)
                if (activeProgress != null && activeProgress.totalBytes > 0L) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = progressLabel(activeProgress.downloadedBytes, activeProgress.totalBytes),
                        style = Serifu.type.monoSmall,
                        color = Serifu.colors.textSecondary,
                    )
                }
                MlKitFallbackCaption()
                StorageSummaryCaption(storageBergamotCount, storageBergamotBytes, storageMlKitCount, storageMlKitBytes)
            }
            return
        }

        if (activeError != null && route != null) {
            val fetchMb = bytesToMb(app.bergamotModels.fetchBytes(route))
            ErrorDownloadCard(
                error = activeError,
                engineLabel = stringResource(R.string.engine_tag_bergamot),
                onRetry = {
                    startOrConfirm(app.bergamotModels.isOnWifi(), fetchMb) { wifiOnly ->
                        app.bergamotModels.startDownloadRoute(app.appScope, route, wifiOnly)
                    }
                },
                onUseMobileData = {
                    startOrConfirm(onWifi = false, fetchMb) { wifiOnly ->
                        app.bergamotModels.startDownloadRoute(app.appScope, route, wifiOnly)
                    }
                },
                modifier = modifier,
            )
            return
        }

        if (routeReady && route != null) {
            if (showReadyState) {
                val onDisk = app.bergamotModels.onDiskBytes(route)
                StatusCardContainer(attention = false, modifier = modifier) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.model_status_ready_pair, sourceName, targetLabel),
                                style = Serifu.type.body.copy(fontWeight = FontWeight.SemiBold),
                                color = readyColor,
                            )
                            if (onDisk > 0L) {
                                Text(
                                    text = stringResource(R.string.lang_model_on_phone, bytesToMb(onDisk)),
                                    style = Serifu.type.monoSmall,
                                    color = Serifu.colors.textSecondary,
                                )
                            }
                        }
                        StatusBadge(text = stringResource(R.string.active_value))
                    }
                    StorageSummaryCaption(storageBergamotCount, storageBergamotBytes, storageMlKitCount, storageMlKitBytes)
                }
            }
            return
        }

        if (routeState.loading) {
            StatusCardContainer(attention = false, modifier = modifier) {
                Text(
                    text = stringResource(R.string.model_bergamot_resolving),
                    style = Serifu.type.body,
                    color = Serifu.colors.textSecondary,
                )
                Spacer(Modifier.height(8.dp))
                SerifuProgressBar(progress = null)
            }
            return
        }

        if (!BergamotNative.available || route == null) {
            StatusCardContainer(attention = true, modifier = modifier) {
                Text(
                    text = stringResource(R.string.home_bergamot_missing_fallback),
                    style = Serifu.type.body.copy(fontWeight = FontWeight.SemiBold),
                    color = Serifu.colors.primaryText,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when {
                        !BergamotNative.available -> stringResource(R.string.engine_bergamot_native_missing)
                        else -> stringResource(R.string.engine_bergamot_unsupported, sourceName, targetLabel)
                    },
                    style = Serifu.type.caption,
                    color = Serifu.colors.textSecondary,
                )
                MlKitFallbackCaption()
                if (showAction) {
                    Spacer(Modifier.height(10.dp))
                    ActionButton(
                        text = stringResource(R.string.home_unsupported_pair_cta),
                        onClick = onOpenLanguages,
                        style = ActionStyle.Ghost,
                    )
                }
            }
            return
        }

        val fetchMb = bytesToMb(app.bergamotModels.fetchBytes(route))
        val onWifi = app.bergamotModels.isOnWifi()
        StatusCardContainer(attention = true, modifier = modifier) {
            Text(
                text = stringResource(R.string.home_bergamot_missing_fallback),
                style = Serifu.type.body.copy(fontWeight = FontWeight.SemiBold),
                color = Serifu.colors.text,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.lang_model_download_size, fetchMb),
                style = Serifu.type.monoSmall,
                color = Serifu.colors.textSecondary,
            )
            MlKitFallbackCaption()
            if (showAction) {
                Spacer(Modifier.height(12.dp))
                ActionButton(
                    text = stringResource(R.string.home_download_model_cta, fetchMb),
                    onClick = {
                        startOrConfirm(onWifi, fetchMb) { wifiOnly ->
                            app.bergamotModels.startDownloadRoute(app.appScope, route, wifiOnly)
                        }
                    },
                )
            }
            StorageSummaryCaption(storageBergamotCount, storageBergamotBytes, storageMlKitCount, storageMlKitBytes)
        }
        return
    }

    if (mlKitDownloading) {
        StatusCardContainer(attention = false, modifier = modifier) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(
                        R.string.model_status_downloading_engine,
                        "$sourceName → $targetLabel",
                        stringResource(R.string.engine_tag_mlkit),
                    ),
                    style = Serifu.type.body.copy(fontWeight = FontWeight.SemiBold),
                    color = Serifu.colors.text,
                    modifier = Modifier.weight(1f),
                )
                StatusBadge(text = stringResource(R.string.home_badge_downloading))
                CompactCancelButton(onClick = { LanguageModelManager.cancelDownload(neededCodes.toSet()) })
            }
            Spacer(Modifier.height(10.dp))
            SerifuProgressBar(progress = null)
            StorageSummaryCaption(storageBergamotCount, storageBergamotBytes, storageMlKitCount, storageMlKitBytes)
        }
        return
    }

    if (mlKitError != null) {
        val codes = missingMlKitCodes.ifEmpty { neededCodes }.toSet()
        val fetchMb = codes.sumOf { code ->
            LanguageModelManager.ALL_PACKS.firstOrNull { it.code == code }?.sizeMb ?: 30
        }
        ErrorDownloadCard(
            error = mlKitError,
            engineLabel = stringResource(R.string.engine_tag_mlkit),
            onRetry = {
                startOrConfirm(LanguageModelManager.isOnWifi(context), fetchMb) { wifiOnly ->
                    LanguageModelManager.startDownload(app.appScope, codes, wifiOnly, context)
                }
            },
            onUseMobileData = {
                startOrConfirm(onWifi = false, fetchMb) { wifiOnly ->
                    LanguageModelManager.startDownload(app.appScope, codes, wifiOnly, context)
                }
            },
            modifier = modifier,
        )
        return
    }

    if (missingMlKitCodes.isNotEmpty()) {
        val totalMb = missingMlKitCodes.sumOf { code ->
            LanguageModelManager.ALL_PACKS.firstOrNull { it.code == code }?.sizeMb ?: 30
        }
        val onWifi = LanguageModelManager.isOnWifi(context)
        StatusCardContainer(attention = true, modifier = modifier) {
            Text(
                text = stringResource(R.string.model_status_needed),
                style = Serifu.type.body.copy(fontWeight = FontWeight.Medium),
                color = Serifu.colors.text,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.home_download_model_cta_approx, totalMb),
                style = Serifu.type.monoSmall,
                color = Serifu.colors.textSecondary,
            )
            if (showAction) {
                Spacer(Modifier.height(12.dp))
                ActionButton(
                    text = stringResource(R.string.home_download_model_cta_approx, totalMb),
                    onClick = {
                        startOrConfirm(onWifi, totalMb) { wifiOnly ->
                            LanguageModelManager.startDownload(
                                app.appScope,
                                missingMlKitCodes.toSet(),
                                wifiOnly,
                                context,
                            )
                        }
                    },
                )
            }
            StorageSummaryCaption(storageBergamotCount, storageBergamotBytes, storageMlKitCount, storageMlKitBytes)
        }
        return
    }

    if (usingApiProgressive && !apiConfigured) {
        StatusCardContainer(attention = true, modifier = modifier) {
            Text(
                text = stringResource(R.string.model_api_unconfigured),
                style = Serifu.type.body.copy(fontWeight = FontWeight.SemiBold),
                color = Serifu.colors.primaryText,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.model_api_unconfigured_detail),
                style = Serifu.type.caption,
                color = Serifu.colors.textSecondary,
            )
            if (showAction) {
                Spacer(Modifier.height(10.dp))
                ActionButton(
                    text = apiSetupCta(settings),
                    onClick = onOpenEngine,
                )
            }
        }
        return
    }

    if (showReadyState) {
        val onDiskMb = bytesToMb(neededCodes.sumOf { code -> mlKitPackBytes(code, mlKitOnDisk) })
        StatusCardContainer(attention = false, modifier = modifier) {
            Text(
                text = stringResource(R.string.model_status_ready_pair, sourceName, targetLabel),
                style = Serifu.type.body.copy(fontWeight = FontWeight.SemiBold),
                color = readyColor,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.lang_model_on_phone, onDiskMb),
                style = Serifu.type.monoSmall,
                color = Serifu.colors.textSecondary,
            )
            StorageSummaryCaption(storageBergamotCount, storageBergamotBytes, storageMlKitCount, storageMlKitBytes)
        }
    }
}

@Composable
fun DownloadError.label(): String = when (kind) {
    DownloadErrorKind.WIFI_REQUIRED -> stringResource(R.string.pack_error_wifi)
    DownloadErrorKind.TIMEOUT -> stringResource(R.string.pack_error_timeout)
    DownloadErrorKind.VERIFICATION_FAILED -> stringResource(R.string.pack_error_verification)
    DownloadErrorKind.NETWORK -> stringResource(R.string.pack_error_generic)
}

@Composable
private fun ErrorDownloadCard(
    error: DownloadError,
    engineLabel: String,
    onRetry: () -> Unit,
    onUseMobileData: () -> Unit,
    modifier: Modifier = Modifier,
    showActions: Boolean = true,
) {
    val c = Serifu.colors
    val detail = error.label()
    StatusCardContainer(attention = true, modifier = modifier) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.model_error_title),
                style = Serifu.type.body.copy(fontWeight = FontWeight.SemiBold),
                color = c.primaryText,
            )
            StatusBadge(text = engineLabel, warning = true)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = detail,
            style = Serifu.type.caption,
            color = c.textSecondary,
        )
        if (showActions) {
            Spacer(Modifier.height(12.dp))
            if (error.kind == DownloadErrorKind.WIFI_REQUIRED) {
                ActionButton(
                    text = stringResource(R.string.download_on_mobile_data),
                    onClick = onUseMobileData,
                )
                Spacer(Modifier.height(8.dp))
                ActionButton(
                    text = stringResource(R.string.download_retry),
                    onClick = onRetry,
                    style = ActionStyle.Ghost,
                )
            } else {
                ActionButton(
                    text = stringResource(R.string.download_retry),
                    onClick = onRetry,
                )
            }
        }
    }
}

@Composable
private fun StatusCardContainer(
    attention: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val c = Serifu.colors
    val shape = RoundedCornerShape(Serifu.radiusSurface)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (attention) c.surfaceAlt else c.surface)
            .border(1.dp, c.hairline, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        content()
    }
}

private data class PendingCellularDownload(
    val sizeMb: Int,
    val start: () -> Unit,
)

internal fun bytesToMb(bytes: Long): Int =
    ((bytes + 512L * 1024L) / (1024L * 1024L)).toInt().coerceAtLeast(1)

/** Shared on-disk size for an ML Kit pack, falling back to catalog estimate when unmeasured. */
internal fun mlKitPackBytes(code: String, onDiskBytes: Map<String, Long>): Long =
    onDiskBytes[code]?.takeIf { it > 0L }
        ?: (LanguageModelManager.ALL_PACKS.firstOrNull { it.code == code }?.sizeMb ?: 30) * 1024L * 1024L

internal fun mlKitPackMb(code: String, onDiskBytes: Map<String, Long>): Int =
    bytesToMb(mlKitPackBytes(code, onDiskBytes))

@Composable
private fun progressLabel(downloadedBytes: Long, totalBytes: Long): String {
    val downMb = (downloadedBytes / (1024L * 1024L)).toInt()
    val totalMb = bytesToMb(totalBytes)
    val pct = ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
    return stringResource(R.string.home_progress_bytes, downMb, totalMb, pct)
}

@Composable
private fun readyAccent(): Color = Serifu.colors.positive

@Composable
private fun CompactCancelButton(onClick: () -> Unit) {
    val c = Serifu.colors
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_close),
            contentDescription = stringResource(R.string.download_cancel),
            tint = c.text,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun MlKitFallbackCaption() {
    Spacer(Modifier.height(8.dp))
    Text(
        text = stringResource(R.string.home_mlkit_fallback_caption),
        style = Serifu.type.caption,
        color = Serifu.colors.textSecondary,
    )
}

@Composable
private fun StorageSummaryCaption(
    bergamotCount: Int,
    bergamotBytes: Long,
    mlKitCount: Int,
    mlKitBytes: Long,
) {
    if (bergamotCount == 0 && mlKitCount == 0) return
    val totalMb = bytesToMb(bergamotBytes + mlKitBytes)
    val counts = when {
        bergamotCount > 0 && mlKitCount > 0 -> stringResource(R.string.pass_storage_both, bergamotCount, mlKitCount)
        bergamotCount > 0 -> stringResource(R.string.pass_storage_bergamot, bergamotCount)
        else -> stringResource(R.string.pass_storage_mlkit, mlKitCount)
    }
    Spacer(Modifier.height(8.dp))
    Text(
        text = stringResource(R.string.pass_storage_summary, totalMb, counts),
        style = Serifu.type.caption,
        color = Serifu.colors.textSecondary,
    )
}


// ---------------------------------------------------------------------------
// Expressive surface primitives
//
// The secondary screens (settings, onboarding, book, test page) no longer
// import `ui.design` or Linen. These are the same rhythms — flat surfaces,
// hairline rules, a single hanko accent — rebuilt on Material 3 Expressive
// components and the `ExpressiveSerifuTheme` role set, so a screen reads one
// token source while the engine picker is the real alpha02 `ButtonGroup`.
// ---------------------------------------------------------------------------

/** Hanko palette resolved from the active [MaterialTheme] colour scheme. */
data class Palette(
    val bg: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val text: Color,
    val textSecondary: Color,
    val muted: Color,
    val hairline: Color,
    val primary: Color,
    val onPrimary: Color,
    val inactive: Color,
    val container: Color = surfaceAlt,
    val primaryText: Color = primary,
    val positive: Color,
)

private fun ColorScheme.toHankoPalette(): Palette = Palette(
    bg = background,
    surface = surfaceContainerLow,
    surfaceAlt = surfaceContainer,
    text = onSurface,
    textSecondary = onSurfaceVariant,
    muted = outline,
    hairline = outlineVariant,
    primary = primary,
    onPrimary = onPrimary,
    inactive = surfaceContainerHighest,
    container = surfaceContainerHigh,
    primaryText = primary,
    positive = tertiary,
)

/**
 * Fixed light ground for artwork previews (lettering bubbles, pill swatch).
 * Manga paper does not invert with the theme, so these stay literal.
 */
val LightPalette = Palette(
    bg = Color(0xFFF3EEE3),
    surface = Color(0xFFFFFFFF),
    surfaceAlt = Color(0xFFFDF7F0),
    text = Color(0xFF16140F),
    textSecondary = Color(0xFF6B6558),
    muted = Color(0xFF8A8171),
    hairline = Color(0xFFDDD5C5),
    primary = Color(0xFFC8322B),
    onPrimary = Color(0xFFF3EEE3),
    inactive = Color(0xFFE4DDD0),
    container = Color(0xFFFDF7F0),
    primaryText = Color(0xFFC8322B),
    positive = Color(0xFF1B7A45),
)

val DarkPalette = Palette(
    bg = Color(0xFF16140F),
    surface = Color(0xFF1E1B15),
    surfaceAlt = Color(0xFF221A17),
    text = Color(0xFFF3EEE3),
    textSecondary = Color(0xFF998F80),
    muted = Color(0xFF888070),
    hairline = Color(0xFF2A261E),
    primary = Color(0xFFC8322B),
    onPrimary = Color(0xFFF3EEE3),
    inactive = Color(0xFF2E2A22),
    container = Color(0xFF221A17),
    primaryText = Color(0xFFE0564C),
    positive = Color(0xFF8ED0A6),
)

/** Types: system sans for UI, monospace for technical values. */
class ExpressiveTypes internal constructor() {
    val body: TextStyle = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, fontFamily = FontFamily.SansSerif)
    val bodySecondary: TextStyle = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, fontFamily = FontFamily.SansSerif)
    val caption: TextStyle = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.SansSerif)
    val title: TextStyle = TextStyle(fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.SansSerif)
    val headline: TextStyle = TextStyle(fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.SansSerif)
    val overline: TextStyle = TextStyle(fontSize = 11.sp, letterSpacing = 1.8.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.SansSerif)
    val monoSmall: TextStyle = TextStyle(fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    val monoTiny: TextStyle = TextStyle(fontSize = 11.sp, fontFamily = FontFamily.Monospace)
    val brand: TextStyle = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.8).sp, fontFamily = FontFamily.SansSerif)
}

private object ExpressiveTypeHolder {
    val type = ExpressiveTypes()
}

/**
 * Design-system facade for the migrated screens, named `Serifu` at the import
 * site via `import ... Serifu as Serifu`. Kept under a distinct name
 * so files in this package that still resolve the legacy facade are untouched.
 */
object Serifu {
    val colors: Palette
        @Composable get() = MaterialTheme.colorScheme.toHankoPalette()
    val type: ExpressiveTypes = ExpressiveTypeHolder.type
    val margin: Dp = 24.dp
    val radiusControl: Dp = 14.dp
    val radiusSurface: Dp = 16.dp
    val radiusTag: Dp = 6.dp
}

/** Ambient ground is dark: the legacy theme maps its dark scheme onto MaterialTheme. */
@Composable
fun isExpressiveDark(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

/**
 * Wrap a migrated screen in [ExpressiveSerifuTheme], inheriting light/dark from
 * the ambient [MaterialTheme] so a host theme and the screenshot harness agree.
 */
@Composable
fun ExpressiveScreen(content: @Composable () -> Unit) {
    ExpressiveSerifuTheme(darkTheme = isExpressiveDark(), content = content)
}

/** Horizontal inset applied to rows; 0 on flat screens. */
val LocalExpressiveRowInset = staticCompositionLocalOf { 0.dp }

/** Soft tick used by every tappable control. */
@Composable
fun rememberTick(): () -> Unit {
    val view = LocalView.current
    return remember(view) {
        {
            view.performHapticFeedback(
                if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK
                else HapticFeedbackConstants.CLOCK_TICK,
            )
        }
    }
}

/** Brand wordmark in brand type with the ink color. */
@Composable
fun Wordmark(text: String) {
    Text(text, style = Serifu.type.brand, color = Serifu.colors.text)
}

/** The name in Dela Gothic One, beside the launcher mark. */
@Composable
fun BrandLockup(modifier: Modifier = Modifier) {
    val c = Serifu.colors
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "Serifu",
            fontFamily = DelaGothicOne,
            fontSize = 28.sp,
            color = c.text,
        )
        Image(
            painter = painterResource(R.drawable.ic_brand_mark),
            contentDescription = null,
            modifier = Modifier
                .padding(start = 10.dp)
                .size(32.dp)
                .clip(RoundedCornerShape(7.dp)),
        )
    }
}

/** Scrolling screen column on the ambient ground. */
@Composable
fun ExpressiveScreenColumn(content: @Composable ColumnScope.() -> Unit) {
    val c = Serifu.colors
    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Serifu.margin),
        content = content,
    )
}

/** Back header with title. */
@Composable
fun TopBar(title: String, onBack: () -> Unit) {
    val c = Serifu.colors
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onBack),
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
        Text(title, style = Serifu.type.headline, color = c.text)
    }
}

@Composable
fun SectionTitle(text: String) {
    val c = Serifu.colors
    Spacer(Modifier.height(28.dp))
    Text(text.uppercase(), style = Serifu.type.overline, color = c.textSecondary)
    Spacer(Modifier.height(10.dp))
}

@Composable
fun GroupLabel(text: String) {
    val c = Serifu.colors
    Text(
        text,
        style = Serifu.type.caption,
        color = c.textSecondary,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

@Composable
fun Hairline(modifier: Modifier = Modifier, padding: Dp = 0.dp) {
    val c = Serifu.colors
    HorizontalDivider(
        modifier = modifier.fillMaxWidth().padding(horizontal = padding),
        thickness = 1.dp,
        color = c.hairline,
    )
}

/** One-of-a-few choice as a Material 3 filter chip. */
@Composable
fun Pill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Serifu.colors
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = text,
                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier.heightIn(min = 48.dp),
        shape = CircleShape,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = Color.Transparent,
            labelColor = c.textSecondary,
            selectedContainerColor = c.text,
            selectedLabelColor = c.bg,
        ),
    )
}

/**
 * A settings row. Flat by default; a container can indent rows through
 * [LocalExpressiveRowInset]. Set [mono] for numbers and identifiers.
 */
@Composable
fun SettingLine(
    label: String,
    value: String? = null,
    subtitle: String? = null,
    emphasis: Boolean = false,
    warning: Boolean = false,
    showChevron: Boolean = true,
    showHairline: Boolean = true,
    mono: Boolean = false,
    positive: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val tick = rememberTick()
    val c = Serifu.colors
    val valueColor = when {
        positive -> c.positive
        warning -> c.primaryText
        else -> c.textSecondary
    }
    val subtitleColor = when {
        warning -> c.primaryText
        positive -> c.positive
        else -> c.textSecondary
    }
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .then(
                    if (onClick != null) {
                        Modifier.clickable(role = Role.Button) {
                            tick()
                            onClick()
                        }
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = LocalExpressiveRowInset.current, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    label,
                    style = Serifu.type.body.copy(
                        fontWeight = if (emphasis) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = c.text,
                )
                if (subtitle != null) {
                    Text(subtitle, style = Serifu.type.caption, color = subtitleColor)
                }
            }
            if (value != null) {
                Spacer(Modifier.width(12.dp))
                Text(
                    value,
                    style = if (mono) Serifu.type.monoSmall else Serifu.type.caption.copy(fontSize = 13.sp),
                    color = valueColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 180.dp),
                )
            }
            if (showChevron && onClick != null) {
                Spacer(Modifier.width(6.dp))
                Text("\u203A", style = Serifu.type.body.copy(fontSize = 18.sp), color = c.muted)
            }
        }
        if (showHairline) Hairline()
    }
}

/** A switch row backed by the Material 3 switch. */
@Composable
fun SwitchLine(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
    showHairline: Boolean = true,
) {
    val tick = rememberTick()
    val c = Serifu.colors
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .toggleable(
                    value = checked,
                    role = Role.Switch,
                    onValueChange = { next ->
                        tick()
                        onCheckedChange(next)
                    },
                )
                .padding(horizontal = LocalExpressiveRowInset.current, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = Serifu.type.body, color = c.text)
                if (subtitle != null) {
                    Text(subtitle, style = Serifu.type.caption, color = c.textSecondary)
                }
            }
            Spacer(Modifier.width(12.dp))
            SerifuSwitch(checked)
        }
        if (showHairline) Hairline()
    }
}

/** Bare Material 3 switch. Display only: the enclosing row owns the tap. */
@Composable
fun SerifuSwitch(checked: Boolean) {
    Switch(checked = checked, onCheckedChange = null)
}

/** Primary text field on Material 3 outlined-field roles. */
@Composable
fun SerifuTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    singleLine: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val c = Serifu.colors
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = if (label != null) { { Text(label, style = Serifu.type.caption) } } else null,
        placeholder = { Text(placeholder, style = Serifu.type.body, color = c.muted) },
        singleLine = singleLine,
        textStyle = Serifu.type.body.copy(color = c.text),
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = c.text,
            unfocusedTextColor = c.text,
            focusedContainerColor = c.surface,
            unfocusedContainerColor = c.surface,
            focusedBorderColor = c.primary,
            unfocusedBorderColor = c.hairline,
            focusedLabelColor = c.primary,
            unfocusedLabelColor = c.textSecondary,
            cursorColor = c.primary,
        ),
    )
}

enum class ActionStyle { Primary, Tonal, Ghost }

/** Full-width Material 3 button: filled, tonal, or outlined. One line, always. */
@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: ActionStyle = ActionStyle.Primary,
) {
    val shape = RoundedCornerShape(Serifu.radiusControl)
    val tick = rememberTick()
    val buttonModifier = modifier
        .fillMaxWidth()
        .heightIn(min = 52.dp)
    val content: @Composable RowScope.() -> Unit = {
        Text(
            text,
            style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
    when (style) {
        ActionStyle.Primary -> Button(
            onClick = { tick(); onClick() },
            modifier = buttonModifier,
            enabled = enabled,
            shape = shape,
            contentPadding = ButtonDefaults.ContentPadding,
            content = content,
        )
        ActionStyle.Tonal -> FilledTonalButton(
            onClick = { tick(); onClick() },
            modifier = buttonModifier,
            enabled = enabled,
            shape = shape,
            contentPadding = ButtonDefaults.ContentPadding,
            content = content,
        )
        ActionStyle.Ghost -> OutlinedButton(
            onClick = { tick(); onClick() },
            modifier = buttonModifier,
            enabled = enabled,
            shape = shape,
            contentPadding = ButtonDefaults.ContentPadding,
            content = content,
        )
    }
}

/** Labelled slider with mono value readout. */
@Composable
fun SerifuSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
    subtitle: String? = null,
) {
    val c = Serifu.colors
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = Serifu.type.body, color = c.text, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Text(
                valueText,
                style = Serifu.type.monoSmall,
                color = c.textSecondary,
                maxLines = 3,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
        if (subtitle != null) {
            Text(subtitle, style = Serifu.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = 2.dp))
        }
        Slider(
            value = value,
            onValueChange = onChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
            valueRange = range,
            steps = steps,
        )
        Hairline()
    }
}

/** Confirm a destructive action; [text] says what will be lost. */
@Composable
fun SerifuConfirmDialog(
    title: String,
    text: String? = null,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Serifu.colors
    val body = text?.takeIf { it.isNotBlank() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = Serifu.type.title, color = c.text) },
        text = body?.let { message ->
            { Text(message, style = Serifu.type.body, color = c.textSecondary) }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
        shape = RoundedCornerShape(Serifu.radiusSurface),
        containerColor = c.surface,
        tonalElevation = 0.dp,
    )
}

/** M3 expressive progress: a wavy indeterminate pulse, a flat determinate bar. */
@Composable
fun SerifuProgressBar(
    progress: Float?,
    modifier: Modifier = Modifier,
    height: Dp = 4.dp,
) {
    val c = Serifu.colors
    val barModifier = modifier.fillMaxWidth().height(height)
    if (progress == null) {
        LinearWavyProgressIndicator(
            modifier = barModifier,
            color = c.primary,
            trackColor = c.inactive,
        )
    } else {
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            modifier = barModifier,
            color = c.primary,
            trackColor = c.inactive,
        )
    }
}

/** Compact flat tag for pack/model status (e.g. "Needed", "Ready"). */
@Composable
fun StatusBadge(
    text: String,
    highlighted: Boolean = false,
    warning: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val c = Serifu.colors
    val shape = RoundedCornerShape(Serifu.radiusTag)
    val bg = if (warning || highlighted) c.surfaceAlt else c.container
    val border = if (warning || highlighted) c.primary else c.hairline
    val fg = if (warning || highlighted) c.primaryText else c.textSecondary
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = Serifu.type.monoTiny.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Equal-width single-choice segments on the Material 3 segmented-button row. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (options.isEmpty()) return
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { index, label ->
            SegmentedButton(
                selected = index == selectedIndex,
                onClick = { onSelect(index) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                label = {
                    Text(
                        text = label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                },
            )
        }
    }
}

/** Wrapping Material 3 filter chips for 4 or more options. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChipGrid(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEachIndexed { index, label ->
            Pill(
                text = label,
                selected = index == selectedIndex,
                onClick = { onSelect(index) },
                modifier = Modifier.widthIn(max = 240.dp),
            )
        }
    }
}

/**
 * The engine picker: a real Material 3 Expressive [ButtonGroup] of connected,
 * checkable [toggleableItem]s. Items can be disabled per option so a mode whose
 * engine cannot run on this device stays visible but unselectable.
 */
@Composable
fun ExpressiveButtonGroup(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: List<Boolean> = emptyList(),
) {
    if (labels.isEmpty()) return
    val c = Serifu.colors
    ButtonGroup(
        overflowIndicator = { state -> ButtonGroupDefaults.OverflowIndicator(state) },
        modifier = modifier.fillMaxWidth(),
        expandedRatio = 0f,
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val itemEnabled = enabled.getOrNull(index) ?: true
            customItem(
                buttonGroupContent = {
                    ToggleButton(
                        checked = selected,
                        onCheckedChange = { checked -> if (checked) onSelect(index) },
                        modifier = Modifier.weight(1f),
                        enabled = itemEnabled,
                        colors = ToggleButtonDefaults.colors(
                            containerColor = c.inactive,
                            contentColor = c.textSecondary,
                            disabledContainerColor = c.inactive.copy(alpha = 0.5f),
                            disabledContentColor = c.muted,
                            checkedContainerColor = c.primary,
                            checkedContentColor = c.onPrimary,
                        ),
                    ) {
                        Text(
                            text = label,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                        )
                    }
                },
                menuContent = { state ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        enabled = itemEnabled,
                        onClick = {
                            onSelect(index)
                            state.dismiss()
                        },
                    )
                },
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Labels shared by the migrated screens (formerly ui.design.Labels)
// ---------------------------------------------------------------------------

/** Full font name, for rows and previews. */
val LetteringFont.fullName: String
    get() = when (this) {
        LetteringFont.COMIC_NEUE -> "Comic Neue Bold"
        LetteringFont.ATKINSON -> "Atkinson Hyperlegible"
        LetteringFont.PATRICK_HAND -> "Patrick Hand"
    }

/** Short font name, for pills. */
val LetteringFont.shortName: String
    get() = when (this) {
        LetteringFont.COMIC_NEUE -> "Comic Neue"
        LetteringFont.ATKINSON -> "Atkinson"
        LetteringFont.PATRICK_HAND -> "Patrick Hand"
    }

val SfxMode.label: String
    get() = name.lowercase().replaceFirstChar { it.uppercase() }

@Composable
fun TriggerMode.label(): String = stringResource(
    when (this) {
        TriggerMode.AUTO -> R.string.trigger_auto
        TriggerMode.MANUAL -> R.string.trigger_manual
        TriggerMode.OFF -> R.string.trigger_off
    },
)

@Composable
fun TriggerMode.hint(): String = stringResource(
    when (this) {
        TriggerMode.AUTO -> R.string.trigger_auto_hint
        TriggerMode.MANUAL -> R.string.trigger_manual_hint
        TriggerMode.OFF -> R.string.trigger_off_hint
    },
)

fun targetName(tag: String): String = TargetLanguage.fromTag(tag).englishName

/** Display name for a Bergamot catalog tag as stored on disk. */
fun bergamotDisplayName(tag: String): String = when (tag) {
    "zh-Hans" -> "Chinese (Simplified)"
    "zh-Hant" -> "Chinese (Traditional)"
    "nb" -> "Norwegian (Bokmål)"
    else -> TargetLanguage.fromTag(tag).englishName
}

/** Exact API setup CTA for `!apiConfigured` states. */
@Composable
fun apiSetupCta(settings: Settings): String = stringResource(
    when {
        !settings.apiPreset.requiresApiKey -> R.string.home_configure_endpoint_cta
        settings.quality == QualityMode.BEST_ONLY -> R.string.home_configure_api_only_cta
        else -> R.string.home_configure_api_progressive_cta
    },
)
