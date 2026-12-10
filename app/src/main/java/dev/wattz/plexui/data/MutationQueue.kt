package dev.wattz.plexui.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The queue lives with the session services. Scope changes drop writes that have yet to start. */
class MutationQueue internal constructor(
    private val scope: CoroutineScope,
    private val currentSession: suspend () -> CatalogSession,
    private val write: suspend (CatalogSession, LibraryMutation) -> Unit,
    private val onOverlay: (Set<String>) -> Unit = {},
    private val undoWindowMs: Long = 5_000,
) {
    private data class Entry(val session: CatalogSession, val action: LibraryMutation, val epoch: Long)
    private val lock = Any()
    private val commits = Channel<Entry>(Channel.UNLIMITED)
    private var pending: Entry? = null
    private var timer: Job? = null
    private val inFlight = mutableListOf<Entry>()
    private var failed: Pair<Entry, Throwable>? = null
    private var committed: MutationCommit? = null
    private var commitSequence = 0L
    private var epoch = 0L
    private val mutableState = MutableStateFlow(MutationState())
    val state = mutableState.asStateFlow()

    init {
        scope.launch {
            for (entry in commits) {
                val active = try {
                    currentSession()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
                var failure: Throwable? = null
                var written = false
                if (active != null && sameScope(active, entry.session) && synchronized(lock) { entry.epoch == epoch }) {
                    try {
                        write(active, entry.action)
                        written = true
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        failure = error
                    }
                }
                synchronized(lock) {
                    inFlight.remove(entry)
                    if (entry.epoch == epoch) {
                        if (failure != null) failed = entry to failure
                        if (written) {
                            committed = MutationCommit(entry.action, ++commitSequence, entry.session.server.id, entry.epoch)
                        }
                    }
                    publish()
                }
            }
        }
    }

    suspend fun enqueue(action: LibraryMutation) {
        require(action.key.isNotBlank())
        val generation = synchronized(lock) { epoch }
        val session = currentSession()
        synchronized(lock) {
            if (epoch != generation) return
            pending?.let(::commit)
            failed = null
            val entry = Entry(session, action, epoch)
            pending = entry
            timer = scope.launch {
                delay(undoWindowMs)
                synchronized(lock) {
                    if (pending === entry) {
                        commit(entry)
                        publish()
                    }
                }
            }
            publish()
        }
    }

    fun undo(): Boolean = synchronized(lock) {
        if (pending == null) return@synchronized false
        clearPending()
        publish()
        true
    }

    fun cancelWatched(key: String): Boolean = synchronized(lock) {
        val action = pending?.action as? LibraryMutation.Watched
        if (action?.key != key) return@synchronized false
        clearPending()
        publish()
        true
    }

    fun retry(): Boolean = synchronized(lock) {
        val (entry) = failed ?: return@synchronized false
        failed = null
        inFlight.add(entry)
        commits.trySend(entry)
        publish()
        true
    }

    internal fun reset() = synchronized(lock) {
        epoch += 1
        clearPending()
        inFlight.clear()
        failed = null
        committed = null
        publish()
    }

    private fun clearPending() {
        timer?.cancel()
        timer = null
        pending = null
    }

    private fun commit(entry: Entry) {
        clearPending()
        inFlight.add(entry)
        commits.trySend(entry)
    }

    private fun publish() {
        val active = inFlight.map { it.action }
        val current = pending?.action
        onOverlay((active + listOfNotNull(current)).filterIsInstance<LibraryMutation.RemoveWatchlist>()
            .mapTo(mutableSetOf()) { it.key })
        mutableState.value = MutationState(
            pending = current,
            inFlight = active,
            failure = failed?.let { MutationFailure(it.first.action, it.second) },
            committed = committed,
        )
    }
}

internal fun sameScope(left: CatalogSession, right: CatalogSession): Boolean =
    left.authToken == right.authToken && left.server.id == right.server.id

internal fun MutationState.actions(): List<LibraryMutation> = inFlight + listOfNotNull(pending)

internal fun applyMutationOverlay(
    items: List<MediaItem>,
    state: MutationState,
    rowId: String? = null,
): List<MediaItem> {
    val actions = state.actions()
    if (actions.isEmpty()) return items
    val hidden = actions.filterIsInstance<LibraryMutation.RemoveContinueWatching>().mapTo(HashSet()) { it.key }
    val watched = actions.filterIsInstance<LibraryMutation.Watched>().associateBy { it.key }
    return items.mapNotNull { item ->
        val key = item.libraryRatingKey ?: item.ratingKey
        val change = watched[key]
        when {
            rowId == PlexServerApi.ROW_CONTINUE_WATCHING && key in hidden -> null
            // Shows and seasons read their watched state from leaf counts.
            change != null -> item.copy(
                viewOffsetMs = 0,
                viewCount = if (change.watched) 1 else 0,
                viewedLeafCount = item.leafCount?.let { if (change.watched) it else 0 } ?: item.viewedLeafCount,
            )
            else -> item
        }
    }
}
