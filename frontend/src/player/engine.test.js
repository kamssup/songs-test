import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';

vi.mock('../lib/offline', () => ({ getOfflineBlobUrl: async () => null, setOfflineUrlInUse: () => {}, isDownloaded: () => false }));

// A small stand-in for <audio>: enough of the media element for the engine's logic.
class FakeAudio {
  constructor() { this.l = {}; this.attrs = {}; this.paused = true; this.ended = false; this.currentTime = 0; this.duration = NaN; this.volume = 1; this.muted = false; this.error = null; this.dataset = {}; this.playbackRate = 1; this.plays = 0; }
  addEventListener(t, f, o) { (this.l[t] ||= []).push({ f, once: !!(o && o.once) }); }
  removeEventListener(t, f) { this.l[t] = (this.l[t] || []).filter((x) => x.f !== f); }
  emit(t) { for (const x of [...(this.l[t] || [])]) { if (x.once) this.removeEventListener(t, x.f); x.f(); } }
  get src() { return this.attrs.src || ''; }
  set src(v) { this.attrs.src = v; this.ended = false; this.error = null; }
  getAttribute(k) { return this.attrs[k] ?? null; }
  removeAttribute(k) { delete this.attrs[k]; }
  load() {}
  play() { this.plays++; const was = this.paused; this.paused = false; if (was) { this.emit('play'); this.emit('playing'); } return Promise.resolve(); }
  pause() { if (!this.paused) { this.paused = true; this.emit('pause'); } }
  finish() { this.currentTime = this.duration; this.ended = true; this.paused = true; this.emit('pause'); this.emit('ended'); }
}

const T = (id, ms = 200000) => ({ id, title: `Song ${id}`, duration_ms: ms });
const flush = () => new Promise((r) => setTimeout(r, 0));

let AudioEngine, probeSource;
beforeEach(async () => {
  vi.stubGlobal('Audio', FakeAudio);
  ({ AudioEngine, probeSource } = await import('./engine'));
});
afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals(); });

function setup(queue = [T(1), T(2), T(3)]) {
  const eng = new AudioEngine();
  clearInterval(eng._timer);
  eng.settings = { ...eng.settings, crossfade: 0, gapless: true };
  let idx = 0;
  eng.provider = {
    peek: () => (queue[idx + 1] ? { track: queue[idx + 1], index: idx + 1, qid: idx + 101 } : null),
    commit: () => { if (!queue[idx + 1]) return null; idx += 1; return { track: queue[idx], index: idx, qid: idx + 100 }; },
  };
  const h = { advances: [], unplayable: [], states: [] };
  eng.h = {
    onAdvance: (info, o) => h.advances.push({ id: info.track.id, from: o.from?.id }),
    onUnplayable: (t, why) => h.unplayable.push({ id: t.id, why }),
    onPlayState: (p, o) => h.states.push({ p, external: !!(o && o.external) }),
  };
  eng.probe = vi.fn(async () => 'network');
  return { eng, h };
}

async function playAt(eng, track, posSec, durSec = 200) {
  await eng.load(track);
  eng.el.duration = durSec;
  eng.el.currentTime = posSec;
}

