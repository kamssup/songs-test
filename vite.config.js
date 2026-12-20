import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import { readFileSync } from 'node:fs';

// release.json is the one place the Songs version lives; the site shows it in Settings, About.
const release = JSON.parse(readFileSync(new URL('./release.json', import.meta.url), 'utf8'));

export default defineConfig({
  root: 'frontend',
  plugins: [react()],
  define: {
    __SONGS_VERSION__: JSON.stringify(release.version),
    __SONGS_BUILT_AT__: JSON.stringify(new Date().toISOString()),
  },
  build: { outDir: '../dist', emptyOutDir: true, sourcemap: false, chunkSizeWarningLimit: 900 },
  server: {
    port: 5173,
    proxy: { '/api': { target: 'http://127.0.0.1:8004', changeOrigin: false } },
  },
  test: { include: ['src/**/*.test.js'], environment: 'node' },
});
