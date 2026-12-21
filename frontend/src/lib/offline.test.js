import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest';

const acct = vi.hoisted(() => ({ key: 'u1', subs: new Set(), legacy: null }));
vi.mock('./stores', () => ({
  settingsStore: { get: () => ({ offlineCap: 1 / 1024, quality: 'high' }) },
  accountKey: () => acct.key,
  legacyOwner: () => acct.legacy,
  authStore: { subscribe: (f) => { acct.subs.add(f); return () => acct.subs.delete(f); } },
}));
const signIn = (key) => { acct.key = key; acct.subs.forEach((f) => f()); };
vi.mock('./api', () => ({ streamUrl: (id) => `/tracks/${id}`, coverUrl: () => '', resolveQuality: (q) => q }));

const { downloadTrack, downloadCollection, clearAll, removeDownload, removeTracks, downloadOwner, usageBytes, isDownloaded, setAutoDownload, syncAutoDownloads, unclaimedOldDownloads } = await import('./offline');
const track = (id) => ({ id, title: `Track ${id}` });

beforeEach(async () => {
  const entries = new Map();
  vi.stubGlobal('caches', { open: async () => ({ put: async (key, response) => { entries.set(key, await response.blob()); }, delete: async (key) => entries.delete(key) }), delete: async () => { entries.clear(); } });
  vi.stubGlobal('fetch', vi.fn(async () => new Response(new Uint8Array(700), { headers: { 'Content-Length': '700', 'Content-Type': 'audio/mpeg' } })));
  await clearAll();
});
afterEach(() => vi.unstubAllGlobals());

describe('offline cache mutations', () => {
  it('enforces the storage cap when downloads run concurrently', async () => {
    const results = await Promise.allSettled([downloadTrack(track(1)), downloadTrack(track(2))]);
    expect(results.map((r) => r.status)).toEqual(['fulfilled', 'rejected']);
    expect(await usageBytes()).toBe(700);
    expect(isDownloaded(1)).toBe(true);
    expect(isDownloaded(2)).toBe(false);
  });

  it('counts only successfully saved tracks in a collection', async () => {
    vi.mocked(fetch).mockImplementationOnce(async () => new Response('', { status: 404 }));
    const result = await downloadCollection('test', 'Test', async () => [track(1), track(2)]);
    expect(result.done).toBe(1);
    expect(result.failed).toBe(1);
    expect(isDownloaded(1)).toBe(false);
    expect(isDownloaded(2)).toBe(true);
  });
});


describe('accounts on one browser', () => {
  beforeEach(() => {
    const store = new Map();
    vi.stubGlobal('localStorage', { getItem: (k) => (store.has(k) ? store.get(k) : null), setItem: (k, v) => store.set(k, String(v)), removeItem: (k) => store.delete(k) });
  });
  it('shows each account only its own downloads, and keeps them for when it signs back in', async () => {
    signIn('u1');
    await downloadTrack(track(41));
    expect(isDownloaded(41)).toBe(true);
    signIn('anon');
    expect(isDownloaded(41)).toBe(false);
    signIn('u2');
    expect(isDownloaded(41)).toBe(false);
    signIn('u1');
    expect(isDownloaded(41)).toBe(true);
  });
});

describe('work that outlives a sign-out or a clear', () => {
  beforeEach(() => {
    const store = new Map();
    vi.stubGlobal('localStorage', { getItem: (k) => (store.has(k) ? store.get(k) : null), setItem: (k, v) => store.set(k, String(v)), removeItem: (k) => store.delete(k) });
  });
  it('a song still downloading when the account signs out never lands in the next account', async () => {
    signIn('u1');
    let release;
    vi.mocked(fetch).mockImplementationOnce(() => new Promise((r) => { release = () => r(new Response(new Uint8Array(100), { headers: { 'Content-Length': '100' } })); }));
    const p = downloadTrack(track(808));
    await new Promise((r) => setTimeout(r, 0));
    signIn('anon');
    signIn('u2');
    release();
    await expect(p).rejects.toThrow();
    expect(isDownloaded(808)).toBe(false);
    signIn('u1');
    expect(isDownloaded(808)).toBe(false);
  });
  it('Clear All is not undone by an automatic download whose list was still loading', async () => {
    signIn('u3');
    setAutoDownload('likes', 'Liked Songs', true);
    let release;
    const fetchJson = () => new Promise((r) => { release = () => r({ items: [track(62)] }); });
    const sync = syncAutoDownloads(fetchJson);
    await new Promise((r) => setTimeout(r, 0));
    await clearAll();
    release();
    await sync;
    await new Promise((r) => setTimeout(r, 20));
    expect(isDownloaded(62)).toBe(false);
  });
  it('downloads from before the update stay with nobody when nobody was signed in at the update', () => {
    acct.legacy = 'unknown';
    localStorage.setItem('gs.offline.meta', JSON.stringify({ 5: { id: 5, bytes: 1 } }));
    signIn('u4');
    expect(isDownloaded(5)).toBe(false);
    expect(unclaimedOldDownloads()).toBe(1);
    acct.legacy = null;
  });
});



