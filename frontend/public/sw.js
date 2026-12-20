/* Songs service worker: caches the app itself (page, scripts, styles, fonts, icons) so it opens without a
   connection and downloaded songs can play. It never touches /api, streams, covers or any non-GET request; those
   always go to the network. Downloaded songs live in their own cache, managed by the page (lib/offline.js). */
const VERSION = 'songs-shell-v7';
// The icon and manifest addresses carry ?v=5 exactly as index.html asks for them, so a new icon shows at once.
const SHELL = ['/', '/manifest.webmanifest?v=5', '/favicon.svg?v=5', '/favicon.ico', '/icons/favicon-32.png?v=5',
  '/icons/apple-touch-icon.png?v=5', '/icons/icon-192.png?v=5', '/icons/icon-512.png?v=5',
  '/fonts/fraunces-normal-latin.woff2', '/fonts/worksans-normal-latin.woff2'];
const SHELL_PATHS = SHELL.map((u) => u.split('?')[0]);

// The built scripts and styles have hashed names: read them from the page so a fresh install works offline at once.
async function precache() {
  const c = await caches.open(VERSION);
  // One by one, so a single missing file can't stop the worker installing (that also stopped "Install app").
  // cache: 'reload' skips the browser's own cache so old icons never come back.
  await Promise.allSettled(SHELL.map((u) => c.add(new Request(u, { cache: 'reload' }))));
  try {
    const html = await (await fetch('/', { cache: 'no-store' })).text();
    const assets = [...html.matchAll(/(?:src|href)="(\/assets\/[^"]+)"/g)].map((m) => m[1]);
    await Promise.allSettled([...new Set(assets)].map((u) => c.add(u)));
  } catch { /* cached on first use instead */ }
}

self.addEventListener('install', (e) => {
  e.waitUntil(precache().then(() => self.skipWaiting()));
});
self.addEventListener('activate', (e) => {
  e.waitUntil(caches.keys().then((ks) => Promise.all(ks.filter((k) => (k.startsWith('songs-shell-') || k.startsWith('gs-shell-')) && k !== VERSION).map((k) => caches.delete(k)))).then(() => self.clients.claim()));
});

function isShellAsset(url) {
  return url.pathname.startsWith('/assets/') || url.pathname.startsWith('/fonts/') || url.pathname.startsWith('/icons/') || SHELL_PATHS.includes(url.pathname);
}

self.addEventListener('fetch', (e) => {
  const req = e.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin !== self.location.origin) return;
  if (url.pathname.startsWith('/api/') || url.pathname === '/api') return; // never cache or intercept the API
  if (url.pathname.startsWith('/navidrome/') || url.pathname === '/navidrome') return; // Navidrome's own pages
  if (req.mode === 'navigate') {
    // SPA navigation: network first, fall back to the cached shell when offline.
    e.respondWith(fetch(req).then((r) => { if (r.ok && url.pathname === '/') { const c = r.clone(); caches.open(VERSION).then((x) => x.put('/', c)); } return r; })
      .catch(() => caches.match('/').then((r) => r || new Response('Offline', { status: 503 }))));
    return;
  }
  if (!isShellAsset(url)) return;
  e.respondWith(caches.match(req).then((hit) => hit || fetch(req).then((r) => {
    if (r.ok) { const c = r.clone(); caches.open(VERSION).then((x) => x.put(req, c)); }
    return r;
  })));
});
