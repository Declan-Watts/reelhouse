package dev.wattz.plexui.ui.kit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import dev.wattz.plexui.data.CatalogRepository
import dev.wattz.plexui.data.LibraryMutation
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.Membership
import dev.wattz.plexui.data.WatchState
import dev.wattz.plexui.data.catalogResult
import dev.wattz.plexui.ui.PlayRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Quick actions for one title, shared by every Hold OK / Menu sheet (R5-HOLD). */
enum class TitleAction(val id: String, val label: String) {
    Play("play", TitleActionsCopy.PLAY),
    Resume("resume", TitleActionsCopy.RESUME),
    Open("details", TitleActionsCopy.OPEN),
    MarkWatched("watched", TitleActionsCopy.MARK_WATCHED),
    MarkUnwatched("unwatched", TitleActionsCopy.MARK_UNWATCHED),
    RemoveContinueWatching("remove-continue", TitleActionsCopy.REMOVE_CONTINUE),
    AddToWatchlist("watchlist-add", TitleActionsCopy.ADD_WATCHLIST),
    RemoveFromWatchlist("watchlist-remove", TitleActionsCopy.REMOVE_WATCHLIST),
}

/** What running an action does. Pure so the mapping is unit tested. */
@Immutable
sealed interface TitleActionEffect {
    @Immutable
    data class Play(val request: PlayRequest) : TitleActionEffect

    @Immutable
    data object Open : TitleActionEffect

    @Immutable
    data class Mutate(val mutation: LibraryMutation) : TitleActionEffect

    @Immutable
    data object AddToWatchlist : TitleActionEffect
}

private fun MediaItem.isType(vararg types: String) = types.any { type.equals(it, ignoreCase = true) }

/** Library key of a movie or episode that plays on the server. */
internal fun MediaItem.titlePlayKey(): String? = libraryRatingKey?.takeIf { isType("movie", "episode") }

/** Plex marks movies, episodes, seasons and whole shows watched by their library key. */
internal fun MediaItem.titleWatchedKey(): String? = libraryRatingKey?.takeIf { isType("movie", "episode", "show", "season") }

/** Discover key for the watchlist; Plex only saves movies and shows. */
internal fun MediaItem.titleWatchlistKey(): String? = discoverRatingKey?.takeIf { isType("movie", "show") }

/**
 * Actions that apply to [item], in sheet order. [membership] comes from WatchlistStore; Unknown
 * falls back to the item's own flag. [continueWatching] marks Continue Watching / On Deck cards.
 */
internal fun titleActions(
    item: MediaItem,
    membership: Membership,
    continueWatching: Boolean = false,
    canPlay: Boolean = true,
): List<TitleAction> = buildList {
    if (canPlay && item.titlePlayKey() != null) {
        add(if (item.viewOffsetMs > 0) TitleAction.Resume else TitleAction.Play)
    }
    add(TitleAction.Open)
    if (item.titleWatchedKey() != null) {
        add(if (item.watchState is WatchState.Watched) TitleAction.MarkUnwatched else TitleAction.MarkWatched)
    }
    if (continueWatching && item.libraryRatingKey != null) add(TitleAction.RemoveContinueWatching)
    if (item.titleWatchlistKey() != null) {
        val saved = when (membership) {
            Membership.Member -> true
            Membership.NotMember -> false
            Membership.Unknown -> item.onWatchlist
        }
        add(if (saved) TitleAction.RemoveFromWatchlist else TitleAction.AddToWatchlist)
    }
}

internal fun titleActionEffect(action: TitleAction, item: MediaItem): TitleActionEffect? = when (action) {
    TitleAction.Play -> item.titlePlayKey()?.let { TitleActionEffect.Play(PlayRequest(it)) }
    TitleAction.Resume -> item.titlePlayKey()?.let { TitleActionEffect.Play(PlayRequest(it)) }
    TitleAction.Open -> TitleActionEffect.Open
    TitleAction.MarkWatched -> item.titleWatchedKey()?.let { TitleActionEffect.Mutate(LibraryMutation.Watched(it, true)) }
    TitleAction.MarkUnwatched -> item.titleWatchedKey()?.let { TitleActionEffect.Mutate(LibraryMutation.Watched(it, false)) }
    TitleAction.RemoveContinueWatching -> item.libraryRatingKey?.let {
        TitleActionEffect.Mutate(LibraryMutation.RemoveContinueWatching(it))
    }
    TitleAction.AddToWatchlist -> TitleActionEffect.AddToWatchlist.takeIf { item.titleWatchlistKey() != null }
    TitleAction.RemoveFromWatchlist -> item.titleWatchlistKey()?.let { TitleActionEffect.Mutate(LibraryMutation.RemoveWatchlist(item)) }
}

