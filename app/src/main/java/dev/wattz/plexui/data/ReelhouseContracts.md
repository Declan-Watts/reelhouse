# Reelhouse data contracts

Kotlin types are defined in this package. Web types are in `web/src/data/reelhouseContracts.ts`.

| Owner | Calls and data |
| --- | --- |
| `PlexServerApi` | `fetchMetadata(server, clientId, key, includeOnDeck = false, includePlaybackDetails = false)` returns metadata. The playback flag requests markers and chapters. `primeTranscode` (web `fetchTranscodeDecision`) returns an approved `TranscodeDecision`. `previewThumbnailUrl(server, part, offsetMs)` returns null without SD indexes. |
| `PlexAuthApi` | `fetchIdentity(clientId, userToken)` returns `PlexIdentity`. PIN expiry is exposed by `PlexPinResponse`. Server resources expose nullable `sourceTitle`. |
| Metadata | Credits, images, markers, chapters, scores, studio, tagline, counts and `clearLogoPath`. Use the show logo for seasons and episodes. TV exposes `watchState` and `showProgress` on metadata and items. Web uses `metadataWatchState`, `metadataShowProgress`, `itemWatchState` and `itemShowProgress`. |
| `PlexServerApi` | `resolveEntry(server, clientId, anyKey)` returns the LP1 `TitleEntry`. `fetchShowHeader(server, clientId, showKey)` returns `ShowHeader`. `fetchShowEpisodes(server, clientId, showKey)` returns seasons with their episode lists. |
| `CatalogRepository` | `fetchLibraryPage(sectionId, query, offset, limit)`, `fetchFirstCharacters(sectionId, query)`, `fetchCollections(sectionId)`, `fetchCollectionPage(collectionKey, offset, limit)`, `fetchByActor(sectionId, actorId, offset, limit)`, `genreGroups(sectionId)`. Browse cursors are specific to the exact query. Collection children retain provider order. |
| `CatalogRepository` | `searchStaged(query)` emits `StagedSearch` as a Kotlin Flow or web async iterable. `availability(item, refresh = false)` returns `Availability`. `membership(discoverKey)` returns `Membership`. `watchlistStore` exposes a versioned snapshot through Flow or `getState` and `subscribe`. |
| `CatalogRepository` | `mutations` exposes app-scoped `MutationQueue`. Use `enqueue(action)`, `undo()`, `retry()`, `cancelWatched(key)` and the observable `MutationState`. `applyMutationOverlay` applies optimistic changes to media cards. `markEpisodes(episodes, watched, onProgress)` writes each loaded episode directly after the caller confirms. |
| `SessionStore` | TV exposes flows `autoplayNext`, `reduceMotion`, `recentSearches`, and `browseState`. Web uses `getPreferences()` and `subscribePreferences(listener)`. Both expose `setAutoplayNext(enabled)`, `setReduceMotion(enabled)`, `recordRecentSearch(query)`, `clearRecentSearches()`, and `saveBrowseState(state)`. Search and browse state are local to the account and server. |

## Screen integration

- Browse uses a page's `nextOffset` and adds its current poster keys as `seenKeys` on append. The web paging wrappers take `signal` before `seenKeys`. Use the first-character offsets with the identical title-sort query. Collection children have no sort or filter parameters.
- Use `watchlistStore.add(item)` to save. Enqueue `RemoveWatchlist(item)` through `mutations` for an undoable removal. Title and Watchlist can observe the same snapshot. Reload the enriched rows from `catalog.watchlist()` when it changes. Failed or incomplete indexes produce Unknown on unconfirmed misses. Call `availability(item, refresh = true)` for Retry.
- Use the queue's current state with `catalog.applyMutationOverlay(items, rowId)` on fetched rows and state updates. Pass `continue_watching` to hide Remove-from-Continue-Watching selections in that row. Call `mutations.cancelWatched(ratingKey)` at player entry, before loading the playable item. TV dry-run mutation traces use the `ReelhouseWrite` tag. Web request interception can verify the same routes.
- The TV preference enum is `ReduceMotion.System`, `On`, `Off`. Web values are `system`, `on`, `off`. Persisted Browse filters reopen at the top. Same-session position and focus are screen state.

Web read APIs support an abort signal where applicable. Absent ratings and counts remain absent, and a supplied score of zero remains zero.
