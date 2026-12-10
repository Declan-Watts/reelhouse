package dev.wattz.plexui.ui.settings

import androidx.compose.runtime.Immutable
import dev.wattz.plexui.data.ConnectionKind
import dev.wattz.plexui.data.PlaybackQuality
import dev.wattz.plexui.data.PlexIdentity
import dev.wattz.plexui.data.PlexServer
import dev.wattz.plexui.data.ReduceMotion
import dev.wattz.plexui.ui.kit.QualityOptionDisplay
import dev.wattz.plexui.ui.kit.QualityOptions
import dev.wattz.plexui.ui.kit.Vocabulary

internal fun formatAccountDisplayName(identity: PlexIdentity?, fallback: String): String =
    identity?.title?.trim()?.takeIf { it.isNotEmpty() }
        ?: identity?.username?.trim()?.takeIf { it.isNotEmpty() }
        ?: fallback

internal fun accountInitial(name: String): String =
    name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "R"

internal fun formatLibraryOwnerLine(server: PlexServer?): String? {
    if (server == null) return null
    if (server.owned) return "Your library"
    val owner = server.sourceTitle?.trim()?.takeIf { it.isNotEmpty() }
    return if (owner != null) "Library of $owner" else "Shared library"
}

internal fun formatConnectionKindLabel(kind: ConnectionKind?): String? = when (kind) {
    ConnectionKind.LOCAL -> "Local"
    ConnectionKind.REMOTE -> "Remote"
    ConnectionKind.RELAY -> "Relay"
    null -> null
}

internal fun playbackQualityToId(quality: PlaybackQuality): String = when (quality) {
    PlaybackQuality.ORIGINAL -> "original"
    PlaybackQuality.P1080 -> "1080p"
    PlaybackQuality.P720 -> "720p"
    PlaybackQuality.P480 -> "480p"
}

internal fun playbackQualityFromId(id: String?): PlaybackQuality = when (id?.trim()?.lowercase()) {
    "1080p" -> PlaybackQuality.P1080
    "720p" -> PlaybackQuality.P720
    "480p" -> PlaybackQuality.P480
    else -> PlaybackQuality.ORIGINAL
}

internal fun qualityDisplayFor(quality: PlaybackQuality): QualityOptionDisplay {
    val id = playbackQualityToId(quality)
    return QualityOptions.firstOrNull { it.id == id } ?: QualityOptions.first()
}

internal fun qualityShortLabel(quality: PlaybackQuality): String {
    val opt = qualityDisplayFor(quality)
    return if (quality == PlaybackQuality.ORIGINAL) {
        Vocabulary.QUALITY_ORIGINAL
    } else {
        "${opt.label} · ${opt.detail}"
    }
}

internal fun reduceMotionToId(mode: ReduceMotion): String = when (mode) {
    ReduceMotion.System -> "system"
    ReduceMotion.On -> "on"
    ReduceMotion.Off -> "off"
}

internal fun reduceMotionFromId(id: String?): ReduceMotion = when (id?.trim()?.lowercase()) {
    "on" -> ReduceMotion.On
    "off" -> ReduceMotion.Off
    else -> ReduceMotion.System
}

internal const val ABOUT_NON_AFFILIATION = "Reelhouse is not affiliated with Plex."
internal const val ABOUT_LIBRARY_SCOPE = "Shows your movie and TV libraries."
internal const val ABOUT_PRIVACY_SUMMARY =
    "Reelhouse connects directly to plex.tv and your Plex servers. It does not collect analytics or share your viewing history with third parties."

internal val TV_LICENCES: List<Pair<String, String>> = listOf(
    "Jetpack Compose & AndroidX" to "Apache License 2.0",
    "AndroidX Media3" to "Apache License 2.0",
    "OkHttp & Kotlin Coroutines" to "Apache License 2.0",
    "Coil" to "Apache License 2.0",
    "ZXing Core" to "Apache License 2.0",
    "Outfit Font" to "SIL Open Font License 1.1",
)

/** A2 help bar: the focused row's title and one plain sentence. */
@Immutable
internal data class SettingsHelp(val title: String, val body: String)

internal object SettingsHelpText {
    val autoplay = SettingsHelp("Autoplay next episode", "Plays the next episode after a 10 s countdown.")
    val sounds = SettingsHelp("Navigation sounds", "Plays subtle clicks as focus moves.")
    val trailers = SettingsHelp("Trailer previews", "Plays muted trailers on Home.")
    val reduceMotion = SettingsHelp(
        "Reduce motion",
        "Removes route transitions, card scale and trailers. System follows the TV setting.",
    )
    val about = SettingsHelp("About and licences", "Version, TMDB attribution, privacy and licences.")
    val signOut = SettingsHelp("Sign out", "You'll need to sign in with Plex again to browse your servers.")
}

internal fun qualityHelp(quality: PlaybackQuality): SettingsHelp {
    val opt = qualityDisplayFor(quality)
    return if (quality == PlaybackQuality.ORIGINAL) {
        SettingsHelp(opt.label, "Plays the file as it is. Lower limits help on slow Wi-Fi. Applies to new streams.")
    } else {
        SettingsHelp("${opt.label} · ${opt.detail}", "The server converts files above this. Applies to new streams.")
    }
}

internal fun reduceMotionLabel(mode: ReduceMotion): String = when (mode) {
    ReduceMotion.System -> "System"
    ReduceMotion.On -> "On"
    ReduceMotion.Off -> "Off"
}

internal fun reduceMotionHelp(mode: ReduceMotion): SettingsHelp = when (mode) {
    ReduceMotion.System -> SettingsHelp("System", "Follows the TV's accessibility setting.")
    ReduceMotion.On -> SettingsHelp("On", "No route transitions, card scale or trailers.")
    ReduceMotion.Off -> SettingsHelp("Off", "Full motion, even if the TV asks for less.")
}

internal fun serverHelp(server: PlexServer?, kind: ConnectionKind?): SettingsHelp {
    val line = listOfNotNull(formatLibraryOwnerLine(server), formatConnectionKindLabel(kind)).joinToString(" · ")
    return SettingsHelp("Server", if (line.isEmpty()) "OK to switch server." else "$line. OK to switch server.")
}
