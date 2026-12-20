import { describe, it, expect, vi, beforeEach } from 'vitest';

if (typeof globalThis.window === 'undefined') globalThis.window = new EventTarget();

const applyRemoteLike = vi.fn();
const loadServerSettings = vi.fn();
const refreshMe = vi.fn(() => Promise.resolve());
vi.mock('./likes', () => ({ applyRemoteLike }));
vi.mock('./stores', () => ({ loadServerSettings, refreshMe }));
const { handleLibraryEvent } = await import('./livesync');

describe('live sync with other devices', () => {
  beforeEach(() => { vi.useFakeTimers(); applyRemoteLike.mockClear(); loadServerSettings.mockClear(); refreshMe.mockClear(); });

  it('shows a like made on the phone at once and reloads library pages', () => {
    const seen = [];
    const on = (e) => seen.push(e.type);
    ['gs:likes', 'gs:sync', 'gs:library'].forEach((t) => window.addEventListener(t, on));
    handleLibraryEvent({ kind: 'likes', track_id: 7, liked: true, device_id: 'phone' }, 'web-1');
    expect(applyRemoteLike).toHaveBeenCalledWith(7, true);
    expect(seen).toEqual(['gs:likes']);
    vi.runAllTimers();
    expect(seen).toEqual(['gs:likes', 'gs:sync', 'gs:library']);
    ['gs:likes', 'gs:sync', 'gs:library'].forEach((t) => window.removeEventListener(t, on));
  });

  it("doesn't redo its own like, but other changes still reload", () => {
    handleLibraryEvent({ kind: 'likes', track_id: 7, liked: false, device_id: 'web-1' }, 'web-1');
    expect(applyRemoteLike).not.toHaveBeenCalled();
    handleLibraryEvent({ kind: 'settings' }, 'web-1');
    expect(loadServerSettings).toHaveBeenCalledTimes(1);
    handleLibraryEvent({ kind: 'profile' }, 'web-1');
    expect(refreshMe).toHaveBeenCalledTimes(1);
  });

  it('runs one reload for a burst of playlist changes', () => {
    let n = 0;
    const on = () => { n += 1; };
    window.addEventListener('gs:sync', on);
    handleLibraryEvent({ kind: 'playlists' }, null);
    handleLibraryEvent({ kind: 'playlists' }, null);
    handleLibraryEvent({ kind: 'catalog' }, null);
    vi.runAllTimers();
    expect(n).toBe(1);
    handleLibraryEvent(null, null);
    handleLibraryEvent({ kind: 'nope' }, null);
    vi.runAllTimers();
    expect(n).toBe(1);
    window.removeEventListener('gs:sync', on);
  });
});
