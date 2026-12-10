package dev.wattz.plexui.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import dev.wattz.plexui.R
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexTextStyles
import dev.wattz.plexui.ui.theme.isLowSpecTv

private val FallbackTileBrush = Brush.radialGradient(
    0.0f to Color(0xFF3A2A24),
    0.55f to Color(0xFF1D212C),
    1.0f to Color(0xFF161922),
    center = Offset.Zero,
    radius = 520f,
)

/**
 * Branded fallback/loading tile shown while artwork loads or when artwork is missing/unavailable.
 * Pass [showText] = false when a caption already appears below the tile so titles are not repeated.
 */
@Composable
fun FallbackTile(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    showText: Boolean = true,
) {
    val lowSpec = isLowSpecTv()
    val backgroundModifier = if (lowSpec) {
        Modifier.background(PlexColors.Surface)
    } else {
        Modifier.background(FallbackTileBrush)
    }
    if (!showText) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .then(backgroundModifier),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_brand_mark),
                contentDescription = null,
                tint = Color.Unspecified,
                modifier = Modifier.size(28.dp),
            )
        }
        return
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .then(backgroundModifier)
            .padding(10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_brand_mark),
            contentDescription = null,
            tint = Color.Unspecified,
            modifier = Modifier.size(18.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = PlexTextStyles.LabelMediumSemiBold,
                color = PlexColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = PlexTextStyles.CaptionSmall,
                    color = PlexColors.TextMutedAA,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
