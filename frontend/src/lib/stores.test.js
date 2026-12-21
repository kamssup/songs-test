import { describe, expect, it, vi } from 'vitest';

const store = vi.hoisted(() => {
  const m = new Map();
  // Signed out when this version first opened, with an older shared private session and search list on the browser.
  m.set('gs.privateUntil', String(Date.now() + 3_600_000));
  m.set('gs.settings', JSON.stringify({ theme: 'dark', recentSearches: ['secret'] }));
  globalThis.localStorage = { getItem: (k) => (m.has(k) ? m.get(k) : null), setItem: (k, v) => m.set(k, String(v)), removeItem: (k) => m.delete(k) };
  return m;
});
vi.mock('./api', () => ({ get: vi.fn(), put: vi.fn(async () => ({})), post: vi.fn(), setServerTranscodes: () => {}, setStreamFormats: () => {} }));

const { authStore, settingsStore, getPrivateUntil, setPrivateUntil, legacyOwner } = await import('./stores');

describe('one browser, several accounts', () => {
  it('data from before the update with nobody signed in goes to no account', () => {
    expect(legacyOwner()).toBe('unknown');
    authStore.set({ user: { id: 7 }, loaded: true });
    expect(getPrivateUntil()).toBe(0);
    expect(settingsStore.get().recentSearches).toEqual([]);
    expect(settingsStore.get().theme).toBe('dark');
  });
  it('a private session belongs to the account that started it', () => {
    authStore.set({ user: { id: 1 }, loaded: true });
    setPrivateUntil(Date.now() + 60_000);
    authStore.set({ user: { id: 2 }, loaded: true });
    expect(getPrivateUntil()).toBe(0);
    authStore.set({ user: { id: 1 }, loaded: true });
    expect(getPrivateUntil()).toBeGreaterThan(Date.now());
    void store;
  });
});
