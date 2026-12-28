package app.walsoup.serifu.ui.onboarding

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.serifu.core.Tuning
import app.serifu.core.model.SourceLanguage
import app.walsoup.serifu.R
import app.walsoup.serifu.SerifuApp
import app.walsoup.serifu.ml.LanguageModelManager
import app.walsoup.serifu.settings.KnownReaders
import app.walsoup.serifu.ui.components.LaunchableApp
import app.walsoup.serifu.ui.components.label
import app.walsoup.serifu.ui.components.rememberLaunchableApps
import app.walsoup.serifu.ui.components.ActionButton
import app.walsoup.serifu.ui.components.ActionStyle
import app.walsoup.serifu.ui.components.BrandLockup
import app.walsoup.serifu.ui.components.ExpressiveScreen
import app.walsoup.serifu.ui.components.ChipGrid
import app.walsoup.serifu.ui.components.GroupLabel
import app.walsoup.serifu.ui.components.Hairline
import app.walsoup.serifu.ui.components.SectionTitle
import app.walsoup.serifu.ui.components.Serifu
import app.walsoup.serifu.ui.components.SerifuConfirmDialog
import app.walsoup.serifu.ui.components.SerifuProgressBar
import app.walsoup.serifu.ui.components.SerifuSwitch
import app.walsoup.serifu.ui.components.SerifuTextField
import app.walsoup.serifu.ui.components.SwitchLine
import app.walsoup.serifu.ui.components.targetName
import app.walsoup.serifu.ui.home.HomeViewModel
import app.walsoup.serifu.ui.testpage.TestPageActivity
import kotlinx.coroutines.launch

private const val SERVICE_CLASS = "app.walsoup.serifu.service.SerifuAccessibilityService"
private const val NUMBERED_STEPS = 3
internal const val FINISH_SETUP_EXTRA = "serifu.extra.FINISH_SETUP"

private val PACKAGE_INSTALLERS = setOf(
    "com.android.packageinstaller",
    "com.google.android.packageinstaller",
    "com.samsung.android.packageinstaller",
    "com.android.shell",
)

@Composable
fun OnboardingScreen(
    step: Int,
    viewModel: HomeViewModel,
    onStep: (Int) -> Unit,
    onBack: () -> Unit,
    onHome: () -> Unit,
    scrollState: ScrollState = rememberScrollState(),
) {
    ExpressiveScreen {
        OnboardingContent(step, viewModel, onStep, onBack, onHome, scrollState)
    }
}

@Composable
private fun OnboardingContent(
    step: Int,
    viewModel: HomeViewModel,
    onStep: (Int) -> Unit,
    onBack: () -> Unit,
    onHome: () -> Unit,
    scrollState: ScrollState,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val c = Serifu.colors
    val coroutineScope = rememberCoroutineScope()
    val clamped = step.coerceIn(1, Tuning.ONBOARDING_STEPS)
    val needsRestricted = remember(context) { needsRestrictedSettings(context) }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .safeDrawingPadding(),
    ) {
        when (clamped) {
            1 -> WelcomeStep(onNext = { onStep(2) })
            2 -> StepScaffold(
                numbered = 1,
                head = R.string.onboarding_pass_languages,
                body = stringResource(R.string.onboarding_source_body),
                onBack = onBack,
                scrollState = scrollState,
                footer = {
                    ActionButton(
                        text = stringResource(R.string.continue_action),
                        onClick = { onStep(3) },
                    )
                },
            ) {
                LanguagesStep(
                    source = settings.sourceLanguage,
                    targetTag = settings.targetLanguage,
                    onSource = { language -> viewModel.update { it.copy(sourceLanguage = language) } },
                    onTarget = { tag -> viewModel.update { it.copy(targetLanguage = tag) } },
                    wifiOnly = settings.wifiOnlyDownloads,
                    onWifi = { checked -> viewModel.update { it.copy(wifiOnlyDownloads = checked) } },
                )
            }
            3 -> EnableServiceStep(
                onBack = onBack,
                onSkip = { onStep(4) },
                onOpen = { openAccessibilitySettings(context) },
                onEnabled = { onStep(4) },
                needsRestricted = needsRestricted,
                scrollState = scrollState,
            )
            else -> TryItStep(
                viewModel = viewModel,
                onBack = onBack,
                scrollState = scrollState,
                onFinish = {
                    coroutineScope.launch {
                        viewModel.updateAndCommit { it.copy(onboardingDone = true) }
                        onHome()
                    }
                },
            )
        }
    }
}

