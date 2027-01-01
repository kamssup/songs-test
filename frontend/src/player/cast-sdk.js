// Google's Cast library in the browser (Chrome and browsers built on it). Its script comes from Google, so it is loaded
// only when someone asks to cast, or when this tab was casting before a reload: nobody else's visit reaches Google.
import { createStore } from '../lib/store';
import { post } from '../lib/api';
import { toast } from '../lib/stores';
import { CastEngine } from './castengine';
import { getEngine } from './output';

const SDK = 'https://www.gstatic.com/cv/js/sender/v1/cast_sender.js?loadCastFramework=1';
const KEY = 'gs.casting';
/** state: off (not loaded) | loading | none (no speaker found) | ready | connecting | connected */
export const castStore = createStore({ state: 'off', name: '' });
// Not in the Windows app: its window (WebView2) has no Cast support, though it looks like Chrome.
export const castSupported = () => !window.__SONGS_DESKTOP__ && !!(window.chrome && navigator.presentation && window.isSecureContext);

let hooks = { connected() {}, disconnected() {}, volume() {}, tick() {} };
export function onCast(h) { hooks = { ...hooks, ...h }; }

let engine = null, session = null, media = null, lastKey = null, want = null, busy = false, stopTicks = null;
const names = (t) => (t.artists?.length ? t.artists : [t.artist]).map((a) => a?.name).filter(Boolean).join(', ');
const mem = (v) => { try { if (v === undefined) return sessionStorage.getItem(KEY); if (v) sessionStorage.setItem(KEY, v); else sessionStorage.removeItem(KEY); } catch { /* ignore */ } return null; };

let loading = null;
export function loadCast() {
  if (loading || !castSupported()) return loading;
  castStore.set({ state: 'loading' });
  loading = new Promise((resolve) => {
    window.__onGCastApiAvailable = (ok) => { if (ok) { try { setup(); } catch { castStore.set({ state: 'off' }); } } else castStore.set({ state: 'off' }); resolve(); };
    const s = document.createElement('script');
    s.src = SDK;
    s.onerror = () => { castStore.set({ state: 'off' }); loading = null; resolve(); };   // tried again next time
    document.head.appendChild(s);
  });
  return loading;
}
/** After a reload in the middle of casting: join the speaker again. */
export function resumeCast() { if (mem()) loadCast(); }

const F = () => window.cast.framework;
const C = () => window.chrome.cast;

function setup() {
  const ctx = F().CastContext.getInstance();
  ctx.setOptions({ receiverApplicationId: C().media.DEFAULT_MEDIA_RECEIVER_APP_ID, autoJoinPolicy: C().AutoJoinPolicy.TAB_AND_ORIGIN_SCOPED });
  engine = new CastEngine({ remote, links: (ids) => post('/api/cast/links', { track_ids: ids }) });
  engine.onVolume = (v) => hooks.volume(v);
  engine.onUnreachable = () => toast(`${castStore.get().name || 'The speaker'} can't open songs from your server.`, 'error', 8000);
  getEngine().useCast(engine);
  const show = () => {
    if (session) return;
    const s = ctx.getCastState();
    castStore.set({ state: s === 'NO_DEVICES_AVAILABLE' ? 'none' : s === 'CONNECTING' ? 'connecting' : 'ready' });
  };
  ctx.addEventListener(F().CastContextEventType.CAST_STATE_CHANGED, show);
  ctx.addEventListener(F().CastContextEventType.SESSION_STATE_CHANGED, (e) => {
    if (e.sessionState === 'SESSION_STARTED') attach(e.session, true);
    else if (e.sessionState === 'SESSION_RESUMED') attach(e.session, false);
    else if (e.sessionState === 'SESSION_ENDED') detach(show);
  });
  show();
}

/** Opens Chrome's own list of speakers. Must run inside a click; Chrome lets it wait about 5 seconds after one. */
export async function castTo() {
  await loadCast();
  if (castStore.get().state === 'off') { toast("Couldn't load Google's Cast software. Check your connection and try again.", 'error'); return; }
  // just loaded: the first speakers take a moment to answer
  for (let i = 0; i < 15 && castStore.get().state === 'none'; i++) await new Promise((r) => setTimeout(r, 200));
  if (castStore.get().state === 'none') return;   // the picker says so
  try { await F().CastContext.getInstance().requestSession(); } catch (e) {
    if (e !== 'cancel') toast("Couldn't connect to the speaker.", 'error');
  }
}
export function stopCasting() { try { F().CastContext.getInstance().endCurrentSession(true); } catch { /* already gone */ } }

