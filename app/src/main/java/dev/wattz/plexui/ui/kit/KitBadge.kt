package dev.wattz.plexui.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexTextStyles

/**
 * Status meaning, one colour each (DS-A). Use the same tone for a badge, a dot and a progress fill.
 * Coral is never a status: it is the primary action and playback progress.
 */
enum class KitTone(val ink: Color) {
    Neutral(PlexColors.TextPrimary),
    Ready(PlexColors.StatusReady),
    Waiting(PlexColors.StatusWaiting),
    Failed(PlexColors.StatusFailed),
}

/** [KitTone] for a download fill or label: waiting amber, failed soft red, otherwise coral progress. */
fun KitTone.progressColor(): Color = when (this) {
    KitTone.Waiting -> PlexColors.StatusWaiting
    KitTone.Failed -> PlexColors.StatusFailed
    else -> PlexColors.Accent
}

private val BadgeShape = RoundedCornerShape(PlexDimensions.RadiusBadge)

/**
 * The one badge style: 24 dp, 6 dp corners, 14 sp semibold. [outlined] draws a hairline instead of
 * the dark fill (for badges on flat surfaces rather than art). The tone colours the ink and icon.
 */
@Composable
fun KitBadge(
    label: String,
    modifier: Modifier = Modifier,
    tone: KitTone = KitTone.Neutral,
    outlined: Boolean = false,
    icon: ImageVector? = null,
    painter: Painter? = null,
) {
    Row(
        modifier = (
            if (outlined) {
                modifier.border(PlexDimensions.Hairline, PlexColors.BadgeEdge, BadgeShape)
            } else {
                modifier.background(PlexColors.BadgeFill, BadgeShape)
            }
            )
            .height(PlexDimensions.BadgeHeight)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        when {
            icon != null -> Icon(icon, contentDescription = null, tint = tone.ink, modifier = Modifier.size(14.dp))
            painter != null -> Icon(painter, contentDescription = null, tint = tone.ink, modifier = Modifier.size(14.dp))
        }
        Text(
            text = label,
            style = PlexTextStyles.LabelMediumSemiBold,
            color = tone.ink,
            maxLines = 1,
        )
    }
}

/** A small status dot in the tone colour (lists, the Downloads summary line). */
@Composable
fun KitStatusDot(tone: KitTone, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(8.dp)
            .background(tone.ink, CircleShape),
    )
}
