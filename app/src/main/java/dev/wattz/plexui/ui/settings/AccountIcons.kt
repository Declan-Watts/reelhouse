package dev.wattz.plexui.ui.settings

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Stroke icons drawn from the A2/A3 mockup symbols (24 x 24 viewport, 1.9 stroke). */
internal object AccountIcons {
    private fun stroke(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }.build()

    val Server: ImageVector by lazy {
        stroke("Server") {
            moveTo(5.5f, 4.5f); horizontalLineTo(18.5f); arcTo(1.5f, 1.5f, 0f, false, true, 20f, 6f)
            verticalLineTo(9f); arcTo(1.5f, 1.5f, 0f, false, true, 18.5f, 10.5f); horizontalLineTo(5.5f)
            arcTo(1.5f, 1.5f, 0f, false, true, 4f, 9f); verticalLineTo(6f); arcTo(1.5f, 1.5f, 0f, false, true, 5.5f, 4.5f); close()
            moveTo(5.5f, 13.5f); horizontalLineTo(18.5f); arcTo(1.5f, 1.5f, 0f, false, true, 20f, 15f)
            verticalLineTo(18f); arcTo(1.5f, 1.5f, 0f, false, true, 18.5f, 19.5f); horizontalLineTo(5.5f)
            arcTo(1.5f, 1.5f, 0f, false, true, 4f, 18f); verticalLineTo(15f); arcTo(1.5f, 1.5f, 0f, false, true, 5.5f, 13.5f); close()
            moveTo(7.5f, 7.5f); horizontalLineTo(7.6f)
            moveTo(7.5f, 16.5f); horizontalLineTo(7.6f)
        }
    }

    val Gear: ImageVector by lazy {
        stroke("Gear") {
            moveTo(15f, 12f); arcTo(3f, 3f, 0f, true, true, 9f, 12f); arcTo(3f, 3f, 0f, true, true, 15f, 12f); close()
            moveTo(12f, 3.5f); verticalLineTo(6f); moveTo(12f, 18f); verticalLineTo(20.5f)
            moveTo(3.5f, 12f); horizontalLineTo(6f); moveTo(18f, 12f); horizontalLineTo(20.5f)
            moveTo(6f, 6f); lineTo(7.8f, 7.8f); moveTo(16.2f, 16.2f); lineTo(18f, 18f)
            moveTo(6f, 18f); lineTo(7.8f, 16.2f); moveTo(16.2f, 7.8f); lineTo(18f, 6f)
        }
    }

    val SignOut: ImageVector by lazy {
        stroke("SignOutA2") {
            moveTo(14f, 5f); horizontalLineTo(19f); verticalLineTo(19f); horizontalLineTo(14f)
            moveTo(10f, 8f); lineTo(6f, 12f); lineTo(10f, 16f); moveTo(6f, 12f); horizontalLineTo(16f)
        }
    }

    val Warn: ImageVector by lazy {
        stroke("Warn") {
            moveTo(12f, 4f); lineTo(21f, 20f); horizontalLineTo(3f); close()
            moveTo(12f, 10f); verticalLineTo(14.5f); moveTo(12f, 17f); verticalLineTo(17.1f)
        }
    }

    val Refresh: ImageVector by lazy {
        stroke("Refresh") {
            moveTo(19f, 12f); arcTo(7f, 7f, 0f, true, true, 16.9f, 7f)
            moveTo(19f, 4.5f); verticalLineTo(8f); horizontalLineTo(15.5f)
        }
    }

    val Download: ImageVector by lazy {
        stroke("Download") {
            moveTo(12f, 4f); verticalLineTo(15f); moveTo(7f, 10.5f); lineTo(12f, 15.5f); lineTo(17f, 10.5f)
            moveTo(5f, 20f); horizontalLineTo(19f)
        }
    }
}
