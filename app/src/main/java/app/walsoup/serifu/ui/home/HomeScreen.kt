package app.walsoup.serifu.ui.home

import android.content.Intent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.serifu.core.model.LetteringFont
import app.serifu.core.model.OnDeviceEngine
import app.serifu.core.model.QualityMode
import app.serifu.core.model.SfxMode
import app.serifu.core.model.SourceLanguage
import app.serifu.core.model.TargetLanguage
import app.serifu.core.model.TriggerMode
import app.walsoup.serifu.R
import app.walsoup.serifu.SerifuApp
import app.walsoup.serifu.ml.LanguageModelManager
import app.walsoup.serifu.settings.Settings
import app.walsoup.serifu.ui.components.ActiveModelStatusCard
import app.walsoup.serifu.ui.components.LaunchableApp
import app.walsoup.serifu.ui.components.rememberBergamotRoute
import app.walsoup.serifu.ui.components.rememberReaderApps
import app.walsoup.serifu.ui.nav.Routes
import app.walsoup.serifu.ui.testpage.TestPageActivity
import app.walsoup.serifu.ui.theme.ExpressiveSerifuTheme
import app.walsoup.serifu.ui.versionName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Horizontal screen margin, as on the classic Hanko Home. */
private val HomeMargin = 24.dp

private val ScriptCellWidth = 96.dp
private val ScriptCellGap = 8.dp

/**
 * Home answers three questions in order: is it working, what is it translating,
 * and how do I change how it behaves. The primary action lives in the thumb zone.
 *
 * Rebuilt on M3 Expressive (material3 1.6.0-alpha02) with the Hanko paper/ink
 * palette from [ExpressiveSerifuTheme]. The entry point adopts the ambient
 * theme's light/dark polarity (the screenshot harness drives polarity through
 * its outer theme) and then wraps itself in the Expressive theme, so callers
 * do not need to change how they invoke Home.
 */
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    scrollState: ScrollState = rememberScrollState(),
    onNavigate: (String) -> Unit,
) {
    val ambientDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    ExpressiveSerifuTheme(darkTheme = ambientDark) {
        HomeContent(viewModel = viewModel, scrollState = scrollState, onNavigate = onNavigate)
    }
}

