// Audio engine: two <audio> elements for gapless + crossfade, retry with backoff, ReplayGain, sleep timer.
// The engine knows nothing about queues: a `provider` ({peek(), commit()}) supplies the next track.
import { streamUrl } from '../lib/api';
import { ListenMeter } from './listen';
import { transitionPlan, effectiveCrossfadeMs, fadeGains, fadeFactor } from './crossfade';
import { backoffMs, normGain, sleepFade, sleepFired, makeSleep } from './sync-math';
import { getOfflineBlobUrl, setOfflineUrlInUse } from '../lib/offline';

const MAX_RETRY = 3;
// MediaError codes
const ERR_DECODE = 3, ERR_SRC_NOT_SUPPORTED = 4;

/** A tiny silent WAV, played muted inside the first tap so phones let both audio elements play later. */
let silentUrl = null;
function silentWav() {
  if (silentUrl) return silentUrl;
  const n = 800, buf = new ArrayBuffer(44 + n * 2), v = new DataView(buf);
  const w = (o, str) => { for (let i = 0; i < str.length; i++) v.setUint8(o + i, str.charCodeAt(i)); };
  w(0, 'RIFF'); v.setUint32(4, 36 + n * 2, true); w(8, 'WAVE'); w(12, 'fmt '); v.setUint32(16, 16, true);
  v.setUint16(20, 1, true); v.setUint16(22, 1, true); v.setUint32(24, 8000, true); v.setUint32(28, 16000, true);
  v.setUint16(32, 2, true); v.setUint16(34, 16, true); w(36, 'data'); v.setUint32(40, n * 2, true);
  silentUrl = URL.createObjectURL(new Blob([buf], { type: 'audio/wav' }));
  return silentUrl;
}

/**
 * Why a song failed to load: 'format' (the file is there but this browser can't play it), 'missing' (the server has
 * no file), 'auth' (signed out), or 'network' (try again). Asks for the first two bytes only.
 */
export async function probeSource(src, code, fetchFn = (typeof fetch !== 'undefined' ? fetch : null)) {
  if (!src) return 'network';
  if (src.startsWith('blob:')) return 'format'; // a downloaded copy is on this device, so only the format can be wrong
  if (!fetchFn) return code === ERR_SRC_NOT_SUPPORTED ? 'format' : 'network';
  try {
    const r = await fetchFn(src, { headers: { Range: 'bytes=0-1' }, credentials: 'same-origin', cache: 'no-store' });
    try { await r.body?.cancel?.(); } catch { /* ignore */ }
    if (r.ok) return code === ERR_SRC_NOT_SUPPORTED || code === ERR_DECODE ? 'format' : 'network';
    if (r.status === 401 || r.status === 403) return 'auth';
    if (r.status === 404 || r.status === 410) return 'missing';
    return 'network';
  } catch { return 'network'; }
}

export class AudioEngine {
  constructor() {
    this.els = [new Audio(), new Audio()];
    this.els.forEach((el, i) => {
      el.preload = 'auto';
      el.dataset.testid = `audio-${i}`;
      el.addEventListener('ended', () => this._ended(i));
      el.addEventListener('error', () => this._error(i));
      el.addEventListener('playing', () => { if (this.els[i] === this.el && el.getAttribute('src') !== silentUrl) { this.meter.run(); this.attempt = 0; this._set({ buffering: false, weak: false }); this.h.onPlayState?.(true, { external: false }); } });
      // A pause we did not ask for: headphones unplugged, a phone call, another app took the audio.
      el.addEventListener('pause', () => {
        if (this.els[i] === this.el) this.meter.stop();
        if (this.els[i] !== this.el || this._internalPause || this._userPause || el.ended || !this.track) return;
        if (el.getAttribute('src') === silentUrl) return;
        // The event comes a moment after the pause. Playing again by then (pause and play tapped quickly): old news, and
        // taken as the phone's it stopped the song that was just resumed.
        if (!el.paused) return;
        // load() stopped the old song and is still finding the new one (a downloaded copy takes a moment to read). The
        // browser reports that pause only now, after _internalPause is off; taken as the phone's it stopped the new song.
        if (this._pending && this._pending.token === this.loadToken) return;
        this.h.onPlayState?.(false, { external: true });
      });
      el.addEventListener('waiting', () => { if (this.els[i] === this.el) { this.meter.stop(); this._set({ buffering: true }); } });
      el.addEventListener('canplay', () => { if (this.els[i] === this.el) this._set({ buffering: false }); });
    });
    this.ci = 0;
    this.meter = new ListenMeter();
    this.lastPlayed = null;
    this.track = null;
    this.nextTrack = null;
    this.nextReady = false;
    this.nextLoadToken = 0;
    this.loadToken = 0;
    this.attempt = 0;
    this.vol = 1;
    this.settings = { crossfade: 0, gapless: true, normalize: true, quality: 'high' };
    this.provider = null;
    this.h = {};
    this.fading = null;
    this.sleep = null;
    this.status = { buffering: false };
    this.gapTimer = null;
    this.advancedAt = 0;
    this._metaHandler = null;
    this._userPause = false;
    this.probe = probeSource;
    setOfflineUrlInUse?.((u) => this.els.some((e) => e.getAttribute('src') === u));
    this._timer = setInterval(() => this._tick(), 200);
  }
  get el() { return this.els[this.ci]; }
  get other() { return this.els[1 - this.ci]; }
  _set(p) { Object.assign(this.status, p); this.h.onStatus?.(this.status); }

