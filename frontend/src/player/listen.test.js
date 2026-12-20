import { describe, it, expect } from 'vitest';
import { ListenMeter } from './listen';

describe('time listened', () => {
  it('counts only playing time, not seeking or buffering', () => {
    let t = 0;
    const m = new ListenMeter(() => t);
    const a = { id: 1, duration_ms: 200000 };
    m.begin(a);
    m.run(); t = 10000; m.stop(); // 10 s, then buffering
    t = 25000; m.run(); t = 30000; // 5 s more, then a seek to near the end changes nothing
    expect(m.current().ms).toBe(15000);
    const ended = m.begin({ id: 2 });
    expect(ended.ms).toBe(15000);
    expect(ended.track).toBe(a);
  });
  it('gives each play its own number, so a short song played twice counts twice', () => {
    const m = new ListenMeter(() => 0);
    const a = { id: 1 };
    m.begin(a); const first = m.begin(a); const second = m.begin(null);
    expect(first.occ).not.toBe(second.occ);
    expect(m.current()).toBe(null);
  });
});

describe('history', () => {
  it('sends real listening time once per play, never past the song length', async () => {
    const { logPlay } = await import('./sync');
    const sent = [];
    const send = (b) => sent.push(b);
    const t = { id: 9, duration_ms: 100000 };
    expect(logPlay(t, { track: t, ms: 20000, occ: 1 }, true, send)).toBe(false); // seeked to the end after 20 s: not a listen
    expect(logPlay(t, { track: t, ms: 60000, occ: 2 }, true, send)).toBe(true);
    expect(logPlay(t, { track: t, ms: 60000, occ: 2 }, true, send)).toBe(false); // same play reported twice
    expect(logPlay(t, { track: t, ms: 250000, occ: 3 }, false, send)).toBe(true);
    expect(sent.map((b) => b.ms_played)).toEqual([60000, 100000]);
    expect(logPlay(t, { track: { id: 4 }, ms: 60000, occ: 4 }, false, send)).toBe(false); // measured a different song
  });
});