@Composable
private fun HomeContent(
    viewModel: HomeViewModel,
    scrollState: ScrollState,
    onNavigate: (String) -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as? SerifuApp
    val isServiceActive by (app?.isServiceActive ?: kotlinx.coroutines.flow.MutableStateFlow(true)).collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val downloadedCodes by LanguageModelManager.downloadedCodes.collectAsStateWithLifecycle()
    val packsChecked by LanguageModelManager.packsChecked.collectAsStateWithLifecycle()
    val inProgressCodes by LanguageModelManager.inProgressCodes.collectAsStateWithLifecycle()
    val bergamotReadyKeys by (app?.bergamotModels?.readyKeys ?: kotlinx.coroutines.flow.MutableStateFlow(emptySet()))
        .collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val readers = settings.readerPackages
    val version = remember(context.packageName) { context.versionName() }
    val targetName = targetName(settings.targetLanguage)
    val density = LocalDensity.current
    var footerHeightPx by remember { mutableIntStateOf(0) }

    val readerApps = rememberReaderApps(readers)
    // Until the lookup is done, the chosen readers count as there.
    val readersLoading = readerApps == null
    val selectedLaunchableReaders = readerApps.orEmpty()
    val installedReaders = selectedLaunchableReaders
    var showReaderPicker by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        LanguageModelManager.refreshDownloaded()
        withContext(Dispatchers.IO) { app?.bergamotModels?.refreshInstalled() }
    }

    val neededCodes = remember(settings.sourceLanguage, settings.targetLanguage) {
        listOf(settings.sourceLanguage.tag, settings.targetLanguage).distinct()
    }
    // Nothing counts as missing until the packs on disk have been looked at.
    val missingMlKitCodes = if (packsChecked) neededCodes.filter { it !in downloadedCodes } else emptyList()
    val mlKitDownloading = neededCodes.any { it in inProgressCodes }
    val mlKitReady = missingMlKitCodes.isEmpty()

    val active = settings.activeEngine
    val usingBergamot = active.usingBergamot

    val resolvedBergamot = if (usingBergamot && app != null) {
        rememberBergamotRoute(
            bergamotModels = app.bergamotModels,
            sourceTag = settings.sourceLanguage.tag,
            targetTag = settings.targetLanguage,
            variant = settings.bergamotVariant,
        )
    } else {
        null
    }
    val bergamotReady = remember(resolvedBergamot, bergamotReadyKeys) {
        val route = resolvedBergamot?.route
        app != null && route != null && app.bergamotModels.isRouteReady(route)
    }
    val bergamotRouteKeys = remember(resolvedBergamot, app) {
        val route = resolvedBergamot?.route
        if (app != null && route != null) app.bergamotModels.routeStorageKeys(route) else emptyList()
    }
    val bergamotInProgress by (app?.bergamotModels?.inProgressKeys ?: kotlinx.coroutines.flow.MutableStateFlow(emptySet()))
        .collectAsStateWithLifecycle()
    val bergamotDownloading = bergamotRouteKeys.any { it in bergamotInProgress }
    val modelDownloading = (active.usingMlKit && mlKitDownloading) || (usingBergamot && bergamotDownloading)

    if (showReaderPicker) {
        ReaderPickerDialog(
            readers = selectedLaunchableReaders,
            onPick = { picked ->
                showReaderPicker = false
                launchPackage(context, picked.packageName)
            },
            onManageReaders = {
                showReaderPicker = false
                onNavigate(Routes.Readers)
            },
            onDismiss = { showReaderPicker = false },
        )
    }

    val translationUsable = when {
        active.apiOnly -> active.apiConfigured
        usingBergamot -> bergamotReady || mlKitReady
        active.usingMlKit -> mlKitReady
        else -> true
    }
    val canOpenReader =
        settings.onboardingDone &&
            isServiceActive &&
            settings.mode != TriggerMode.OFF &&
            !active.needsApiKey &&
            translationUsable &&
            installedReaders.isNotEmpty()

    val footerPad = with(density) { footerHeightPx.toDp() }.coerceAtLeast(72.dp) + 24.dp

    Box(
        Modifier
            .fillMaxSize()
            .background(scheme.background)
            .safeDrawingPadding(),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = HomeMargin)
                .padding(bottom = footerPad),
        ) {
            Spacer(Modifier.height(28.dp))
            BrandLockup()

            if (settings.onboardingDone && isServiceActive && settings.mode != TriggerMode.OFF) {
                Spacer(Modifier.height(10.dp))
                if (installedReaders.isEmpty() && !readersLoading) {
                    ReadersBanner(onClick = { onNavigate(Routes.Readers) })
                } else {
                    val watchingText = if (readersLoading) {
                        "" // Keeps the line's height, so nothing jumps when the name arrives.
                    } else if (installedReaders.size == 1) {
                        stringResource(R.string.home_status_watching_one, installedReaders.first().label)
                    } else {
                        stringResource(R.string.home_status_watching, installedReaders.size)
                    }
                    Text(
                        text = watchingText,
                        style = type.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }

            if (settings.onboardingDone && !isServiceActive) {
                Spacer(Modifier.height(16.dp))
                AttentionBanner(
                    title = stringResource(R.string.a11y_off),
                    body = stringResource(R.string.a11y_off_body),
                )
            }

            Spacer(Modifier.height(20.dp))
            Hairline()

            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable(
                        onClickLabel = stringResource(R.string.change_languages),
                        onClick = { onNavigate(Routes.Languages) },
                    )
                    .padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = settings.sourceLanguage.nativeName,
                    style = type.displayLarge,
                    color = scheme.onBackground,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "\u2193",
                    style = type.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 15.sp),
                    color = scheme.primary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = targetName.uppercase(),
                    style = type.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 3.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            Hairline()

            if (app != null) {
                ActiveModelStatusCard(
                    settings = settings,
                    onOpenEngine = { onNavigate(Routes.Engine) },
                    onOpenLanguages = { onNavigate(Routes.Languages) },
                    resolvedRoute = resolvedBergamot,
                    showAction = true,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }

            Spacer(Modifier.height(24.dp))

            SectionLabel(stringResource(R.string.script_label))
            val langScroll = rememberScrollState()
            LaunchedEffect(settings.sourceLanguage) {
                // The strip is wider than the screen; bring the chosen script into it.
                val viewport = snapshotFlow { langScroll.viewportSize }.first { it > 0 }
                val cell = with(density) { ScriptCellWidth.toPx() }
                val left = settings.sourceLanguage.ordinal * (cell + with(density) { ScriptCellGap.toPx() })
                val target = when {
                    left < langScroll.value -> left
                    left + cell > langScroll.value + viewport -> left + cell - viewport
                    else -> return@LaunchedEffect
                }
                langScroll.animateScrollTo(target.roundToInt())
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .edgeFade(langScroll),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(langScroll),
                    horizontalArrangement = Arrangement.spacedBy(ScriptCellGap),
                ) {
                    SourceLanguage.entries.forEach { lang ->
                        ScriptCell(
                            glyph = when (lang) {
                                SourceLanguage.JA -> "\u3042"
                                SourceLanguage.ZH -> "\u4E2D"
                                SourceLanguage.KO -> "\uD55C"
                                else -> lang.seal
                            },
                            name = lang.englishName,
                            selected = settings.sourceLanguage == lang,
                            onClick = { viewModel.update { it.copy(sourceLanguage = lang) } },
                            modifier = Modifier.width(ScriptCellWidth),
                        )
                    }
                }
            }

            Spacer(Modifier.height(28.dp))

            Column(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.trigger_label),
                    style = type.titleMedium,
                    color = scheme.onBackground,
                )
                Spacer(Modifier.height(10.dp))
                TriggerModeSwitcher(
                    selected = settings.mode,
                    onSelect = { mode -> viewModel.update { it.copy(mode = mode) } },
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (settings.mode == TriggerMode.AUTO) {
                    stringResource(R.string.home_trigger_auto_hint)
                } else {
                    triggerModeHint(settings.mode)
                },
                style = type.bodySmall,
                color = scheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(28.dp))

            SectionLabel(stringResource(R.string.config_label))
            val bergamotListFailed = resolvedBergamot?.listFailed == true
            val bergamotResolving = resolvedBergamot?.loading == true && !bergamotListFailed
            val bergamotUnsupported = usingBergamot && resolvedBergamot != null &&
                !bergamotResolving && !bergamotListFailed && resolvedBergamot.route == null
            val bergamotMissing = usingBergamot && !bergamotResolving && !bergamotReady && !bergamotUnsupported
            val mlKitMissing = active.usingMlKit && missingMlKitCodes.isNotEmpty()
            val showModelWarning = mlKitMissing || bergamotMissing || bergamotUnsupported
            HomeSettingLine(
                label = stringResource(R.string.languages_label),
                value = stringResource(R.string.direction_format, settings.sourceLanguage.englishName, targetName),
                subtitle = if (showModelWarning) {
                    stringResource(
                        when {
                            bergamotUnsupported -> R.string.home_model_unsupported_short
                            bergamotMissing && mlKitReady -> R.string.home_model_missing_fallback_short
                            else -> R.string.home_model_missing_short
                        },
                    )
                } else {
                    null
                },
                warning = showModelWarning,
                onClick = { onNavigate(Routes.Languages) },
            )
            HomeSettingLine(
                label = stringResource(R.string.lettering_label),
                value = settings.letteringFont.fullName,
                subtitle = stringResource(
                    R.string.lettering_summary,
                    settings.minFontSp,
                    settings.maxFontSp,
                    sfxSummary(settings.sfxMode),
                ),
                onClick = { onNavigate(Routes.Lettering) },
            )
            HomeSettingLine(
                label = stringResource(R.string.reader_apps_label),
                value = if (readersLoading) {
                    pluralStringResource(R.plurals.apps_count, readers.size, readers.size)
                } else if (installedReaders.isEmpty()) {
                    stringResource(R.string.none_selected)
                } else {
                    pluralStringResource(R.plurals.apps_count, installedReaders.size, installedReaders.size)
                },
                subtitle = if (readersLoading || installedReaders.isNotEmpty()) {
                    stringResource(R.string.reader_apps_summary)
                } else {
                    null
                },
                warning = !readersLoading && installedReaders.isEmpty() && settings.onboardingDone,
                onClick = { onNavigate(Routes.Readers) },
            )
            HomeSettingLine(
                label = stringResource(R.string.home_behavior_label),
                value = stringResource(R.string.home_behavior_settle_summary, settings.settleDelayMs),
                onClick = { onNavigate(Routes.Behaviour) },
            )
            val engineValue = engineSummaryLabel(settings)
            val engineNeedsAttention = active.needsApiKey
            HomeSettingLine(
                label = stringResource(R.string.engine_label),
                value = engineValue,
                warning = engineNeedsAttention,
                onClick = { onNavigate(Routes.Engine) },
            )
            HomeSettingLine(
                label = stringResource(R.string.debug_label),
                value = if (settings.debugOverlay) stringResource(R.string.active_value) else stringResource(R.string.off_value),
                onClick = { onNavigate(Routes.Debug) },
            )
            HomeSettingLine(
                label = stringResource(R.string.book_entry_title),
                subtitle = stringResource(R.string.book_entry_subtitle),
                onClick = { onNavigate(Routes.Book) },
            )
            HomeSettingLine(
                label = stringResource(R.string.home_sample_page),
                onClick = { context.startActivity(Intent(context, TestPageActivity::class.java)) },
            )
            HomeSettingLine(
                label = stringResource(R.string.about_label),
                value = "v$version",
                mono = true,
                onClick = { onNavigate(Routes.About) },
                showHairline = false,
            )
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(scheme.background)
                .onSizeChanged { footerHeightPx = it.height }
                .padding(horizontal = HomeMargin, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                !settings.onboardingDone -> HomeActionButton(
                    text = stringResource(R.string.begin_setup),
                    onClick = { onNavigate(Routes.onboarding(1)) },
                )
                !isServiceActive -> HomeActionButton(
                    text = stringResource(R.string.a11y_off_cta),
                    onClick = { SerifuApp.openAccessibilitySettings(context) },
                )
                settings.mode == TriggerMode.OFF -> HomeActionButton(
                    text = stringResource(R.string.turn_on_auto),
                    onClick = { viewModel.update { it.copy(mode = TriggerMode.AUTO) } },
                )
                active.needsApiKey -> HomeActionButton(
                    text = apiSetupCta(settings),
                    onClick = { onNavigate(Routes.Engine) },
                )
                modelDownloading -> HomeActionButton(
                    text = stringResource(R.string.home_cancel_download),
                    onClick = {
                        if (usingBergamot) {
                            resolvedBergamot?.route?.let { route ->
                                app?.bergamotModels?.cancelRouteDownload(route)
                            }
                        }
                        if (mlKitDownloading) {
                            LanguageModelManager.cancelDownload(neededCodes.toSet())
                        }
                    },
                    style = HomeActionStyle.Ghost,
                )
                readersLoading -> Unit
                installedReaders.isEmpty() -> HomeActionButton(
                    text = stringResource(R.string.home_select_readers_cta),
                    onClick = { onNavigate(Routes.Readers) },
                )
                selectedLaunchableReaders.size == 1 && canOpenReader -> {
                    val reader = selectedLaunchableReaders.first()
                    HomeActionButton(
                        text = stringResource(R.string.home_open_reader, reader.label),
                        onClick = { launchPackage(context, reader.packageName) },
                    )
                }
                selectedLaunchableReaders.size > 1 && canOpenReader -> HomeActionButton(
                    text = stringResource(R.string.home_choose_reader),
                    onClick = { showReaderPicker = true },
                )
                canOpenReader -> HomeActionButton(
                    text = stringResource(R.string.home_sample_page),
                    onClick = { context.startActivity(Intent(context, TestPageActivity::class.java)) },
                    style = HomeActionStyle.Ghost,
                )
                else -> HomeActionButton(
                    text = stringResource(R.string.home_sample_page),
                    onClick = { context.startActivity(Intent(context, TestPageActivity::class.java)) },
                    style = HomeActionStyle.Ghost,
                )
            }
        }
    }
}