describe('audio engine', () => {
  it('a pause in the last moment of a song stops the jump to the next song', async () => {
    vi.useFakeTimers();
    const { eng, h } = setup();
    await playAt(eng, T(1), 199.7);
    eng.other.attrs.src = 'next'; eng.nextTrack = T(2); eng.nextReady = true;
    eng._tick();
    expect(eng.gapTimer).toBeTruthy();
    eng.pause();
    vi.advanceTimersByTime(2000);
    expect(h.advances).toEqual([]);
    expect(eng.track.id).toBe(1);
  });

  it('seeking back from the end cancels the jump to the next song', async () => {
    vi.useFakeTimers();
    const { eng, h } = setup();
    await playAt(eng, T(1), 199.75);
    eng.other.attrs.src = 'next'; eng.nextTrack = T(2); eng.nextReady = true;
    eng._tick();
    expect(eng.gapTimer).toBeTruthy();
    eng.seek(30000);
    vi.advanceTimersByTime(2000);
    expect(h.advances).toEqual([]);
  });

  it('gapless jump still happens when nothing interrupts it, and reports which song finished', async () => {
    vi.useFakeTimers();
    const { eng, h } = setup();
    await playAt(eng, T(1), 199.8);
    eng.other.attrs.src = 'next'; eng.nextTrack = T(2); eng.nextReady = true;
    eng._tick();
    vi.advanceTimersByTime(500);
    expect(h.advances).toEqual([{ id: 2, from: 1 }]);
    expect(eng.track.id).toBe(2);
  });

  it('a failed preload of the next song is dropped, and the next song starts fresh at the end', async () => {
    const { eng, h } = setup();
    await playAt(eng, T(1), 150);
    await eng._preload();
    expect(eng.nextReady).toBe(true);
    const o = eng.other;
    o.error = { code: 2 };
    o.emit('error');
    expect(eng.nextReady).toBe(false);
    expect(o.getAttribute('src')).toBeNull();
    eng.el.finish();
    await flush(); await flush();
    expect(eng.track.id).toBe(2);
    expect(eng.el.getAttribute('src')).toContain('/api/tracks/2/stream');
    expect(h.advances).toEqual([{ id: 2, from: 1 }]);
  });

  it('a seek waiting for one song is not applied to the song that replaced it', async () => {
    const { eng } = setup();
    await eng.load(T(1), { position: 60000 });
    const el = eng.el;
    await eng.load(T(2));
    el.currentTime = 0;
    el.emit('loadedmetadata');
    expect(el.currentTime).toBe(0);
    await eng.load(T(3), { position: 42000 });
    eng.el.emit('loadedmetadata');
    expect(eng.el.currentTime).toBe(42);
  });

  it('tells the player about pauses the phone made, but not ours or the end of a song', async () => {
    const { eng, h } = setup();
    await eng.load(T(1));
    h.states.length = 0;
    eng.pause();                          // ours
    await eng.play();
    eng.el.pause();                       // e.g. headphones unplugged
    expect(h.states.filter((s) => !s.p)).toEqual([{ p: false, external: true }]);
    await eng.play();
    eng.el.duration = 200;
    eng.el.finish();                      // end of song
    expect(h.states.filter((s) => !s.p && s.external).length).toBe(1);
  });

  it('play pressed right after pause keeps playing, though the browser reports the pause late', async () => {
    const { eng, h } = setup();
    await eng.load(T(1));
    h.states.length = 0;
    eng.el.emit = () => {};               // a real browser sends the event a moment after pause() returns
    eng.pause();
    await eng.play();
    delete eng.el.emit;
    eng.el.emit('pause');
    expect(eng.el.paused).toBe(false);
    expect(h.states.filter((x) => !x.p)).toEqual([]);
  });

  it('a file this browser cannot play is skipped at once, without retrying', async () => {
    vi.useFakeTimers();
    const { eng, h } = setup();
    eng.probe = vi.fn(async () => 'format');
    await eng.load(T(1));
    eng.el.error = { code: 4 };
    eng.el.emit('error');
    await vi.runAllTimersAsync();
    expect(h.unplayable).toEqual([{ id: 1, why: 'format' }]);
    expect(eng.probe).toHaveBeenCalledTimes(1);
  });

  it('a weak connection never skips the song: it keeps retrying and says so', async () => {
    vi.useFakeTimers();
    const { eng, h } = setup();
    const status = [];
    eng.h.onStatus = (st) => status.push(!!st.weak);
    await eng.load(T(1));
    for (let i = 0; i < 8; i++) {
      eng.el.error = { code: 2 };
      eng.el.emit('error');
      await vi.runAllTimersAsync();
    }
    expect(h.unplayable).toEqual([]);
    expect(eng.track.id).toBe(1);
    expect(status).toContain(true);
    // other errors still give up after a few tries
    eng.probe = vi.fn(async () => 'format');
    eng.el.error = { code: 4 };
    eng.el.emit('error');
    await vi.runAllTimersAsync();
    expect(h.unplayable).toEqual([{ id: 1, why: 'format' }]);
  });

  it('unlock plays silence muted on both elements inside a tap and leaves them empty', async () => {
    const { eng } = setup();
    eng.unlock();
    await flush();
    for (const el of eng.els) { expect(el.plays).toBe(1); expect(el.getAttribute('src')).toBeNull(); expect(el.muted).toBe(false); }
  });
});

