package app.walsoup.serifu.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.walsoup.serifu.R
import app.serifu.core.model.LetteringFont
import app.serifu.core.model.OnDeviceEngine
import app.serifu.core.model.QualityMode
import app.serifu.core.model.SfxMode
import app.serifu.core.model.TargetLanguage
import app.serifu.core.model.TriggerMode
import app.walsoup.serifu.settings.Settings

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

/**
 * Display name for a Bergamot catalog tag as stored on disk. Catalog tags
 * differ from app tags for Chinese variants and Norwegian Bokmål.
 */
fun bergamotDisplayName(tag: String): String = when (tag) {
    "zh-Hans" -> "Chinese (Simplified)"
    "zh-Hant" -> "Chinese (Traditional)"
    "nb" -> "Norwegian (Bokmål)"
    else -> TargetLanguage.fromTag(tag).englishName
}

/**
 * Exact API setup CTA for `!apiConfigured` states. Shared by Home and the
 * status card so the two can never disagree.
 */
@Composable
fun apiSetupCta(settings: Settings): String = stringResource(
    when {
        !settings.apiPreset.requiresApiKey -> R.string.home_configure_endpoint_cta
        settings.quality == QualityMode.BEST_ONLY -> R.string.home_configure_api_only_cta
        else -> R.string.home_configure_api_progressive_cta
    },
)

@Composable
fun engineSummaryLabel(settings: Settings, bergamotReady: Boolean): String {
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
