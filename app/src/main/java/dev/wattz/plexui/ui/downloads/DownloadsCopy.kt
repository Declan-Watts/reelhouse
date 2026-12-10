package dev.wattz.plexui.ui.downloads

/** W12 Downloads strings (round 2). Shared state words stay in Vocabulary. */
internal object DownloadsCopy {
    const val DOWNLOAD_FAILED = "Download failed"
    const val LESS_THAN_A_MINUTE = "less than 1 min left"
    const val MOVIE = "Movie"
    const val SUMMARY_DOWNLOADING = "downloading"
    const val SUMMARY_MOVING = "moving"
    const val SUMMARY_READY = "ready"
    const val SUMMARY_FAILED = "failed"
    const val SUMMARY_LOOKING = "looking"
    const val STILL_LOOKING = "Still looking"
    const val STILL_LOOKING_LINE = "Requests the server has not found a copy of yet"
    const val OK_TO_SHOW = "OK to show"
    const val OK_TO_HIDE = "OK to hide"
    const val OPEN_GROUP = "OK to show episodes"
    const val CLOSE_GROUP = "OK to hide episodes"
    const val TRY_AGAIN = "Try again"
    const val OPEN_TITLE = "Open title"
    const val TRYING_AGAIN = "Trying again"
    const val OPEN_GROUP_CHOICE = "Open"
    const val CLOSE_GROUP_CHOICE = "Hide"
    const val RETRY_STARTED = "Trying again. It can take a few minutes."
    const val RETRY_BUSY = "Already trying. Give it a few minutes."
    const val RETRY_FAILED = "Could not try again right now."

    fun episodes(n: Int) = if (n == 1) "1 episode" else "$n episodes"
    fun seasons(n: Int) = if (n == 1) "1 season" else "$n seasons"
    fun downloads(n: Int) = if (n == 1) "1 download" else "$n downloads"
    fun andMore(n: Int) = "and $n more"
    fun requested(day: String) = "Requested $day"
    fun tryAgainAll(what: String) = "Try again ($what)"
    fun retryStartedMany(n: Int) = "Trying $n again. It can take a few minutes."

    /** Failed header: "23 in 9 titles", or just the count when each title failed once. */
    fun failedCount(count: Int, titles: Int) = if (titles == count) "$count" else "$count in $titles titles"
}
