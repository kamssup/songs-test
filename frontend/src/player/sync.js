// Device sync (Spotify-Connect style). The server holds authoritative state; only the active device plays audio.
import { createStore } from '../lib/store';
import { get, post, patch, put } from '../lib/api';
import { handleLibraryEvent } from '../lib/livesync';
import { applyJam, loadJam, jamStore } from '../lib/jam';
import { settingsStore, toast, toastError, announce, setOnline, getPrivateUntil, setPrivateUntil } from '../lib/stores';
import { isDownloaded } from '../lib/offline';
import { inDesktopApp } from '../lib/desktop';
import { getEngine } from './output';
import { onCast, resumeCast, stopCasting } from './cast-sdk';
import { peekNextIndex } from './queue';
import { numbered, addAt, shuffleTail, unshuffleTail } from './localqueue';
import { livePosition, tsToMs, backoffMs } from './sync-math';
import { updateMediaSession, bindMediaActions, setMediaPosition, setPlaybackState } from './mediasession';

export const playerStore = createStore({
  deviceId: null, deviceName: '', connected: false, state: null, devices: [], blocked: false, buffering: false, weak: false, skew: 0, sleep: null, ready: false,
  local: false, // offline: this device plays downloaded songs on its own until the server is back
});
const ps = () => playerStore.get();
const LSget = (k) => { try { return localStorage.getItem(k); } catch { return null; } };
const LSset = (k, v) => { try { localStorage.setItem(k, v); } catch { /* ignore */ } };

export function guessDevice() {
  if (inDesktopApp()) return { name: 'Songs app on Windows', type: 'computer' };
  const ua = navigator.userAgent || '';
  const os = /Android/.test(ua) ? 'Android' : /iPhone|iPad|iPod/.test(ua) ? 'iOS' : /Windows/.test(ua) ? 'Windows' : /Mac OS/.test(ua) ? 'macOS' : /CrOS/.test(ua) ? 'ChromeOS' : /Linux/.test(ua) ? 'Linux' : 'Device';
  const br = /Edg\//.test(ua) ? 'Edge' : /Firefox\//.test(ua) ? 'Firefox' : /Chrome\//.test(ua) ? 'Chrome' : /Safari\//.test(ua) ? 'Safari' : 'Browser';
  const type = /iPad|Tablet/.test(ua) ? 'tablet' : /Mobi|iPhone|Android/.test(ua) ? 'phone' : 'computer';
  return { name: `${br} on ${os}`, type };
}

export const isActive = (s = ps()) => !!s.state && !!s.deviceId && s.state.active_device_id === s.deviceId;

// ---------------------------------------------------------------- queue provider for the engine
// Shuffle is done by reordering the queue itself (on the server, or in localCmd when offline), so the queue is
// always in play order. The device just plays the next entry: what "Up next" shows is what plays, and the server
// agrees with the device about which song came next.
function qinfo() {
  const s = ps().state;
  if (!s || !s.queue) return null;
  return { queue: s.queue, index: s.queue_index ?? -1, repeat: s.repeat || 'off' };
}
function upcomingIndex(q) {
  if (!ps().local) return peekNextIndex({ length: q.queue.length, index: q.index, repeat: q.repeat });
  if (q.repeat === 'one' && playable(q.queue[q.index]?.track)) return q.index;
  for (let offset = 1; offset <= q.queue.length; offset++) {
    let i = q.index + offset;
    if (i >= q.queue.length) {
      if (q.repeat !== 'all') return null;
      i %= q.queue.length;
    }
    if (playable(q.queue[i]?.track)) return i;
  }
  return null;
}
const provider = {
  peek() {
    const q = qinfo();
    if (!q || q.index < 0) return null;
    const i = upcomingIndex(q);
    if (i == null || !q.queue[i]) return null;
    return { track: q.queue[i].track, index: i, qid: q.queue[i].qid };
  },
  commit() {
    const q = qinfo();
    if (!q || q.index < 0) return null;
    const i = upcomingIndex(q);
    if (i == null || !q.queue[i]) return null;
    const e = q.queue[i];
    const fromQid = q.queue[q.index]?.qid;   // the entry that ended, named before the index moves (a song may be queued twice in a row)
    patchState({ queue_index: i, track: e.track, position_ms: 0, server_ts: nowServer(), is_playing: true });
    return { track: e.track, index: i, qid: e.qid, fromQid };
  },
};

const nowServer = () => Date.now() + ps().skew;
function patchState(p) {
  const s = ps().state;
  if (!s) return;
  playerStore.set({ state: { ...s, ...p } });
}

// ---------------------------------------------------------------- state application
let lastVersion = -1;
let lastAdvance = { at: 0, prevId: null, base: null, waiting: false };
// Heartbeats and progress reports are numbered within this page load (rs), so the server can drop one that arrives
// after a newer one (a 5 s report after a 15 s one) instead of moving the position back.
const reportSession = Math.random().toString(36).slice(2, 12) + Date.now().toString(36);
let reportSeq = 0;
export function stampReport(body) { body.rs = reportSession; body.seq = ++reportSeq; return body; }
export function applyState(raw, { local = false } = {}) {
  if (!raw) return;
  const s = raw.state || raw;
  if (!s || typeof s !== 'object' || s.unchanged || !('queue' in s || 'track' in s || 'active_device_id' in s)) return;
  const st = { ...s, server_ts: tsToMs(s.server_ts) };
  const old = ps().state;
  if (!local && typeof st.version === 'number' && old && typeof old.version === 'number' && st.version < old.version) return;
  playerStore.set({ state: st, devices: st.devices || ps().devices });
  remember((st.queue || []).map((e) => e.track));
  lastVersion = st.version ?? lastVersion;
  reconcile(old, st);
  if (!old || old.track?.id !== st.track?.id) {
    updateMediaSession(st.track, st.is_playing);
    if (st.track) announce(`Now playing ${st.track.title} by ${st.track.artist?.name || 'unknown artist'}`);
  } else if (old.is_playing !== st.is_playing) updateMediaSession(st.track, st.is_playing);
}

// A song tapped on this device starts at once, before the server answers (see startHere). Until the server's
// state shows that song, older states (sent before the tap) must not stop it or switch back.
let pending = null;
const PENDING_MS = 8000;