describe('probeSource', () => {
  const res = (status) => async () => ({ ok: status >= 200 && status < 300, status, body: null });
  it('names the cause of a failed load', async () => {
    expect(await probeSource('/api/tracks/1/stream', 4, res(206))).toBe('format');
    expect(await probeSource('/api/tracks/1/stream', 2, res(206))).toBe('network');
    expect(await probeSource('/api/tracks/1/stream', 4, res(404))).toBe('missing');
    expect(await probeSource('/api/tracks/1/stream', 4, res(401))).toBe('auth');
    expect(await probeSource('/api/tracks/1/stream', 4, async () => { throw new Error('offline'); })).toBe('network');
    expect(await probeSource('blob:abc', 4, res(200))).toBe('format');
  });

  it('a seek before the song has loaded wins over the position it was loaded at', async () => {
    const { eng } = setup();
    await eng.load(T(1), { position: 60000 });
    eng.el.readyState = 0;
    eng.seek(90000);
    eng.el.duration = 200; eng.el.readyState = 1;
    eng.el.emit('loadedmetadata');
    expect(eng.el.currentTime).toBe(90);
  });

  it('with the 12 s fade on, the next song does not start before this one ends; the end only gets quieter', async () => {
    const { eng, h } = setup();
    eng.settings.crossfade = 12;
    eng.setVolume(1);
    await playAt(eng, T(1), 196);   // 4 s left of a 200 s song
    eng.other.attrs.src = 'next'; eng.nextTrack = T(2); eng.nextReady = true;
    eng._tick();
    expect(eng.track.id).toBe(1);
    expect(h.advances).toEqual([]);
    expect(eng.fading).toBeFalsy();
    expect(eng.el.volume).toBeLessThan(0.5);
    expect(eng.el.volume).toBeGreaterThan(0);
  });

  it('muting during a crossfade silences both songs at once', async () => {
    const { eng } = setup();
    eng.setVolume(0.8);
    await playAt(eng, T(1), 190);
    eng.other.attrs.src = 'next'; eng.nextTrack = T(2); eng.nextReady = true;
    eng._swap(500);
    expect(eng.fading).toBeTruthy();
    eng.setVolume(0);
    expect(eng.els[0].volume).toBe(0);
    expect(eng.els[1].volume).toBe(0);
    clearInterval(eng._fadeTimer);
  });

  it('sleep after this song, chosen at the very end, stops the jump already queued', async () => {
    vi.useFakeTimers();
    const { eng, h } = setup();
    await playAt(eng, T(1), 199.7);
    eng.other.attrs.src = 'next'; eng.nextTrack = T(2); eng.nextReady = true;
    eng._tick();
    expect(eng.gapTimer).toBeTruthy();
    eng.setSleep('end');
    vi.advanceTimersByTime(2000);
    expect(h.advances).toEqual([]);
    expect(eng.track.id).toBe(1);
  });

  it('a new quality is used from the next song: the one prepared at the old quality is prepared again', async () => {
    const { eng } = setup();
    eng.settings.quality = 'high';
    await playAt(eng, T(1), 150);
    eng.other.attrs.src = '/stream/2?quality=high'; eng.nextTrack = T(2); eng.nextReady = true;
    eng.configure({ quality: 'low' });
    expect(eng.nextReady).toBe(false);
    expect(eng.other.getAttribute('src')).toBe(null);
  });

  it('a song chosen while the next one was still loading wins, and the old move is not reported', async () => {
    const { eng, h } = setup();
    await playAt(eng, T(1), 150);
    let finish;
    const realSrc = eng._src.bind(eng);
    eng._src = (t) => (t.id === 2 ? new Promise((r) => { finish = () => r('/s/2'); }) : realSrc(t));
    const cold = eng._advanceCold({ track: T(2), index: 1, qid: 101 }, T(1));
    await flush();
    await eng.load(T(3));
    finish();
    await cold;
    expect(eng.track.id).toBe(3);
    expect(h.advances).toEqual([]);
  });

  it('a seek made while the song is still being found is where it starts', async () => {
    const { eng } = setup();
    let found;
    eng._src = () => new Promise((r) => { found = () => r('/s/1'); });
    const loading = eng.load(T(1), { position: 6000 });
    await flush();
    eng.seek(9000);
    found();
    await loading;
    eng.el.duration = 12; eng.el.readyState = 1;
    eng.el.emit('loadedmetadata');
    expect(eng.el.currentTime).toBe(9);
  });

  it('a pause made while the song is still being found keeps it paused', async () => {
    const { eng } = setup();
    let found;
    eng._src = () => new Promise((r) => { found = () => r('/s/1'); });
    const loading = eng.load(T(1), { autoplay: true });
    await flush();
    eng.pause();
    found();
    await loading;
    expect(eng.el.paused).toBe(true);
    expect(eng.el.plays).toBe(0);
  });
});

