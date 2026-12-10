# Reelhouse downloads relay

A small read-only service on the Plex box. It holds the Radarr, Sonarr and Overseerr API keys so the
apps never see them, and serves one merged list of what is requested, downloading, moving to Plex or
ready. Bun + TypeScript, no dependencies.

## API

- `GET /v1/health` (no auth): `{ "ok": true, "version": "0.1.0" }`.
- `GET /v1/downloads`: needs the viewer's Plex token in the `X-Plex-Token` header (never the URL).
  Returns `{ updatedAt, items, warnings }`. Item fields are in `src/types.ts` (`DownloadItem`).
  - `401` token missing, rejected by plex.tv, or cannot see this server.
  - `429` over 30 requests a minute for a token, or 20 failed sign-ins a minute from one address
    (`Retry-After` is set).
  - `503` plex.tv could not be reached to check the token.
  - `warnings` names an upstream that did not answer (for example `"Radarr is not responding"`);
    the other sources still count.

- `POST /v1/crash`: a TV crash report (same `X-Plex-Token` header and limits). JSON body up to
  64 KB: `{ appVersion, versionCode, device: { manufacturer, model }, android, at, thread,
  exception: { class, message }, stack, screen?, fatal }`. Unknown fields are dropped, strings are
  capped (stack 16 KB) and anything that looks like a token is replaced with `[redacted]`.
  - `202` stored. `400` bad JSON or shape. `413` over 64 KB. `429` over 10 reports an hour for a
    token. `503` the crash folder cannot be written (the rest of the relay keeps working).
  - Stored as one JSON line per report in `$CRASH_DIR/crashes.jsonl` (default `/data`, the
    `reelhouse-crashes` volume), with `user` set to the first 12 characters of the token's SHA-256.
    Past 2 MB the file moves to `crashes.1.jsonl` (one old file kept). Read them on the Plex box
    with `docker exec reelhouse-relay tail -n 5 /data/crashes.jsonl`.

### Item states

| state | source |
| --- | --- |
| `requested` | Overseerr request waiting for approval |
| `searching` | Overseerr request approved, nothing in the Radarr/Sonarr queue yet |
| `queued` | queue status `queued`, `delay`, `downloadClientUnavailable` or unknown |
| `downloading` | queue status `downloading` (`warning` adds the message "Download is stalled") |
| `paused` | queue status `paused` |
| `importing` | download finished, being moved to Plex (`importPending`, `importing`, status `completed`) |
| `failed` | download failed, or `importBlocked` ("Could not move to Plex") |
| `ready` | `downloadFolderImported` in the last 24 hours |

Ids are stable: `movie:tmdb:<id>`, `season:tvdb:<id>:<season>`, `episode:tvdb:<id>:<season>:<episode>`
(falling back to tmdb or the Radarr/Sonarr id). A season pack (several queue records with one
download id) is one `season` item. Overseerr requests only become items when Radarr/Sonarr have
nothing for that title; otherwise they lend `requestedBy` and `requestedAt`. Episode and season
`guids` are the show's ids.

### Behaviour

- Tokens are checked with plex.tv (`/api/v2/user`, then `/api/v2/resources` must list
  `PLEX_MACHINE_ID`). Verdicts are cached by the SHA-256 of the token: 10 minutes when allowed,
  1 minute when denied.
- One shared poll for every viewer, at most every 5 s, 4 s timeout per upstream call.
- Output is built from an allow list of fields, so paths, release names, indexers, download clients
  and keys never leave the relay. Failure messages pass only when they are short plain text.
- Logs are method, path, status and time. No headers, no query strings.

## Config

Environment (`/etc/reelhouse-relay/relay.env`, written by `install.sh`): `PLEX_MACHINE_ID`,
`RADARR_URL`, `RADARR_KEY`, `SONARR_URL`, `SONARR_KEY`, `OVERSEERR_URL`, `OVERSEERR_KEY`,
`PORT` (8790). A service without URL and key is skipped. `CRASH_DIR` (`/data`) is set in
`compose.yaml`.

## Install or update (Plex box)

Copy this folder to the machine that runs Plex and the *arr apps, then run the installer there:

```bash
rsync -a --delete --exclude test relay/ <plex-box>:reelhouse-relay/
ssh -t <plex-box> 'sudo ~/reelhouse-relay/install.sh [path-to-plex-setup]'
curl -s http://<plex-box>:8790/v1/health
```

`install.sh` reads the keys from `~/plex-setup/{radarr,sonarr}_config/config.xml` and
`~/plex-setup/overseerr_config/settings.json` (pass another folder as the first argument), reads
the machine id from `http://127.0.0.1:32400/identity`, writes the env file (root, 0600), and runs
`docker compose up -d --build` with host networking. It prints only "found ..." lines, never a key.
Run it again after a key changes.

## Tests

```bash
bun test
```

Fixtures in `test/fixtures` follow the Radarr/Sonarr v3 and Overseerr v1 response shapes, with
paths, indexers and download clients included so the tests prove they are dropped.