function reconcile(old, s) {
  const eng = getEngine();
  const me = ps().deviceId;
  if (!me) return;
  if (pending) {
    if (s.track && s.track.id === pending.id && s.active_device_id === me) pending = null;
    else if (Date.now() - pending.at < PENDING_MS) return;
    else pending = null;
  }
  if (s.active_device_id !== me) {
    if (eng.track) { eng.stop(); }
    return;
  }
  const dev = (s.devices || []).find((d) => d.id === me);
  const vol = dev && dev.volume != null ? dev.volume : s.volume;
  if (vol != null) eng.setVolume(vol / 100);
  if (!s.track) { if (eng.track) eng.stop(); return; }
  const now = Date.now();
  const expected = livePosition(s, now, ps().skew);
  if (!eng.track || eng.track.id !== s.track.id) {
    // The server has not caught up with our auto-advance yet. A skip, seek or pause made since then (on another device)
    // is newer than the song's end, so that state is followed even when it goes back to the song that ended.
    const behind = (now - lastAdvance.at < 4000 || lastAdvance.waiting) && s.track.id === lastAdvance.prevId;
    if (eng.track && behind && !commandedSince(lastAdvance.base, s)) return;
    logPlay(eng.track, eng.meter.current(), false);
    eng.load(s.track, { position: s.is_playing ? expected : s.position_ms || 0, autoplay: !!s.is_playing });
    return;
  }
  // The intent, not the element: a song still being found is paused on the element but set to start, and a Pause
  // then must still reach the engine or the song starts once found while the controls show Play.
  if (s.is_playing && !eng.intendsPlay) eng.play();
  else if (!s.is_playing && eng.intendsPlay) eng.pause();
  const local = eng.getPosition();
  const want = s.is_playing ? expected : (s.position_ms || 0);
  if (shouldSeek(old, s, local, want, ps().buffering)) eng.seek(want);
}

/** Whether someone moved, paused or skipped the player after `base` (a song ending by itself raises only seek_id). */
export function commandedSince(base, s) {
  return !!base && ((s.control_id ?? 0) > (base.control_id ?? 0) || (s.seek_id ?? 0) > (base.seek_id ?? 0));
}

/**
 * Whether the playing device should jump to the server's position. Only for a real seek (someone moved the position
 * on purpose, and the server raises seek_id for that), never because this device is a little behind the server's
 * estimate: while a song loads on a slow connection the estimate runs ahead, and jumping to it threw the loaded audio
 * away and started loading again, so the song stalled over and over. Servers without seek_id get the old rule, but
 * not while loading and only for a bigger gap.
 */
export function shouldSeek(old, s, local, want, buffering) {
  const gap = Math.abs(local - want);
  if (s.seek_id != null && old && old.seek_id != null) return s.seek_id !== old.seek_id && gap > 1500;
  if (s.seek_id != null && !old) return false;
  if (buffering) return false;
  if (old && old.version === s.version) return false;
  return gap > (s.is_playing ? 4000 : 400);
}

// ---------------------------------------------------------------- history
/** A private session (Settings > Privacy) ends by itself six hours after it starts. */
export const PRIVATE_MS = 6 * 60 * 60 * 1000;
export function privateUntil() { return getPrivateUntil(); }
export function privateSession() { return privateUntil() > Date.now(); }
export function setPrivateSession(on) {
  const until = on ? Date.now() + PRIVATE_MS : 0;
  setPrivateUntil(until);
  // Shared with the phone app, which keeps plays private too.
  put('/api/settings', { privateUntil: until }).catch(() => {});
}
const logged = new Set();
/**
 * Adds a play to history. `played` is what the engine measured for that play ({ ms, occ }): the time the audio really
 * played, so seeking ahead doesn't count as listening, and which play it was, so a song played twice counts twice
 * while the same play is never sent twice.
 */
export function logPlay(track, played, completed, send = (b) => post('/api/history', b).catch(() => {})) {
  if (!track || !played || (played.track && played.track.id !== track.id)) return false;
  const ms = Math.max(0, Math.round(played.ms || 0));
  const dur = track.duration_ms || 0;
  // Counted after 30 s or half the song; a finished song counts if most of it was heard.
  if (!(ms >= 30000 || (dur && ms >= dur * 0.5))) return false;
  if (privateSession()) return false; // a private session keeps plays out of stats and history
  const key = `${track.id}:${played.occ}`;
  if (logged.has(key)) return false;
  logged.add(key);
  send({ track_id: track.id, ms_played: dur ? Math.min(ms, dur) : ms, completed: !!completed });
  return true;
}

// ---------------------------------------------------------------- commands
// Queue changes go to the server one after another, in the order they were made. Sent side by side, two quick
// "Add to queue" taps could reach the server in either order and the songs landed the wrong way round.
let queueEdits = Promise.resolve();
export function cmd(name, args = {}, offlineArgs = args) {
  if (!name.startsWith('queue_')) return sendCmd(name, args, offlineArgs);
  const run = queueEdits.then(() => sendCmd(name, args, offlineArgs));
  queueEdits = run.catch(() => null);
  return run;
}

async function sendCmd(name, args, offlineArgs) {
  if (!started) return null;
  if (ps().local) return localCmd(name, offlineArgs);
  const generation = sessionGeneration;
  const { deviceId } = ps();
  if (!deviceId) { toast('Player is still starting. Try again in a moment.'); return null; }
  const mine = name === 'play' ? pending : null;   // the song this command started here (see startHere)
  try {
    const r = await post('/api/player/command', { device_id: deviceId, cmd: name, ...args });
    if (generation !== sessionGeneration) return null;
    // The answer ends the wait for the server, whatever it says. When it is older than a state that came meanwhile
    // (another device changed the song right after), follow that state: nothing else would bring it up again.
    const held = mine && pending === mine;
    if (held) pending = null;
    const before = ps().state;
    if (r && (r.state || r.queue || 'is_playing' in r)) applyState(r);
    if (held && before && ps().state === before) reconcile(before, before);
    return r;
  } catch (e) {
    if (generation !== sessionGeneration) return null;
    pending = null;
    if (e && e.status === 0) { enterLocal(); return localCmd(name, offlineArgs); }
    toastError(e);
    resync();
    return null;
  }
}