internal fun TitleAction.icon() = when (this) {
    TitleAction.Play, TitleAction.Resume -> KitIcons.Play
    TitleAction.Open -> KitIcons.Info
    TitleAction.MarkWatched, TitleAction.MarkUnwatched -> KitIcons.Check
    TitleAction.AddToWatchlist -> KitIcons.Plus
    TitleAction.RemoveContinueWatching, TitleAction.RemoveFromWatchlist -> KitIcons.Close
}

/**
 * Sheet rows for [actions], with a screen's own [extras] (Start over, ...) after the play and open
 * rows. Built only while a sheet is open.
 */
internal fun titleActionOptions(
    actions: List<TitleAction>,
    onAction: (TitleAction) -> Unit,
    extras: List<OptionItem> = emptyList(),
): List<OptionItem> {
    val rows = actions.map { action ->
        OptionItem(
            id = action.id,
            label = action.label,
            icon = action.icon(),
            destructive = action == TitleAction.RemoveContinueWatching || action == TitleAction.RemoveFromWatchlist,
            onClick = { onAction(action) },
        )
    }
    if (extras.isEmpty()) return rows
    val split = actions.indexOfFirst { it != TitleAction.Play && it != TitleAction.Resume && it != TitleAction.Open }
        .let { if (it < 0) rows.size else it }
    return rows.subList(0, split) + extras + rows.subList(split, rows.size)
}

/**
 * Runs mutations through the shared [CatalogRepository.mutations] queue (optimistic, five second
 * Undo) and watchlist adds through WatchlistStore, with a plain-words toast for each.
 */
@Stable
class TitleActionRunner internal constructor(
    private val catalog: CatalogRepository,
    private val scope: CoroutineScope,
    val toast: ToastController,
) {
    internal var onUndo: ((LibraryMutation) -> Unit)? = null
    internal var onEnqueueFailed: ((LibraryMutation) -> Unit)? = null
    private val started = HashSet<LibraryMutation>()
    private var undoToast: Pair<Long, LibraryMutation>? = null

    fun mutate(mutation: LibraryMutation, action: TitleAction) {
        scope.launch {
            try {
                catalog.mutations.enqueue(mutation)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                onEnqueueFailed?.invoke(mutation)
                toast.show(TitleActionsCopy.failed(action), assertive = true)
                return@launch
            }
            started += mutation
            val id = toast.show(
                text = TitleActionsCopy.done(action),
                actionLabel = Vocabulary.UNDO,
                onAction = { if (catalog.mutations.undo()) onUndo?.invoke(mutation) },
                takeFocus = true,
            )
            undoToast = id to mutation
        }
    }

    fun addToWatchlist(item: MediaItem) {
        scope.launch {
            catalogResult { catalog.addToWatchlist(item) }
                .onSuccess { toast.show(TitleActionsCopy.ADDED_WATCHLIST) }
                .onFailure { toast.show(TitleActionsCopy.failed(TitleAction.AddToWatchlist), assertive = true) }
        }
    }

    /** Undo ends once the write commits; a failed write offers Retry. */
    internal suspend fun watch() {
        catalog.mutations.state.map { it.pending to it.failure }.distinctUntilChanged().collect { (pending, failure) ->
            undoToast?.let { (id, mutation) ->
                if (pending != mutation) {
                    toast.dismiss(id)
                    undoToast = null
                }
            }
            val failed = failure?.action ?: return@collect
            if (started.remove(failed)) {
                toast.show(
                    text = TitleActionsCopy.failed(failed),
                    actionLabel = Vocabulary.RETRY,
                    onAction = { if (catalog.mutations.retry()) started += failed },
                    assertive = true,
                    takeFocus = true,
                )
            }
        }
    }
}

@Composable
fun rememberTitleActionRunner(
    catalog: CatalogRepository,
    toast: ToastController,
    onUndo: ((LibraryMutation) -> Unit)? = null,
    onEnqueueFailed: ((LibraryMutation) -> Unit)? = null,
): TitleActionRunner {
    val scope = rememberCoroutineScope()
    val runner = remember(catalog, toast, scope) { TitleActionRunner(catalog, scope, toast) }
    runner.onUndo = onUndo
    runner.onEnqueueFailed = onEnqueueFailed
    LaunchedEffect(runner) { runner.watch() }
    return runner
}