@Composable
private fun BrandLockup() {
    val scheme = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "Serifu",
            style = MaterialTheme.typography.displaySmall,
            color = scheme.onBackground,
        )
        Image(
            painter = painterResource(R.drawable.ic_brand_mark),
            contentDescription = null,
            modifier = Modifier
                .padding(start = 10.dp)
                .size(32.dp)
                .clip(MaterialTheme.shapes.small),
        )
    }
}

@Composable
private fun Hairline() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
}

/**
 * Auto / Manual / Off as a connected M3 Expressive [ButtonGroup] of
 * [ToggleButton]s (`@material3expressive` in material3 1.6.0-alpha02, per the
 * artifact's `ButtonGroup.kt` / `ToggleButton.kt` sources and the
 * `SingleSelectConnectedButtonGroupSample` / `ButtonGroupWithCustomItemSample`
 * samples). Exactly one mode is checked; re-tapping the checked mode is a
 * no-op rather than an uncheck, and selection persists through
 * [HomeViewModel.update] into the existing settings repository.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TriggerModeSwitcher(
    selected: TriggerMode,
    onSelect: (TriggerMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = TriggerMode.entries
    // Labels are resolved here: ButtonGroup's content lambda is not composable.
    val labels = options.map { triggerModeLabel(it) }
    val interactionSources = remember(options.size) { List(options.size) { MutableInteractionSource() } }
    val layoutDirection = LocalLayoutDirection.current
    ButtonGroup(
        overflowIndicator = { menuState ->
            ButtonGroupDefaults.OverflowIndicator(menuState = menuState)
        },
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        options.forEachIndexed { index, mode ->
            val label = labels[index]
            customItem(
                buttonGroupContent = {
                    val contentPadding = ToggleButtonDefaults.contentPaddingFor(
                        ToggleButtonSize.Medium,
                        hasStartIcon = false,
                    )
                    ToggleButton(
                        checked = selected == mode,
                        onCheckedChange = { checked -> if (checked) onSelect(mode) },
                        modifier = Modifier
                            .animateWidth(
                                interactionSource = interactionSources[index],
                                compressionLimit = contentPadding.calculateEndPadding(layoutDirection),
                            )
                            .weight(1f)
                            .semantics { role = Role.RadioButton },
                        buttonSize = ToggleButtonSize.Medium,
                        shapes = when (index) {
                            0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                            options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                            else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                        },
                        contentPadding = contentPadding,
                        colors = ToggleButtonDefaults.colors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            checkedContainerColor = MaterialTheme.colorScheme.primary,
                            checkedContentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        interactionSource = interactionSources[index],
                    ) {
                        Text(
                            text = label,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Visible,
                        )
                    }
                },
                menuContent = { menuState ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        leadingIcon = if (selected == mode) {
                            { Text("\u2713") }
                        } else {
                            null
                        },
                        onClick = {
                            onSelect(mode)
                            menuState.dismiss()
                        },
                    )
                },
            )
        }
    }
}

@Composable
private fun ReaderPickerDialog(
    readers: List<LaunchableApp>,
    onPick: (LaunchableApp) -> Unit,
    onManageReaders: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.home_reader_picker_title), style = type.titleLarge, color = scheme.onSurface) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.home_reader_picker_subtitle),
                    style = type.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Hairline()
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    readers.forEach { app ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clickable(role = Role.Button) { onPick(app) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Image(
                                bitmap = app.icon,
                                contentDescription = null,
                                modifier = Modifier.size(32.dp).clip(MaterialTheme.shapes.small),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(app.label, style = type.bodyLarge, color = scheme.onSurface, modifier = Modifier.weight(1f))
                            Text("\u203A", style = type.bodyLarge.copy(fontSize = 18.sp), color = scheme.onSurfaceVariant)
                        }
                        Hairline()
                    }
                }
            }
        },
        confirmButton = {
            HomeActionButton(
                text = stringResource(R.string.reader_apps_label),
                onClick = onManageReaders,
                style = HomeActionStyle.Ghost,
                fillWidth = false,
            )
        },
        dismissButton = {
            HomeActionButton(
                text = stringResource(R.string.close),
                onClick = onDismiss,
                style = HomeActionStyle.Ghost,
                fillWidth = false,
            )
        },
        shape = MaterialTheme.shapes.large,
        containerColor = scheme.surfaceContainerHigh,
        tonalElevation = 0.dp,
    )
}

private fun launchPackage(context: android.content.Context, packageName: String) {
    val launch = context.packageManager.getLaunchIntentForPackage(packageName) ?: return
    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(launch) }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun AttentionBanner(title: String, body: String) {
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val shape = MaterialTheme.shapes.medium
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(scheme.surfaceContainerLow)
            .border(1.5.dp, scheme.primary, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(title, style = type.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = scheme.primary)
        Spacer(Modifier.height(2.dp))
        Text(body, style = type.bodySmall, color = scheme.onSurfaceVariant)
    }
}

@Composable
private fun ReadersBanner(onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val shape = MaterialTheme.shapes.medium
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(scheme.surfaceContainerLow)
            .border(1.5.dp, scheme.primary, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.home_status_no_readers),
            style = type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = scheme.primary,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.home_select_apps),
            style = type.bodySmall.copy(fontWeight = FontWeight.SemiBold),
            color = scheme.primary,
        )
        Spacer(Modifier.width(4.dp))
        Text("\u203A", style = type.bodyLarge.copy(fontSize = 18.sp), color = scheme.primary)
    }
}

@Composable
private fun ScriptCell(
    glyph: String,
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val shape = MaterialTheme.shapes.medium
    val borderColor by animateColorAsState(
        if (selected) scheme.primary else scheme.outlineVariant,
        tween(180),
        label = "script_border",
    )
    val bgColor by animateColorAsState(
        if (selected) scheme.surfaceContainerLow else scheme.surface,
        tween(180),
        label = "script_bg",
    )
    val labelColor by animateColorAsState(
        if (selected) scheme.primary else scheme.onSurfaceVariant,
        tween(180),
        label = "script_label",
    )
    Column(
        modifier
            .clip(shape)
            .background(bgColor)
            .border(1.5.dp, borderColor, shape)
            .selectable(selected = selected, role = Role.RadioButton) { onClick() }
            .padding(top = 16.dp, bottom = 13.dp)
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(glyph, style = type.headlineMedium, color = scheme.onSurface)
        Spacer(Modifier.height(4.dp))
        Text(
            name,
            style = type.labelSmall.copy(letterSpacing = 1.sp),
            color = labelColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Compact flat settings row: label left, value right, hairline below. */
