// Keeps this browser's copy of the library fresh, so it opens offline: Home, Your Library's playlists and each
// playlist's songs, Liked Songs, and the lyrics of the songs downloaded here and played lately. Runs a little after
// start, after library changes and when the connection is back; quietly gives up when the connection drops.
import { get } from './api';
import { save, load } from './apicache';
import { listDownloads } from './offline';
import { netStore } from './stores';

const MAX_PLAYLISTS = 80;
const MAX_LYRICS = 150;
let running = false;
let lastRun = 0;

async function keep(path) {
  if (!netStore.get().online) throw new Error('offline');
  const data = await get(path);
  await save(path, data);
  return data;
}

/** Lyrics are kept once: they rarely change, so a song already kept isn't asked for again. */
async function keepLyrics(id) {
  const path = `/api/tracks/${id}/lyrics`;
  if ((await load(path)) !== undefined) return;
  await keep(path).catch((e) => { if (e.status !== 404) throw e; });
}

export async function warmOfflineCopies({ force = false } = {}) {
  if (running || (!force && Date.now() - lastRun < 10 * 60 * 1000)) return;
  running = true;
  lastRun = Date.now();
  try {
    const home = await keep('/api/home');
    const pls = await keep('/api/playlists');
    for (const p of (Array.isArray(pls) ? pls : []).slice(0, MAX_PLAYLISTS)) await keep(`/api/playlists/${p.id}`);
    await keep('/api/likes?limit=12');
    // lyrics: the songs downloaded here first, then the ones on Home (recently played, on repeat...)
    const ids = new Set(listDownloads().map((m) => m.track?.id).filter(Boolean));
    for (const s of home?.shelves || []) if (s.kind === 'tracks') for (const t of s.items || []) if (t?.id) ids.add(t.id);
    let n = 0;
    for (const id of ids) { if (n++ >= MAX_LYRICS) break; await keepLyrics(id); }
  } catch { /* offline or the server is busy: the next run tries again */ } finally {
    running = false;
  }
}
