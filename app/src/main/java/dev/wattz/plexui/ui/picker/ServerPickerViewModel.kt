package dev.wattz.plexui.ui.picker

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.wattz.plexui.data.ConnectionKind
import dev.wattz.plexui.data.PlexAuthApi
import dev.wattz.plexui.data.PlexServer
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.ServerDiscovery
import dev.wattz.plexui.data.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

enum class PickerMode { Onboarding, Switch }

@Immutable
data class ServerPickerUiState(
    val isLoading: Boolean = true,
    val connectingServerId: String? = null,
    val connectingServerName: String? = null,
    val servers: List<PlexServer> = emptyList(),
    val probeStatuses: Map<String, ServerProbeStatus> = emptyMap(),
    val failedConnectIds: Set<String> = emptySet(),
    val currentServerId: String? = null,
    val currentConnectionKind: ConnectionKind? = null,
    val noServersFound: Boolean = false,
    val errorMessage: String? = null,
    val serverReady: Boolean = false,
)

class ServerPickerViewModel(
    private val authToken: String,
    private val authApi: PlexAuthApi,
    private val discovery: ServerDiscovery,
    private val sessionStore: SessionStore,
    private val mode: PickerMode = PickerMode.Onboarding,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ServerPickerUiState())
    val uiState: StateFlow<ServerPickerUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var probeJob: Job? = null
    private var generation: Long = 0L
    private var pendingSelection: SelectedServer? = null

    init {
        loadServers()
    }

    fun loadServers() {
        cancelInFlightWork()
        val requestGen = ++generation
        activeJob = viewModelScope.launch {
            val current = runCatching { sessionStore.sessionFlow.first().selectedServer }.getOrNull()
            val currentId = if (mode == PickerMode.Switch) current?.id else null
            val initialKind = if (mode == PickerMode.Switch) current?.connectionKind else null

            _uiState.value = ServerPickerUiState(
                isLoading = true,
                currentServerId = currentId,
                currentConnectionKind = initialKind,
            )

            try {
                val clientId = sessionStore.getOrCreateClientId()
                val servers = authApi.fetchServers(clientId, authToken)
                coroutineContext.ensureActive()
                if (requestGen != generation) return@launch
                val currentKind = if (mode == PickerMode.Switch) {
                    resolveCurrentConnectionKind(current, servers)
                } else {
                    null
                }

                when {
                    servers.isEmpty() -> {
                        _uiState.value = ServerPickerUiState(
                            isLoading = false,
                            currentServerId = currentId,
                            currentConnectionKind = currentKind,
                            noServersFound = true,
                        )
                    }

                    shouldAutoConnect(mode, servers.size) -> {
                        val sole = servers.first()
                        _uiState.value = ServerPickerUiState(
                            isLoading = false,
                            servers = servers,
                            probeStatuses = mapOf(sole.id to ServerProbeStatus.NotChecked),
                            currentServerId = currentId,
                            currentConnectionKind = currentKind,
                            connectingServerId = sole.id,
                            connectingServerName = sole.name,
                        )
                        connectToServer(sole, clientId, requestGen)
                    }

                    else -> {
                        val initialProbes = servers.associate { server ->
                            server.id to if (server.id == currentId) {
                                ServerProbeStatus.Available
                            } else {
                                ServerProbeStatus.NotChecked
                            }
                        }
                        _uiState.value = ServerPickerUiState(
                            isLoading = false,
                            servers = servers,
                            probeStatuses = initialProbes,
                            currentServerId = currentId,
                            currentConnectionKind = currentKind,
                        )
                        startBackgroundProbes(servers, currentId, clientId, requestGen)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (requestGen != generation) return@launch
                _uiState.value = ServerPickerUiState(
                    isLoading = false,
                    currentServerId = currentId,
                    currentConnectionKind = initialKind,
                    errorMessage = "Could not load your Plex servers.",
                )
            }
        }
    }

    private fun startBackgroundProbes(
        servers: List<PlexServer>,
        currentId: String?,
        clientId: String,
        probeGen: Long,
    ) {
        probeJob?.cancel()
        val candidates = servers.filter { it.id != currentId }
        if (candidates.isEmpty()) return

        _uiState.update { state ->
            var updated = state.probeStatuses
            for (server in candidates) {
                updated = applyProbeOutcome(updated, generation, probeGen, server.id, ServerProbeStatus.Checking)
            }
            state.copy(probeStatuses = updated)
        }

        probeJob = viewModelScope.launch {
            for (server in candidates) {
                launch {
                    val reachable = try {
                        discovery.resolveConnection(server, clientId) != null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        false
                    }
                    coroutineContext.ensureActive()
                    val status = if (reachable) ServerProbeStatus.Available else ServerProbeStatus.Unreachable
                    _uiState.update { state ->
                        state.copy(
                            probeStatuses = applyProbeOutcome(
                                current = state.probeStatuses,
                                activeGeneration = generation,
                                resultGeneration = probeGen,
                                serverId = server.id,
                                status = status,
                            ),
                        )
                    }
                }
            }
        }
    }

    fun selectServer(server: PlexServer) {
        if (_uiState.value.connectingServerId != null || _uiState.value.serverReady) return
        cancelInFlightWork()
        val requestGen = ++generation
        activeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    connectingServerId = server.id,
                    connectingServerName = server.name,
                    failedConnectIds = it.failedConnectIds - server.id,
                    errorMessage = null,
                )
            }
            val clientId = sessionStore.getOrCreateClientId()
            connectToServer(server, clientId, requestGen)
        }
    }

    fun cancel(): Boolean {
        if (_uiState.value.serverReady) return false
        generation++
        cancelInFlightWork()
        return true
    }

    suspend fun commitSelection() {
        pendingSelection?.let { sessionStore.saveSelectedServer(it) }
        pendingSelection = null
    }

    private suspend fun connectToServer(
        server: PlexServer,
        clientId: String,
        requestGen: Long,
    ) {
        val selected = try {
            discovery.resolveConnection(server, clientId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        coroutineContext.ensureActive()
        if (requestGen != generation) return

        if (selected != null) {
            if (mode == PickerMode.Switch) {
                pendingSelection = selected
            } else {
                sessionStore.saveSelectedServer(selected)
            }
            _uiState.update {
                it.copy(
                    connectingServerId = null,
                    connectingServerName = null,
                    probeStatuses = it.probeStatuses + (server.id to ServerProbeStatus.Available),
                    errorMessage = null,
                    serverReady = true,
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    connectingServerId = null,
                    connectingServerName = null,
                    probeStatuses = it.probeStatuses + (server.id to ServerProbeStatus.Unreachable),
                    failedConnectIds = it.failedConnectIds + server.id,
                )
            }
        }
    }

    private fun cancelInFlightWork() {
        activeJob?.cancel()
        activeJob = null
        probeJob?.cancel()
        probeJob = null
    }

    override fun onCleared() {
        super.onCleared()
        generation++
        cancelInFlightWork()
    }

    companion object {
        fun factory(
            authToken: String,
            authApi: PlexAuthApi,
            discovery: ServerDiscovery,
            sessionStore: SessionStore,
            mode: PickerMode = PickerMode.Onboarding,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ServerPickerViewModel(authToken, authApi, discovery, sessionStore, mode) as T
            }
        }
    }
}
