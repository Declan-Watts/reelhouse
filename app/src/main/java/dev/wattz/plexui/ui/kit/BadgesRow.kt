package dev.wattz.plexui.ui.kit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexTextStyles

private val TomatoRipe = Color(0xFFFA320A)
private val TomatoRotten = Color(0xFF5FA53F)
private val PopcornUpright = Color(0xFFF5C518)
private val PopcornSpilled = Color(0xFF8A91A5)
private val ImdbGold = Color(0xFFF5C518)
private val TmdbTeal = Color(0xFF21D07A)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BadgesRow(
    ratings: List<RatingDisplay> = emptyList(),
    contentRating: String? = null,
    mediaBadges: List<String> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val cleanAge = contentRating?.trim()?.takeIf { it.isNotEmpty() }
    if (ratings.isEmpty() && cleanAge == null && mediaBadges.isEmpty()) return

    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ratings.forEach { rating ->
            RatingChip(rating)
        }
        if (cleanAge != null) {
            BadgePill(text = cleanAge, soft = false)
        }
        mediaBadges.forEach { label ->
            BadgePill(text = label, soft = true)
        }
    }
}

@Composable
fun RatingChip(rating: RatingDisplay, modifier: Modifier = Modifier) {
    val (icon, tint) = when (rating.kind) {
        RatingBadgeKind.CriticRipe -> KitIcons.Tomato to TomatoRipe
        RatingBadgeKind.CriticRotten -> KitIcons.Tomato to TomatoRotten
        RatingBadgeKind.AudienceUpright -> KitIcons.Popcorn to PopcornUpright
        RatingBadgeKind.AudienceSpilled -> KitIcons.Popcorn to PopcornSpilled
        RatingBadgeKind.Imdb -> KitIcons.Star to ImdbGold
        RatingBadgeKind.Tmdb -> KitIcons.Star to TmdbTeal
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = rating.valueText,
            style = PlexTextStyles.LabelMediumSemiBold,
            color = PlexColors.TextPrimary,
        )
        rating.sourceLabel?.let { src ->
            Text(
                text = src,
                style = MaterialTheme.typography.labelSmall,
                color = PlexColors.TextMutedAA,
            )
        }
    }
}

/** Quality and content-rating tags ("4K", "PG-13"): the one badge style, outlined when [soft] is false. */
@Composable
fun BadgePill(
    text: String,
    soft: Boolean = true,
    modifier: Modifier = Modifier,
) {
    KitBadge(label = text, modifier = modifier, outlined = !soft)
}