// ---------------------------------------------------------------- offline (local) playback
// Every track object the app has shown, so an offline "play" with track ids can find the songs.
const known = new Map();
function remember(list) { (list || []).forEach((t) => { if (t && t.id != null) known.set(t.id, t); }); }
const playable = (t) => !!t && (isDownloaded(t.id) || getEngine().track?.id === t.id);
let qn = 0;
// source: 'context' for the list's songs, 'queue' for songs added to the queue (the same words the server uses)
const entry = (t, source = 'context') => ({ qid: `local-${Date.now().toString(36)}-${qn++}`, track: t, source });
function emptyState(me) {
  return { active_device_id: me, track: null, position_ms: 0, server_ts: nowServer(), is_playing: false, volume: 70, shuffle: false, repeat: 'off',
    queue: [], queue_index: -1, context: null, devices: [], version: 0 };
}
function enterLocal() {
  if (ps().local) return;
  clearTimeout(reconnectTimer);
  if (es) { es.close(); es = null; }
  const me = ps().deviceId || LSget('gs.device') || 'this-device';
  const old = ps().state;
  const mine = old && old.active_device_id === me;
  const eng = getEngine();
  const st = old ? { ...old, active_device_id: me, is_playing: mine ? !!old.is_playing : false, position_ms: mine && eng.track ? eng.getPosition() : old.position_ms || 0, server_ts: nowServer() } : emptyState(me);
  st.devices = [{ id: me, name: ps().deviceName || guessDevice().name, type: guessDevice().type, online: true, volume: st.volume ?? 70, active: true }];
  playerStore.set({ local: true, deviceId: me, state: st, devices: st.devices, connected: false, ready: true });
  setOnline(false);
  addListeners();
  toast("You're offline. Downloaded songs keep playing on this device.");
  scheduleReconnect();
}
function setLocal(p) {
  const old = ps().state || emptyState(ps().deviceId);
  const next = { ...old, ...p, server_ts: nowServer() };
  playerStore.set({ state: next });
  reconcile(old, next);
  if (old.track?.id !== next.track?.id || old.is_playing !== next.is_playing) updateMediaSession(next.track, next.is_playing);
  return next;
}
/** The items of `raw` that pass `keep`, and where the picked occurrence (`index` in raw) ended up. When the picked one
 *  is dropped, the next one that stays is picked (or the last), and `gone` says to start it from the beginning. */
export function pickPlayable(raw, index, keep) {
  const list = []; let at = -1; let gone = false;
  raw.forEach((x, j) => {
    if (!keep(x)) return;
    if (at < 0 && j >= index) { at = list.length; gone = j !== index; }
    list.push(x);
  });
  if (at < 0) { at = Math.max(0, list.length - 1); gone = true; }
  return { list, index: at, gone };
}

function localCmd(name, a = {}) {
  const s = ps().state || emptyState(ps().deviceId);
  const q = s.queue || [];
  const idx = s.queue_index ?? -1;
  const eng = getEngine();
  const pos = () => (eng.track ? eng.getPosition() : s.position_ms || 0);
  const go = (i) => (i == null || !q[i] ? null : setLocal({ queue_index: i, track: q[i].track, position_ms: 0, is_playing: true }));
  const step = (dir) => {
    // skip songs that are not on this device
    for (let k = 1; k <= q.length; k++) {
      let i = idx + dir * k;
      if (s.repeat === 'all') i = (i + q.length) % q.length; else if (i < 0 || i >= q.length) return null;
      if (playable(q[i].track)) return i;
    }
    return null;
  };
  switch (name) {
    case 'play': {
      // Keep each song's place in the list as asked, so the picked occurrence plays even when songs before it
      // (or duplicates of it) aren't on this device.
      const raw = (a.track_ids || []).map((id) => known.get(id) || null);
      if (!raw.some(Boolean)) { toast("You're offline. Open Downloads to play the songs saved on this device."); return null; }
      const keep = pickPlayable(raw, a.index || 0, (t) => !!t && playable(t));
      if (!keep.list.length) { toast("That song isn't downloaded, so it can't play offline."); return null; }
      const list = keep.list;
      if (a.shuffle) {
        // like the server: a random first song (unless one was picked), the rest mixed after it
        const order = numbered(list.map((t) => entry(t)));
        const first = a.index != null ? keep.index : Math.floor(Math.random() * order.length);
        const rest = order.filter((_, k) => k !== first);
        for (let k = rest.length - 1; k > 0; k--) { const j = Math.floor(Math.random() * (k + 1)); [rest[k], rest[j]] = [rest[j], rest[k]]; }
        const mixed = [order[first], ...rest];
        return setLocal({ queue: mixed, queue_index: 0, track: mixed[0].track, position_ms: 0, is_playing: true, shuffle: true, shuffle_mode: 'on', context: a.context || null });
      }
      const i = keep.index;
      return setLocal({ queue: numbered(list.map((t) => entry(t))), queue_index: i, track: list[i], position_ms: keep.gone ? 0 : a.position_ms || 0, is_playing: true, context: a.context || null });
    }
    case 'pause': return setLocal({ is_playing: false, position_ms: pos() });
    case 'resume': return s.track ? setLocal({ is_playing: true, position_ms: pos() }) : null;
    case 'toggle': return s.track ? setLocal({ is_playing: !s.is_playing, position_ms: pos() }) : null;
    case 'next': { const i = step(1); if (i == null) { setLocal({ is_playing: false }); return null; } return go(i); }
    case 'prev': { const i = step(-1); return i == null ? setLocal({ position_ms: 0 }) : go(i); }
    case 'seek': return setLocal({ position_ms: a.position_ms || 0 });
    case 'volume': {
      const v = a.value ?? s.volume;
      eng.setVolume(v / 100);
      return setLocal({ volume: v, devices: (s.devices || []).map((d) => ({ ...d, volume: v })) });
    }
    case 'shuffle': {
      // like the server: turning shuffle on mixes the songs after the current one (offline there are no suggestions,
      // so Smart Shuffle shuffles the downloaded songs)
      const mode = a.mode || (a.value ? 'on' : 'off');
      const was = shuffleMode(s) !== 'off';
      if (mode !== 'off' && !was && q.length > 2) return setLocal({ shuffle: true, shuffle_mode: mode, queue: shuffleTail(q, idx) });
      if (mode === 'off' && was && q.length > 2) return setLocal({ shuffle: false, shuffle_mode: 'off', queue: unshuffleTail(q, idx) });
      return setLocal({ shuffle: mode !== 'off', shuffle_mode: mode });
    }
    case 'repeat': return setLocal({ repeat: a.value || 'off' });
    case 'queue_add': {
      const add = (a.track_ids || []).map((id) => known.get(id)).filter(playable).map((t) => entry(t, 'queue'));
      if (!add.length) { toast("Only downloaded songs can be queued while offline."); return null; }
      const at = addAt(q, idx, !!a.next);
      return setLocal({ queue: [...q.slice(0, at), ...add, ...q.slice(at)] });
    }
    case 'queue_remove': {
      const at = q.findIndex((e) => e.qid === a.qid);
      if (at < 0 || at === idx) return null;
      return setLocal({ queue: q.filter((e) => e.qid !== a.qid), queue_index: at < idx ? idx - 1 : idx });
    }
    case 'queue_move': {
      const from = q.findIndex((e) => e.qid === a.qid);
      if (from < 0) return null;
      const n = q.slice(); const [x] = n.splice(from, 1); n.splice(a.to_index, 0, x);
      const cur = q[idx]?.qid;
      return setLocal({ queue: n, queue_index: Math.max(0, n.findIndex((e) => e.qid === cur)) });
    }
    case 'queue_clear':
      if (a.added_only) return setLocal({ queue: [...q.slice(0, idx + 1), ...q.slice(idx + 1).filter((e) => e.source !== 'queue')] });
      return setLocal({ queue: q[idx] ? [q[idx]] : [], queue_index: q[idx] ? 0 : -1 });
    case 'transfer': toast("You're offline: playback stays on this device."); return null;
    default: return null;
  }
}