describe('pending loads and repeated songs', () => {
  it('while the song is still being found, the remembered play or pause is the intent', async () => {
    const { eng } = setup();
    let found;
    eng._src = () => new Promise((r) => { found = () => r('/s/1'); });
    const loading = eng.load(T(1), { autoplay: true });
    await flush();
    expect(eng.playing).toBe(false);       // the element is paused while the address is found
    expect(eng.intendsPlay).toBe(true);    // but the song is meant to start
    eng.pause();
    expect(eng.intendsPlay).toBe(false);
    eng.play();
    expect(eng.intendsPlay).toBe(true);
    eng.pause();
    found();
    await loading;
    expect(eng.el.paused).toBe(true);
    expect(eng.el.plays).toBe(0);
    expect(eng.intendsPlay).toBe(false);
  });

  it('a song queued twice in a row reports the entry that ended, not the next one', async () => {
    const { eng } = setup();
    const A = T(1), B = T(2);
    // queue A(qid 1), A(qid 2), B(qid 3), playing index 0
    const q = [{ track: A, qid: 1 }, { track: A, qid: 2 }, { track: B, qid: 3 }];
    let idx = 0;
    eng.provider = {
      peek: () => (q[idx + 1] ? { track: q[idx + 1].track, index: idx + 1, qid: q[idx + 1].qid } : null),
      commit: () => { if (!q[idx + 1]) return null; const fromQid = q[idx].qid; idx += 1; return { track: q[idx].track, index: idx, qid: q[idx].qid, fromQid }; },
    };
    const seen = [];
    eng.h.onAdvance = (info, o) => seen.push({ index: info.index, qid: info.qid, fromQid: info.fromQid, repeat: o.repeat });
    await playAt(eng, A, 199);
    eng.el.finish();
    expect(seen).toEqual([{ index: 1, qid: 2, fromQid: 1, repeat: false }]);
    expect(idx).toBe(1);
    expect(eng.el.paused).toBe(false);     // the same file plays again from the start
  });

  it('Repeat One still reports a repeat of the same entry', async () => {
    const { eng } = setup();
    const A = T(1);
    eng.provider = {
      peek: () => ({ track: A, index: 0, qid: 5 }),
      commit: () => ({ track: A, index: 0, qid: 5, fromQid: 5 }),
    };
    const seen = [];
    eng.h.onAdvance = (info, o) => seen.push({ qid: info.qid, fromQid: info.fromQid, repeat: o.repeat });
    await playAt(eng, A, 199);
    eng.el.finish();
    expect(seen).toEqual([{ qid: 5, fromQid: 5, repeat: true }]);
  });
});