@Composable
private fun HomeSettingLine(
    label: String,
    value: String? = null,
    subtitle: String? = null,
    warning: Boolean = false,
    mono: Boolean = false,
    showHairline: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val accent = if (warning) scheme.primary else scheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .then(if (onClick != null) Modifier.clickable(role = Role.Button) { onClick() } else Modifier)
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A long value gives way to the label, never the other way round.
            val labelFirst = subtitle == null && value != null
            Column(if (labelFirst) Modifier else Modifier.weight(1f)) {
                Text(label, style = type.bodyLarge, color = scheme.onSurface)
                if (subtitle != null) {
                    Text(subtitle, style = type.bodySmall, color = accent)
                }
            }
            if (value != null) {
                Spacer(Modifier.width(12.dp))
                Text(
                    value,
                    style = if (mono) {
                        type.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    } else {
                        type.bodySmall.copy(fontSize = 13.sp)
                    },
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = if (labelFirst) Modifier.weight(1f) else Modifier.widthIn(max = 260.dp),
                )
            }
            if (onClick != null) {
                Spacer(Modifier.width(6.dp))
                Text("\u203A", style = type.bodyLarge.copy(fontSize = 18.sp), color = scheme.onSurfaceVariant)
            }
        }
        if (showHairline) Hairline()
    }
}