// Back online: hand the offline queue and position to the server, then carry on as usual.
let reconnectTimer2 = null;
function scheduleReconnect() {
  clearInterval(reconnectTimer2);
  reconnectTimer2 = setInterval(() => { if (navigator.onLine !== false) tryLeaveLocal(); }, 15000);
}
let leaving = false;
async function tryLeaveLocal() {
  if (!started || !ps().local || leaving) return;
  const generation = sessionGeneration;
  leaving = true;
  try {
    await register();
    if (generation !== sessionGeneration) return;
    const s = ps().state;
    const eng = getEngine();
    let handoff;
    const live = await get('/api/player/state');
    if (generation !== sessionGeneration) return;
    // A tab that was only the remote, or is paused while another device plays, has nothing to hand over: taking the
    // player here would stop the music there. It follows the server again.
    const elsewhere = !!live.is_playing && !!live.active_device_id && live.active_device_id !== ps().deviceId;
    if (s && s.track && s.queue?.length && eng.track && (s.is_playing || !elsewhere)) {
      // keep_order: the offline queue is already in play order (shuffled or not), so the server must not mix it again
      handoff = await post('/api/player/command', { device_id: ps().deviceId, cmd: 'play', target_device_id: ps().deviceId, keep_order: true,
        track_ids: s.queue.map((e) => e.track.id), index: Math.max(0, s.queue_index), position_ms: eng.track ? eng.getPosition() : s.position_ms || 0,
        // which songs were added to the queue, each song's place in its list, and repeat and shuffle, so they survive
        sources: s.queue.map((e) => (e.source === 'queue' ? 'queue' : 'context')), orders: s.queue.map((e) => (Number.isInteger(e.o) ? e.o : null)),
        repeat: s.repeat || 'off', shuffle_mode: shuffleMode(s) });
      if (generation !== sessionGeneration) return;
      if (!s.is_playing) handoff = await post('/api/player/command', { device_id: ps().deviceId, cmd: 'pause' });
    } else {
      handoff = live;
      // never start this tab by surprise
      if (live.active_device_id === ps().deviceId && live.is_playing) handoff = await post('/api/player/command', { device_id: ps().deviceId, cmd: 'pause' });
    }
    if (generation !== sessionGeneration) return;
    // Keep the local queue until the complete handoff succeeds. A failed write must be retried.
    playerStore.set({ local: false });
    clearInterval(reconnectTimer2);
    setOnline(true);
    if (handoff) applyState(handoff, { local: true });
    connect();
    if (!hb) startTimers();
    await resync();
    toast('Back online');
  } catch {
    if (generation === sessionGeneration && ps().local) {
      // Registration can assign a new ID before the handoff fails.
      const local = ps().state;
      if (local && local.active_device_id !== ps().deviceId) {
        const devices = (local.devices || []).map((d) => ({ ...d, id: ps().deviceId }));
        playerStore.set({ state: { ...local, active_device_id: ps().deviceId, devices }, devices });
      }
      setOnline(false);
      scheduleReconnect();
    }
  } finally { leaving = false; }
}
function optimistic(p) {
  patchState({ ...p, server_ts: nowServer() });
  reconcile(ps().state, ps().state);
  if ('is_playing' in p) setPlaybackState(!!p.is_playing, !!ps().state?.track);
}

