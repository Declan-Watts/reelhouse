package dev.wattz.plexui.ui.kit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Shared 24x24 icon set matching web/src/ui/kit/Icons.tsx (CONCEPT 1.1).
 * Pure Compose ImageVectors require no res/ edits.
 */
object KitIcons {
    private val White = SolidColor(Color.White)

    private fun strokeIcon(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = White,
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }.build()

    private fun fillIcon(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = White,
                pathFillType = PathFillType.NonZero,
                pathBuilder = block,
            )
        }.build()

    val Play: ImageVector by lazy {
        fillIcon("Play") {
            moveTo(7f, 5f)
            lineTo(19f, 12f)
            lineTo(7f, 19f)
            close()
        }
    }

    val Pause: ImageVector by lazy {
        fillIcon("Pause") {
            moveTo(6f, 5f); horizontalLineTo(10f); verticalLineTo(19f); horizontalLineTo(6f); close()
            moveTo(14f, 5f); horizontalLineTo(18f); verticalLineTo(19f); horizontalLineTo(14f); close()
        }
    }

    val Back10: ImageVector by lazy {
        strokeIcon("Back10") {
            moveTo(11f, 5f)
            lineTo(7f, 8f)
            lineTo(11f, 11f)
            moveTo(8f, 8f)
            horizontalLineTo(14f)
            curveTo(17.3f, 8f, 20f, 10.7f, 20f, 14f)
            curveTo(20f, 17.3f, 17.3f, 20f, 14f, 20f)
            horizontalLineTo(10f)
            curveTo(6.7f, 20f, 4f, 17.3f, 4f, 14f)
        }
    }

    val Forward10: ImageVector by lazy {
        strokeIcon("Forward10") {
            moveTo(13f, 5f)
            lineTo(17f, 8f)
            lineTo(13f, 11f)
            moveTo(16f, 8f)
            horizontalLineTo(10f)
            curveTo(6.7f, 8f, 4f, 10.7f, 4f, 14f)
            curveTo(4f, 17.3f, 6.7f, 20f, 10f, 20f)
            horizontalLineTo(14f)
            curveTo(17.3f, 20f, 20f, 17.3f, 20f, 14f)
        }
    }

    val Chapters: ImageVector by lazy {
        strokeIcon("Chapters") {
            moveTo(4f, 6f); horizontalLineTo(6f)
            moveTo(10f, 6f); horizontalLineTo(20f)
            moveTo(4f, 12f); horizontalLineTo(6f)
            moveTo(10f, 12f); horizontalLineTo(20f)
            moveTo(4f, 18f); horizontalLineTo(6f)
            moveTo(10f, 18f); horizontalLineTo(20f)
        }
    }

    val Episodes: ImageVector by lazy {
        strokeIcon("Episodes") {
            moveTo(3f, 6f); horizontalLineTo(17f); verticalLineTo(15f); horizontalLineTo(3f); close()
            moveTo(7f, 19f); horizontalLineTo(21f); verticalLineTo(10f)
        }
    }

    val AudioSubs: ImageVector by lazy {
        strokeIcon("AudioSubs") {
            moveTo(3f, 6f); horizontalLineTo(21f); verticalLineTo(18f); horizontalLineTo(3f); close()
            moveTo(7f, 13f); horizontalLineTo(11f)
            moveTo(13f, 13f); horizontalLineTo(17f)
            moveTo(7f, 16f); horizontalLineTo(14f)
        }
    }

    val Quality: ImageVector by lazy {
        strokeIcon("Quality") {
            moveTo(4f, 7f); horizontalLineTo(20f)
            moveTo(4f, 12f); horizontalLineTo(20f)
            moveTo(4f, 17f); horizontalLineTo(20f)
            moveTo(9f, 5f); verticalLineTo(9f)
            moveTo(15f, 10f); verticalLineTo(14f)
            moveTo(11f, 15f); verticalLineTo(19f)
        }
    }

    val Info: ImageVector by lazy {
        strokeIcon("Info") {
            moveTo(12f, 2f)
            arcTo(10f, 10f, 0f, true, true, 11.99f, 2f)
            moveTo(12f, 11f); verticalLineTo(16f)
            moveTo(12f, 8f); verticalLineTo(8.01f)
        }
    }

    val StartOver: ImageVector by lazy {
        strokeIcon("StartOver") {
            moveTo(3f, 12f)
            arcTo(9f, 9f, 0f, true, false, 6f, 5.3f)
            moveTo(3f, 4f); verticalLineTo(9f); horizontalLineTo(8f)
        }
    }

    val Next: ImageVector by lazy {
        fillIcon("Next") {
            moveTo(5f, 5f); lineTo(15f, 12f); lineTo(5f, 19f); close()
            moveTo(17f, 5f); horizontalLineTo(19.5f); verticalLineTo(19f); horizontalLineTo(17f); close()
        }
    }

    val Plus: ImageVector by lazy {
        strokeIcon("Plus") {
            moveTo(12f, 5f); verticalLineTo(19f)
            moveTo(5f, 12f); horizontalLineTo(19f)
        }
    }

    val Check: ImageVector by lazy {
        strokeIcon("Check") {
            moveTo(5f, 13f); lineTo(9.5f, 17.5f); lineTo(19f, 7f)
        }
    }

    val More: ImageVector by lazy {
        fillIcon("More") {
            moveTo(5f, 12f); arcTo(1.75f, 1.75f, 0f, true, true, 8.5f, 12f); arcTo(1.75f, 1.75f, 0f, true, true, 5f, 12f)
            moveTo(10.25f, 12f); arcTo(1.75f, 1.75f, 0f, true, true, 13.75f, 12f); arcTo(1.75f, 1.75f, 0f, true, true, 10.25f, 12f)
            moveTo(15.5f, 12f); arcTo(1.75f, 1.75f, 0f, true, true, 19f, 12f); arcTo(1.75f, 1.75f, 0f, true, true, 15.5f, 12f)
        }
    }

    val Cloud: ImageVector by lazy {
        strokeIcon("Cloud") {
            moveTo(6.5f, 18f)
            horizontalLineTo(18f)
            arcTo(4f, 4f, 0f, false, false, 18.6f, 10.05f)
            arcTo(5.5f, 5.5f, 0f, false, false, 7.8f, 8.6f)
            arcTo(4.5f, 4.5f, 0f, false, false, 6.5f, 18f)
            close()
        }
    }

    val Tomato: ImageVector by lazy {
        fillIcon("Tomato") {
            moveTo(12f, 6.5f)
            curveTo(7.5f, 6.5f, 4f, 9.6f, 4f, 13.8f)
            curveTo(4f, 18.2f, 7.4f, 21f, 12f, 21f)
            curveTo(16.6f, 21f, 20f, 18.2f, 20f, 13.8f)
            curveTo(20f, 9.6f, 16.5f, 6.5f, 12f, 6.5f)
            close()
            moveTo(11f, 3f); horizontalLineTo(13f); verticalLineTo(7f); horizontalLineTo(11f); close()
        }
    }

    val Popcorn: ImageVector by lazy {
        strokeIcon("Popcorn") {
            moveTo(6f, 10f); lineTo(7.5f, 20f); horizontalLineTo(16.5f); lineTo(18f, 10f); close()
            moveTo(7f, 10f)
            curveTo(6.5f, 7.5f, 8.5f, 6f, 10f, 7f)
            curveTo(10.8f, 5f, 13.2f, 5f, 14f, 7f)
            curveTo(15.5f, 6f, 17.5f, 7.5f, 17f, 10f)
        }
    }

    val Star: ImageVector by lazy {
        fillIcon("Star") {
            moveTo(12f, 2.8f)
            lineTo(14.9f, 8.7f)
            lineTo(21.4f, 9.6f)
            lineTo(16.7f, 14.2f)
            lineTo(17.8f, 20.6f)
            lineTo(12f, 17.6f)
            lineTo(6.2f, 20.6f)
            lineTo(7.3f, 14.2f)
            lineTo(2.6f, 9.6f)
            lineTo(9.1f, 8.7f)
            close()
        }
    }

    val Close: ImageVector by lazy {
        strokeIcon("Close") {
            moveTo(6f, 6f); lineTo(18f, 18f)
            moveTo(18f, 6f); lineTo(6f, 18f)
        }
    }

    val ChevronLeft: ImageVector by lazy {
        strokeIcon("ChevronLeft") {
            moveTo(15f, 5f); lineTo(8f, 12f); lineTo(15f, 19f)
        }
    }

    val ChevronRight: ImageVector by lazy {
        strokeIcon("ChevronRight") {
            moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f)
        }
    }

    val ChevronDown: ImageVector by lazy {
        strokeIcon("ChevronDown") {
            moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f)
        }
    }

    val ChevronUp: ImageVector by lazy {
        strokeIcon("ChevronUp") {
            moveTo(6f, 15f); lineTo(12f, 9f); lineTo(18f, 15f)
        }
    }

    val Search: ImageVector by lazy {
        strokeIcon("Search") {
            moveTo(11f, 4f)
            arcTo(7f, 7f, 0f, true, true, 10.99f, 4f)
            moveTo(16.2f, 16.2f); lineTo(20.5f, 20.5f)
        }
    }

    val Volume: ImageVector by lazy {
        strokeIcon("Volume") {
            moveTo(4f, 9f); horizontalLineTo(8f); lineTo(13f, 5f); verticalLineTo(19f); lineTo(8f, 15f); horizontalLineTo(4f); close()
            moveTo(16.5f, 8.5f); curveTo(18f, 10f, 18f, 14f, 16.5f, 15.5f)
            moveTo(19f, 6f); curveTo(21.5f, 9f, 21.5f, 15f, 19f, 18f)
        }
    }

    val VolumeMuted: ImageVector by lazy {
        strokeIcon("VolumeMuted") {
            moveTo(4f, 9f); horizontalLineTo(8f); lineTo(13f, 5f); verticalLineTo(19f); lineTo(8f, 15f); horizontalLineTo(4f); close()
            moveTo(16.5f, 9.5f); lineTo(21f, 14f)
            moveTo(21f, 9.5f); lineTo(16.5f, 14f)
        }
    }

    val Fullscreen: ImageVector by lazy {
        strokeIcon("Fullscreen") {
            moveTo(4f, 9f); verticalLineTo(4f); horizontalLineTo(9f)
            moveTo(15f, 4f); horizontalLineTo(20f); verticalLineTo(9f)
            moveTo(20f, 15f); verticalLineTo(20f); horizontalLineTo(15f)
            moveTo(9f, 20f); horizontalLineTo(4f); verticalLineTo(15f)
        }
    }

    val Home: ImageVector by lazy {
        strokeIcon("Home") {
            moveTo(3f, 11f); lineTo(12f, 4f); lineTo(21f, 11f)
            moveTo(6f, 10f); verticalLineTo(20f); horizontalLineTo(18f); verticalLineTo(10f)
        }
    }

    val Browse: ImageVector by lazy {
        strokeIcon("Browse") {
            moveTo(4f, 4f); horizontalLineTo(10f); verticalLineTo(10f); horizontalLineTo(4f); close()
            moveTo(14f, 4f); horizontalLineTo(20f); verticalLineTo(10f); horizontalLineTo(14f); close()
            moveTo(4f, 14f); horizontalLineTo(10f); verticalLineTo(20f); horizontalLineTo(4f); close()
            moveTo(14f, 14f); horizontalLineTo(20f); verticalLineTo(20f); horizontalLineTo(14f); close()
        }
    }

    val Watchlist: ImageVector by lazy {
        strokeIcon("Watchlist") {
            moveTo(6f, 4f); horizontalLineTo(18f); verticalLineTo(20f); lineTo(12f, 16f); lineTo(6f, 20f); close()
        }
    }

    /** Neutral person, shown in the account pill until the account name loads. */
    val Account: ImageVector by lazy {
        strokeIcon("Account") {
            moveTo(15.5f, 8.5f)
            arcTo(3.5f, 3.5f, 0f, true, true, 8.5f, 8.5f)
            arcTo(3.5f, 3.5f, 0f, true, true, 15.5f, 8.5f)
            moveTo(5.5f, 19.5f)
            arcTo(6.5f, 6.5f, 0f, false, true, 18.5f, 19.5f)
        }
    }
}