private enum class HomeActionStyle { Primary, Ghost }

@Composable
private fun HomeActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: HomeActionStyle = HomeActionStyle.Primary,
    fillWidth: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val buttonModifier = modifier
        .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
        .heightIn(min = 52.dp)
    val content: @Composable RowScope.() -> Unit = {
        Text(
            text,
            style = type.labelLarge,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    when (style) {
        HomeActionStyle.Primary -> Button(
            onClick = onClick,
            modifier = buttonModifier,
            shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.buttonColors(
                containerColor = scheme.primary,
                contentColor = scheme.onPrimary,
            ),
            content = content,
        )
        HomeActionStyle.Ghost -> OutlinedButton(
            onClick = onClick,
            modifier = buttonModifier,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.5.dp, scheme.onSurface.copy(alpha = 0.55f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = scheme.onSurface),
            content = content,
        )
    }
}

/** Fades out each side that has more to scroll to. */
@Composable
private fun Modifier.edgeFade(scroll: ScrollState, edge: Dp = 24.dp): Modifier {
    val moreBefore = scroll.canScrollBackward
    val moreAfter = scroll.canScrollForward
    if (!moreBefore && !moreAfter) return this
    return this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val share = (edge.toPx() / size.width).coerceIn(0f, 0.5f)
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to if (moreBefore) Color.Transparent else Color.Black,
                    share to Color.Black,
                    1f - share to Color.Black,
                    1f to if (moreAfter) Color.Transparent else Color.Black,
                ),
                blendMode = BlendMode.DstIn,
            )
        }
}

