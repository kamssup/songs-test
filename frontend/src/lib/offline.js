// Optional, user-initiated offline downloads via the Cache API. The service worker never caches /api.
import { useSyncExternalStore } from 'react';
import { streamUrl, coverUrl, resolveQuality } from './api';
import { settingsStore, authStore, accountKey, legacyOwner } from './stores';

// Each account on this browser has its own downloads: its own list and its own cache, so another account signed in
// here later sees and plays none of them, and they're all there again when the first account signs back in.
// Downloads made before 1.7 (one shared list) belong to the account that was signed in when the update first opened
// (stores.legacyOwner). With nobody signed in then, they belong to nobody: no account sees them, and Downloads offers
// to remove them.
let account = accountKey();
// Raised on every account change and every Clear All: work started before it (a song still downloading, a list of
// new songs being fetched) is dropped instead of saved, so it can't land in the next account or undo a clear.
let generation = 0;
function cacheName() {
  return legacyOwner() === account ? 'gs-offline-v1' : `gs-offline-v1-${account}`;
}
let CACHE = cacheName();
const metaKey = () => `gs.offline.meta.${account}`;
const key = (id) => `/offline/track/${id}`;
const coverKey = (id) => `/offline/cover/${id}`;

const hasCaches = () => typeof caches !== 'undefined' && !!caches;

/** Moves the pre-1.7 shared list and auto-downloads to the account they belonged to, when it signs in. */
function adoptLegacy() {
  if (account === 'anon' || legacyOwner() !== account) return;
  try {
    const old = localStorage.getItem('gs.offline.meta');
    const oldAuto = localStorage.getItem('gs.autoDownload');
    if (old != null && localStorage.getItem(metaKey()) == null) localStorage.setItem(metaKey(), old);
    if (oldAuto != null && localStorage.getItem(`gs.autoDownload.${account}`) == null) localStorage.setItem(`gs.autoDownload.${account}`, oldAuto);
    localStorage.removeItem('gs.offline.meta');
    localStorage.removeItem('gs.autoDownload');
    CACHE = cacheName();
  } catch { /* storage off */ }
}
adoptLegacy();

/** How many songs were downloaded before the update by someone this browser can't name. */
export function unclaimedOldDownloads() {
  if (legacyOwner() !== 'unknown') return 0;
  try { return Object.keys(JSON.parse(localStorage.getItem('gs.offline.meta') || '{}') || {}).length; } catch { return 0; }
}
/** Removes those songs and their list. */
export async function removeUnclaimedOldDownloads() {
  if (legacyOwner() !== 'unknown') return;
  try { localStorage.removeItem('gs.offline.meta'); localStorage.removeItem('gs.autoDownload'); } catch { /* storage off */ }
  if (hasCaches()) { try { await caches.delete('gs-offline-v1'); } catch { /* ignore */ } }
  subs.forEach((f) => f());
}

function readMeta() {
  try { const v = JSON.parse(localStorage.getItem(metaKey()) || '{}'); return v && typeof v === 'object' ? v : {}; } catch { return {}; }
}
let meta = readMeta();
let snapshot = { list: sortList(meta), version: 0 };
const subs = new Set();

function sortList(m) { return Object.values(m).sort((a, b) => (b.ts || 0) - (a.ts || 0)); }
function commit() {
  try { localStorage.setItem(metaKey(), JSON.stringify(meta)); } catch { /* ignore */ }
  snapshot = { list: sortList(meta), version: snapshot.version + 1 };
  subs.forEach((f) => f());
}
const subscribe = (f) => { subs.add(f); return () => subs.delete(f); };
const getSnap = () => snapshot;