export function togglePlay() {
  const s = ps().state;
  if (!s || !s.track) return;
  if (!s.active_device_id && s.track) { return resumeHere(); }
  const act = (s.devices || ps().devices || []).find((d) => d.id === s.active_device_id);
  if (s.active_device_id !== ps().deviceId && act && act.online === false) return resumeHere(); // the other device went away
  const playing = livePlaying();
  const me = isActive();
  if (me) {
    const eng = getEngine();
    optimistic({ is_playing: !playing, position_ms: eng.getPosition() });
  } else patchState({ is_playing: !playing });
  return cmd(playing ? 'pause' : 'resume');
}
export const livePlaying = () => { const s = ps().state; return !!s && !!s.track && !!s.is_playing; };
export function next() { return cmd('next'); }
export function prev() {
  const eng = getEngine();
  if (isActive() && eng.getPosition() > 3000) return seekTo(0);
  return cmd('prev');
}
export function seekTo(ms) {
  const s = ps().state;
  if (!s || !s.track) return;
  ms = Math.max(0, Math.min(ms, s.track.duration_ms || ms));
  if (isActive()) getEngine().seek(ms);
  patchState({ position_ms: ms, server_ts: nowServer() });
  return cmd('seek', { position_ms: ms });
}
export function seekBy(delta) { return seekTo(currentPosition() + delta); }
export function setVolume(v, targetId) {
  v = Math.max(0, Math.min(100, Math.round(v)));
  const s = ps().state;
  const tgt = targetId || s?.active_device_id || ps().deviceId;
  if (s) {
    const devices = (s.devices || []).map((d) => (d.id === tgt ? { ...d, volume: v } : d));
    patchState({ devices, ...(tgt === s.active_device_id ? { volume: v } : {}) });
    if (tgt === ps().deviceId && isActive()) getEngine().setVolume(v / 100);
    playerStore.set({ devices });
  }
  return cmd('volume', { value: v, target_device_id: tgt });
}
export function toggleMute() {
  const s = ps().state;
  const cur = deviceVolume();
  if (cur > 0) { lastVol = cur; return setVolume(0); }
  return setVolume(lastVol || 60);
  // eslint-disable-next-line no-unreachable
  void s;
}
let lastVol = 60;
export function deviceVolume() {
  const s = ps().state;
  if (!s) return 60;
  const d = (s.devices || []).find((x) => x.id === s.active_device_id) || (s.devices || []).find((x) => x.id === ps().deviceId);
  return d && d.volume != null ? d.volume : s.volume ?? 60;
}
/** The shuffle mode: "off", "on" or "smart" (Smart Shuffle mixes in songs that fit, marked in the queue). */
export function shuffleMode(s = ps().state) {
  if (!s) return 'off';
  if (s.shuffle_mode) return s.shuffle_mode;
  return s.shuffle ? 'on' : 'off';
}
/** Shuffle is on or off. (A player left in Smart Shuffle by an older app counts as on, and the next tap turns it off.) */
export const shuffleOn = (s = ps().state) => shuffleMode(s) !== 'off';
export const SHUFFLE_LABEL = { off: 'Shuffle off', on: 'Shuffle on', smart: 'Shuffle on' };
/** The shuffle button: on, then off. */
export function cycleShuffle() {
  const mode = shuffleOn() ? 'off' : 'on';
  if (!ps().local) patchState({ shuffle: mode === 'on', shuffle_mode: mode });
  announce(SHUFFLE_LABEL[mode]);
  toast(SHUFFLE_LABEL[mode], 'info', 2000);
  return cmd('shuffle', { mode, value: mode === 'on' });
}
export const toggleShuffle = cycleShuffle;
export function cycleRepeat() {
  const cur = ps().state?.repeat || 'off';
  const v = cur === 'off' ? 'all' : cur === 'all' ? 'one' : 'off';
  patchState({ repeat: v });
  return cmd('repeat', { value: v });
}
export function removeFromQueue(qid) {
  const s = ps().state;
  if (s && !ps().local) {
    const at = s.queue.findIndex((e) => e.qid === qid);
    if (at >= 0 && at !== s.queue_index) patchState({ queue: s.queue.filter((e) => e.qid !== qid), queue_index: at < s.queue_index ? s.queue_index - 1 : s.queue_index });
  }
  return cmd('queue_remove', { qid });
}
export function moveInQueue(qid, to_index) {
  const s = ps().state;
  if (s) {
    const from = s.queue.findIndex((e) => e.qid === qid);
    if (from >= 0) {
      const q = s.queue.slice();
      const [x] = q.splice(from, 1);
      q.splice(to_index, 0, x);
      const cur = s.queue[s.queue_index]?.qid;
      patchState({ queue: q, queue_index: Math.max(0, q.findIndex((e) => e.qid === cur)) });
    }
  }
  return cmd('queue_move', { qid, to_index });
}
/** Clears what comes next; with [addedOnly], only the songs someone added ("Clear queue"), and the list carries on. */
export function clearQueue(addedOnly = false) {
  const s = ps().state;
  if (s && addedOnly && !ps().local) patchState({ queue: [...s.queue.slice(0, s.queue_index + 1), ...s.queue.slice(s.queue_index + 1).filter((e) => e.source !== 'queue')] });
  return cmd('queue_clear', addedOnly ? { added_only: true } : {});
}
export function addToQueue(tracks, nextUp = false) {
  const list = (Array.isArray(tracks) ? tracks : [tracks]).filter(Boolean);
  remember(list);
  const ids = list.map((t) => t.id);
  if (!ids.length) return null;
  return Promise.resolve(cmd('queue_add', { track_ids: ids, next: nextUp })).then((result) => {
    if (result) toast(nextUp ? 'Playing next' : 'Added to queue');
    return result;
  });
}
// Where a new "play" goes. While another device plays, this one is its remote: a song picked here changes the music
// there (null: the server keeps it on the playing device, or plays here if that device just went away). A device
// picked in the device picker is named outright. With nothing playing, a click plays on this device.
const SSget = (k) => { try { return sessionStorage.getItem(k); } catch { return null; } };
const SSset = (k, v) => { try { if (v) sessionStorage.setItem(k, v); else sessionStorage.removeItem(k); } catch { /* ignore */ } };
let remoteTarget = SSget('gs.remote');
function setRemote(id) { remoteTarget = id && id !== ps().deviceId ? id : null; SSset('gs.remote', remoteTarget); }
export function playTarget() {
  const s = ps().state;
  const me = ps().deviceId;
  if (remoteTarget && s && s.active_device_id === remoteTarget) {
    const d = (s.devices || ps().devices || []).find((x) => x.id === remoteTarget);
    if (!d || d.online !== false) return remoteTarget;
  }
  if (remoteTarget && s && s.active_device_id !== remoteTarget) setRemote(null);
  if (s && s.is_playing && s.track && s.active_device_id && s.active_device_id !== me) {
    const d = (s.devices || ps().devices || []).find((x) => x.id === s.active_device_id);
    if (d && d.online !== false) return null;
  }
  return me;
}
const targetArgs = (target) => (target ? { target_device_id: target } : { follow_active: true });

/** Starts the tapped song on this device straight away, while the server is told. Skipped when another device
 *  plays, in a Jam (the server decides there) and when the song is not known yet. */
function startHere(track, target) {
  const me = ps().deviceId;
  if (!track || track.id == null || !me || target !== me || jamStore.get().active) return;
  const eng = getEngine();
  if (eng.track && eng.track.id !== track.id) logPlay(eng.track, eng.meter.current(), false);
  pending = { id: track.id, at: Date.now() };
  eng.load(track, { position: 0, autoplay: true });
}

export function playTracks(tracks, index = 0, context = null) {
  if (!tracks || !tracks.length) return;
  remember(tracks);
  if (ps().local) return localCmd('play', { track_ids: tracks.map((t) => t.id), index, context });
  const target = playTarget();
  startHere(tracks[index], target);
  const base = targetArgs(target);
  if (context && context.id != null && context.type) return cmd('play', { ...base, context: { type: context.type, id: context.id }, index }, { track_ids: tracks.map((t) => t.id), index, context });
  const [lo, hi] = playWindow(tracks.length, index);
  return cmd('play', { ...base, track_ids: tracks.slice(lo, hi).map((t) => t.id), index: index - lo, context: context || undefined });
}
/** Which part of a long list goes to the queue (it holds 500): up to 50 songs before the picked one, and the window
 *  filled from the rest, so a list of 500 played from its first song sends all 500. */