function attach(s, picked) {
  if (session === s) return;
  session = s;
  mem('1');
  engine.reset();
  castStore.set({ state: 'connected', name: s.getCastDevice()?.friendlyName || 'Speaker' });
  s.addEventListener(F().SessionEventType.MEDIA_SESSION, (e) => watch(e.mediaSession));
  s.addEventListener(F().SessionEventType.VOLUME_CHANGED, () => { const v = s.getVolume(); if (session === s && v != null) engine.onRemoteVolume(v); });
  getEngine().toCast();
  stopTicks = ticks(() => { engine.tick(); hooks.tick(); });
  hooks.connected(picked);
  const v = s.getVolume();
  if (v != null) engine.onRemoteVolume(v);
}
function detach(show) {
  if (!session) { show(); return; }
  session = null;
  mem('');
  stopTicks?.();
  getEngine().toLocal();
  media = null; lastKey = null; want = null; busy = false;
  show();
  hooks.disconnected();
}

/** Calls fn about once a second, in the background too. Returns a function that stops it. */
function ticks(fn) {
  try {
    const w = new Worker(new URL('./ticker.worker.js', import.meta.url));
    w.onmessage = fn;
    return () => w.terminate();
  } catch {
    const t = setInterval(fn, 1000);
    return () => clearInterval(t);
  }
}

// ---------------------------------------------------------------- the receiver
const keyOf = (m) => m?.customData?.songs || null;
const STATES = { PLAYING: 'playing', PAUSED: 'paused', BUFFERING: 'buffering', LOADING: 'buffering', IDLE: 'idle' };
const IDLES = { FINISHED: 'finished', ERROR: 'error', CANCELLED: 'stopped' };   // INTERRUPTED: by the next song sent here

function watch(m) {
  if (!m || m === media) return;
  media = m;
  m.addUpdateListener(() => { if (media === m) report(); });
  report();
}
function report() {
  if (!media) return;
  const key = keyOf(media.media);
  const state = STATES[media.playerState];
  if (!state) return;
  // someone else's music: ours was stopped
  if (!key && media.media && state !== 'idle') { if (lastKey) engine.onStatus({ key: lastKey, state: 'idle', idle: 'stopped' }); return; }
  if (key) lastKey = key;
  engine.onStatus({ key: key || lastKey, state, idle: state === 'idle' ? IDLES[media.idleReason] || 'none' : 'none' });
  fixQueue();
}
function item(i) {
  const M = C().media;
  const info = new M.MediaInfo(i.url, i.type);
  info.streamType = M.StreamType.BUFFERED;
  if (i.track.duration_ms) info.duration = i.track.duration_ms / 1000;
  info.customData = { songs: i.key };
  const meta = new M.MusicTrackMediaMetadata();
  meta.title = i.track.title;
  meta.artist = names(i.track);
  if (i.track.album?.title) meta.albumName = i.track.album.title;
  if (i.cover) meta.images = [new (C().Image)(i.cover)];
  info.metadata = meta;
  const q = new M.QueueItem(info);
  q.autoplay = true;
  q.preloadTime = 20;
  return q;
}
/** Makes the receiver's queue the current song and `want`, one change at a time (its item numbers come with a delay). */
function fixQueue() {
  const m = media;
  if (!m || busy || m.playerState === 'IDLE' || !keyOf(m.media) || !m.items) return;
  if (want && keyOf(m.media) === want.key) return;   // it has just started: the engine names the one after it next
  const rest = m.items.filter((x) => x.itemId !== m.currentItemId);
  const extra = rest.filter((x) => keyOf(x.media) !== want?.key).map((x) => x.itemId);
  const done = () => { busy = false; if (media === m) fixQueue(); };
  const failed = () => { busy = false; };   // the next status tries again
  const M = C().media;
  if (extra.length) { busy = true; m.queueRemoveItems(new M.QueueRemoveItemsRequest(extra), done, failed); } else if (want && !rest.some((x) => keyOf(x.media) === want.key)) {
    busy = true;
    m.queueInsertItems(new M.QueueInsertItemsRequest([item(want)]), done, failed);
  }
}
const quiet = () => {};
const remote = {
  load(items, positionMs, autoplay) {
    if (!session) return;
    want = items[1] || null; busy = false;
    const M = C().media;
    const queue = items.map(item);
    const req = new M.LoadRequest(queue[0].media);
    req.queueData = new M.QueueData();
    req.queueData.items = queue;
    req.queueData.startIndex = 0;
    req.queueData.startTime = positionMs / 1000;
    req.currentTime = positionMs / 1000;
    req.autoplay = autoplay;
    const s = session;
    s.loadMedia(req).then(() => { if (session === s) watch(s.getMediaSession()); }, (e) => {
      const code = e?.code || e;   // cancelled: another song was asked for meanwhile
      if (session === s && code !== 'cancel') engine.onStatus({ key: items[0].key, state: 'idle', idle: 'error' });
    });
  },
  setNext(i) { want = i; fixQueue(); },
  play() { media?.play(null, quiet, quiet); },
  pause() { media?.pause(null, quiet, quiet); },
  seek(ms) { if (!media) return; const r = new (C().media.SeekRequest)(); r.currentTime = ms / 1000; media.seek(r, quiet, quiet); },
  stop() { want = null; media?.stop(null, quiet, quiet); },
  position() { return media ? media.getEstimatedTime() * 1000 : 0; },
  setVolume(v) { session?.setVolume(v)?.catch?.(quiet); },
};
