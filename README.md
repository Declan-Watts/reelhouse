<p align="center"><img src="brand/banner-1280x720.png" alt="Reelhouse: what to watch next" width="640"></p>

# Reelhouse

Reelhouse is a TV-first front end for your own Plex Media Server. It turns Android TV and Google TV
into a streaming-service style home screen: what to watch next, Continue Watching, recommendations
built from your watch history, upcoming episodes, trailers and a fast, remote-friendly layout.
Plex stays your media server; Reelhouse is only the app you look at.

There is also a web version of the same app (`web/`) and an optional small service (`relay/`) that
shows what your Radarr, Sonarr and Overseerr setup is downloading.

Reelhouse is not affiliated with or endorsed by Plex, Inc. It does not include or provide any
movies or shows: you need a Plex account and access to a Plex Media Server.

## Screenshots

| | |
| --- | --- |
| ![Home](docs/screenshots/home.jpg) | ![Recommendation rows](docs/screenshots/home-rows.jpg) |
| Home: tonight's picks and Continue Watching | Rows built from what you watch |
| ![Title page](docs/screenshots/title.jpg) | ![Browse by genre](docs/screenshots/browse.jpg) |
| Title page with ratings, tracks and related titles | Browse by genre |
| ![Search](docs/screenshots/search.jpg) | ![Quick actions](docs/screenshots/quick-actions.jpg) |
| Search your server and titles you don't have yet | Hold OK for quick actions |

Screenshots are from the web app at TV size; the Android TV app looks the same.

## Features

- Home with tonight's picks, Continue Watching, On Deck, Recently Added, "Because you watched",
  "{Genre} for you" and trending rows.
- Title pages with seasons, episodes, ratings, audio and subtitle info, related titles and
  optional muted trailer previews.
- Browse by genre, A to Z, collections, unwatched; Search across your server and Plex Discover;
  Watchlist.
- Playback with direct play or transcoding, audio and subtitle tracks, quality, chapters, skip
  intro and credits, and Up Next.
- Hold OK (or press Menu) on any title: Play or Resume, Mark as watched, Remove from Continue
  Watching, Add to or Remove from watchlist.
- Built for the remote: D-pad first, quick focus, on-screen search keyboard, optional sounds.
- Sign in with a code at plex.tv/link. Works with your own server and with libraries shared to you.
- Optional: genre pages from TMDB, a Downloads tab fed by the relay, in-app updates from your own
  version feed, and Google TV "Continue watching" integration.

## How it works

```
 TV app / web app ──sign in──> plex.tv (finds the servers your account can use)
        │
        └──────────────────────> your Plex Media Server (library, artwork, playback)

 optional:  TV app ──> TMDB (genre pages, with your own free token)
            web app ──> its own small server ──> TMDB and the downloads relay
            downloads relay ──> Radarr, Sonarr, Overseerr (on your server, keys stay there)
```

Nothing about your server is built into Reelhouse. The apps find your server through your Plex
account and talk to it directly. Every optional feature is off until you configure it.

## What you need

- A Plex Media Server you own, or a Plex account that a server is shared with.
- For the TV app: an Android TV or Google TV device on Android 9 or newer (Chromecast with Google
  TV, Google TV Streamer, Nvidia Shield, Sony, TCL, Philips, Hisense Google TV models and so on).
