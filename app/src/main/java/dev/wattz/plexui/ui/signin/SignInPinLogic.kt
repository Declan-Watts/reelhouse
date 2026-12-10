package dev.wattz.plexui.ui.signin

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import dev.wattz.plexui.data.PlexPinResponse
import java.time.Instant
import java.util.Locale

internal const val PLEX_LINK_SHORT_URL = "plex.tv/link"

// D2 probe verified that plex.tv/link?code= prefill is unverified (403 on redirect target),
// so per CONCEPT 4.1 the QR encodes the plain link while the code stays readable beside it.
internal const val PLEX_LINK_QR_URL = "https://plex.tv/link"

internal const val DEFAULT_PIN_LIFETIME_MS = 5 * 60 * 1_000L

/**
 * Computes an absolute epoch-ms deadline from [PlexPinResponse.expiresAt] when valid,
 * otherwise falls back to [createdAtMs] + [PlexPinResponse.expiresIn] seconds.
 */
internal fun computePinDeadlineMs(
    pin: PlexPinResponse,
    createdAtMs: Long,
): Long {
    val parsedExpiresAt = pin.expiresAt
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { raw -> runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull() }
    if (parsedExpiresAt != null) {
        return parsedExpiresAt
    }
    val expiresInSec = pin.expiresIn
    if (expiresInSec != null && expiresInSec > 0L) {
        return createdAtMs + expiresInSec * 1_000L
    }
    return createdAtMs + DEFAULT_PIN_LIFETIME_MS
}

internal fun remainingPinMs(deadlineMs: Long, nowMs: Long): Long =
    (deadlineMs - nowMs).coerceAtLeast(0L)

internal fun formatPinCountdown(remainingMs: Long): String {
    val totalSeconds = ((remainingMs.coerceAtLeast(0L) + 999L) / 1_000L).toInt()
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.US, "Code refreshes in %d:%02d", minutes, seconds)
}

internal fun generateQrMatrix(content: String, sizePx: Int): BitMatrix {
    val hints = mapOf(
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        EncodeHintType.MARGIN to 2,
        EncodeHintType.CHARACTER_SET to "UTF-8",
    )
    return QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
}

internal fun renderNativeQrImageBitmap(
    content: String,
    darkColor: Int = AndroidColor.rgb(15, 17, 23),
    lightColor: Int = AndroidColor.WHITE,
): ImageBitmap? = renderQrImageBitmap(
    content = content,
    // 1 px requests ZXing's native module grid (~29x29), which renders razor-sharp with FilterQuality.None.
    sizePx = 1,
    darkColor = darkColor,
    lightColor = lightColor,
)

internal fun renderQrImageBitmap(
    content: String,
    sizePx: Int = 440,
    darkColor: Int = AndroidColor.rgb(15, 17, 23),
    lightColor: Int = AndroidColor.WHITE,
): ImageBitmap? = runCatching {
    val matrix = generateQrMatrix(content, sizePx)
    val width = matrix.width
    val height = matrix.height
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
        val rowOffset = y * width
        for (x in 0 until width) {
            pixels[rowOffset + x] = if (matrix.get(x, y)) darkColor else lightColor
        }
    }
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, width, 0, 0, width, height)
    }.asImageBitmap()
}.getOrNull()