export function playWindow(length, index, size = 500, before = 50) {
  let lo = Math.max(0, index - before);
  const hi = Math.min(length, lo + size);
  lo = Math.max(0, Math.min(lo, hi - size));
  return [lo, hi];
}
/** Play an album, playlist, artist... by reference. `tracks` (when the page has them) lets it work offline too. */
export function playContext(type, id, index = 0, title, tracks, first) {
  if (tracks && tracks.length) remember(tracks);
  if (ps().local) return localCmd('play', { track_ids: (tracks || []).map((t) => t.id), index, context: { type, id, title } });
  const target = playTarget();
  startHere(first || (tracks && tracks[index]), target);
  return cmd('play', { ...targetArgs(target), context: { type, id, title }, index }, { track_ids: (tracks || []).map((t) => t.id), index, context: { type, id, title } });
}
/** Shuffle a list of tracks (used for "Shuffle" buttons): turns shuffle on and starts at a random song. */
export async function shuffleTracks(tracks, context = null) {
  if (!tracks || !tracks.length) return null;
  if (context && context.id != null && context.type) return shuffleContext(context.type, context.id, context.title, tracks);
  remember(tracks);
  const ids = tracks.map((t) => t.id);
  if (ps().local) return localCmd('play', { track_ids: ids, shuffle: true });
  // one command: shuffle on, a random first song, the rest mixed (the server picks, so every device agrees)
  return cmd('play', { ...targetArgs(playTarget()), track_ids: ids, shuffle: true }, { track_ids: ids, shuffle: true });
}
/** Shuffle a whole album, playlist, artist, Liked Songs or All songs by reference. Always returns a promise. */
export async function shuffleContext(type, id, title, tracks) {
  if (tracks && tracks.length) remember(tracks);
  const offline = { track_ids: (tracks || []).map((t) => t.id), shuffle: true, context: { type, id, title } };
  if (ps().local) return localCmd('play', offline);
  return cmd('play', { ...targetArgs(playTarget()), context: { type, id, title }, shuffle: true }, offline);
}
export function playTrackNow(track) { return playTracks([track], 0); }
export function transferTo(id) { setRemote(id); return cmd('transfer', { target_device_id: id }); }
export async function resumeHere() {
  const me = ps().deviceId;
  setRemote(null);
  await cmd('transfer', { target_device_id: me });
  return cmd('resume', { target_device_id: me });
}
export async function renameDevice(name) {
  const { deviceId } = ps();
  LSset('gs.devname', name);
  playerStore.set({ deviceName: name });
  try { await patch(`/api/devices/${deviceId}`, { name }); } catch (e) { toastError(e); }
}

export function currentPosition() {
  const s = ps().state;
  if (!s) return 0;
  if (isActive() && getEngine().track) return getEngine().getPosition();
  return livePosition(s, Date.now(), ps().skew);
}

// ---------------------------------------------------------------- realtime
let sessionGeneration = 0;
let es = null, attempt = 0, lastEvent = 0, watchdog = null, hb = null, repTimer = null, reconnectTimer = null, started = false, listenersOn = false;

export async function resync() {
  if (!started || ps().local) return;
  const generation = sessionGeneration;
  try { const s = await get('/api/player/state'); if (generation === sessionGeneration) applyState(s); } catch { /* offline */ }
  loadJam();
}

// Each browser tab is its own device. Two tabs that shared one id would both think they are the active
// device and play the same song twice, out of step. A Web Lock held for the life of the tab claims an id.
const heldLocks = new Set();
async function claim(id) {
  if (!id) return false;
  if (heldLocks.has(id)) return true;
  const locks = typeof navigator !== 'undefined' && navigator.locks;
  if (!locks || !locks.request) return true;
  return new Promise((resolve) => {
    locks.request(`gs.device.${id}`, { ifAvailable: true }, (lock) => {
      if (!lock) { resolve(false); return undefined; }
      heldLocks.add(id);
      resolve(true);
      return new Promise(() => {}); // keep the lock until the tab closes
    }).catch(() => resolve(true));
  });
}
async function pickDeviceId() {
  for (const id of [SSget('gs.device'), LSget('gs.device')]) if (id && await claim(id)) return id;
  return undefined;
}
async function register() {
  if (!started) return;
  const generation = sessionGeneration;
  const g = guessDevice();
  const name = LSget('gs.devname') || g.name;
  const id = ps().deviceId && heldLocks.has(ps().deviceId) ? ps().deviceId : await pickDeviceId();
  if (generation !== sessionGeneration) return;
  const r = await post('/api/devices/register', { id, name, type: g.type });
  const did = r.device_id || r.id;
  if (did !== id) await claim(did);
  if (generation !== sessionGeneration) return;
  SSset('gs.device', did);
  LSset('gs.device', did);
  playerStore.set({ deviceId: did, deviceName: r.name || name });
  return did;
}

function connect() {
  if (!started || !ps().deviceId) return;
  clearTimeout(reconnectTimer);
  if (es) es.close();
  const id = ps().deviceId;
  const source = new EventSource(`/api/realtime?device_id=${encodeURIComponent(id)}`);
  es = source;
  lastEvent = Date.now();
  source.onopen = () => { if (es !== source) return; attempt = 0; playerStore.set({ connected: true }); resync(); };
  const js = (e) => { try { return JSON.parse(e.data); } catch { return null; } };
  source.addEventListener('state', (e) => { if (es !== source) return; lastEvent = Date.now(); applyState(js(e)); });
  source.addEventListener('devices', (e) => {
    if (es !== source) return;
    lastEvent = Date.now();
    const d = js(e);
    const list = Array.isArray(d) ? d : d?.devices;
    if (list) { playerStore.set({ devices: list }); const s = ps().state; if (s) playerStore.set({ state: { ...s, devices: list } }); }
  });
  source.addEventListener('device_command', (e) => {
    if (es !== source) return;
    lastEvent = Date.now();
    const c = js(e);
    const v = c && (c.args?.value ?? c.value);
    if (c && c.cmd === 'volume' && v != null && isActive()) getEngine().setVolume(v / 100);
  });
  source.addEventListener('jam', (e) => { if (es !== source) return; lastEvent = Date.now(); applyJam(js(e)); });
  source.addEventListener('library', (e) => { if (es !== source) return; lastEvent = Date.now(); handleLibraryEvent(js(e), ps().deviceId); });
  source.addEventListener('toast', (e) => { if (es !== source) return; lastEvent = Date.now(); const d = js(e); toast(d?.message || d?.text || String(d || '')); });
  source.addEventListener('ping', (e) => {
    if (es !== source) return;
    lastEvent = Date.now();
    const d = js(e);
    const t = tsToMs(d && (d.ts ?? d.server_ts ?? d.time));
    if (t) { const sk = t - Date.now(); if (Math.abs(sk) < 300000) playerStore.set({ skew: Math.round(ps().skew * 0.6 + sk * 0.4) }); }
  });
  source.onerror = () => {
    if (es !== source) return;
    source.close(); es = null;
    playerStore.set({ connected: false });
    if (!started || ps().local) return;
    reconnectTimer = setTimeout(async () => { try { await register(); } catch { /* retry */ } connect(); }, backoffMs(attempt++, 1000, 20000));
  };
}