/** Pinned step bar, scrolling body, actions in the thumb zone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.StepScaffold(
    numbered: Int,
    head: Int,
    body: String,
    onBack: () -> Unit,
    scrollState: ScrollState,
    onSkip: (() -> Unit)? = null,
    footer: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Serifu.colors
    var headlineHeight by remember { mutableIntStateOf(0) }
    val titleAlpha by animateFloatAsState(
        targetValue = if (headlineHeight > 0 && scrollState.value > headlineHeight) 1f else 0f,
        label = "stepTitle",
    )
    OnboardingBar(
        numbered = numbered,
        title = stringResource(head),
        titleAlpha = titleAlpha,
        onBack = onBack,
        onSkip = onSkip,
    )
    Column(
        Modifier
            .weight(1f)
            .verticalScroll(scrollState)
            .padding(horizontal = Serifu.margin),
    ) {
        Column(Modifier.onGloballyPositioned { headlineHeight = it.size.height }) {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(head),
                style = Serifu.type.headline,
                color = c.text,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(body, style = Serifu.type.bodySecondary, color = c.textSecondary)
        Spacer(Modifier.height(20.dp))
        content()
        Spacer(Modifier.height(16.dp))
    }
    // Search results need the little room the keyboard leaves.
    if (!WindowInsets.isImeVisible) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(c.bg)
                .padding(horizontal = Serifu.margin, vertical = 12.dp),
            content = footer,
        )
    }
}

@Composable
private fun OnboardingBar(
    numbered: Int,
    title: String,
    titleAlpha: Float,
    onBack: () -> Unit,
    onSkip: (() -> Unit)?,
) {
    val c = Serifu.colors
    Column(
        Modifier
            .fillMaxWidth()
            .background(c.bg)
            .padding(horizontal = Serifu.margin)
            .padding(bottom = 8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp))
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
            Text(
                stringResource(R.string.step_of, numbered, NUMBERED_STEPS),
                style = Serifu.type.overline,
                color = c.textSecondary,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                title,
                style = Serifu.type.body.copy(fontWeight = FontWeight.Bold),
                color = c.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .alpha(titleAlpha)
                    .then(if (titleAlpha < 0.05f) Modifier.clearAndSetSemantics { } else Modifier),
            )
            if (onSkip != null) {
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClick = onSkip)
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.onboarding_restricted_skip),
                        style = Serifu.type.caption,
                        color = c.primaryText,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        StepSegments(current = numbered, total = NUMBERED_STEPS)
    }
}

@Composable
private fun StepSegments(current: Int, total: Int) {
    val c = Serifu.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        repeat(total) { index ->
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(if (index < current) c.primary else c.inactive),
            )
        }
    }
}

@Composable
private fun ColumnScope.WelcomeStep(onNext: () -> Unit) {
    val c = Serifu.colors
    Box(Modifier.weight(1f)) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Serifu.margin)
                .padding(bottom = 48.dp),
        ) {
            Spacer(Modifier.height(44.dp))
            BrandLockup()
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.onboarding_welcome_lede_dynamic, NUMBERED_STEPS),
                style = Serifu.type.body,
                color = c.textSecondary,
            )
            Spacer(Modifier.height(20.dp))
            WelcomeIllustration(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp),
            )
            Spacer(Modifier.height(20.dp))
            Hairline()
            FeatureRow(
                title = R.string.feature_ocr_title,
                body = R.string.feature_ocr_body,
                note = stringResource(R.string.onboarding_pass_ocr_note),
            )
            FeatureRow(R.string.feature_lettering_title, R.string.feature_lettering_body)
            FeatureRow(R.string.feature_privacy_title, R.string.feature_privacy_body)
            Spacer(Modifier.height(16.dp))
        }
        Text(
            text = stringResource(R.string.onboarding_pass_preview),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(c.bg)
                .padding(horizontal = Serifu.margin, vertical = 8.dp),
            textAlign = TextAlign.Center,
            style = Serifu.type.caption,
            color = c.textSecondary,
        )
    }
    Column(Modifier.padding(horizontal = Serifu.margin, vertical = 12.dp)) {
        ActionButton(text = stringResource(R.string.onboarding_pass_start), onClick = onNext)
    }
}

@Composable
private fun FeatureRow(title: Int, body: Int, note: String? = null) {
    val c = Serifu.colors
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
    ) {
        Text(stringResource(title), style = Serifu.type.body, color = c.text)
        Spacer(Modifier.height(2.dp))
        Text(stringResource(body), style = Serifu.type.caption, color = c.textSecondary)
        if (note != null) {
            Spacer(Modifier.height(2.dp))
            Text(note, style = Serifu.type.caption, color = c.textSecondary)
        }
    }
    Hairline()
}

@Composable
private fun LanguagesStep(
    source: SourceLanguage,
    targetTag: String,
    onSource: (SourceLanguage) -> Unit,
    onTarget: (String) -> Unit,
    wifiOnly: Boolean,
    onWifi: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as SerifuApp
    val c = Serifu.colors
    val downloadedCodes by LanguageModelManager.downloadedCodes.collectAsStateWithLifecycle()
    val inProgressCodes by LanguageModelManager.inProgressCodes.collectAsStateWithLifecycle()
    val errors by LanguageModelManager.errors.collectAsStateWithLifecycle()
    var pendingCodes by remember { mutableStateOf<Set<String>?>(null) }

    LaunchedEffect(Unit) {
        LanguageModelManager.refreshDownloaded()
    }

    fun packMb(codes: Set<String>): Int = codes.sumOf { code ->
        LanguageModelManager.ALL_PACKS.firstOrNull { it.code == code }?.sizeMb ?: 30
    }

    fun requestDownload(codes: Set<String>) {
        if (codes.isEmpty()) return
        // Turning "Download on Wi-Fi only" off already said yes to mobile data.
        if (wifiOnly && !LanguageModelManager.isOnWifi(context)) {
            pendingCodes = codes
        } else {
            LanguageModelManager.startDownload(app.appScope, codes, wifiOnly, context)
        }
    }

    GroupLabel(stringResource(R.string.onboarding_source_scripts).uppercase())
    Spacer(Modifier.height(8.dp))
    ChipGrid(
        options = SourceLanguage.entries.map { it.englishName },
        selectedIndex = source.ordinal,
        onSelect = { onSource(SourceLanguage.entries[it]) },
    )

    Spacer(Modifier.height(18.dp))
    GroupLabel(stringResource(R.string.onboarding_target_label).uppercase())
    Spacer(Modifier.height(8.dp))
    // Languages offers more targets than this, so setup may be resumed with one of those.
    val savedTarget = rememberSaveable { targetTag }
    val targetTags = remember(savedTarget) {
        (LanguageModelManager.POPULAR_TARGET_PACKS.map { it.code } + savedTarget).distinct()
    }
    ChipGrid(
        options = targetTags.map { targetName(it) },
        selectedIndex = targetTags.indexOf(targetTag),
        onSelect = { onTarget(targetTags[it]) },
    )

    val needed = remember(source, targetTag) { listOf(source.tag, targetTag).distinct() }
    val missing = needed.filter { it !in downloadedCodes }
    val downloading = needed.any { it in inProgressCodes }
    val activeError = needed.firstNotNullOfOrNull { errors[it] }
    val totalMb = missing.sumOf { code ->
        LanguageModelManager.ALL_PACKS.firstOrNull { it.code == code }?.sizeMb ?: 30
    }
    val sourceName = source.englishName
    val targetLabel = targetName(targetTag)

    Spacer(Modifier.height(22.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Serifu.radiusSurface))
            .background(c.surface)
            .border(
                1.5.dp,
                if (activeError != null) c.primary else c.hairline,
                RoundedCornerShape(Serifu.radiusSurface),
            )
            .padding(16.dp),
    ) {
        Text(
            text = stringResource(R.string.onboarding_offline_model_title),
            style = Serifu.type.body.copy(fontWeight = FontWeight.SemiBold),
            color = c.text,
        )
        Spacer(Modifier.height(4.dp))
        when {
            downloading -> {
                Text(
                    text = stringResource(R.string.model_status_downloading, "$sourceName → $targetLabel"),
                    style = Serifu.type.caption,
                    color = c.textSecondary,
                )
                Spacer(Modifier.height(10.dp))
                SerifuProgressBar(progress = null)
            }
            activeError != null -> {
                Text(text = activeError.label(), style = Serifu.type.caption, color = c.primaryText)
                Spacer(Modifier.height(10.dp))
                ActionButton(
                    text = stringResource(R.string.download_retry),
                    onClick = { requestDownload(missing.ifEmpty { needed }.toSet()) },
                )
            }
            missing.isEmpty() -> {
                Text(
                    text = stringResource(R.string.onboarding_pass_ready, sourceName, targetLabel),
                    style = Serifu.type.caption,
                    color = c.positive,
                )
            }
            else -> {
                Text(
                    text = stringResource(R.string.onboarding_offline_model_body, sourceName, targetLabel, totalMb),
                    style = Serifu.type.caption,
                    color = c.textSecondary,
                )
                Spacer(Modifier.height(12.dp))
                ActionButton(
                    text = stringResource(R.string.model_download_now, totalMb),
                    onClick = { requestDownload(missing.toSet()) },
                    style = ActionStyle.Ghost,
                )
            }
        }
    }

    pendingCodes?.let { codes ->
        SerifuConfirmDialog(
            title = stringResource(R.string.onboarding_pass_cellular, packMb(codes)),
            confirmLabel = stringResource(R.string.onboarding_pass_download),
            onConfirm = {
                LanguageModelManager.startDownload(
                    app.appScope,
                    codes,
                    wifiOnly = false,
                    context = context,
                )
                pendingCodes = null
            },
            onDismiss = { pendingCodes = null },
        )
    }

    SectionTitle(stringResource(R.string.network_label))
    Hairline()
    SwitchLine(
        label = stringResource(R.string.wifi_only),
        checked = wifiOnly,
        onCheckedChange = onWifi,
        showHairline = false,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ColumnScope.EnableServiceStep(
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onOpen: () -> Unit,
    onEnabled: () -> Unit,
    needsRestricted: Boolean,
    scrollState: ScrollState,
) {
    val context = LocalContext.current
    val c = Serifu.colors
    var enabled by remember { mutableStateOf(isServiceEnabled(context)) }
    var openedSettings by rememberSaveable { mutableStateOf(false) }
    var showSheet by rememberSaveable { mutableStateOf(false) }
    var promptedAfterReturn by rememberSaveable { mutableStateOf(false) }
    var leftForAppInfo by rememberSaveable { mutableStateOf(false) }
    var returnedFromAppInfo by rememberSaveable { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val greyed = needsRestricted && !enabled
    val flags = remember { ResumeFlags() }
    flags.leftForAppInfo = leftForAppInfo
    flags.openedSettings = openedSettings
    flags.promptedAfterReturn = promptedAfterReturn

    DisposableEffect(lifecycle, context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                enabled = isServiceEnabled(context)
            }
        }
        val life = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val nowEnabled = isServiceEnabled(context)
                enabled = nowEnabled
                if (flags.leftForAppInfo) {
                    returnedFromAppInfo = true
                    leftForAppInfo = false
                    flags.leftForAppInfo = false
                }
                if (flags.openedSettings && !nowEnabled && needsRestricted && !flags.promptedAfterReturn) {
                    showSheet = true
                    promptedAfterReturn = true
                    flags.promptedAfterReturn = true
                }
            }
        }
        context.contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            false,
            observer,
        )
        lifecycle.addObserver(life)
        onDispose {
            context.contentResolver.unregisterContentObserver(observer)
            lifecycle.removeObserver(life)
        }
    }

    StepScaffold(
        numbered = 2,
        head = R.string.onboarding_service_head,
        body = stringResource(R.string.onboarding_pass_privacy),
        onBack = onBack,
        onSkip = onSkip,
        scrollState = scrollState,
        footer = {
            ActionButton(
                text = if (enabled) {
                    stringResource(R.string.continue_action)
                } else {
                    stringResource(R.string.open_accessibility)
                },
                onClick = {
                    if (enabled) {
                        onEnabled()
                    } else {
                        openedSettings = true
                        flags.openedSettings = true
                        onOpen()
                    }
                },
            )
        },
    ) {
        EnableIllustration(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp),
        )
        if (!enabled) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.onboarding_pass_capture_off),
                style = Serifu.type.caption,
                color = c.textSecondary,
            )
        }
        Spacer(Modifier.height(8.dp))
        ServiceStatusRow(
            enabled = enabled,
            greyed = greyed,
            subtitle = when {
                enabled -> stringResource(R.string.onboarding_service_ready)
                openedSettings -> stringResource(R.string.onboarding_service_missing)
                else -> null
            },
            onClick = {
                if (greyed) {
                    showSheet = true
                } else {
                    openedSettings = true
                    flags.openedSettings = true
                    onOpen()
                }
            },
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.onboarding_pill_body),
            style = Serifu.type.caption,
            color = c.textSecondary,
        )
        Spacer(Modifier.height(4.dp))
        GestureRow(OnboardingGesture.Tap, R.string.onboarding_pill_tap, R.string.onboarding_pass_tap_body)
        GestureRow(OnboardingGesture.Hold, R.string.onboarding_pill_hold, R.string.onboarding_pass_hold_body)
        GestureRow(OnboardingGesture.Drag, R.string.onboarding_pill_drag, R.string.onboarding_pass_drag_body)
    }

    if (showSheet) {
        RestrictedSettingsSheet(
            returnedFromAppInfo = returnedFromAppInfo,
            onOpenAppInfo = {
                leftForAppInfo = true
                flags.leftForAppInfo = true
                openAppInfo(context)
            },
            onDone = { showSheet = false },
            onDismiss = { showSheet = false },
        )
    }
}

@Composable
private fun ServiceStatusRow(
    enabled: Boolean,
    greyed: Boolean,
    subtitle: String?,
    onClick: () -> Unit,
) {
    val c = Serifu.colors
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.a11y_service_label), style = Serifu.type.body, color = c.text)
                if (subtitle != null) {
                    Text(subtitle, style = Serifu.type.caption, color = if (enabled) c.positive else c.textSecondary)
                }
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = if (enabled) {
                    stringResource(R.string.onboarding_service_state_on)
                } else {
                    stringResource(R.string.onboarding_service_state_off)
                },
                style = Serifu.type.caption,
                color = if (enabled) c.positive else c.textSecondary,
            )
            Spacer(Modifier.width(8.dp))
            Box(Modifier.alpha(if (greyed) 0.4f else 1f)) {
                SerifuSwitch(checked = enabled)
            }
        }
        Hairline()
    }
}

@Composable
private fun GestureRow(gesture: OnboardingGesture, label: Int, subtitle: Int) {
    val c = Serifu.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OnboardingGestureIcon(gesture, Modifier.size(28.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(label), style = Serifu.type.body, color = c.text)
            Text(stringResource(subtitle), style = Serifu.type.caption, color = c.textSecondary)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RestrictedSettingsSheet(
    returnedFromAppInfo: Boolean,
    onOpenAppInfo: () -> Unit,
    onDone: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Serifu.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.bg,
        contentColor = c.text,
        tonalElevation = 0.dp,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Serifu.margin)
                .padding(bottom = 24.dp),
        ) {
            Text(
                stringResource(R.string.onboarding_restricted_head),
                style = Serifu.type.headline,
                color = c.text,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.onboarding_restricted_body),
                style = Serifu.type.bodySecondary,
                color = c.textSecondary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.onboarding_pass_restricted_note),
                style = Serifu.type.caption,
                color = c.textSecondary,
            )
            Spacer(Modifier.height(12.dp))
            RestrictedIllustration(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp),
                callout = stringResource(R.string.onboarding_pass_allow_callout),
            )
            Spacer(Modifier.height(12.dp))
            val instructions = listOf(
                "1" to stringResource(R.string.onboarding_restricted_step1),
                "2" to stringResource(R.string.onboarding_restricted_step2),
                "3" to stringResource(R.string.onboarding_restricted_step3),
            )
            Hairline()
            instructions.forEach { (num, step) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(num, style = Serifu.type.monoSmall, color = c.text, modifier = Modifier.width(28.dp))
                    Text(step, style = Serifu.type.body, color = c.text)
                }
                Hairline()
            }
            Spacer(Modifier.height(16.dp))
            if (returnedFromAppInfo) {
                ActionButton(stringResource(R.string.done_this), onClick = onDone)
                Spacer(Modifier.height(8.dp))
                ActionButton(stringResource(R.string.open_app_info), onClick = onOpenAppInfo, style = ActionStyle.Ghost)
            } else {
                ActionButton(stringResource(R.string.open_app_info), onClick = onOpenAppInfo)
                Spacer(Modifier.height(8.dp))
                ActionButton(stringResource(R.string.done_this), onClick = onDone, style = ActionStyle.Ghost)
            }
        }
    }
}

@Composable
private fun ColumnScope.TryItStep(
    viewModel: HomeViewModel,
    onBack: () -> Unit,
    scrollState: ScrollState,
    onFinish: () -> Unit,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val apps = rememberLaunchableApps()
    val c = Serifu.colors
    var query by rememberSaveable { mutableStateOf("") }
    val sampleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) onFinish()
    }

    var seeded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(apps) {
        if (!seeded && apps.isNotEmpty()) {
            seeded = true
            if (settings.readerPackages.isEmpty()) {
                val known = apps.map { it.packageName }.filter { it in KnownReaders.autoSeed }.toSet()
                if (known.isNotEmpty()) viewModel.update { it.copy(readerPackages = known) }
            }
        }
    }

    val listed = remember(apps, query, settings.readerPackages) {
        apps.filter { app ->
            val matches = query.isBlank() ||
                app.label.contains(query, ignoreCase = true) ||
                app.packageName.contains(query, ignoreCase = true)
            if (!matches) return@filter false
            query.isNotBlank() || !KnownReaders.isDenied(app.packageName) || app.packageName in settings.readerPackages
        }
    }
    val ambiguous = remember(apps) { KnownReaders.labelsThatNeedPackageId(apps.map { it.label }) }
    val knownApps = remember(listed) {
        listed.filter { it.packageName in KnownReaders.packages }.sortedBy { it.label.lowercase() }
    }
    val otherApps = remember(listed) {
        listed.filter { it.packageName !in KnownReaders.packages }.sortedBy { it.label.lowercase() }
    }
    val hasReaders = settings.readerPackages.isNotEmpty()

    StepScaffold(
        numbered = 3,
        head = R.string.onboarding_readers_head,
        body = stringResource(R.string.try_body),
        onBack = onBack,
        scrollState = scrollState,
        footer = {
            if (hasReaders) {
                ActionButton(text = stringResource(R.string.finish_setup), onClick = onFinish)
                Spacer(Modifier.height(8.dp))
            }
            ActionButton(
                text = stringResource(R.string.onboarding_try_sample),
                onClick = {
                    sampleLauncher.launch(
                        Intent(context, TestPageActivity::class.java)
                            .putExtra(FINISH_SETUP_EXTRA, true),
                    )
                },
                style = ActionStyle.Ghost,
            )
            if (!hasReaders) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.onboarding_readers_empty_warn),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClick = onFinish)
                        .padding(vertical = 12.dp),
                    textAlign = TextAlign.Center,
                    style = Serifu.type.body,
                    color = c.textSecondary,
                )
            }
        },
    ) {
        if (apps.isEmpty()) {
            Text(
                text = stringResource(R.string.onboarding_apps_loading),
                style = Serifu.type.caption,
                color = c.textSecondary,
            )
        } else {
            SerifuTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(R.string.find_app),
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_search),
                        contentDescription = stringResource(R.string.onboarding_pass_search),
                        tint = c.textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.onboarding_pass_clear),
                                tint = c.textSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                } else {
                    null
                },
            )
            if (knownApps.isNotEmpty()) {
                SectionTitle(stringResource(R.string.onboarding_readers_recommended))
                Text(
                    text = stringResource(R.string.onboarding_readers_browser_note),
                    style = Serifu.type.caption,
                    color = c.textSecondary,
                )
                Spacer(Modifier.height(6.dp))
                Hairline()
                knownApps.forEachIndexed { index, app ->
                    OnboardingAppRow(
                        app = app,
                        selected = app.packageName in settings.readerPackages,
                        showPackageId = app.label in ambiguous,
                        onToggle = { isChecked ->
                            viewModel.update { current ->
                                val next = current.readerPackages.toMutableSet()
                                if (isChecked) next.add(app.packageName) else next.remove(app.packageName)
                                current.copy(readerPackages = next)
                            }
                        },
                    )
                    if (index != knownApps.lastIndex) Hairline()
                }
            }
            if (otherApps.isNotEmpty()) {
                SectionTitle(stringResource(R.string.onboarding_readers_other))
                Hairline()
                otherApps.forEachIndexed { index, app ->
                    OnboardingAppRow(
                        app = app,
                        selected = app.packageName in settings.readerPackages,
                        showPackageId = app.label in ambiguous,
                        onToggle = { isChecked ->
                            viewModel.update { current ->
                                val next = current.readerPackages.toMutableSet()
                                if (isChecked) next.add(app.packageName) else next.remove(app.packageName)
                                current.copy(readerPackages = next)
                            }
                        },
                    )
                    if (index != otherApps.lastIndex) Hairline()
                }
            }
            if (knownApps.isEmpty() && otherApps.isEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.no_apps_match),
                    style = Serifu.type.caption,
                    color = c.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun OnboardingAppRow(
    app: LaunchableApp,
    selected: Boolean,
    showPackageId: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val c = Serifu.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(
                value = selected,
                role = Role.Switch,
                onValueChange = onToggle,
            )
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            bitmap = app.icon,
            contentDescription = null,
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(8.dp)),
        )
        Column(
            Modifier
                .weight(1f)
                .padding(horizontal = 14.dp),
        ) {
            Text(app.label, style = Serifu.type.body, color = c.text)
            if (showPackageId) {
                Text(app.packageName, style = Serifu.type.caption, color = c.textSecondary)
            }
        }
        SerifuSwitch(checked = selected)
    }
}

private class ResumeFlags {
    var leftForAppInfo: Boolean = false
    var openedSettings: Boolean = false
    var promptedAfterReturn: Boolean = false
}

private fun needsRestrictedSettings(context: Context): Boolean {
    if (Build.VERSION.SDK_INT !in 33..35) return false
    val installer = try {
        context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
    } catch (_: Throwable) {
        null
    }
    return installer == null || installer in PACKAGE_INSTALLERS
}

internal fun isServiceEnabled(context: Context): Boolean {
    if (app.walsoup.serifu.service.SerifuAccessibilityService.isRunning) return true
    val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager
    val enabledServices = am?.getEnabledAccessibilityServiceList(
        android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK,
    ).orEmpty()
    if (enabledServices.any {
            it.resolveInfo.serviceInfo.packageName == context.packageName &&
                it.resolveInfo.serviceInfo.name.endsWith(".SerifuAccessibilityService")
        }
    ) {
        return true
    }

    val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        ?: return false
    return enabled.split(':').any { entry ->
        val unflattened = ComponentName.unflattenFromString(entry)
        unflattened?.packageName == context.packageName &&
            (unflattened.className == SERVICE_CLASS || unflattened.shortClassName == ".service.SerifuAccessibilityService")
    }
}

private fun openAppInfo(context: Context) {
    try {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Throwable) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        } catch (_: Throwable) {
        }
    }
}

private fun openAccessibilitySettings(context: Context) {
    app.walsoup.serifu.SerifuApp.openAccessibilitySettings(context)
}
