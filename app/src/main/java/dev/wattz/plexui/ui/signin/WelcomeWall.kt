package dev.wattz.plexui.ui.signin

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import dev.wattz.plexui.R
import dev.wattz.plexui.ui.theme.OutfitFontFamily
import dev.wattz.plexui.ui.theme.PlexColors

/** Muted poster tones for the still wall (same six tones as web .signin-wall-tile). */
private val WallTones = arrayOf(
    Color(0xFF2A2F3D),
    Color(0xFF3A2C2A),
    Color(0xFF233038),
    Color(0xFF332A3A),
    Color(0xFF2E3328),
    Color(0xFF3A3326),
)

private val WallScrimLeft = PlexColors.Background.copy(alpha = 0.96f)
private val WallScrimMid = PlexColors.Background.copy(alpha = 0.82f)
private val WallScrimRight = PlexColors.Background.copy(alpha = 0.55f)

/**
 * A3 wall: one still layer of poster-shaped tiles behind the promise, cached via drawWithCache so
 * brush and tile geometry allocate zero objects across frames.
 */
@Composable
internal fun WelcomeWall(dim: Float = 1f, content: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .drawWithCache {
                val tileW = 120.dp.toPx()
                val tileH = 180.dp.toPx()
                val gap = 14.dp.toPx()
                val tileSize = Size(tileW, tileH)
                val radius = CornerRadius(10.dp.toPx())
                val tileAlpha = 0.55f * dim
                val cols = (size.width / (tileW + gap)).toInt() + 2
                val rows = (size.height / (tileH + gap)).toInt() + 2
                val total = cols * rows
                val xs = FloatArray(total)
                val ys = FloatArray(total)
                val toneIdx = IntArray(total)
                var i = 0
                for (c in 0 until cols) {
                    val x = c * (tileW + gap) - gap
                    val stagger = if (c % 2 == 0) 0f else -tileH / 2f
                    for (r in 0 until rows) {
                        xs[i] = x
                        ys[i] = r * (tileH + gap) + stagger - gap
                        toneIdx[i] = (c * 5 + r * 3) % WallTones.size
                        i++
                    }
                }
                val scrimBrush = Brush.horizontalGradient(
                    0f to WallScrimLeft,
                    0.55f to WallScrimMid,
                    1f to WallScrimRight,
                )
                onDrawBehind {
                    drawRect(PlexColors.Background)
                    for (idx in 0 until total) {
                        drawRoundRect(
                            color = WallTones[toneIdx[idx]],
                            topLeft = Offset(xs[idx], ys[idx]),
                            size = tileSize,
                            cornerRadius = radius,
                            alpha = tileAlpha,
                        )
                    }
                    // Pre-darkened toward the reading side so the promise and code stay AA.
                    drawRect(scrimBrush)
                }
            },
        content = content,
    )
}

@Composable
internal fun Wordmark(fontSize: TextUnit = 24.sp) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Image(
            painter = painterResource(id = R.drawable.ic_brand_mark),
            contentDescription = null,
            modifier = Modifier.size(28.dp),
        )
        Text(
            text = "Reelhouse",
            fontFamily = OutfitFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = fontSize,
            color = PlexColors.TextPrimary,
        )
    }
}
