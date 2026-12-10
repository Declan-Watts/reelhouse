import { readFileSync } from 'node:fs';
import { loadEnv } from 'vite';
import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';

// The TV app's versionName is the one release number for both apps.
const gradle = readFileSync(new URL('../app/build.gradle.kts', import.meta.url), 'utf8');
const appVersion = /versionName\s*=\s*"([^"]+)"/.exec(gradle)?.[1] ?? '0.0.0';

export default defineConfig(({ mode }) => {
  // VITE_DOWNLOADS=1 (environment or web/.env) shows Downloads; the server also needs RELAY_URL.
  // Tests always build with it on so the Downloads screens stay covered.
  const downloads = mode === 'test' || loadEnv(mode, process.cwd(), 'VITE_').VITE_DOWNLOADS === '1';
  return {
    plugins: [react()],
    define: {
      __REELHOUSE_VERSION__: JSON.stringify(appVersion),
      __REELHOUSE_DOWNLOADS__: JSON.stringify(downloads),
    },
    server: {
      port: 5173,
      strictPort: false,
    },
    test: {
      environment: 'node',
      include: ['src/**/*.test.ts'],
    },
  };
});
