package app.walsoup.serifu.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Traditional Japanese vermilion Hanko seal badge for languages (JA, ZH, KO) and status.
 * Colors come from the Expressive color scheme: filled uses the hanko primary,
 * unfilled uses the quiet container tones.
 */
@Composable
fun SealBadge(
    label: String,
    modifier: Modifier = Modifier,
    filled: Boolean = true,
    size: Dp = 32.dp,
    textSize: TextUnit = 13.sp,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(if (filled) scheme.primary else scheme.surfaceContainerLow)
            .border(1.2.dp, if (filled) scheme.onSurface else scheme.outlineVariant, shape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (filled) scheme.onPrimary else scheme.onSurfaceVariant,
            fontSize = textSize,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Default,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(1.dp),
        )
    }
}
