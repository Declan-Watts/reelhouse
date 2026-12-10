# Reelhouse web

Browser port of the Reelhouse Android TV app (`web/`) with keyboard D-pad navigation, navigation sounds, and Plex data layer.

## Stack

- Vite + React + TypeScript (`strict`, no `any`) managed with `bun`.
- `react-router-dom` for real URL routes (`/`, `/browse`, `/search`, `/watchlist`, `/detail/:key`, `/title/:key`, `/play/:key`, `/signin`, `/servers`).
- `hls.js` for HLS playback against Plex Media Server's universal HLS stream, with direct-play fallback when the browser supports the file container and codecs.
- `vitest` (`bunx vitest run`) covering the ported Kotlin logic and data-layer tests.

## Development & Tests

```bash
cd web
bun install
bun run typecheck
bun run test
bun run build
bun run dev
```

## Running the server

`web/server.ts` is a small Bun static server with SPA fallback to `index.html` that also hosts the
optional `/relay` and `/tmdb` proxies. See [self-hosting.md](self-hosting.md).

## Authentication & Server Connection

- Browser sign-in creates a strong Plex PIN (`POST https://plex.tv/api/v2/pins?strong=true`), saves the pending PIN in `localStorage`, and redirects to `https://app.plex.tv/auth#?clientID=...&code=...&forwardUrl=...`.
- On return, the app polls `GET https://plex.tv/api/v2/pins/:id` until linked and persists the account token and generated client identifier in `localStorage`.
- Server discovery calls `GET https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1`, prefers HTTPS `plex.direct` endpoints when running under HTTPS to avoid mixed content, and orders connections `local -> remote -> relay` (HTTPS before HTTP, IPv4 before IPv6).

## CORS Findings

Tested live from an HTTPS origin in headless Chromium against real Plex infrastructure:

- `https://plex.tv/api/v2/pins`, `https://plex.tv/api/v2/resources`: direct browser requests succeed with `X-Plex-*` headers (no proxy required).
- `https://discover.provider.plex.tv/*` (home hubs, search, watchlist, metadata, `more-from-credits`, watchlist `PUT` actions): direct browser requests succeed with `X-Plex-*` headers (no proxy required).
- `https://*.plex.direct:32400/*` (library sections, hubs, metadata, `/photo/:/transcode`, `/:/timeline`, `/:/scrobble`, `/video/:/transcode/universal/start.m3u8` and HLS segments): direct browser requests succeed over HTTPS (no proxy required).
- `https://metadata-static.plex.tv/*`: direct image requests succeed.

Because all required Plex endpoints allow direct browser CORS, `web/server.ts` does not proxy or touch any Plex API requests or tokens.

`web/server.ts` proxies two non-Plex paths, GET only:
- `/relay/*` to the optional downloads relay (`RELAY_URL`; unset or empty turns it off). Only the `X-Plex-Token` header is passed through.
- `/tmdb/3/*` to `https://api.themoviedb.org/3/*` for an allowlist of paths, adding the TMDB Bearer token from `TMDB_READ_TOKEN` (env, else a `TMDB_READ_TOKEN=` line in the file named by `TMDB_TOKEN_FILE`). The browser never sees the token. No token means every `/tmdb` request returns 404 and genre pages skip the TMDB rows.

## Input Model & Audio

- **Layout scaling**: `:root` defines `--dp: calc(100vw / 960)` matching the 960x540 dp TV canvas.
- **Keyboard = D-pad**: Arrow keys move focus spatially with row confinement, `Enter` activates, `Escape` / `Backspace` navigates back (`Content -> TopTabs -> Home`, or pops Detail/Title/Browse genre grid/modals). Pressing `M`, `I`, `ContextMenu`, or right-clicking a Continue Watching card opens its Detail page while `Enter`/click resumes playback immediately.
- **Mouse / touch**: Hover focuses cards and buttons silently without playing keyboard sounds; click activates; wheel/trackpad scrolls rows and pages; browser Back works via real URL routes.
- **Sounds**: Web Audio preloads `/sounds/nav_move.wav`, `/sounds/nav_bump.wav`, `/sounds/nav_select.wav`, and `/sounds/nav_back.wav` on first user gesture. Keyboard-driven only, move sound throttled to at most once per 60 ms, muted during video playback, and toggleable (`Sounds: On` / `Sounds: Off`) in the account menu (persisted in `localStorage`).
- **Player controls**: `Space` / `Enter` toggles play/pause, `ArrowLeft` / `ArrowRight` seeks 10 seconds, `M` toggles mute, `Escape` / `Backspace` exits and reports timeline stop. Mouse controls include seek bar, play/pause, -10s/+10s, mute, and Back.
