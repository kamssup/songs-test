/* Songs service worker: caches the app itself (page, scripts, styles, fonts, icons) so it opens without a
   connection and downloaded songs can play. It never touches /api, streams, covers or any non-GET request; those
   always go to the network. Downloaded songs live in their own cache, managed by the page (lib/offline.js). */
const VERSION = 'songs-shell-v3';
const SHELL = ['/', '/manifest.webmanifest', '/favicon.svg', '/icons/icon-192.png', '/icons/icon-512.png',
  '/fonts/fraunces-normal-latin.woff2', '/fonts/worksans-normal-latin.woff2'];

// The built scripts and styles have hashed names: read them from the page so a fresh install works offline at once.
async function precache() {
  const c = await caches.open(VERSION);
  await c.addAll(SHELL);
  try {
    const html = await (await fetch('/', { cache: 'no-store' })).text();
    const assets = [...html.matchAll(/(?:src|href)="(\/assets\/[^"]+)"/g)].map((m) => m[1]);
    await c.addAll([...new Set(assets)]);
  } catch { /* cached on first use instead */ }
}

self.addEventListener('install', (e) => {
  e.waitUntil(precache().then(() => self.skipWaiting()));
});
self.addEventListener('activate', (e) => {
  e.waitUntil(caches.keys().then((ks) => Promise.all(ks.filter((k) => (k.startsWith('songs-shell-') || k.startsWith('gs-shell-')) && k !== VERSION).map((k) => caches.delete(k)))).then(() => self.clients.claim()));
});

function isShellAsset(url) {
  return url.pathname.startsWith('/assets/') || url.pathname.startsWith('/fonts/') || url.pathname.startsWith('/icons/') || SHELL.includes(url.pathname);
}

self.addEventListener('fetch', (e) => {
  const req = e.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin !== self.location.origin) return;
  if (url.pathname.startsWith('/api/') || url.pathname === '/api') return; // never cache or intercept the API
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
