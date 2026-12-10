package dev.wattz.plexui.ui.player

/** Player strings for the P12 HUD (round 2). Shared wording with web ui/player/playerCopy.ts. */
internal object PlayerCopy {
    const val AUDIO_SUBTITLES = "Audio and subtitles"
    const val CHAPTERS = "Chapters"
    const val EPISODES = "Episodes"
    const val QUALITY = "Quality"
    const val INFO = "Info"
    const val MORE = "More"
    const val START_OVER = "Start over"
    const val NEXT_EPISODE = "Next episode"
    const val BACK_10 = "Back 10 seconds"
    const val FORWARD_10 = "Forward 10 seconds"
    const val PLAY = "Play"
    const val PAUSE = "Pause"
    const val SKIP_INTRO = "Skip intro"
    const val SKIP_CREDITS = "Skip credits"
    const val UP_NEXT = "Up next"
    const val PLAY_NEXT = "Play next"
    const val WATCH_CREDITS = "Watch credits"
    const val BACK_TO_SHOW = "Back to show"
    const val STILL_WATCHING = "Still watching?"
    const val KEEP_WATCHING = "Keep watching"
    const val CHOOSE_NEXT = "Choose what happens next."
    const val AUTOPLAY_OFF = "Autoplay is off. Choose what happens next."
    const val NO_EPISODES = "No playable episodes"
    const val EPISODES_FAILED = "Couldn't get episodes. Retry"
    const val SHUFFLE = "Shuffle episodes"
    const val FIND_SUBTITLES = "Find subtitles online"

    fun holding(direction: Int, multiplier: Int) = "Holding ${if (direction < 0) "Left" else "Right"} · ${multiplier}x"
    fun playFrom(time: String) = "play from $time"
    fun returnTo(time: String) = "return to $time"
    fun upNextLine(code: String?) = listOfNotNull(UP_NEXT, code).joinToString(" · ")
    fun stillWatchingBody(episodes: Int, show: String?) =
        if (show.isNullOrBlank()) "You've watched $episodes episodes in a row."
        else "You've watched $episodes episodes of $show in a row."
}
