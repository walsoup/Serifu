package app.walsoup.serifu.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.serifu.bergamot.BergamotNative
import app.serifu.core.model.ModelVariant
import app.serifu.core.model.TargetLanguage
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
import app.walsoup.serifu.ui.design.ActionButton
import app.walsoup.serifu.ui.design.ActionStyle
import app.walsoup.serifu.ui.design.SerifuConfirmDialog
import app.walsoup.serifu.ui.design.apiSetupCta
import app.walsoup.serifu.ui.design.Serifu
import app.walsoup.serifu.ui.design.SerifuProgressBar
import app.walsoup.serifu.ui.design.StatusBadge
import app.walsoup.serifu.ui.design.targetName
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