/** Live watchlist membership for the open sheet; asks the store once when it is not known yet. */
@Composable
internal fun rememberTitleMembership(catalog: CatalogRepository, item: MediaItem): Membership {
    val key = item.titleWatchlistKey() ?: return Membership.Unknown
    val snapshot by catalog.watchlistStore.state.collectAsState()
    val membership = snapshot.membership(key)
    LaunchedEffect(key) {
        if (membership == Membership.Unknown) catalogResult { catalog.membership(key) }
    }
    return membership
}

@Immutable
data class TitleActionTarget(val item: MediaItem, val continueWatching: Boolean = false)

/**
 * The shared Hold OK sheet. [restoreFocus] puts focus back on the card (or its neighbour) after the
 * sheet closes and after a focused Undo toast leaves. Pass a [runner] built on the screen's own
 * toast when the screen already hosts one; otherwise the sheet hosts its own toast.
 * [beforeAction] lets a screen note a mutation (e.g. a removal) before the sheet closes.
 */
@Composable
fun TitleActionsSheet(
    target: TitleActionTarget?,
    onClose: () -> Unit,
    catalog: CatalogRepository,
    onOpen: (MediaItem) -> Unit,
    onPlay: ((PlayRequest) -> Unit)?,
    restoreFocus: (TitleActionTarget) -> Unit,
    runner: TitleActionRunner? = null,
    subtitle: (MediaItem) -> String? = ::titleActionSubtitle,
    extras: (TitleActionTarget) -> List<OptionItem> = { emptyList() },
    beforeAction: ((TitleActionTarget, TitleAction) -> Unit)? = null,
) {
    val ownToast = runner == null
    val actionRunner = runner ?: rememberTitleActionRunner(catalog, rememberToastController())
    // Plain holder (not state): the toast hands focus back to the last sheet's card.
    val lastTarget = remember { arrayOfNulls<TitleActionTarget>(1) }
    val currentClose by rememberUpdatedState(onClose)
    val currentRestore by rememberUpdatedState(restoreFocus)
    val currentOpen by rememberUpdatedState(onOpen)
    val currentPlay by rememberUpdatedState(onPlay)
    val currentBefore by rememberUpdatedState(beforeAction)

    if (target != null) {
        lastTarget[0] = target
        val membership = rememberTitleMembership(catalog, target.item)
        val canPlay = onPlay != null
        val options = remember(target, membership, canPlay, actionRunner) {
            fun closeAndRestore() {
                currentClose()
                currentRestore(target)
            }
            titleActionOptions(
                actions = titleActions(target.item, membership, target.continueWatching, canPlay),
                extras = extras(target),
                onAction = { action ->
                    currentBefore?.invoke(target, action)
                    when (val effect = titleActionEffect(action, target.item)) {
                        is TitleActionEffect.Play -> {
                            currentClose()
                            currentPlay?.invoke(effect.request)
                        }
                        TitleActionEffect.Open -> {
                            currentClose()
                            currentOpen(target.item)
                        }
                        is TitleActionEffect.Mutate -> {
                            closeAndRestore()
                            actionRunner.mutate(effect.mutation, action)
                        }
                        TitleActionEffect.AddToWatchlist -> {
                            closeAndRestore()
                            actionRunner.addToWatchlist(target.item)
                        }
                        null -> closeAndRestore()
                    }
                },
            )
        }
        OptionsSheet(
            open = true,
            title = target.item.primaryTitle,
            subtitle = subtitle(target.item),
            options = options,
            openedByLongPress = true,
            onDismiss = {
                currentClose()
                currentRestore(target)
            },
        )
    }
    if (ownToast) {
        ToastHost(
            controller = actionRunner.toast,
            onFocusReleased = { lastTarget[0]?.let { currentRestore(it) } },
        )
    }
}

internal fun titleActionSubtitle(item: MediaItem): String? = item.episodeSubtitle ?: item.year?.toString()

/**
 * One focus requester for the card a sheet was opened from, so focus can return to it without a
 * requester per card. The card whose key matches [key] attaches [requester].
 */
@Stable
class HeldCardFocus {
    var key by mutableStateOf<String?>(null)
    val requester = FocusRequester()

    fun restore() {
        runCatching { requester.requestFocus() }
    }
}

@Composable
fun rememberHeldCardFocus(): HeldCardFocus = remember { HeldCardFocus() }
