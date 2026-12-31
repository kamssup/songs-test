// Plays on a Chromecast or Google speaker. For the server and every other device this tab is still the one playing:
// only the sound comes out elsewhere, so the queue, remote control, history and Jams work as before.
// The same rules as the app's CastEngine (android/core/.../Cast.kt); `remote` is Google's library (cast-sdk.js).
import { ListenMeter } from './listen';
import { makeSleep, sleepFired } from './sync-math';

const SETTLE_MS = 1500;
const RETRIES = 2;

export class CastEngine {
  /** remote: { load(items, positionMs, autoplay), setNext(item|null), play, pause, seek(ms), stop, position(), setVolume(0..1) }
   *  links: (ids) => Promise<{ links, refused }> from POST /api/cast/links */
  constructor({ remote, links, origin = globalThis.location?.origin || '', now = () => Date.now(), wait = (ms) => new Promise((r) => setTimeout(r, ms)) }) {
    Object.assign(this, { remote, links, origin, now, wait });
    this.h = {};
    this.provider = null;
    this.meter = new ListenMeter(now);
    this.status = { buffering: false, weak: false };
    this.lastPlayed = null;
    this.advancedAt = 0;
    this.sleep = null;
    this.onVolume = null;
    this.onUnreachable = null;
    this.gen = 0; this.nextGen = 0; this.seq = 0;
    this.replaced = new Set();
    this._clear();
    this.reset();
  }

  /** A new connection: forget what the last speaker did. */
  reset() { this._clear(); this.volume = null; this.volumeAt = 0; this.everPlayed = false; }
  _clear() {
    this.gen += 1; this.nextGen += 1;
    this.track = null; this.key = null; this.next = null; this.replaced.clear();
    this.want = false;
    this.preparing = false;   // links are being fetched: play, pause and seek apply once the song is sent
    this.gone = false;        // the receiver let go of the song (ended, stopped, failed): Play sends it again
    this.ended = false;
    this.settled = false;     // the receiver has done the last play or pause asked here
    this.failures = 0;
    this.last = 'idle';
    this.at = 0; this.atSince = 0; this.heard = 0;
  }
  _set(p) { Object.assign(this.status, p); this.h.onStatus?.(this.status); }

  get playing() { return !!this.track && this.want && !this.ended; }
  get intendsPlay() { return this.playing; }
  getDuration() { return this.track?.duration_ms || 0; }
  getPosition() {
    if (!this.track) return 0;
    if (this.preparing || this.gone) return this.at;
    const since = this.now() - this.atSince;   // the receiver takes a moment to say it moved
    if (since < SETTLE_MS) return Math.round(this.at + (this.last === 'playing' ? since : 0));
    return Math.max(0, Math.round(this.remote.position()));
  }
  _moveTo(ms) { this.at = Math.max(0, ms); this.atSince = this.now(); }

  async load(track, { position = 0, autoplay = true } = {}) {
    this.failures = 0;
    this.want = autoplay;
    this.lastPlayed = this.meter.begin(track);
    this.h.onTrack?.(track);
    await this._send(track, position);
  }

