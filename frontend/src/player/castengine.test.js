import { describe, it, expect, vi } from 'vitest';
import { CastEngine } from './castengine';
import { Output } from './output';

vi.mock('./engine', () => ({ getEngine: () => null }));

const T = (id) => ({ id, title: `Song ${id}`, duration_ms: 200000 });
const flush = async () => { for (let i = 0; i < 12; i++) await Promise.resolve(); };

function setup({ queue = [T(1), T(2), T(3)], links } = {}) {
  const clock = { t: 1000 };
  let idx = 0;
  const remote = { pos: 0, load: vi.fn(), setNext: vi.fn(), play: vi.fn(), pause: vi.fn(), seek: vi.fn(), stop: vi.fn(), setVolume: vi.fn(), position() { return this.pos; } };
  const give = async (ids) => ({ links: Object.fromEntries(ids.map((i) => [i, { url: `/l/${i}`, type: 'audio/mpeg', cover: null }])), refused: {} });
  const eng = new CastEngine({ remote, links: vi.fn(links || give), origin: 'https://s.test', now: () => clock.t, wait: async () => {} });
  eng.provider = {
    peek: () => (queue[idx + 1] ? { track: queue[idx + 1], index: idx + 1, qid: idx + 101 } : null),
    commit: () => { if (!queue[idx + 1]) return null; idx += 1; return { track: queue[idx], index: idx, qid: idx + 100, fromQid: idx + 99 }; },
  };
  const h = {};
  for (const k of ['onAdvance', 'onUnplayable', 'onPlayState', 'onQueueEnd', 'onStatus', 'onSleep', 'onTrack', 'onProgress']) h[k] = vi.fn();
  eng.h = h;
  const sent = () => remote.load.mock.calls.at(-1)[0];
  const say = async (key, state, idle) => { eng.onStatus({ key, state, idle }); await flush(); };
  const start = async (o) => { await eng.load(T(1), o); await say(sent()[0].key, 'playing'); clock.t += 5000; };
  return { eng, remote, h, clock, sent, say, start, setQueue: (q) => { queue = q; } };
}

