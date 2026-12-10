# Reelhouse web app: the built SPA plus server.ts (static files, /relay and /tmdb proxies).
# Build context is a folder holding dist, server.ts and src/server (see docs/self-hosting.md).
FROM oven/bun:1.3-alpine
WORKDIR /app
COPY dist ./dist
COPY server.ts ./
COPY src/server ./src/server
USER bun
ENV HOST=127.0.0.1 PORT=8791
EXPOSE 8791
CMD ["bun", "server.ts"]
