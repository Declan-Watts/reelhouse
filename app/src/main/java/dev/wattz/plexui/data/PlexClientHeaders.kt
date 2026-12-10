package dev.wattz.plexui.data

import okhttp3.Request
import java.util.Locale

object PlexClientHeaders {
    const val PRODUCT = "Reelhouse"
    const val PLATFORM = "Android"

    fun Request.Builder.addPlexHeaders(
        clientId: String,
        deviceName: String,
        token: String? = null,
    ): Request.Builder {
        header("Accept", "application/json")
        header("X-Plex-Product", PRODUCT)
        header("X-Plex-Client-Identifier", clientId)
        header("X-Plex-Device-Name", deviceName)
        header("X-Plex-Platform", PLATFORM)
        header("X-Plex-Language", Locale.getDefault().language.ifBlank { "en" })
        if (!token.isNullOrBlank()) {
            header("X-Plex-Token", token)
        }
        return this
    }
}
