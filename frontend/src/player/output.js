// Where the sound comes out: this browser, or the Chromecast it is connected to. sync.js sees one engine either way.
import { getEngine as browserEngine } from './engine';

const PASS = ['load', 'play', 'pause', 'seek', 'stop', 'setVolume', 'setSleep', 'getPosition', 'getDuration', 'setRate'];
const READ = ['track', 'playing', 'intendsPlay', 'meter', 'lastPlayed', 'status', 'el', 'sleep'];

export class Output {
  constructor(local) {
    this.local = local;
    this.cast = null;
    this.now = local;
    this._h = {};
    this._provider = null;
    for (const m of PASS) this[m] = (...a) => this.now[m]?.(...a);
    for (const p of READ) Object.defineProperty(this, p, { get: () => this.now[p] });
  }
  get casting() { return !!this.cast && this.now === this.cast; }
  get advancedAt() { return this.now.advancedAt; }
  set advancedAt(v) { this.now.advancedAt = v; }
  get provider() { return this._provider; }
  set provider(p) { this._provider = p; this.local.provider = p; if (this.cast) this.cast.provider = p; }
  get h() { return this._h; }
  set h(h) { this._h = h; this.local.h = this._gate(this.local, h); if (this.cast) this.cast.h = this._gate(this.cast, h); }
  /** An <audio> element reports a stop a moment after it: by then the sound may be elsewhere, and it must not count there. */
  _gate(of, h) { return Object.fromEntries(Object.entries(h).map(([k, f]) => [k, (...a) => (this.now === of ? f(...a) : undefined)])); }
  useCast(engine) { this.cast = engine; engine.provider = this._provider; engine.h = this._gate(engine, this._h); }
  configure(s) { this.local.configure(s); }
  unlock() { this.local.unlock(); }

  /** Carries on with the same song on the Chromecast. */
  toCast() { this._move(this.cast, true); }
  /** Back to this browser, paused: a speaker that is unplugged must not make the computer start playing out loud. */
  toLocal() { this._move(this.local, false); }
  _move(to, keep) {
    const from = this.now;
    if (from === to) return;
    const { track, playing, sleep } = from;
    const position = from.getPosition();
    const heard = from.meter.current();
    if (sleep) { from.sleep = null; to.sleep = sleep; }
    this.now = to;
    from.stop();
    if (!track) return;
    to.load(track, { position, autoplay: playing && keep });
    // the time listened so far belongs to the same play
    if (to.meter.cur && heard) to.meter.cur.ms = heard.ms;
    if (playing && !keep) this._h.onPlayState?.(false, { external: true });
  }
}

let inst = null;
export function getEngine() {
  const local = browserEngine();
  if (!inst && local) inst = new Output(local);
  return inst;
}