@Composable
private fun sfxSummary(mode: SfxMode): String = stringResource(
    when (mode) {
        SfxMode.COMPACT -> R.string.sfx_summary_on
        SfxMode.COVER -> R.string.sfx_summary_cover
        SfxMode.OFF -> R.string.sfx_summary_off
    },
)

@Composable
private fun triggerModeLabel(mode: TriggerMode): String = stringResource(
    when (mode) {
        TriggerMode.AUTO -> R.string.trigger_auto
        TriggerMode.MANUAL -> R.string.trigger_manual
        TriggerMode.OFF -> R.string.trigger_off
    },
)

@Composable
private fun triggerModeHint(mode: TriggerMode): String = stringResource(
    when (mode) {
        TriggerMode.AUTO -> R.string.trigger_auto_hint
        TriggerMode.MANUAL -> R.string.trigger_manual_hint
        TriggerMode.OFF -> R.string.trigger_off_hint
    },
)

private fun targetName(tag: String): String = TargetLanguage.fromTag(tag).englishName

private val LetteringFont.fullName: String
    get() = when (this) {
        LetteringFont.COMIC_NEUE -> "Comic Neue Bold"
        LetteringFont.ATKINSON -> "Atkinson Hyperlegible"
        LetteringFont.PATRICK_HAND -> "Patrick Hand"
    }

@Composable
private fun engineSummaryLabel(settings: Settings): String {
    val mode = stringResource(
        when (settings.quality) {
            QualityMode.FAST -> R.string.engine_mode_on_device
            QualityMode.BEST_PROGRESSIVE -> R.string.engine_mode_progressive
            QualityMode.BEST_ONLY -> R.string.engine_mode_ai_only
        },
    )
    if (settings.quality == QualityMode.BEST_ONLY) return mode
    val engine = stringResource(
        when (settings.onDeviceEngine) {
            OnDeviceEngine.BERGAMOT -> R.string.engine_name_bergamot
            OnDeviceEngine.MLKIT -> R.string.engine_name_mlkit
        },
    )
    return stringResource(R.string.engine_summary_composite, mode, engine)
}

@Composable
private fun apiSetupCta(settings: Settings): String = stringResource(
    when {
        !settings.apiPreset.requiresApiKey -> R.string.home_configure_endpoint_cta
        settings.quality == QualityMode.BEST_ONLY -> R.string.home_configure_api_only_cta
        else -> R.string.home_configure_api_progressive_cta
    },
)
