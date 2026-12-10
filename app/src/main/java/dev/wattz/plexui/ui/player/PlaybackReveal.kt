package dev.wattz.plexui.ui.player

internal data class PlaybackReveal(
    val revealed: Boolean = false,
    private val playingPositionMs: Long? = null,
) {
    fun onFirstFrame() = PlaybackReveal(revealed = true)

    // Only compare positions sampled during continuous playback of this source.
    fun onPosition(positionMs: Long?): PlaybackReveal = when {
        revealed -> this
        positionMs != null && playingPositionMs != null && positionMs > playingPositionMs -> onFirstFrame()
        else -> copy(playingPositionMs = positionMs)
    }
}
