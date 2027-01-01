import { beforeEach, describe, expect, it, vi } from 'vitest';

const net = vi.hoisted(() => ({ online: true, calls: [], fail: 0, toasts: [] }));
vi.mock('./stores', () => ({
  accountKey: () => 'u1',
  toast: (m) => net.toasts.push(m),
  netStore: { get: () => ({ online: net.online }) },
}));
vi.mock('./api', () => ({
  api: async (path, { method }) => {
    if (net.fail === 'network') { const e = new Error('offline'); e.status = 0; throw e; }
    if (net.fail === 'denied') { const e = new Error('nope'); e.status = 404; throw e; }
    if (typeof net.fail === 'number' && net.fail) { const e = new Error('later'); e.status = net.fail; throw e; }
    net.calls.push(`${method} ${path}`);
    return { ok: true };
  },
}));

const mem = new Map();
vi.stubGlobal('localStorage', { getItem: (k) => (mem.has(k) ? mem.get(k) : null), setItem: (k, v) => mem.set(k, String(v)), removeItem: (k) => mem.delete(k), clear: () => mem.clear() });

const { sendOrQueue, flush, pendingCount, queueable } = await import('./outbox');

beforeEach(() => { localStorage.clear(); net.calls = []; net.fail = 0; net.toasts = []; net.online = true; });

describe('offline outbox', () => {
  it('sends straight away when online', async () => {
    expect(await sendOrQueue('POST', '/api/tracks/1/like')).toEqual({ ok: true });
    expect(net.calls).toEqual(['POST /api/tracks/1/like']);
    expect(pendingCount()).toBe(0);
  });

  it('keeps changes made offline and sends them in order later', async () => {
    net.fail = 'network';
    expect(await sendOrQueue('POST', '/api/tracks/1/like')).toEqual({ queued: true });
    expect(await sendOrQueue('POST', '/api/playlists/3/tracks', { track_ids: [1] })).toEqual({ queued: true });
    expect(await sendOrQueue('DELETE', '/api/tracks/1/like')).toEqual({ queued: true });
    expect(pendingCount()).toBe(3);
    expect(net.toasts.length).toBe(1);
    net.fail = 0;
    await flush();
    expect(net.calls).toEqual(['POST /api/tracks/1/like', 'POST /api/playlists/3/tracks', 'DELETE /api/tracks/1/like']);
    expect(pendingCount()).toBe(0);
  });

  it('queues behind earlier changes even once online, so the order holds', async () => {
    net.fail = 'network';
    await sendOrQueue('POST', '/api/tracks/1/like');
    net.fail = 0;
    expect(await sendOrQueue('DELETE', '/api/tracks/1/like')).toEqual({ queued: true });
    await flush();
    expect(net.calls).toEqual(['POST /api/tracks/1/like', 'DELETE /api/tracks/1/like']);
  });

  it('keeps a change through a passing fault on the server or a sign-out, but not forever', async () => {
    net.fail = 'network';
    await sendOrQueue('POST', '/api/tracks/1/like');
    for (const status of [401, 429, 500]) { net.fail = status; await flush(); expect(pendingCount()).toBe(1); }
    net.fail = 0;
    await flush();
    expect(net.calls).toEqual(['POST /api/tracks/1/like']);
    net.fail = 'network';
    await sendOrQueue('POST', '/api/tracks/2/like');
    net.fail = 500;
    for (let i = 0; i < 10; i++) await flush();
    expect(pendingCount()).toBe(0);
  });

  it('drops a change the server refuses, and never queues other errors or other writes', async () => {
    net.fail = 'denied';
    await expect(sendOrQueue('POST', '/api/tracks/1/like')).rejects.toThrow('nope');
    net.fail = 'network';
    await expect(sendOrQueue('POST', '/api/playlists')).rejects.toThrow('offline');
    expect(queueable('DELETE', '/api/playlists/2/save')).toBe(true);
    expect(queueable('POST', '/api/admin/users')).toBe(false);
  });
});