// id -> object URL. Each one pins a whole song in memory, so only the last few stay alive: enough for the
// playing track, the preloaded next one and a crossfade, without growing over a long offline session.
const urlCache = new Map();
const MAX_URLS = 4;
// The player tells us which addresses its audio elements hold: those are never revoked, or a song that is playing
// (or about to play) from a download would break when seeking or starting.
let urlInUse = () => false;
export function setOfflineUrlInUse(fn) { urlInUse = typeof fn === 'function' ? fn : () => false; }
function revoke(id, { force = false } = {}) {
  const u = urlCache.get(id);
  if (!u) return false;
  if (!force && urlInUse(u)) return false;
  try { URL.revokeObjectURL(u); } catch { /* ignore */ }
  urlCache.delete(id);
  return true;
}
function trimUrls() {
  if (urlCache.size <= MAX_URLS) return;
  for (const id of [...urlCache.keys()]) {
    if (urlCache.size <= MAX_URLS) break;
    revoke(id);
  }
}

export const offlineSupported = () => hasCaches();
export const isDownloaded = (id) => !!meta[id];
export const listDownloads = () => snapshot.list;
export async function usageBytes() { return Object.values(meta).reduce((s, m) => s + (m.bytes || 0), 0); }

// Keep storage accounting and cache writes consistent across concurrent collection jobs.
let mutationTail = Promise.resolve();
function mutate(fn) {
  const result = mutationTail.then(fn);
  mutationTail = result.catch(() => {});
  return result;
}
let saving = 0;
/** True while songs are being saved for offline (an automatic reload would cut them off). */
export const downloadsBusy = () => saving > 0;
export function downloadTrack(track, quality, options = {}) {
  saving += 1;
  const ticket = { gen: generation, account };
  const p = mutate(() => saveTrack(track, quality, { ...options, ticket }));
  p.then(() => { saving -= 1; }, () => { saving -= 1; });
  return p;
}
async function saveTrack(track, quality, { signal, ticket = { gen: generation, account } } = {}) {
  // Asked for by an account that has since signed out, or before a Clear All: drop it, at every step.
  const stale = () => ticket.gen !== generation || ticket.account !== account;
  const dropIfStale = () => { if (stale()) throw new DOMException('Account changed', 'AbortError'); };
  if (signal?.aborted) throw new DOMException('Download cancelled', 'AbortError');
  dropIfStale();
  if (!hasCaches()) throw new Error('Offline storage is not available in this browser.');
  const want = quality || settingsStore.get().quality || 'high';
  const q = resolveQuality(want);
  const capBytes = (Number(settingsStore.get().offlineCap) || 2048) * 1024 * 1024;
  const existing = meta[track.id] ? meta[track.id].bytes || 0 : 0;
  const used = (await usageBytes()) - existing;
  let res;
  try { res = await fetch(streamUrl(track.id, want, track.audio_v), { credentials: 'same-origin', signal }); } catch (e) {
    if (e && e.name === 'AbortError') throw e;
    throw new Error("Can't download while offline.");
  }
  if (stale()) { try { await res.body?.cancel(); } catch { /* ignore */ } dropIfStale(); }
  if (!res.ok) throw new Error(`Could not download "${track.title}".`);
  const type = res.headers.get('content-type') || 'audio/mpeg';
  const declared = Number(res.headers.get('content-length')) || 0;
  if (declared && used + declared > capBytes) { try { await res.body?.cancel(); } catch { /* ignore */ } throw new Error('Offline storage cap reached'); }
  const cacheAtStart = CACHE;
  const c = await caches.open(cacheAtStart);
  let size;
  if (declared && res.body) {
    // Stream straight into the cache so a whole song never sits in page memory as one blob.
    await c.put(key(track.id), new Response(res.body, { headers: { 'Content-Type': type, 'Content-Length': String(declared) } }));
    size = declared;
  } else {
    const blob = await res.blob();
    if (used + blob.size > capBytes) throw new Error('Offline storage cap reached');
    await c.put(key(track.id), new Response(blob, { headers: { 'Content-Type': blob.type || type, 'Content-Length': String(blob.size) } }));
    size = blob.size;
  }
  if (track.cover_id) {
    try {
      const cr = await fetch(coverUrl(track.cover_id, 300), { credentials: 'same-origin' });
      if (cr.ok) await c.put(coverKey(track.cover_id), cr);
    } catch { /* cover is optional */ }
  }
  revoke(track.id);
  if (cacheAtStart !== CACHE || stale()) {   // another account signed in, or everything was cleared, meanwhile
    try { await c.delete(key(track.id)); } catch { /* ignore */ }
    throw new DOMException('Account changed', 'AbortError');
  }
  meta = { ...meta, [track.id]: { id: track.id, track, bytes: size, quality: q, ts: Date.now() } };
  commit();
  return meta[track.id];
}