- To build it: a computer with JDK 21 and the Android SDK (API 36). Android Studio includes both.
- Optional: a free TMDB account (genre pages), [bun](https://bun.sh) (web app and relay), and
  Radarr, Sonarr or Overseerr (Downloads tab).

## Set up the TV app

### 1. Build the APK

```bash
git clone https://github.com/Declan-Watts/reelhouse.git
cd reelhouse
echo "sdk.dir=/path/to/Android/sdk" > local.properties
```

Add any optional settings to `local.properties` now (see [Configuration](#configuration)). The one
most people want is a TMDB token for the genre pages:

```properties
reelhouse.tmdbReadToken=eyJhbGciOi...your TMDB API Read Access Token...
```

Create a signing key once and keep it safe. Every update you build must be signed with the same
key, or Android refuses to install it over the old one.

```bash
keytool -genkeypair -v -keystore reelhouse-release.jks -alias reelhouse \
  -keyalg RSA -keysize 4096 -validity 10000
```

Then create `keystore.properties` next to `local.properties` (both stay out of git):

```properties
storeFile=reelhouse-release.jks
storePassword=<the store password you chose>
keyAlias=reelhouse
keyPassword=<the key password you chose>
```

Build:

```bash
./gradlew :app:assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

Just trying it out? `./gradlew :app:assembleDebug` needs no key (APK in
`app/build/outputs/apk/debug/`), but debug builds cannot later be updated by a release build.

### 2. Install it on your TV

Pick one way.

**With the Downloader app (no computer connection needed)**

1. Put the APK somewhere your TV can download it: your Reelhouse web app (`DOWNLOAD_DIR`, see
   below), any web server, or a file share that gives you a direct link.
2. On the TV, install **Downloader** (by AFTVnews) from the Play Store.
3. Turn on developer mode: Settings, System, About, then press OK on **Android TV OS build** seven
   times until it says you are a developer.
4. Let Downloader install apps: Settings, Apps, Security and restrictions, Unknown sources, turn
   on **Downloader**. (On some TVs this is under Settings, Privacy, Security and restrictions.)
5. Open Downloader, type the APK's address, press Go, then **Install** and **Open**.

**With adb from your computer**

1. Turn on developer mode as in step 3 above, then in Settings, System, Developer options turn on
   **USB debugging** (and **Wireless debugging** if your TV has it).
2. Find the TV's IP address (Settings, Network and Internet, your network).
3. Connect and install:

```bash
adb connect 192.0.2.10:5555          # your TV's address; newer Google TV uses
                                      # "adb pair" with the code shown under Wireless debugging
adb install -r app/build/outputs/apk/release/app-release.apk
```

### 3. Sign in and pick your server

1. Open Reelhouse. It shows a code and a QR code.
2. On your phone or computer, scan the QR code or go to **plex.tv/link**, sign in to Plex and
   enter the code.
3. Pick your server (or a server shared with you). That's it.

Reelhouse connects to the server the same way Plex apps do (local network first, then remote
access or Plex's relay). If the server is not listed, check that the account can see it in the
Plex web app and that Remote Access is on if you watch away from home.

## Get a TMDB token (optional, free)

The genre pages and "Discover" genre shelves use [TMDB](https://www.themoviedb.org). Without a
token those rows are hidden and everything else works.

1. Create a free account at themoviedb.org.
2. Go to Settings, API, and request an API key (choose Developer, personal use).
3. Copy the **API Read Access Token** (the long one starting with `eyJ`), not the short API key.
4. TV app: `reelhouse.tmdbReadToken=...` in `local.properties` (or the `TMDB_READ_TOKEN`
   environment variable) before you build. Web app: `TMDB_READ_TOKEN=...` in `web/.env`.

The TV app keeps the token inside the APK, so anyone you give your APK to could read it. It is a
free, read-only token; if you share your build widely, give it its own TMDB account. The web app
keeps the token on its server and never sends it to the browser.

## Web app (optional)

The same app in a browser, for computers, phones and TVs without Android. `web/` is a Vite + React
app with a small Bun server (`web/server.ts`) that serves the build and, if you configure them,
proxies TMDB (`/tmdb`) and the downloads relay (`/relay`). The browser talks to Plex directly, so
the server never sees your Plex traffic.

```bash
cd web
cp .env.example .env      # fill in what you use: TMDB_READ_TOKEN, RELAY_URL, VITE_DOWNLOADS
bun install
bun run build
bun server.ts             # listens on HOST:PORT, 127.0.0.1:18780 by default
```

Serve it over HTTPS (any reverse proxy or tunnel): Plex sign-in and secure playback need a secure
origin. `web/Dockerfile` runs the same server in a container. Details in
[docs/self-hosting.md](docs/self-hosting.md).

## Downloads relay (optional)

If you run Radarr, Sonarr or Overseerr next to Plex, the relay adds a Downloads tab and a Home
row: what is requested, downloading, moving to Plex, ready or failed, with "Try again" for failed
downloads. It is a small Bun service that holds the Radarr, Sonarr and Overseerr API keys on your
server, checks each viewer's Plex token against your server, and never exposes the keys to the
apps. It can also receive TV crash reports from your users.

1. Copy `relay/` to the machine that runs Plex and follow [relay/README.md](relay/README.md)
   (`sudo ./install.sh` reads the keys from your *arr config files and starts it in Docker on
   port 8790).
2. Give it an HTTPS address if you want it away from home (`relay/compose.yaml` has an optional
   Cloudflare tunnel; any reverse proxy works).
3. TV app: `reelhouse.relayUrl=https://your-relay-address` in `local.properties`, then rebuild.
   Web app: `RELAY_URL=...` and `VITE_DOWNLOADS=1` in `web/.env`, then rebuild.

Without a relay, the Downloads tab and row stay hidden.

## In-app updates for your build (optional)

Reelhouse can update itself from a small JSON file you host, so you do not have to sideload every
new build.

1. Host your APK and a `version.json` next to it over HTTPS. The web app can do this for you: set
   `DOWNLOAD_DIR` and put both files in that folder (they appear at `https://your-web-app/download/`).
   Any static host works too:

```json
{
  "versionCode": 2,
  "versionName": "1.0.1",
  "url": "https://your-web-app/download/tv.apk",
  "sha256": "<sha256 of the APK, 64 hex characters>",
  "notes": "What changed"
}
```

2. Set `reelhouse.updateFeedUrl=https://your-web-app/download/version.json` in
   `local.properties` and build.
3. For each release: raise `versionCode` and `versionName` in `app/build.gradle.kts`, build, upload
   the APK and update `version.json`. On the TV: Settings, Check for updates.

The app only installs an APK from the feed's own HTTPS host (or the GitHub repo in
`reelhouse.updateGithubRepo`) whose SHA-256 matches. Without a feed, the update option is hidden.

## Configuration

Every setting is optional and empty by default; empty means the feature is off.

**TV app**: `local.properties` (untracked) or Gradle properties (`-Preelhouse.relayUrl=...`).

| Key | What it does |
| --- | --- |
| `reelhouse.tmdbReadToken` | TMDB API Read Access Token for genre pages. Also read from `TMDB_READ_TOKEN` in the environment, or from a `TMDB_READ_TOKEN=` line in the file named by `reelhouse.tmdbTokenFile`. |
| `reelhouse.relayUrl` | Downloads relay address. Turns on the Downloads tab, Home row and crash reports to your relay. |
| `reelhouse.updateFeedUrl` | HTTPS address of your `version.json` for in-app updates. |
| `reelhouse.updateGithubRepo` | `owner/repo` whose GitHub release assets may also serve the APK. |

**Web app**: `web/.env` (untracked, see `web/.env.example`) or the environment.

| Key | Read by | What it does |
| --- | --- | --- |
| `TMDB_READ_TOKEN` / `TMDB_TOKEN_FILE` | server | TMDB token for genre pages. Never sent to the browser. |
| `RELAY_URL` | server | Downloads relay address. |
| `VITE_DOWNLOADS` | build | `1` shows the Downloads tab and Home row (needs `RELAY_URL`). |
| `DOWNLOAD_DIR` | server | A folder served at `/download/`: your `tv.apk`, `version.json` and an install page, so the web app can host your TV builds and update feed. |
| `HOST`, `PORT`, `DIST_DIR` | server | Where to listen and what to serve. |

Publishing your own builds for other people? Change `applicationId` in `app/build.gradle.kts` to
your own (for example `com.example.reelhouse`), so your app installs as its own app.

## Troubleshooting

- **The TV won't install the APK**: Unknown sources is off for the app you used, or an older copy
  signed with a different key is installed. Uninstall the old one first.
- **My server is not listed**: sign in to the Plex web app with the same account and check the
  server is there. For use away from home, turn on Remote Access in the server's settings.
- **Playback fails or stutters**: check the server can transcode (Plex Pass is not required for
  most files) and try a lower quality from the player's settings.
- **No genre pages**: the TMDB token is missing or wrong; rebuild after setting it.
- **No Downloads tab**: `reelhouse.relayUrl` (TV) or `RELAY_URL` + `VITE_DOWNLOADS` (web) is not
  set, or the relay cannot reach plex.tv to check sign-ins.

## Building and testing

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug     # TV app
cd web && bun install && bun run typecheck && bunx vitest run
cd relay && bun test
```

## Project layout

| Path | What |
| --- | --- |
| `app/` | Android TV app (Kotlin, Jetpack Compose for TV, Media3) |
| `baselineprofile/` | Baseline profile generator for faster start-up |
| `web/` | Web app (Vite, React, TypeScript) and its Bun server |
| `relay/` | Optional downloads relay (Bun, TypeScript, no dependencies) |
| `brand/` | Logo and banner sources |
| `docs/` | Self-hosting notes, Plex API notes, screenshots |
| `scripts/` | Helper scripts |

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Security issues: [SECURITY.md](SECURITY.md).

## Licence

MIT, see [LICENSE](LICENSE). Third-party files are listed in [NOTICE.md](NOTICE.md).
