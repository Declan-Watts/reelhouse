package dev.wattz.plexui.ui.settings

/** Round 2 ACCOUNT copy (sign-in, server pick, account menu, settings, update bar). Web mirror: web/src/ui/settings/accountCopy.ts. */
internal object AccountCopy {
    const val PROMISE = "Watch your Plex library like a streaming app."
    const val PROMISE_SUB = "Your server, rows that know what you watch, and requests that arrive on their own."
    const val CODE_LABEL = "Your sign-in code"
    const val STEP_1 = "Scan, or open plex.tv/link"
    const val STEP_2 = "Enter the code"
    const val STEP_3 = "This screen opens your library"
    const val GETTING_CODE = "Getting a sign-in code…"
    const val WAITING = "Waiting for sign-in"
    const val WAITING_CONNECTION = "Waiting for connection"
    const val NEW_CODE = "Get new code"
    const val TRY_AGAIN = "Try again"
    const val CANT_REACH = "Can't reach Plex"
    const val OFFLINE_BODY = "A sign-in code will appear once you reconnect. Check the TV's internet connection."

    const val CHOOSE_SERVER = "Choose a server"
    const val SWITCH_SERVER = "Switch server"
    const val FINDING_SERVERS = "Finding your servers"
    const val NO_SERVERS = "No servers found"
    const val PICK_SUB = "Your library comes from here. You can switch later from the account menu."
    const val NO_SERVERS_BODY =
        "Make sure your Plex Media Server is running and signed in to this Plex account, or ask a server owner to share a library with you."
    const val NOT_RIGHT_ACCOUNT = "Not the right account?"
    const val CURRENT = "Current"

    const val SETTINGS = "Settings"
    const val SIGN_OUT = "Sign out"
    const val SETTINGS_SUB = "Playback, motion and about"

    const val UPDATE = "Update"
    const val LATER = "Later"
    const val HIDE = "Hide"
    const val RETRY = "Retry"

    fun menuFooter(account: String, server: String) = "$account on $server"
    fun updateReady(version: String) = "Reelhouse $version is ready"
}