function wireEngine() {
  const eng = getEngine();
  eng.provider = provider;
  const applySettings = () => { const s = settingsStore.get(); eng.configure({ crossfade: s.crossfade, gapless: s.gapless, normalize: s.normalize, quality: s.quality }); };
  applySettings();
  settingsStore.subscribe(applySettings);
  let skips = 0;
  eng.h = {
    onStatus: (st) => {
      const weak = !!st.weak;
      if (weak && !ps().weak) toast("Weak connection. The song carries on as soon as it loads.", 'info', 5000);
      playerStore.set({ buffering: !!st.buffering, weak });
    },
    onBlocked: (b) => playerStore.set({ blocked: b }),
    onProgress: (pos, dur) => setMediaPositionThrottled(pos, dur),
    onAdvance: (info, o = {}) => {
      // `from` is the song that just finished. The server moves on only when told which song ended.
      const prev = o.from || lastTrackLogged;
      lastAdvance = { at: Date.now(), prevId: prev?.id, base: ps().state, waiting: true };
      if (prev) logPlay(prev, o.played, true);
      lastTrackLogged = info.track;
      skips = 0;
      reportNow(advanceReport(prev, info));
      updateMediaSession(info.track, true);
      announce(`Now playing ${info.track.title} by ${info.track.artist?.name || 'unknown artist'}`);
    },
    onTrack: (t) => { if (!lastTrackLogged || lastTrackLogged.id !== t.id) lastTrackLogged = t; },
    onQueueEnd: (t, played) => {
      logPlay(t, played, true);
      // offline there is no server to tell: the player itself shows the end, stopped at the last song
      if (ps().local) { setLocal({ is_playing: false, position_ms: t.duration_ms || 0 }); return; }
      reportNow({ track_id: t.id, position_ms: t.duration_ms || 0, is_playing: false, ended: true });
    },
    onUnplayable: (t, why) => {
      if (why === 'auth') { toast('You were signed out. Log in again to keep listening.', 'error', 8000); cmd('pause'); return; }
      toast(unplayableMessage(t, why), 'error', 6000);
      if (++skips <= 5) cmd('next'); else { skips = 0; cmd('pause'); toast('Several songs in a row could not play, so playback stopped.', 'error', 6000); }
    },
    wantsPlay: () => !!ps().state?.is_playing,
    onPlayState: (playing, { external } = {}) => {
      setPlaybackState(playing, !!getEngine().track);
      if (playing) {
        playerStore.set({ blocked: false });
        // resumed on the speaker itself while casting
        if (external && isActive() && ps().state?.is_playing === false) togglePlay();
        return;
      }
      // The phone paused us (headphones out, a call, another app): show it as paused everywhere, so nothing restarts
      // the song by surprise when the next update arrives.
      if (external && isActive() && ps().state?.is_playing) {
        const pos = getEngine().getPosition();
        patchState({ is_playing: false, position_ms: pos, server_ts: nowServer() });
        cmd('pause');
      }
    },
    onSleep: () => { playerStore.set({ sleep: null }); cmd('pause'); toast('Sleep timer: playback stopped'); },
  };
  let ownVolume = null;   // this browser's own volume in Songs, put back when the speaker is let go
  onCast({
    connected: (picked) => {
      const d = (ps().state?.devices || []).find((x) => x.id === ps().deviceId);
      ownVolume = d?.volume ?? null;
      // the speaker was picked while another device played: the music is meant to come here
      if (picked && ps().state?.track && !isActive()) resumeHere();
    },
    disconnected: () => { if (ownVolume != null) setVolume(ownVolume, ps().deviceId); ownVolume = null; },
    volume: (v) => { if (isActive()) setVolume(v * 100, ps().deviceId); },
    // a casting tab in the background: its own timers run once a minute, too seldom for the server
    tick: () => {
      if (!hb || !document.hidden) return;
      if (Date.now() - beatAt >= 8000) beatNow();
      if (Date.now() - reportAt >= 5000) progress();
    },
  });
  bindMediaActions({
    play: () => { const s = ps().state; if (s && !s.is_playing) togglePlay(); },
    pause: () => { const s = ps().state; if (s && s.is_playing) togglePlay(); },
    next, prev, seek: seekTo, seekBy,
  });
}
let lastTrackLogged = null;

/** After a song-ended report: whether the server stayed elsewhere instead of moving to the entry the device started. */
export function advanceRefused(body, response) {
  const st = response?.state || response;
  const cur = st?.queue?.[st.queue_index];
  return !!cur && cur.qid !== body.next_qid;
}

/** The report that tells the server a song ended and which queue entry the device moved to. */
export function advanceReport(finished, info) {
  const r = { track_id: finished ? finished.id : info.track.id, position_ms: 0, is_playing: true, ended: true,
    next_qid: info.qid, queue_index: info.index };
  if (info.fromQid != null) r.qid = info.fromQid;
  return r;
}
const KIND = { mp3: 'MP3', flac: 'FLAC', alac: 'Apple Lossless (ALAC)', aac: 'AAC', opus: 'Opus', vorbis: 'Ogg Vorbis', pcm: 'WAV/AIFF' };
export function unplayableMessage(t, why) {
  const name = t && t.title ? `"${t.title}"` : 'This song';
  if (why === 'missing') return `${name} is missing its audio file on the server. Skipping.`;
  if (why === 'format') {
    const c = t && (t.codec || t.info?.codec);
    const kind = c && KIND[String(c).toLowerCase()];
    return `This browser can't play ${name}${kind ? ` (${kind})` : ''}. Skipping. Try another browser, or upload it as MP3 or AAC.`;
  }
  return `Could not play ${name}. Skipping.`;
}
let mpAt = 0;
function setMediaPositionThrottled(pos, dur) {
  const n = Date.now();
  if (n - mpAt < 1000) return;
  mpAt = n;
  setMediaPosition(pos, dur);
}