  configure(s) {
    const quality = this.settings.quality;
    this.settings = { ...this.settings, ...s };
    // the next song was prepared at the old quality: prepare it again at the new one (the playing song carries on)
    if (s.quality && s.quality !== quality && !this.fading && this.nextTrack) {
      this.nextLoadToken++;
      this.nextTrack = null; this.nextReady = false;
      this._cancelGap();
      this._clear(this.other);
    }
    this._applyVolume();
  }
  setVolume(v01) { this.vol = Math.max(0, Math.min(1, v01)); this._applyVolume(); }
  _gain(track) { return normGain(track, { enabled: this.settings.normalize }); }
  _applyVolume() {
    if (this.fading) { this._fadeStep(); return; }   // both songs of a crossfade follow the volume (and mute) at once
    const v = this.vol * this._gain(this.track) * sleepFade(this.sleep) * this._fadeAt(this.getPosition(), this.getDuration());
    this.el.volume = Math.max(0, Math.min(1, v));
  }
  /** The "fade between songs" factor at a position of the current song (1 with the setting off). */
  _fadeAt(posMs, durMs) { return fadeFactor(posMs, durMs, effectiveCrossfadeMs(this.settings.crossfade, durMs)); }

  getPosition() { return this.track ? Math.round(this.el.currentTime * 1000) : 0; }
  getDuration() { const d = this.el.duration; return Number.isFinite(d) && d > 0 ? d * 1000 : (this.track?.duration_ms || 0); }
  get playing() { return !!this.track && !this.el.paused && !this.el.ended; }
  /** Whether the song is meant to be playing: while its address is still being found the element is paused either
   *  way, so the remembered request (play or pause) decides; once loaded, the element itself does. */
  get intendsPlay() {
    if (this.track && this._pending && this._pending.token === this.loadToken) return !!this._pending.play;
    return this.playing;
  }

  async _src(track) {
    try { const off = await getOfflineBlobUrl(track.id); if (off) return off; } catch { /* ignore */ }
    return streamUrl(track.id, this.settings.quality, track.audio_v);
  }

  /** Load + (optionally) play a track on the current element. */
  async load(track, { position = 0, autoplay = true } = {}) {
    clearTimeout(this.gapTimer);
    this._stopFade();
    this._clear(this.other);
    this.nextTrack = null; this.nextReady = false;
    const token = ++this.loadToken;
    // What was asked while the song's address is still being found (a seek, a pause): applied once it is known.
    const pending = { token, position, play: autoplay };
    this._pending = pending;
    this.lastPlayed = this.meter.begin(track);
    this.track = track;
    this.attempt = 0;
    this._set({ buffering: true });
    const el = this.el;
    this._internalPause = true;
    el.pause();
    this._internalPause = false;
    const src = await this._src(track);
    if (token !== this.loadToken) return;
    if (this._pending === pending) this._pending = null;
    this._seekOnMeta(el, pending.position / 1000, token);
    this._setSrc(el, src);
    this._applyVolume();
    try { el.currentTime = 0; } catch { /* ignore */ }
    this.h.onTrack?.(track);
    if (pending.play) await this.play();
  }