describe('a removal that waits behind a save, while the account changes', () => {
  // each account has its own cache on this browser, so the stand-in keeps one store per cache name
  let named;
  beforeEach(() => {
    const store = new Map();
    vi.stubGlobal('localStorage', { getItem: (k) => (store.has(k) ? store.get(k) : null), setItem: (k, v) => store.set(k, String(v)), removeItem: (k) => store.delete(k) });
    named = new Map();
    const open = async (name) => {
      if (!named.has(name)) named.set(name, new Map());
      const m = named.get(name);
      return { put: async (k, r) => { m.set(k, await r.blob()); }, delete: async (k) => m.delete(k), match: async (k) => (m.has(k) ? new Response(m.get(k)) : undefined) };
    };
    vi.stubGlobal('caches', { open, delete: async (name) => named.delete(name) });
    vi.stubGlobal('fetch', vi.fn(async () => new Response(new Uint8Array(100), { headers: { 'Content-Length': '100', 'Content-Type': 'audio/mpeg' } })));
  });
  async function bothHave41() {
    signIn('u20'); await downloadTrack(track(41));
    signIn('u10'); await downloadTrack(track(41));
  }
  function slowSave(id) {
    let release;
    vi.mocked(fetch).mockImplementationOnce(() => new Promise((r) => { release = () => r(new Response(new Uint8Array(100), { headers: { 'Content-Length': '100' } })); }));
    const p = downloadTrack(track(id)).catch(() => {});
    return { p, release: () => release() };
  }
  const cached = (acc, id) => [...named.entries()].some(([n, m]) => n.endsWith(acc) && m.has(`/offline/track/${id}`));

  it("Clear All asked by one account never clears the next account's downloads", async () => {
    await bothHave41();
    const slow = slowSave(42);
    await new Promise((r) => setTimeout(r, 0));
    const cleared = clearAll();
    signIn('anon'); signIn('u20');
    slow.release(); await slow.p; await cleared;
    expect(isDownloaded(41)).toBe(true);
    expect(cached('u20', 41)).toBe(true);
    signIn('u10');
    expect(isDownloaded(41)).toBe(false);
  });

  it("removing one song asked by one account never removes it from the next account", async () => {
    await bothHave41();
    const slow = slowSave(42);
    await new Promise((r) => setTimeout(r, 0));
    const removed = removeDownload(41);
    signIn('anon'); signIn('u20');
    slow.release(); await slow.p; await removed;
    expect(isDownloaded(41)).toBe(true);
    expect(cached('u20', 41)).toBe(true);
    signIn('u10');
    expect(isDownloaded(41)).toBe(false);
    expect(cached('u10', 41)).toBe(false);
  });

  it('removing a song in the same account still works', async () => {
    signIn('u30'); await downloadTrack(track(7));
    await removeDownload(7);
    expect(isDownloaded(7)).toBe(false);
    expect(cached('u30', 7)).toBe(false);
  });

  it("removing a whole list confirmed by one account never removes the next account's songs", async () => {
    signIn('u21'); await downloadTrack(track(41)); await downloadTrack(track(43));
    signIn('u11'); await downloadTrack(track(41)); await downloadTrack(track(43));
    const slow = slowSave(44);
    await new Promise((r) => setTimeout(r, 0));
    const owner = downloadOwner();   // confirmed now; the list loads and the removals run later
    const removing = removeTracks([track(41), track(43)], owner);
    signIn('anon'); signIn('u21');
    slow.release(); await slow.p; await removing;
    expect(isDownloaded(41)).toBe(true);
    expect(isDownloaded(43)).toBe(true);
    expect(cached('u21', 41) && cached('u21', 43)).toBe(true);
    signIn('u11');
    expect(isDownloaded(41) || isDownloaded(43)).toBe(false);
  });
});
