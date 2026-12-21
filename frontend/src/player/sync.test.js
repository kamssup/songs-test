import { describe, it, expect, vi } from 'vitest';

vi.mock('../lib/livesync', () => ({ handleLibraryEvent: vi.fn() }));
vi.mock('../lib/api', () => ({ get: vi.fn(), post: vi.fn(), patch: vi.fn(), streamUrl: (id) => `/api/tracks/${id}/stream` }));
vi.mock('../lib/offline', () => ({ isDownloaded: () => false, getOfflineBlobUrl: async () => null, setOfflineUrlInUse: () => {} }));
vi.mock('./engine', () => ({ getEngine: () => ({}) }));
vi.mock('./mediasession', () => ({ updateMediaSession() {}, bindMediaActions() {}, setMediaPosition() {}, setPlaybackState() {} }));
vi.mock('../lib/stores', () => ({ settingsStore: { get: () => ({}), subscribe: () => () => {} }, toast() {}, toastError() {}, announce() {}, setOnline() {} }));

const { advanceReport, unplayableMessage, pickPlayable, playWindow } = await import('./sync');

describe('player sync helpers', () => {
  it('reports the song that finished, plus where the queue moved, when a song ends', () => {
    expect(advanceReport({ id: 7 }, { track: { id: 8 }, qid: 55, index: 3 })).toEqual({
      track_id: 7, position_ms: 0, is_playing: true, ended: true, next_qid: 55, queue_index: 3,
    });
  });
  it('names the entry that ended, so a song queued twice in a row reports the right play', () => {
    expect(advanceReport({ id: 7 }, { track: { id: 7 }, qid: 2, index: 1, fromQid: 1 })).toMatchObject({ track_id: 7, qid: 1, next_qid: 2 });
  });
  it('sends the whole of a 500-song list played from its first song, and 50 before a pick further down', () => {
    expect(playWindow(500, 0)).toEqual([0, 500]);
    expect(playWindow(600, 0)).toEqual([0, 500]);
    expect(playWindow(600, 300)).toEqual([100, 600]);   // near the end the window fills from earlier songs
    expect(playWindow(600, 590)).toEqual([100, 600]);
    expect(playWindow(30, 10)).toEqual([0, 30]);
  });
  it('explains why a song was skipped', () => {
    expect(unplayableMessage({ title: 'A' }, 'missing')).toMatch(/A/);
    expect(unplayableMessage({ title: 'A' }, 'missing')).not.toBe(unplayableMessage({ title: 'A' }, 'format'));
    expect(unplayableMessage({ title: 'A', codec: 'alac' }, 'format')).toMatch(/alac/i);
  });
});

describe('shouldSeek', async () => {
  const { shouldSeek } = await import('./sync.js');
  it('jumps only for a real seek when the server counts seeks', () => {
    const old = { seek_id: 3, version: 10, is_playing: true };
    expect(shouldSeek(old, { seek_id: 3, version: 11, is_playing: true }, 10000, 16000, false)).toBe(false);
    expect(shouldSeek(old, { seek_id: 4, version: 11, is_playing: true }, 10000, 60000, false)).toBe(true);
    expect(shouldSeek(old, { seek_id: 4, version: 11, is_playing: true }, 10000, 10800, false)).toBe(false);
  });
  it('never jumps while loading on an older server', () => {
    const old = { version: 10, is_playing: true };
    expect(shouldSeek(old, { version: 11, is_playing: true }, 10000, 20000, true)).toBe(false);
    expect(shouldSeek(old, { version: 11, is_playing: true }, 10000, 20000, false)).toBe(true);
    expect(shouldSeek(old, { version: 11, is_playing: true }, 10000, 12500, false)).toBe(false);
  });
});

describe('pickPlayable', () => {
  const keep = (x) => x !== 'x';
  it('keeps the picked occurrence when songs before it drop out', () => {
    expect(pickPlayable(['x', 'A', 'B'], 1, keep)).toEqual({ list: ['A', 'B'], index: 0, gone: false });
    expect(pickPlayable(['A', 'B', 'A', 'C'], 2, keep)).toEqual({ list: ['A', 'B', 'A', 'C'], index: 2, gone: false });
  });
  it('picks the next song when the picked one drops out', () => {
    expect(pickPlayable(['A', 'x', 'B'], 1, keep)).toEqual({ list: ['A', 'B'], index: 1, gone: true });
    expect(pickPlayable(['A', 'x'], 1, keep)).toEqual({ list: ['A'], index: 0, gone: true });
  });
});
