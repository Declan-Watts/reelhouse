# Plex Discover and library endpoints

Checked live on 2026-11-30 with the test account. All calls send the usual `X-Plex-*` headers
and `Accept: application/json`. Discover calls use the **plex.tv account token**; server calls
use the **server access token**.

## Discover (whole catalogue, not just the library)

| Purpose | Call |
| --- | --- |
| Search all titles | `GET https://discover.provider.plex.tv/library/search?query=<q>&limit=20&searchTypes=movies,tv&searchProviders=discover&includeMetadata=1` → `MediaContainer.SearchResults[].SearchResult[].Metadata` |
| Discover home hubs | `GET https://discover.provider.plex.tv/hubs/sections/home` → hub list with `key` (for example `/hubs/sections/home/trending-plex`, `top_watchlisted`, `coming-soon`, `genres`). Items come from `GET https://discover.provider.plex.tv<key>` |
| Related titles | `GET https://metadata.provider.plex.tv/library/metadata/<id>/related` |
| Watchlist | `GET https://discover.provider.plex.tv/library/sections/watchlist/all` |
| Add to watchlist | `PUT https://discover.provider.plex.tv/actions/addToWatchlist?ratingKey=<id>` |
| Remove from watchlist | `PUT https://discover.provider.plex.tv/actions/removeFromWatchlist?ratingKey=<id>` |
| Per-user state | `GET https://discover.provider.plex.tv/library/metadata/<id>/userState` |

A Discover `ratingKey` is the tail of the Plex GUID: `plex://movie/5eb8f22237ccbe0041723253`
has ratingKey `5eb8f22237ccbe0041723253`. Discover `thumb` and `art` are absolute image URLs.

## Library (the user's server)

| Purpose | Call |
| --- | --- |
| Libraries | `GET /library/sections` (types `movie`, `show`, `artist`) |
| Search the library | `GET /hubs/search?query=<q>&limit=10` → hubs by type |
| Is this title in the library? | `GET /library/all?guid=<url-encoded plex guid>` |
| Genres in a library | `GET /library/sections/<id>/genre` |
| Browse a library | `GET /library/sections/<id>/all?genre=<genreId>&sort=addedAt:desc` |
| Server home hubs | `GET /hubs/promoted` |

Library items carry the same `plex://` GUIDs as Discover, so matching a Discover title against the
library is a GUID lookup.

## Requests

The app "requests" a missing title by adding it to the user's Plex watchlist. Downloading is done
on the server side by whatever watches Plex watchlists (Overseerr/Jellyseerr auto-request, or the
Radarr/Sonarr Plex watchlist import lists).
