import { describe, it, expect, vi } from 'vitest';

vi.mock('../lib/livesync', () => ({ handleLibraryEvent: vi.fn() }));
vi.mock('../lib/api', () => ({ get: vi.fn(), post: vi.fn(), patch: vi.fn(), streamUrl: (id) => `/api/tracks/${id}/stream` }));
vi.mock('../lib/offline', () => ({ isDownloaded: () => false, getOfflineBlobUrl: async () => null, setOfflineUrlInUse: () => {} }));
vi.mock('./engine', () => ({ getEngine: () => ({}) }));
vi.mock('./mediasession', () => ({ updateMediaSession() {}, bindMediaActions() {}, setMediaPosition() {}, setPlaybackState() {} }));
vi.mock('../lib/stores', () => ({ settingsStore: { get: () => ({}), subscribe: () => () => {} }, toast() {}, toastError() {}, announce() {}, setOnline() {} }));

const { advanceReport, unplayableMessage } = await import('./sync');

describe('player sync helpers', () => {
  it('reports the song that finished, plus where the queue moved, when a song ends', () => {
    expect(advanceReport({ id: 7 }, { track: { id: 8 }, qid: 55, index: 3 })).toEqual({
      track_id: 7, position_ms: 0, is_playing: true, ended: true, next_qid: 55, queue_index: 3,
    });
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