  async _send(t, position, delay = 0) {
    const g = ++this.gen;
    this.nextGen += 1;
    this.track = t; this.key = null; this.next = null; this.replaced.clear();
    this._moveTo(position);
    this.preparing = true; this.gone = false; this.ended = false; this.settled = false;
    this.meter.stop();
    this._set({ buffering: true });
    if (delay) await this.wait(delay);
    for (let tries = 0; ; ) {
      if (g !== this.gen) return;
      const up = this._peek();
      let got;
      try { got = await this.links([...new Set([t.id, up?.track?.id].filter((x) => x != null))]); } catch (e) {
        if (g !== this.gen) return;
        if (e.status === 401) { this._failed(t, 'auth'); return; }
        const passing = !e.status || e.status === 408 || e.status === 429 || e.status >= 500;
        if (!passing) { this._failed(t, 'other'); return; }
        tries += 1;
        if (tries >= 2) this._set({ weak: true });
        await this.wait(Math.min(15000, 1000 * 2 ** Math.min(tries - 1, 4)));
        continue;
      }
      if (g !== this.gen) return;
      if (this.status.weak) this._set({ weak: false });
      const first = this._item(t, got);
      if (!first) { this._failed(t, got.refused?.[t.id] || 'missing'); return; }
      const second = up && this._item(up.track, got);
      this.key = first.key;
      this.next = second ? { key: second.key, up } : null;
      this.preparing = false;
      this.atSince = this.now();
      this.remote.load([first, second].filter(Boolean), this.at, this.want);
      this.upcomingChanged();   // the queue may have changed while the links were on their way
      return;
    }
  }
  _failed(t, why) {
    this.preparing = false; this.gone = true;
    this._set({ buffering: false, weak: false });
    this.h.onUnplayable?.(t, why);
  }
  _item(t, got) {
    const l = got.links?.[t.id];
    if (!l) return null;
    return { key: `${t.id}-${++this.seq}`, track: t, url: this.origin + l.url, type: l.type, cover: l.cover ? this.origin + l.cover : null };
  }
  _peek() { return this.sleep?.kind === 'end' ? null : this.provider?.peek?.() || null; }

  async play() {
    if (!this.track) return;
    this.want = true; this.settled = false;
    this.h.onBlocked?.(false);
    if (this.gone) { this.failures = 0; await this._send(this.track, this.ended ? 0 : this.at); } else if (!this.preparing) this.remote.play();
  }
  pause() {
    if (this.track && !this.preparing && !this.gone) { this.at = this.getPosition(); this.remote.pause(); }
    this.want = false; this.settled = false;
  }
  seek(ms) {
    if (!this.track) return;
    this.ended = false;
    this._moveTo(ms);
    if (!this.preparing && !this.gone) this.remote.seek(this.at);
  }
  stop() {
    const had = !!this.track;
    this.lastPlayed = this.meter.begin(null);
    this._clear();
    if (had) { this.remote.stop(); this._set({ buffering: false, weak: false }); }
  }
  setSleep(kind) { this.sleep = makeSleep(kind, this.now()); this.upcomingChanged(); return this.sleep; }

  /** Puts what follows on the receiver, so the next song starts by itself even when this tab is slowed down. */
  async upcomingChanged() {
    if (!this.track || this.preparing || this.gone || !this.key) return;
    const up = this._peek();
    const now = this.next;
    if (now && up && now.up.qid === up.qid && now.up.track.id === up.track.id) { now.up = up; return; }
    if (!now && up && this._asking === `${this.key}:${up.qid}`) return;
    const g = ++this.nextGen;
    if (now) { this.replaced.add(now.key); this.next = null; this.remote.setNext(null); }
    if (!up) { this._asking = null; return; }
    this._asking = `${this.key}:${up.qid}`;
    // without a link the song still follows: it is asked for again when this one ends
    const got = await this.links([up.track.id]).catch(() => null);
    if (g !== this.nextGen) return;
    const it = got && this._item(up.track, got);
    if (!it) return;
    this.next = { key: it.key, up };
    this.remote.setNext(it);
  }

  /** About once a second while connected. */
  tick() {
    if (!this.track) return;
    if (sleepFired(this.sleep, { now: this.now() })) { this.sleep = null; this.pause(); this.h.onSleep?.(); return; }
    if (!this.gone) { this.heard = this.getPosition(); this.h.onProgress?.(this.heard, this.getDuration()); }
    this.upcomingChanged();
  }

