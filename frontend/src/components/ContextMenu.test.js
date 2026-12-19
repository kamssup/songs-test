import { describe, it, expect, vi } from 'vitest';

vi.mock('../lib/api', () => ({ del: vi.fn(), get: vi.fn(), post: vi.fn() }));
vi.mock('../lib/offline', () => ({ downloadTrack() {}, isDownloaded: () => false, removeDownload() {}, offlineSupported: () => true }));
vi.mock('../player/sync', () => ({ addToQueue() {} }));
vi.mock('../lib/likes', () => ({ isLiked: () => false, toggleLike() {} }));
vi.mock('../lib/nav', () => ({ go() {} }));

const { menuPosition, menuAsSheet } = await import('./ContextMenu');

describe('song menu placement', () => {
  it('keeps a popup menu fully on screen near the bottom right corner', () => {
    // A 260x480 menu opened from a button low on a 393x851 phone screen
    const p = menuPosition(300, 700, 260, 480, 393, 851);
    expect(p.left + 260).toBeLessThanOrEqual(393 - 8);
    expect(p.top + 480).toBeLessThanOrEqual(851 - 8);
    expect(p.left).toBeGreaterThanOrEqual(8);
  });
  it('never pushes a menu taller than the screen off the top', () => {
    expect(menuPosition(10, 10, 200, 2000, 400, 800).top).toBe(8);
  });
  it('uses a bottom sheet on phone widths only', () => {
    const win = (w) => ({ matchMedia: (q) => ({ matches: w <= 759 && q.includes('759') }) });
    expect(menuAsSheet(win(393))).toBe(true);
    expect(menuAsSheet(win(1280))).toBe(false);
    expect(menuAsSheet(null)).toBe(false);
  });
});
