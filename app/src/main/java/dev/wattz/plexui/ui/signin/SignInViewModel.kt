package dev.wattz.plexui.ui.signin

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.wattz.plexui.data.PlexAuthApi
import dev.wattz.plexui.data.PlexPinResponse
import dev.wattz.plexui.data.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Immutable
data class SignInUiState(
    val code: String? = null,
    val deadlineMs: Long? = null,
    val remainingMs: Long = 0L,
    val isRequestingCode: Boolean = true,
    val isOffline: Boolean = false,
    val errorMessage: String? = null,
    val signedIn: Boolean = false,
    val rolloverAnnouncementId: Int = 0,
) {
    val countdownText: String?
        get() = if (code != null && deadlineMs != null && !isRequestingCode && errorMessage == null) {
            formatPinCountdown(remainingMs)
        } else {
            null
        }
}

class SignInViewModel(
    private val authApi: PlexAuthApi,
    private val sessionStore: SessionStore,
    initialOnlineState: StateFlow<Boolean>? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pollIntervalMs: Long = POLL_INTERVAL_MS,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SignInUiState())
    val uiState: StateFlow<SignInUiState> = _uiState.asStateFlow()

    private val onlineFlow = MutableStateFlow(initialOnlineState?.value ?: true)
    private var onlineCollectorJob: Job? = null
    private var pollJob: Job? = null

    init {
        initialOnlineState?.let(::attachOnlineState)
        startPinFlow()
    }

    fun attachOnlineState(externalOnline: StateFlow<Boolean>) {
        if (onlineCollectorJob?.isActive == true) return
        onlineFlow.value = externalOnline.value
        onlineCollectorJob = viewModelScope.launch {
            externalOnline.collect { online ->
                onlineFlow.value = online
                _uiState.update { it.copy(isOffline = !online) }
            }
        }
    }

    fun retry() {
        startPinFlow()
    }

    private fun startPinFlow() {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            _uiState.update {
                SignInUiState(
                    isRequestingCode = true,
                    isOffline = !onlineFlow.value,
                )
            }
            val clientId = sessionStore.getOrCreateClientId()

            var currentPin = requestPinWhenOnline(clientId, announceRollover = false) ?: return@launch
            var deadlineMs = _uiState.value.deadlineMs ?: computePinDeadlineMs(currentPin, clock())
            var consecutivePollErrors = 0
            var inFlightPoll: Deferred<Result<PlexPinResponse?>>? = null

            while (isActive) {
                if (!onlineFlow.value) {
                    _uiState.update { it.copy(isOffline = true) }
                    onlineFlow.first { it }
                    _uiState.update { it.copy(isOffline = false) }
                    consecutivePollErrors = 0
                    // On reconnect, roll over immediately if expired while offline, else resume polling.
                    if (clock() >= deadlineMs) {
                        currentPin = requestPinWhenOnline(clientId, announceRollover = true) ?: return@launch
                        deadlineMs = _uiState.value.deadlineMs ?: computePinDeadlineMs(currentPin, clock())
                        continue
                    }
                }

                val now = clock()
                if (now >= deadlineMs) {
                    // At the deadline, await any in-flight poll first; if it signed in, continue.
                    val settled = inFlightPoll?.await()
                    inFlightPoll = null
                    val linkedToken = settled?.getOrNull()?.authToken?.takeIf { it.isNotBlank() }
                    if (linkedToken != null) {
                        sessionStore.saveAuthToken(linkedToken)
                        _uiState.update { it.copy(signedIn = true, errorMessage = null) }
                        return@launch
                    }
                    currentPin = requestPinWhenOnline(clientId, announceRollover = true) ?: return@launch
                    deadlineMs = _uiState.value.deadlineMs ?: computePinDeadlineMs(currentPin, clock())
                    consecutivePollErrors = 0
                    continue
                }

                val waitMs = pollIntervalMs.coerceAtMost((deadlineMs - now).coerceAtLeast(1L))
                delay(waitMs)

                if (!onlineFlow.value) continue

                val pinId = currentPin.id
                val deferred = async {
                    try {
                        Result.success(authApi.pollPin(clientId, pinId))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Result.failure(e)
                    }
                }
                inFlightPoll = deferred
                val outcome = deferred.await()
                inFlightPoll = null

                if (outcome.isSuccess) {
                    consecutivePollErrors = 0
                    val polled = outcome.getOrNull()
                    val token = polled?.authToken?.takeIf { it.isNotBlank() }
                    if (token != null) {
                        sessionStore.saveAuthToken(token)
                        _uiState.update { it.copy(signedIn = true, errorMessage = null) }
                        return@launch
                    }

                    if (polled == null || clock() >= deadlineMs || (polled.expiresIn != null && polled.expiresIn <= 0L)) {
                        currentPin = requestPinWhenOnline(clientId, announceRollover = true) ?: return@launch
                        deadlineMs = _uiState.value.deadlineMs ?: computePinDeadlineMs(currentPin, clock())
                        continue
                    }

                    currentPin = polled
                } else {
                    if (!onlineFlow.value) continue
                    consecutivePollErrors++
                    if (consecutivePollErrors >= MAX_CONSECUTIVE_POLL_ERRORS) {
                        _uiState.update {
                            it.copy(
                                isRequestingCode = false,
                                errorMessage = "Lost connection to plex.tv while checking your code.",
                            )
                        }
                        return@launch
                    }
                }
            }
        }
    }

    private suspend fun requestPinWhenOnline(
        clientId: String,
        announceRollover: Boolean,
    ): PlexPinResponse? {
        while (true) {
            if (!onlineFlow.value) {
                _uiState.update { it.copy(isOffline = true, isRequestingCode = false, errorMessage = null) }
                onlineFlow.first { it }
                _uiState.update { it.copy(isOffline = false, isRequestingCode = true, errorMessage = null) }
            }
            val result = requestNewPin(clientId, announceRollover)
            if (result != null) return result
            if (!onlineFlow.value) {
                // Connectivity dropped during PIN creation; wait for reconnect and fetch a fresh code.
                _uiState.update { it.copy(isOffline = true, isRequestingCode = false, errorMessage = null) }
                continue
            }
            return null
        }
    }

    private suspend fun requestNewPin(
        clientId: String,
        announceRollover: Boolean,
    ): PlexPinResponse? {
        _uiState.update { it.copy(isRequestingCode = true, errorMessage = null) }
        return try {
            val createdAt = clock()
            val pin = authApi.createPin(clientId)
            val deadlineMs = computePinDeadlineMs(pin, createdAt)
            _uiState.update { current ->
                current.copy(
                    code = pin.code,
                    deadlineMs = deadlineMs,
                    remainingMs = remainingPinMs(deadlineMs, clock()),
                    isRequestingCode = false,
                    isOffline = false,
                    errorMessage = null,
                    rolloverAnnouncementId = if (announceRollover) {
                        current.rolloverAnnouncementId + 1
                    } else {
                        current.rolloverAnnouncementId
                    },
                )
            }
            pin
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (onlineFlow.value) {
                _uiState.update {
                    it.copy(
                        isRequestingCode = false,
                        errorMessage = "Could not reach plex.tv to get a new sign-in code.",
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isRequestingCode = false,
                        isOffline = true,
                        errorMessage = null,
                    )
                }
            }
            null
        }
    }

    override fun onCleared() {
        super.onCleared()
        pollJob?.cancel()
        onlineCollectorJob?.cancel()
    }

    companion object {
        private const val POLL_INTERVAL_MS = 2_000L
        private const val MAX_CONSECUTIVE_POLL_ERRORS = 3

        fun factory(
            authApi: PlexAuthApi,
            sessionStore: SessionStore,
            onlineState: StateFlow<Boolean>? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return SignInViewModel(authApi, sessionStore, onlineState) as T
            }
        }
    }
}