/** Older one-shot helper, kept for callers outside the manager. */
export async function downloadMany(tracks, quality, onProgress) {
  let done = 0, failed = 0, error = null;
  for (const t of tracks) {
    if (!isDownloaded(t.id)) {
      try { await downloadTrack(t, quality); } catch (e) {
        failed++; error = e;
        if (e && e.message === 'Offline storage cap reached') { onProgress && onProgress(done, tracks.length, e); break; }
      }
    }
    done++;
    onProgress && onProgress(done, tracks.length, null);
  }
  return { done, failed, error };
}

// A removal waits its turn behind saves still running, so it names the account it was asked in: if someone else has
// signed in by the time it runs, it still removes from the first account's downloads, never from theirs.
const ownerNow = () => ({ account, cache: CACHE, metaKey: metaKey() });
function metaOf(o) {
  if (o.account === account) return meta;
  try { const v = JSON.parse(localStorage.getItem(o.metaKey) || '{}'); return v && typeof v === 'object' ? v : {}; } catch { return {}; }
}
function saveMetaOf(o, next) {
  if (o.account === account) { meta = next; commit(); return; }
  try { localStorage.setItem(o.metaKey, JSON.stringify(next)); } catch { /* storage off */ }
}
/** Whose downloads this is now: pass it on to a removal confirmed now but done later (a list that loads first). */
export const downloadOwner = () => ownerNow();
export function removeDownload(id, o = ownerNow()) {
  return mutate(() => deleteDownload(id, o));
}
async function deleteDownload(id, o = ownerNow()) {
  if (o.account === account) revoke(id);
  const m0 = metaOf(o);
  const m = m0[id];
  if (hasCaches()) {
    try {
      const c = await caches.open(o.cache);
      await c.delete(key(id));
      if (m && m.track && m.track.cover_id) {
        const stillUsed = Object.values(m0).some((x) => x.id !== id && x.track && x.track.cover_id === m.track.cover_id);
        if (!stillUsed) await c.delete(coverKey(m.track.cover_id));
      }
    } catch { /* ignore */ }
  }
  const next = { ...metaOf(o) };
  delete next[id];
  saveMetaOf(o, next);
}

/** Removes every download of this account, and turns automatic downloads off so the songs don't come back. */
export function clearAll() {
  generation += 1;
  Object.values(running).forEach((job) => job.abort());
  if (Object.keys(auto).length) {
    auto = {};
    try { localStorage.setItem(autoLs(), '{}'); } catch { /* storage off */ }
    autoSubs.forEach((f) => f());
  }
  const o = ownerNow();
  return mutate(() => clearDownloads(o));
}
async function clearDownloads(o = ownerNow()) {
  if (o.account === account) [...urlCache.keys()].forEach((id) => revoke(id));
  if (hasCaches()) { try { await caches.delete(o.cache); } catch { /* ignore */ } }
  saveMetaOf(o, {});
}

