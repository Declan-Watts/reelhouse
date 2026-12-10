package dev.wattz.plexui.ui.picker

import dev.wattz.plexui.data.ConnectionKind
import dev.wattz.plexui.data.PlexServer
import dev.wattz.plexui.data.SelectedServer

enum class ServerProbeStatus {
    NotChecked,
    Checking,
    Available,
    Unreachable,
}

internal enum class ServerStatusTone {
    Current,
    Available,
    Checking,
    Unreachable,
    Neutral,
}

internal data class ServerRowStatusDisplay(
    val text: String,
    val tone: ServerStatusTone,
    val showSpinner: Boolean = false,
)

internal fun formatServerOwnership(server: PlexServer): String {
    if (server.owned) return "Yours"
    val owner = server.sourceTitle?.trim()?.takeIf { it.isNotEmpty() }
    return if (owner != null) "Shared by $owner" else "Shared"
}

private fun normalizeConnectionUri(uri: String): String =
    uri.trim().trimEnd('/').lowercase()

internal fun resolveCurrentConnectionKind(
    selectedServer: SelectedServer?,
    servers: List<PlexServer>,
): ConnectionKind? {
    if (selectedServer == null) return null
    selectedServer.connectionKind?.let { return it }
    val normalizedBase = normalizeConnectionUri(selectedServer.baseUrl)
    if (normalizedBase.isEmpty()) return null
    val matchingServer = servers.firstOrNull { it.id == selectedServer.id } ?: return null
    val matchingConnection = matchingServer.connections.firstOrNull {
        normalizeConnectionUri(it.uri) == normalizedBase
    } ?: return null
    return when {
        matchingConnection.relay -> ConnectionKind.RELAY
        matchingConnection.local -> ConnectionKind.LOCAL
        else -> ConnectionKind.REMOTE
    }
}

internal fun formatCurrentConnectionStatus(kind: ConnectionKind?): String = when (kind) {
    ConnectionKind.LOCAL -> "Current · Local"
    ConnectionKind.REMOTE -> "Current · Remote"
    ConnectionKind.RELAY -> "Current · Relay"
    null -> "Current"
}

internal fun formatServerRowStatus(
    isCurrent: Boolean,
    currentKind: ConnectionKind?,
    probeStatus: ServerProbeStatus,
    isConnecting: Boolean,
    failedConnect: Boolean,
): ServerRowStatusDisplay = when {
    isConnecting -> ServerRowStatusDisplay("Connecting…", ServerStatusTone.Checking, showSpinner = true)
    failedConnect -> ServerRowStatusDisplay("Could not connect · Try again", ServerStatusTone.Unreachable)
    isCurrent -> ServerRowStatusDisplay(formatCurrentConnectionStatus(currentKind), ServerStatusTone.Current)
    probeStatus == ServerProbeStatus.Checking -> ServerRowStatusDisplay("Checking…", ServerStatusTone.Checking)
    probeStatus == ServerProbeStatus.Available -> ServerRowStatusDisplay("Available", ServerStatusTone.Available)
    probeStatus == ServerProbeStatus.Unreachable -> ServerRowStatusDisplay("Could not connect", ServerStatusTone.Unreachable)
    else -> ServerRowStatusDisplay("Not checked", ServerStatusTone.Neutral)
}

internal fun shouldAutoConnect(mode: PickerMode, serverCount: Int): Boolean =
    mode == PickerMode.Onboarding && serverCount == 1

internal fun applyProbeOutcome(
    current: Map<String, ServerProbeStatus>,
    activeGeneration: Long,
    resultGeneration: Long,
    serverId: String,
    status: ServerProbeStatus,
): Map<String, ServerProbeStatus> {
    if (resultGeneration != activeGeneration) return current
    return current + (serverId to status)
}

/** A3 server card: the connection line under the owner, with "Current" as a separate tag. */
internal fun formatServerCardStatus(
    isCurrent: Boolean,
    currentKind: ConnectionKind?,
    probeStatus: ServerProbeStatus,
    isConnecting: Boolean,
    failedConnect: Boolean,
): ServerRowStatusDisplay = when {
    isConnecting -> ServerRowStatusDisplay("Connecting…", ServerStatusTone.Checking, showSpinner = true)
    failedConnect -> ServerRowStatusDisplay("Could not connect", ServerStatusTone.Unreachable)
    isCurrent -> ServerRowStatusDisplay(
        when (currentKind) {
            ConnectionKind.LOCAL -> "Local"
            ConnectionKind.REMOTE -> "Remote"
            ConnectionKind.RELAY -> "Relay"
            null -> "Connected"
        },
        ServerStatusTone.Current,
    )
    probeStatus == ServerProbeStatus.Checking -> ServerRowStatusDisplay("Checking…", ServerStatusTone.Checking)
    probeStatus == ServerProbeStatus.Available -> ServerRowStatusDisplay("Available", ServerStatusTone.Available)
    probeStatus == ServerProbeStatus.Unreachable -> ServerRowStatusDisplay("Could not connect", ServerStatusTone.Unreachable)
    else -> ServerRowStatusDisplay("Not checked", ServerStatusTone.Neutral)
}
