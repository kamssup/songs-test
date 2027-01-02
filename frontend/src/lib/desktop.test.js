import { describe, it, expect, beforeEach, afterEach } from 'vitest';
import { newerVersion, desktopUpdate, desktopVersion } from './desktop';

// tests run in node: a bare window object stands in for the page's
beforeEach(() => { globalThis.window = {}; });
afterEach(() => { delete globalThis.window; });

describe('Windows app version', () => {
  it('compares versions number by number', () => {
    expect(newerVersion('1.1.0', '1.0.0')).toBe(true);
    expect(newerVersion('1.10.0', '1.9.2')).toBe(true);
    expect(newerVersion('1.0.0', '1.0.0')).toBe(false);
    expect(newerVersion('1.0.0', '1.1.0')).toBe(false);
    expect(newerVersion('2', '1.9.9')).toBe(true);
  });
  it('offers an update only inside an older Windows app', () => {
    const win = { version: '1.1.0', url: '/download/windows', size: 1 };
    expect(desktopVersion()).toBe(null);
    expect(desktopUpdate(win)).toBe(null);          // a browser: nothing to update
    window.__SONGS_DESKTOP__ = { version: '1.0.0', os: 'windows' };
    expect(desktopUpdate(win)).toBe(win);
    window.__SONGS_DESKTOP__ = { version: '1.1.0', os: 'windows' };
    expect(desktopUpdate(win)).toBe(null);          // already the newest
    expect(desktopUpdate(null)).toBe(null);         // the server has no Windows app
  });
});