export async function getOfflineBlobUrl(id) {
  const saved = meta[id];
  if (!hasCaches() || !saved) return null;
  if (urlCache.has(id)) { const u = urlCache.get(id); urlCache.delete(id); urlCache.set(id, u); return u; }
  try {
    const c = await caches.open(CACHE);
    const r = await c.match(key(id));
    if (!r) {
      if (meta[id] === saved) { const next = { ...meta }; delete next[id]; meta = next; commit(); }
      return null;
    }
    const blob = await r.blob();
    if (!meta[id]) return null;
    const url = URL.createObjectURL(blob);
    urlCache.set(id, url);
    trimUrls();
    return url;
  } catch { return null; }
}

export async function getOfflineCoverUrl(coverId) {
  if (!hasCaches() || !coverId) return null;
  try {
    const c = await caches.open(CACHE);
    const r = await c.match(coverKey(coverId));
    return r ? URL.createObjectURL(await r.blob()) : null;
  } catch { return null; }
}

export function useDownloads() {
  const snap = useSyncExternalStore(subscribe, getSnap, getSnap);
  const usage = snap.list.reduce((s, m) => s + (m.bytes || 0), 0);
  return { list: snap.list, usage, isDownloaded };
}

// ---------------------------------------------------------------- download manager
// Album, playlist and Liked Songs downloads run one song at a time in the background, show progress anywhere in
// the app and can be cancelled. Jobs are keyed by collection ('album:12', 'playlist:4', 'likes').
let jobs = {};
const jobSubs = new Set();
let jobSnap = { jobs };
function setJob(key, patch) {
  jobs = { ...jobs, [key]: patch ? { ...(jobs[key] || {}), ...patch } : undefined };
  if (!patch) delete jobs[key];
  jobSnap = { jobs };
  jobSubs.forEach((f) => f());
}
const jobSubscribe = (f) => { jobSubs.add(f); return () => jobSubs.delete(f); };
export function useDownloadJobs() { return useSyncExternalStore(jobSubscribe, () => jobSnap, () => jobSnap).jobs; }
export const getJob = (key) => jobs[key];

/** How much of a list of tracks is saved on this device: {saved, total, state:'none'|'some'|'all'}. */
export function savedState(tracks) {
  const total = tracks ? tracks.length : 0;
  const saved = total ? tracks.filter((t) => t && meta[t.id]).length : 0;
  return { saved, total, state: !total || !saved ? 'none' : saved === total ? 'all' : 'some' };
}

/**
 * Download a collection. `load` returns the tracks (it may fetch every page of a playlist). Resolves with
 * {done, failed, cancelled, error}. Starting a key that is already running returns the running job.
 */
const running = {};
export function downloadCollection(key, label, load, quality) {
  if (running[key]) return running[key].promise;
  const ac = new AbortController();
  const gen0 = generation;
  const run = (async () => {
    setJob(key, { key, label, done: 0, total: 0, failed: 0, state: 'running', error: null });
    let list;
    try { list = (await load()).filter(Boolean); } catch (e) {
      setJob(key, { state: 'error', error: (e && e.message) || 'Could not load the songs.' });
      const failedJob = jobs[key];
      setTimeout(() => { if (jobs[key] === failedJob) setJob(key, null); }, 6000);
      return { done: 0, failed: 0, cancelled: false, error: e };
    }
    if (gen0 !== generation) { setJob(key, null); return { done: 0, failed: 0, cancelled: true, error: null }; }
    const todo = list.filter((t) => !meta[t.id]);
    setJob(key, { total: list.length, done: list.length - todo.length });
    let failed = 0, error = null;
    for (const t of todo) {
      if (ac.signal.aborted || gen0 !== generation) break;
      try {
        await downloadTrack(t, quality, { signal: ac.signal });
        setJob(key, { done: (jobs[key]?.done || 0) + 1, failed });
      } catch (e) {
        if (e && e.name === 'AbortError') break;
        failed += 1; error = e;
        setJob(key, { failed });
        if (e && e.message === 'Offline storage cap reached') break;
        if (e && /offline/i.test(e.message || '')) break;
      }
    }
    const cancelled = ac.signal.aborted;
    setJob(key, { state: cancelled ? 'cancelled' : error ? 'error' : 'done', failed, error: error ? error.message : null });
    const finalJob = jobs[key];
    setTimeout(() => { if (jobs[key] === finalJob) setJob(key, null); }, cancelled ? 500 : 6000);
    return { done: jobs[key]?.done || 0, failed, cancelled, error };
  })().finally(() => { delete running[key]; });
  running[key] = { promise: run, abort: () => ac.abort() };
  return run;
}
export function cancelCollection(key) { running[key]?.abort(); }
/** Removes these songs from one account's downloads: the account whose removal was confirmed ([o]), even if someone
 *  else signs in while the list loads or the removals run. */
