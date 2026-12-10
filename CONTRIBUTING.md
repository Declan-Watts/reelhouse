# Contributing

Thanks for helping. Small, focused pull requests are easiest to review.

- Open an issue first for anything bigger than a fix, so we can agree on the approach.
- Keep the TV app fast on low-end devices: keyed lazy lists, no per-frame state, test with a remote.
- User-facing text is plain and short. TV strings live in each screen's `*Copy.kt`, web strings in
  the matching copy module.
- Run the checks before you push:
  - TV: `./gradlew :app:testDebugUnitTest :app:lintDebug`
  - Web: `cd web && bun run typecheck && bunx vitest run`
  - Relay: `cd relay && bun test`
- Tests never call real Plex, Radarr, Sonarr or Overseerr servers; use the fakes in the test folders.
- Never commit tokens, API keys, `local.properties`, `keystore.properties`, `.env` files or URLs
  that contain `X-Plex-Token`.

By contributing you agree that your work is released under the MIT licence of this project.