  /** Seek once the new file's length is known. Drops the seek of a song that was replaced before it loaded. */
  _seekOnMeta(el, seconds, token) {
    if (this._metaHandler) { this._metaHandler.el.removeEventListener('loadedmetadata', this._metaHandler.fn); this._metaHandler = null; }
    if (!(seconds > 0.2)) return;
    const fn = () => {
      this._metaHandler = null;
      if (token !== this.loadToken || el !== this.el) return;
      try { el.currentTime = seconds; } catch { /* ignore */ }
    };
    this._metaHandler = { el, fn };
    el.addEventListener('loadedmetadata', fn, { once: true });
  }

  /** Call inside a tap or key press: lets phones (iPhone above all) start either audio element later. */
  unlock() {
    if (this._unlocked) return;
    this._unlocked = true;
    let url;
    try { url = silentWav(); } catch { return; }
    this.els.forEach((el) => {
      if (el.getAttribute('src')) return;
      el.muted = true;
      el.src = url;
      const done = () => {
        if (el.getAttribute('src') !== url) { el.muted = false; return; }
        this._internalPause = true;
        el.pause();
        el.removeAttribute('src');
        try { el.load(); } catch { /* ignore */ }
        this._internalPause = false;
        el.muted = false;
      };
      try { const p = el.play(); if (p && p.then) p.then(done, done); else done(); } catch { done(); }
    });
  }

  async play() {
    if (!this.track) return;
    if (this._pending && this._pending.token === this.loadToken) { this._pending.play = true; return; }   // it starts once found
    try {
      await this.el.play();
      this.h.onBlocked?.(false);
    } catch (e) {
      if (e && e.name === 'NotAllowedError') this.h.onBlocked?.(true);
      else if (e && e.name !== 'AbortError') this._error(this.ci);
    }
  }
  pause() {
    if (this._pending && this._pending.token === this.loadToken) this._pending.play = false;   // still finding the song: it starts paused
    this._cancelGap();
    this.fading && this._stopFade();
    this._userPause = true;
    try { this.el.pause(); } finally { this._userPause = false; }
  }
  seek(ms) {
    if (!this.track) return;
    // still finding the song's address: the newest position is where it starts
    if (this._pending && this._pending.token === this.loadToken) { this._pending.position = Math.max(0, ms); return; }
    this._cancelGap(); // a seek back from the last moment of a song must not let the queued jump to the next song fire
    const el = this.el;
    // A seek before the file's length is known replaces the position the song was loaded at: the newest one wins.
    if (this._metaHandler && this._metaHandler.el === el) {
      el.removeEventListener('loadedmetadata', this._metaHandler.fn);
      this._metaHandler = null;
      if (!(el.readyState >= 1)) this._seekOnMeta(el, Math.max(0, ms / 1000), this.loadToken);
    }
    try { el.currentTime = Math.max(0, ms / 1000); } catch { /* ignore */ }
  }
  _setSrc(el, src) {
    this._internalPause = true; // a new address stops the old one: that is not a pause the person made
    try { el.src = src; } finally { this._internalPause = false; }
  }
  _cancelGap() { clearTimeout(this.gapTimer); this.gapTimer = null; }
  stop() {
    clearTimeout(this.gapTimer);
    this._stopFade();
    this.loadToken++;
    this.lastPlayed = this.meter.begin(null);
    this.track = null; this.nextTrack = null; this.nextReady = false;
    this._clear(this.els[0]); this._clear(this.els[1]);
    this._set({ buffering: false });
  }
  _clear(el) {
    this._internalPause = true;
    el.pause();
    el.removeAttribute('src');
    try { el.load(); } catch { /* ignore */ }
    this._internalPause = false;
  }
  setRate(r) { this.el.playbackRate = r; }

  setSleep(kind) {
    this.sleep = makeSleep(kind);
    if (this.sleep && this.sleep.kind === 'end') this._cancelGap();   // the jump to the next song queued at the very end
    this._applyVolume();
    return this.sleep;
  }

  // ---- next-track preparation
  async _preload() {
    const info = this.provider?.peek?.();
    if (!info || !info.track) return;
    if (this.track && info.track.id === this.track.id) { this.nextTrack = info.track; this.nextReady = false; return; }
    if (this.nextTrack && this.nextTrack.id === info.track.id && this.nextReady) return;
    const token = ++this.nextLoadToken;
    this.nextTrack = info.track; this.nextReady = false;
    const src = await this._src(info.track);
    if (token !== this.nextLoadToken) return;
    const o = this.other;
    o.src = src; o.volume = 0;
    try { o.currentTime = 0; } catch { /* ignore */ }
    o.load();
    this.nextReady = true;
  }