  // ---- what the receiver says: { key, state: idle|buffering|playing|paused, idle: none|finished|error|stopped }
  onStatus({ key, state, idle = 'none' }) {
    if (!this.track || this.preparing || !key) return;
    if (key !== this.key) {
      if (state !== 'playing' && state !== 'buffering') return;
      if (key !== this.next?.key) { if (this.replaced.has(key)) this._moveOnCold(); return; }
      this._moveOn();
    }
    const before = this.last;
    this.last = state;
    if (state === 'idle') { this._idle(idle); return; }
    if (state === 'buffering') { this.meter.stop(); if (before !== 'buffering') this._set({ buffering: true }); return; }
    if (state === 'playing') { this.everPlayed = true; this.failures = 0; this.meter.run(); } else this.meter.stop();
    if (before !== state) this._set({ buffering: false });
    const on = state === 'playing';
    if (on === this.want) {
      if (!this.settled) { this.settled = true; this.h.onPlayState?.(on, { external: false }); }
    } else if (this.settled) {   // a tap on the speaker, or "Hey Google, pause"
      this.want = on;
      if (!on) this.at = this.getPosition();
      this.h.onPlayState?.(on, { external: true });
    }
  }
  _idle(why) {
    const t = this.track;
    if (this.gone) return;
    this.meter.stop();
    if (why === 'finished') {
      if (this.sleep?.kind === 'end') {
        this.sleep = null; this.gone = true; this.ended = true; this.want = false; this.at = this.getDuration();
        this._set({ buffering: false });
        this.h.onEnded?.(t, { sleep: true });
        this.h.onSleep?.();
        return;
      }
      if (this._peek()) { this._moveOnCold(); return; }
      this.gone = true; this.ended = true; this.at = this.getDuration();
      this._set({ buffering: false });
      this.h.onQueueEnd?.(t, this.meter.current());
    } else if (why === 'stopped') {   // from Google Home, or by another app's cast
      const was = this.want;
      this.gone = true; this.at = this.heard; this.want = false;
      this._set({ buffering: false });
      if (was) this.h.onPlayState?.(false, { external: true });
    } else if (why === 'error') {
      // Most often the link ran out during a long pause: a new one carries on from the same place.
      this.failures += 1;
      if (this.failures <= RETRIES) this._send(t, this.heard, 500 * this.failures);
      else if (this.everPlayed) this._failed(t, 'format');
      else {
        this.gone = true; this.at = this.heard; this.want = false;
        this._set({ buffering: false });
        this.h.onPlayState?.(false, { external: true });
        this.onUnreachable?.();
      }
    }
  }
  /** The receiver started the next song by itself. */
  _moveOn() {
    const { key, up } = this.next;
    const from = this.track;
    const info = this.provider?.commit?.() || up;
    const played = this.meter.begin(up.track);
    this.track = up.track; this.key = key; this.next = null; this.replaced.clear();
    this.last = 'idle'; this.heard = 0;
    this._moveTo(0);
    this.advancedAt = this.now();
    this.h.onTrack?.(up.track);
    this.h.onAdvance?.(info.qid === up.qid ? info : { ...up, index: info.index, fromQid: info.fromQid }, { auto: true, from, played });
    this.upcomingChanged();
  }
  /** The song ended and what follows it isn't on the receiver. */
  _moveOnCold() {
    const from = this.track;
    const info = this.provider?.commit?.();
    if (!info) return;
    const played = this.meter.begin(info.track);
    this.advancedAt = this.now();
    this.want = true; this.heard = 0;
    this._send(info.track, 0);
    this.h.onTrack?.(info.track);
    this.h.onAdvance?.(info, { auto: true, from, played });
  }

  // ---- volume
  /** The first volume after connecting is this browser's own and must not reach the speaker: 100% here would make it
   *  shout. The slider takes over the speaker's volume instead (onVolume), and changes from then on count. */
  setVolume(v) {
    v = Math.max(0, Math.min(1, v));
    if (this.volume == null || Math.abs(this.volume - v) < 0.005) return;
    this.volume = v; this.volumeAt = this.now();
    this.remote.setVolume(v);
  }
  onRemoteVolume(v) {
    if (this.volume != null && (Math.abs(this.volume - v) < 0.015 || this.now() - this.volumeAt < SETTLE_MS)) return;
    this.volume = Math.round(v * 100) / 100;
    this.onVolume?.(v);
  }
  configure() {}
  unlock() {}
}
