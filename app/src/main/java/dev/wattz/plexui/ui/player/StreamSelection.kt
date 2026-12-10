package dev.wattz.plexui.ui.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

internal enum class SelectionResult { Committed, RolledBack, Failed }

internal suspend fun switchStreamSelection(
    beforeWrite: suspend () -> Unit,
    write: (suspend () -> Unit)?,
    compensate: suspend () -> Unit,
    prepare: suspend () -> Unit,
    persist: suspend () -> Unit,
    beforeRollback: suspend () -> Unit,
    restore: suspend () -> Unit,
    retainCompensation: (suspend () -> Unit) -> Unit = {},
    deadlineMs: Long = 15_000,
): SelectionResult {
    var applied = false
    var committed = false

    suspend fun undoWrite() {
        if (applied) {
            compensate()
            applied = false
        }
    }

    return try {
        withTimeout(deadlineMs) {
            beforeWrite()
            if (write != null) withContext(NonCancellable) {
                write()
                applied = true
            }
            prepare()
        }
        // The readiness deadline covers the connection, not the local preference write.
        persist()
        committed = true
        SelectionResult.Committed
    } catch (error: Exception) {
        if (error is CancellationException && error !is TimeoutCancellationException) throw error
        try {
            withTimeout(deadlineMs) {
                beforeRollback()
                withContext(NonCancellable) { undoWrite() }
                restore()
            }
            SelectionResult.RolledBack
        } catch (failure: Exception) {
            if (failure is CancellationException && failure !is TimeoutCancellationException) throw failure
            SelectionResult.Failed
        }
    } finally {
        if (!committed && applied) withContext(NonCancellable) {
            runCatching { undoWrite() }.onFailure { retainCompensation { undoWrite() } }
        }
    }
}

internal suspend fun awaitSourceReadiness(ready: Deferred<Unit>): Boolean =
    withTimeoutOrNull(15_000) {
        ready.await()
        true
    } ?: false