export function reportNow(extra = {}, { routine = false } = {}) {
  const eng = getEngine();
  const { deviceId } = ps();
  if (!started || !deviceId || !isActive() || ps().local) return;
  const generation = sessionGeneration;
  // intendsPlay: a song still loading is about to play, not paused
  const body = { device_id: deviceId, cmd: 'report', position_ms: eng.getPosition(), is_playing: eng.intendsPlay, track_id: eng.track?.id, ...extra };
  // The 5-second report names the state version this device has: when nothing changed the server answers in a few
  // bytes ({unchanged: true}) instead of the whole queue, which is ignored below like any answer without a queue.
  if (routine && ps().state?.version != null) body.known_version = ps().state.version;
  // the last seek, pause or resume this device has seen: a report made before a newer one is ignored by the server
  const ctl = ps().state?.control_id;
  if (body.control_id == null && ctl != null) body.control_id = ctl;
  // Name the queue entry too, so a late report about one play of a song queued twice can't move the other play.
  const cur = ps().state?.queue?.[ps().state?.queue_index];
  if (body.qid == null && cur && cur.track?.id === body.track_id && cur.qid != null) body.qid = cur.qid;
  stampReport(body);
  const advance = body.ended ? lastAdvance : null;
  post('/api/player/command', body).then((r) => {
    if (advance) advance.waiting = false;
    if (generation !== sessionGeneration || !r || !(r.queue || r.state)) return;
    if (body.ended && body.next_qid != null && advanceRefused(body, r)) {
      // The server didn't follow this song's end (a pause, seek or skip from another device came first): drop the
      // "server hasn't caught up yet" guards so the state below puts this device back on the server's song.
      lastAdvance = { at: 0, prevId: null, base: null, waiting: false };
      eng.advancedAt = 0;
    }
    applyState(r);
  }).catch(() => { if (advance) advance.waiting = false; });
}

export function setSleep(kind) {
  const sl = getEngine().setSleep(kind);
  playerStore.set({ sleep: sl });
  if (sl) toast(kind === 'end' ? 'Sleep: after this track' : `Sleep timer: ${kind} minutes`);
  else toast('Sleep timer off');
}

let wired = false;
export async function startPlayer() {
  if (started) return;
  started = true;
  const generation = ++sessionGeneration;
  try {
    if (!wired) { wireEngine(); wired = true; }
    await register();
    if (generation !== sessionGeneration) return;
    connect();
    await resync();
  } catch (e) {
    if (generation !== sessionGeneration) return;
    if (e && e.status === 0) { enterLocal(); return; } // no server: play downloads on this device
    started = false;
    toastError(e);
    return;
  }
  if (generation !== sessionGeneration) return;
  playerStore.set({ ready: true });
  startTimers();
  resumeCast();
}
function startTimers() {
  clearInterval(hb); clearInterval(repTimer); clearInterval(watchdog);
  hb = setInterval(beatNow, 8000);
  repTimer = setInterval(progress, 5000);
  watchdog = setInterval(() => { if (!ps().local && es && Date.now() - lastEvent > 30000) { es.close(); es = null; playerStore.set({ connected: false }); connect(); } }, 5000);
  addListeners();
}
let beatAt = 0, reportAt = 0;
function progress() {
  reportAt = Date.now();
  if (!ps().local && isActive() && getEngine().playing) reportNow({}, { routine: true });
}
async function beatNow() {
  beatAt = Date.now();
  if (ps().local) return;
  const eng = getEngine();
  try {
    // name the song (and queue entry) the position is about, so a heartbeat delivered late can't move the next song,
    // and the last seek, pause or resume this device has seen, so a late one can't undo it
    let beat = {};
    if (isActive()) {
      beat = { position_ms: eng.getPosition(), playing: eng.intendsPlay, track_id: eng.track?.id };
      const cur = ps().state?.queue?.[ps().state?.queue_index];
      if (cur && cur.track?.id === beat.track_id && cur.qid != null) beat.qid = cur.qid;
      const ctl = ps().state?.control_id;
      if (ctl != null) beat.control_id = ctl;
      stampReport(beat);
    }
    await post(`/api/devices/${ps().deviceId}/heartbeat`, beat);
  } catch (e) { if (e.status === 404) { try { await register(); connect(); } catch { /* ignore */ } } }
}
// A closing (or reloading) tab tells the server, which then lets go of it within seconds (player_state.leave) instead of
// a minute: until then the phone kept showing music "playing" on the closed tab and sent songs picked there to it.
// Not while casting: the Chromecast keeps playing after the tab closes. keepalive lets the request outlive the page.
export function sayLeaving() {
  const id = ps().deviceId;
  if (!started || ps().local || !id || getEngine()?.casting) return;
  try {
    fetch(`/api/devices/${encodeURIComponent(id)}/leave`, { method: 'POST', credentials: 'same-origin', keepalive: true,
      headers: { 'X-Request': 'GaiaSongs' } }).catch(() => {});
  } catch { /* the page is going away anyway */ }
}
function addListeners() {
  if (listenersOn) return;
  listenersOn = true;
  document.addEventListener('visibilitychange', () => { if (started && document.visibilityState === 'visible') { if (ps().local) tryLeaveLocal(); else resync(); } });
  window.addEventListener('online', () => { if (!started) return; if (ps().local) tryLeaveLocal(); else connect(); });
  window.addEventListener('pagehide', sayLeaving);
  // back to a page the browser kept in memory (back/forward cache): it said it was leaving, so say it is here again
  window.addEventListener('pageshow', (e) => { if (e.persisted && started && !ps().local) { beatNow(); resync(); } });
  // Unlock both audio elements on the first real tap or key press (autoplay rules). Phones count a tap only when the
  // finger lifts (touchend/click), not on pointerdown, and iPhones unlock each element separately.
  const evs = ['click', 'touchend', 'keydown'];
  const unlock = () => { getEngine().unlock(); evs.forEach((e) => window.removeEventListener(e, unlock, true)); };
  evs.forEach((e) => window.addEventListener(e, unlock, true));
}

export function stopPlayer() {
  started = false;
  applyJam({ active: false });
  sessionGeneration += 1;
  clearTimeout(reconnectTimer);
  clearInterval(reconnectTimer2);
  setRemote(null);
  known.clear();
  logged.clear();
  playerStore.set({ local: false });
  if (es) es.close(); es = null;
  clearInterval(hb); clearInterval(repTimer); clearInterval(watchdog);
  hb = null;
  getEngine().stop();
  stopCasting();
  if (ps().deviceId) post(`/api/devices/${ps().deviceId}/heartbeat`, {}).catch(() => {});
  updateMediaSession(null, false);
  playerStore.set({ state: null, connected: false, ready: false, devices: [], blocked: false, buffering: false, sleep: null });
}
