# Self-hosting the web app and relay

Both pieces are optional. The TV app works with only Plex.

## Web app

1. Build: `cd web && bun install && VITE_DOWNLOADS=1 bun run build` (leave `VITE_DOWNLOADS`
   out if you do not run the relay).
2. Run: `bun server.ts` from `web/`. Settings come from the environment or `web/.env`
   (`RELAY_URL`, `TMDB_READ_TOKEN`, `HOST`, `PORT`), see `web/.env.example`.
3. Serve it over HTTPS (reverse proxy or tunnel). Plex sign-in and `plex.direct` playback need a
   secure origin.

### Docker

`web/Dockerfile` expects a build context that holds `dist/`, `server.ts` and `src/server/`:

```bash
cd web && VITE_DOWNLOADS=1 bun run build
mkdir -p ../reelhouse-web/src && cp -r dist server.ts Dockerfile ../reelhouse-web/ && cp -r src/server ../reelhouse-web/src/
```

`relay/compose.yaml` has a `reelhouse-web` service that builds that folder (`../reelhouse-web`
next to the relay folder) and runs it on `127.0.0.1:8791`, talking to the relay on loopback.
Its secrets go in `/etc/reelhouse-relay/web.env` (`TMDB_READ_TOKEN`).

## Relay

See [relay/README.md](../relay/README.md). In short: copy `relay/` to the Plex machine and run
`sudo ./install.sh [plex-setup-folder]`. It reads the Radarr, Sonarr and Overseerr keys from their
config files into `/etc/reelhouse-relay/relay.env` and starts the container on port 8790.

To reach it away from home, `relay/compose.yaml` includes an optional Cloudflare tunnel
(`reelhouse-tunnel`, token in `/etc/reelhouse-relay/tunnel.env`). Point a hostname of your own at
`localhost:8790` for the relay and `localhost:8791` for the web app. Remove the service if you use
something else.

Then set `reelhouse.relayUrl` for the TV build and `RELAY_URL` for the web server to the relay's
public HTTPS URL (or `http://127.0.0.1:8790` when the web server runs on the same machine).