  _tick() {
    if (!this.track) return;
    const el = this.el;
    if (this.sleep && this.sleep.kind === 'time') {
      if (sleepFired(this.sleep)) { this.sleep = null; this.pause(); this.h.onSleep?.(); return; }
      if (!this.fading) this._applyVolume();
    }
    const pos = this.getPosition(), dur = this.getDuration();
    this.h.onProgress?.(pos, dur);
    if (el.paused || this.fading) return;
    if (this.settings.crossfade > 0) this._applyVolume();   // the fade in and out follows the position
    const sleepEnd = this.sleep && this.sleep.kind === 'end';
    const peek = sleepEnd ? null : this.provider?.peek?.();
    const repeatOne = !!(peek && peek.track && this.track && peek.track.id === this.track.id);
    const cf = effectiveCrossfadeMs(this.settings.crossfade, dur, peek?.track?.duration_ms);
    const plan = transitionPlan({ positionMs: pos, durationMs: dur, crossfadeMs: repeatOne ? 0 : cf, gapless: this.settings.gapless, hasNext: !!peek, repeatOne });
    if (plan === 'preload' || plan === 'gapless') {
      if (!repeatOne && (!this.nextTrack || !peek || this.nextTrack.id !== peek.track.id)) this._preload();
    }
    if (plan === 'gapless' || (this.settings.gapless && peek && dur - pos < 400 && this.nextReady && !repeatOne)) {
      if (this.nextReady && !this.gapTimer) {
        this.gapTimer = setTimeout(() => {
          this.gapTimer = null;
          // still playing and still at the end (a pause or seek in between cancels the jump)
          const left = this.getDuration() - this.getPosition();
          if (this.sleep && this.sleep.kind === 'end') return;   // sleep after this song: it ends, nothing follows
          if (this.nextReady && !this.fading && this.track && !this.el.paused && left < 1000) this._swap(0);
        }, Math.max(0, dur - pos - 30));
      }
    }
  }

  /** Start the preloaded element; fadeMs>0 crossfades. */
  _swap(fadeMs) {
    const info = this.provider?.commit?.();
    if (!info || !info.track) return false;
    const old = this.el, nx = this.other;
    const from = this.track;
    if (!this.nextReady || !this.nextTrack || this.nextTrack.id !== info.track.id) {
      // prediction missed (queue changed) -> cold start
      this._advanceCold(info, from);
      return true;
    }
    this._cancelGap();
    this.ci = 1 - this.ci;
    const played = this.meter.begin(info.track);
    this.track = info.track;
    this.nextTrack = null; this.nextReady = false;
    this.attempt = 0;
    this.advancedAt = Date.now();
    const target = this.vol * this._gain(info.track) * sleepFade(this.sleep);
    if (fadeMs > 0) {
      nx.volume = 0;
      // the gains, not fixed volumes: each step uses the volume as it is then, so turning it down or muting mid-fade works
      this.fading = { t0: performance.now(), ms: fadeMs, old, nx, oldGain: this._gain(from), nxGain: this._gain(info.track) };
      this._fadeTimer = setInterval(() => this._fadeStep(), 40);
    } else {
      // with the fade on, the new song starts quiet and rises (its first tick sets the rest)
      nx.volume = Math.max(0, Math.min(1, target * this._fadeAt(0, this.getDuration())));
      // old element finishes its last few ms on its own, then is cleared in _ended
    }
    nx.play().catch((e) => { if (e && e.name === 'NotAllowedError') this.h.onBlocked?.(true); });
    this.h.onTrack?.(info.track);
    this.h.onAdvance?.(info, { auto: true, from, played });
    return true;
  }
  _fadeStep() {
    const f = this.fading;
    if (!f) return;
    const p = Math.min(1, (performance.now() - f.t0) / f.ms);
    const g = fadeGains(p);
    const v = this.vol * sleepFade(this.sleep);
    f.old.volume = Math.max(0, Math.min(1, v * f.oldGain * g.out));
    f.nx.volume = Math.max(0, Math.min(1, v * f.nxGain * g.in));
    if (p >= 1) this._stopFade(true);
  }
  _stopFade(complete = false) {
    const f = this.fading;
    clearInterval(this._fadeTimer);
    this.fading = null;
    if (!f) return;
    this._clear(f.old);
    void complete;
    f.nx.volume = Math.max(0, Math.min(1, this.vol * f.nxGain * sleepFade(this.sleep)));
  }