describe('cast engine', () => {
  it('sends the song and the one after it, with full addresses', async () => {
    const { remote, start } = setup();
    await start({ position: 30000 });
    const [items, at, play] = remote.load.mock.calls[0];
    expect(items.map((i) => i.url)).toEqual(['https://s.test/l/1', 'https://s.test/l/2']);
    expect([at, play]).toEqual([30000, true]);
  });

  it('the last pause, play or seek made while links are fetched is what the speaker gets', async () => {
    let open;
    const gate = new Promise((r) => { open = r; });
    const { eng, remote } = setup({ links: async (ids) => { await gate; return { links: Object.fromEntries(ids.map((i) => [i, { url: '/x', type: 'a' }])) }; } });
    const p = eng.load(T(1));
    eng.seek(50000); eng.pause();
    open(); await p;
    expect(remote.load.mock.calls[0].slice(1)).toEqual([50000, false]);
    expect(remote.seek).not.toHaveBeenCalled();
  });

  it('a link that ran out is replaced and the song carries on from the same place', async () => {
    const { eng, remote, h, sent, say, start } = setup();
    await start();
    remote.pos = 90000; eng.tick();
    remote.pos = 0;
    await say(sent()[0].key, 'idle', 'error');
    expect(remote.load).toHaveBeenCalledTimes(2);
    expect(remote.load.mock.calls[1][1]).toBe(90000);
    expect(h.onUnplayable).not.toHaveBeenCalled();
  });

  it('a song the speaker cannot play is skipped, but one it never reached is not', async () => {
    const a = setup();
    await a.start();
    for (let i = 0; i < 3; i++) await a.say(a.sent()[0].key, 'idle', 'error');
    expect(a.h.onUnplayable).toHaveBeenCalledWith(expect.objectContaining({ id: 1 }), 'format');
    const b = setup();
    b.eng.onUnreachable = vi.fn();
    await b.eng.load(T(1));
    for (let i = 0; i < 3; i++) await b.say(b.sent()[0].key, 'idle', 'error');
    expect(b.eng.onUnreachable).toHaveBeenCalledTimes(1);
    expect(b.h.onUnplayable).not.toHaveBeenCalled();
    expect(b.h.onPlayState).toHaveBeenLastCalledWith(false, { external: true });
  });

  it('a song that is no longer next but starts anyway gives way to the right one', async () => {
    const { eng, remote, h, sent, say, start, setQueue } = setup();
    await start();
    const old = sent()[1].key;
    setQueue([T(1), T(9)]);
    eng.provider.peek = () => ({ track: T(9), index: 1, qid: 'new' });
    eng.provider.commit = () => ({ track: T(9), index: 1, qid: 'new' });
    eng.tick(); await flush();
    expect(remote.setNext.mock.calls.at(-1)[0].track.id).toBe(9);
    await say(old, 'playing');
    expect(sent()[0].track.id).toBe(9);
    expect(h.onAdvance.mock.calls[0][0].track.id).toBe(9);
  });

  it('a late status about an older song changes nothing', async () => {
    const { eng, h, sent, say, start } = setup();
    await start();
    const old = sent()[0].key;
    await eng.load(T(3));
    await say(sent()[0].key, 'playing');
    await say(old, 'paused'); await say(old, 'idle', 'finished');
    expect(eng.playing).toBe(true);
    expect(h.onAdvance).not.toHaveBeenCalled();
  });

  it('a pause sent here is not taken for one made on the speaker', async () => {
    const { eng, h, sent, say, start } = setup();
    await start();
    eng.pause();
    await say(sent()[0].key, 'playing');     // still on its way
    await say(sent()[0].key, 'paused');
    expect(h.onPlayState.mock.calls.filter((c) => c[1].external)).toEqual([]);
    await say(sent()[0].key, 'playing');     // now someone tapped the speaker
    expect(h.onPlayState).toHaveBeenLastCalledWith(true, { external: true });
  });

  it('never sends this browser\'s own volume to a speaker that just connected', () => {
    const { eng, remote, clock } = setup();
    eng.onVolume = vi.fn();
    eng.setVolume(1);
    eng.onRemoteVolume(0.2);
    expect(eng.onVolume).toHaveBeenCalledWith(0.2);
    eng.setVolume(0.2);
    expect(remote.setVolume).not.toHaveBeenCalled();
    eng.setVolume(0.5);
    eng.onRemoteVolume(0.2);                 // the speaker's old volume, reported late
    expect(remote.setVolume.mock.calls).toEqual([[0.5]]);
    expect(eng.onVolume).toHaveBeenCalledTimes(1);
    clock.t += 5000;
    eng.onRemoteVolume(0.8);                 // turned up on the speaker
    expect(eng.onVolume).toHaveBeenLastCalledWith(0.8);
  });

  it('the sleep timer stops the speaker, and "end of song" lets nothing follow', async () => {
    const a = setup();
    await a.start();
    a.eng.setSleep(5);
    a.clock.t += 301000; a.eng.tick();
    expect(a.remote.pause).toHaveBeenCalled();
    expect(a.h.onSleep).toHaveBeenCalledTimes(1);
    const b = setup();
    await b.start();
    b.eng.setSleep('end');
    expect(b.remote.setNext).toHaveBeenLastCalledWith(null);
    await b.say(b.sent()[0].key, 'idle', 'finished');
    expect(b.h.onSleep).toHaveBeenCalledTimes(1);
    expect(b.h.onAdvance).not.toHaveBeenCalled();
  });

  it('keeps the time listened and the sleep timer when the song moves to the speaker and back', async () => {
    const { eng, clock } = setup();
    const { ListenMeter } = await import('./listen');
    const meter = new ListenMeter(() => clock.t);
    const local = { track: T(1), playing: true, sleep: { kind: 'end' }, meter, h: {}, getPosition: () => 40000, stop() { this.track = null; meter.begin(null); }, load: vi.fn() };
    meter.begin(T(1)); meter.run(); clock.t += 25000;
    const out = new Output(local);
    out.h = { onPlayState: vi.fn() };
    out.useCast(eng);
    out.toCast();
    expect(out.meter.current().ms).toBe(25000);
    expect(eng.sleep).toEqual({ kind: 'end' });
    out.toLocal();
    expect(local.load.mock.calls[0][1]).toEqual({ position: 40000, autoplay: false });
    expect(out.h.onPlayState).toHaveBeenCalledWith(false, { external: true });
  });
});