export async function removeTracks(tracks, o = ownerNow()) {
  for (const t of tracks) if (t && metaOf(o)[t.id]) await removeDownload(t.id, o);
}

// ---------------------------------------------------------------- auto-download
// Liked Songs ("likes") and playlists ("playlist:<id>") can keep their new songs downloaded by themselves.
const autoLs = () => `gs.autoDownload.${account}`;
function readAuto() { try { return JSON.parse(localStorage.getItem(autoLs()) || '{}') || {}; } catch { return {}; } }
let auto = readAuto();
const autoSubs = new Set();
export function autoDownloadOn(key) { return !!auto[key]; }
export function subscribeAuto(fn) { autoSubs.add(fn); return () => autoSubs.delete(fn); }
export function autoKeyPath(key) {
  if (key === 'likes') return '/api/likes';
  if (key && key.startsWith('playlist:')) return `/api/playlists/${key.slice(9)}`;
  return null;
}
/** Turns auto-download on or off for [key]; [label] names it while it downloads. */
export function setAutoDownload(key, label, on) {
  auto = { ...auto };
  if (on) auto[key] = label || key; else delete auto[key];
  try { localStorage.setItem(autoLs(), JSON.stringify(auto)); } catch { /* storage off */ }
  autoSubs.forEach((f) => f());
}
/** Downloads songs added to auto-download playlists since they were last checked. [fetchJson] gets a URL's JSON. */
export async function syncAutoDownloads(fetchJson) {
  if (!hasCaches() || typeof navigator !== 'undefined' && navigator.onLine === false) return 0;
  let started = 0;
  const gen = generation, who = account;
  for (const [key, label] of Object.entries(auto)) {
    const path = autoKeyPath(key);
    if (!path || running[key]) continue;
    try {
      const out = [];
      for (let off = 0; off < 20000; off += 500) {
        const r = await fetchJson(`${path}${path.includes('?') ? '&' : '?'}offset=${off}&limit=500`);
        const items = Array.isArray(r) ? r : r.items || r.tracks || [];
        out.push(...items);
        if (items.length < 500 || key.startsWith('playlist:')) break;
      }
      // cleared, turned off or signed out while the list loaded: nothing to start
      if (gen !== generation || who !== account || !auto[key]) continue;
      const missing = out.filter((t) => t && t.id && !meta[t.id]);
      if (missing.length) { started += missing.length; downloadCollection(key, label, async () => missing); }
    } catch { /* try again next time */ }
  }
  return started;
}

// ---------------------------------------------------------------- account changes
/** Shows the downloads of the account now signed in (none for no account), stopping the last one's downloads. */
function switchAccount() {
  const next = accountKey();
  if (next === account) return;
  generation += 1;
  Object.values(running).forEach((job) => job.abort());
  [...urlCache.keys()].forEach((id) => revoke(id, { force: true }));
  account = next;
  adoptLegacy();
  CACHE = cacheName();
  meta = readMeta();
  snapshot = { list: sortList(meta), version: snapshot.version + 1 };
  subs.forEach((f) => f());
  auto = readAuto();
  autoSubs.forEach((f) => f());
}
authStore.subscribe(switchAccount);