  async _advanceCold(info, from = this.track) {
    this.advancedAt = Date.now();
    await this.load(info.track, { autoplay: true });
    if (this.track !== info.track) return;   // another song was chosen meanwhile: this move never happened
    this.h.onAdvance?.(info, { auto: true, from, played: this.lastPlayed });
  }

  _ended(i) {
    const el = this.els[i];
    if (el !== this.el) { // old element after a gapless swap
      if (!this.fading) this._clear(el);
      return;
    }
    if (!this.track) return;
    this.meter.stop();
    const finished = this.track;
    if (this.sleep && this.sleep.kind === 'end') {
      this.sleep = null;
      this.h.onEnded?.(finished, { sleep: true });
      this.h.onSleep?.();
      this.pause();
      return;
    }
    this.h.onEnded?.(finished, {});
    const peek = this.provider?.peek?.();
    if (peek && peek.track && peek.track.id === finished.id) {
      // The same song again: Repeat One, or a second queue entry of the same song (A, A). Either way the file on this
      // element plays again from the start, but the report must name the entries commit moved between, not the
      // earlier peek: with two entries the peek's qid is the second one, and the server would stay on the first.
      const info = this.provider.commit() || peek;
      const played = this.meter.begin(finished);
      el.currentTime = 0;
      this.play();
      const repeat = info.fromQid != null ? info.fromQid === info.qid : true;
      this.h.onAdvance?.(info, { auto: true, repeat, from: finished, played });
      return;
    }
    const info = this.provider?.commit?.();
    if (!info) { this.h.onQueueEnd?.(finished, this.meter.current()); return; }
    if (this.nextReady && this.nextTrack && this.nextTrack.id === info.track.id) {
      // preloaded but gapless timer didn't fire (e.g. tab throttled): start now
      const nx = this.other;
      this.ci = 1 - this.ci;
      const played = this.meter.begin(info.track);
      this.track = info.track;
      this.nextTrack = null; this.nextReady = false;
      this.advancedAt = Date.now();
      this._cancelGap();
      nx.volume = Math.max(0, Math.min(1, this.vol * this._gain(info.track) * sleepFade(this.sleep) * this._fadeAt(0, this.getDuration())));
      nx.play().catch((e) => { if (e && e.name === 'NotAllowedError') this.h.onBlocked?.(true); });
      this._clear(el);
      this.h.onTrack?.(info.track);
      this.h.onAdvance?.(info, { auto: true, from: finished, played });
    } else this._advanceCold(info, finished);
  }

  _error(i) {
    const el = this.els[i];
    if (!el.getAttribute('src') || el.getAttribute('src') === silentUrl) return;
    if (el !== this.el) {
      // the preloaded next song failed: forget it, so the end of this song starts it fresh (and reports why)
      if (this.nextTrack) { this.nextReady = false; this._clear(el); }
      return;
    }
    if (!this.track) return;
    const track = this.track;
    const code = el.error ? el.error.code : 0;
    const src = el.getAttribute('src');
    const pos = el.currentTime;
    const token = this.loadToken;
    this.attempt += 1;
    this._set({ buffering: true });
    (async () => {
      // A format the browser can't play, or a file that is gone, won't fix itself: say so at once.
      const why = await this.probe(src, code);
      if (token !== this.loadToken || this.track !== track) return;
      // A weak or dropped connection never skips the song: it keeps trying (up to every 15 s) while the song
      // is wanted, and the player shows "Weak connection". Other errors give up after a few tries.
      const network = why === 'network' || why == null;
      if (why === 'format' || why === 'missing' || why === 'auth' || (!network && this.attempt > MAX_RETRY)) {
        this._set({ buffering: false, weak: false });
        this.h.onUnplayable?.(track, why === 'network' ? 'network' : why);
        return;
      }
      if (network && this.attempt >= 2) this._set({ weak: true });
      setTimeout(async () => {
        if (token !== this.loadToken || this.track !== track) return;
        const again = await this._src(track);
        if (token !== this.loadToken || this.track !== track) return;
        this._seekOnMeta(el, pos, token);
        this._setSrc(el, again);
        if (this.h.wantsPlay ? this.h.wantsPlay() : true) this.play();
      }, network ? Math.min(15000, backoffMs(this.attempt - 1)) : backoffMs(this.attempt - 1));
    })();
  }

  destroy() { clearInterval(this._timer); this.stop(); }
}

let inst = null;
export function getEngine() {
  if (!inst) inst = new AudioEngine();
  return inst;
}
