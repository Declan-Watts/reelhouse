FROM oven/bun:1.3-alpine
WORKDIR /app
COPY package.json ./
COPY src ./src
# Crash reports volume (CRASH_DIR). A new named volume copies this ownership.
RUN mkdir -p /data && chown bun:bun /data
USER bun
ENV PORT=8790
EXPOSE 8790
CMD ["bun", "src/main.ts"]
