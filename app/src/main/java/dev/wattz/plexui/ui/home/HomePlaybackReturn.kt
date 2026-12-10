package dev.wattz.plexui.ui.home

internal data class HomePlaybackStop(
    val serverId: String,
    val ratingKey: String,
    val positionMs: Long,
    val durationMs: Long,
    val awaitStopped: suspend () -> Unit,
)

private var lastStop: HomePlaybackStop? = null

internal fun noteHomePlaybackStopped(stop: HomePlaybackStop) {
    lastStop = stop
}

internal fun takeHomePlaybackStop(serverId: String): HomePlaybackStop? {
    val stop = lastStop?.takeIf { it.serverId == serverId }
    if (stop != null) lastStop = null
    return stop
}
