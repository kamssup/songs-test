import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest';

vi.mock('./stores', () => ({ settingsStore: { get: () => ({ offlineCap: 1 / 1024, quality: 'high' }) } }));
vi.mock('./api', () => ({ streamUrl: (id) => `/tracks/${id}`, coverUrl: () => '', resolveQuality: (q) => q }));

const { downloadTrack, downloadCollection, clearAll, usageBytes, isDownloaded } = await import('./offline');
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
