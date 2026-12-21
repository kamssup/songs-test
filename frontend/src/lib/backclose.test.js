import { describe, it, expect, vi, beforeEach } from 'vitest';

const store = (() => {
  let s = { menu: null, dialog: null, npOpen: false, rightPanel: null, deviceMenu: false, installOpen: false, shortcutsOpen: false };
  const subs = new Set();
  return { get: () => s, set: (p) => { s = { ...s, ...(typeof p === 'function' ? p(s) : p) }; subs.forEach((f) => f()); }, subscribe: (f) => { subs.add(f); return () => subs.delete(f); } };
})();
vi.mock('./stores', () => ({ uiStore: store }));
const { topOverlay, startBackToClose } = await import('./backclose');

function fakeWindow() {
  const entries = [{ state: { key: 'a' }, href: 'https://x/library' }];
  let i = 0;
  const listeners = {};
  const w = {
    location: { get href() { return entries[i].href; } },
    matchMedia: () => ({ matches: false }),
    history: {
      get state() { return entries[i].state; },
      pushState(st, _t, href) { entries.splice(i + 1); entries.push({ state: st, href: href ?? entries[i].href }); i += 1; },
      replaceState(st, _t, href) { entries[i] = { state: st, href: href ?? entries[i].href }; },
      back() { if (i > 0) { i -= 1; (listeners.popstate || []).forEach((f) => f()); } },
      forward() { if (i < entries.length - 1) { i += 1; (listeners.popstate || []).forEach((f) => f()); } },
    },
    addEventListener(t, f) { (listeners[t] ||= []).push(f); },
    fire(t) { (listeners[t] || []).forEach((f) => f()); },
    get depth() { return entries.length; }, get index() { return i; },
    go(href) { entries.splice(i + 1); entries.push({ state: { key: 'b' }, href }); i += 1; },
  };
  return w;
}

describe('Back closes the top layer', () => {
  it('picks the layer on top first', () => {
    expect(topOverlay({ menu: {}, npOpen: true }, false)).toEqual({ menu: null });
    expect(topOverlay({ npOpen: true, rightPanel: 'queue' }, false)).toEqual({ rightPanel: null });
    expect(topOverlay({ npOpen: true, rightPanel: 'queue' }, true)).toEqual({ npOpen: false });  // side panel on wide screens stays
    expect(topOverlay({}, false)).toBeNull();
  });

  it('opening the full-screen player adds one entry, and Back closes the queue then the player', () => {
    vi.useFakeTimers();
    const w = fakeWindow();
    startBackToClose(w);
    store.set({ npOpen: true });
    expect(w.depth).toBe(2);
    store.set({ rightPanel: 'queue' });
    expect(w.depth).toBe(2);                         // still one entry for everything open
    w.history.back();                                // Back: queue sheet closes, player stays
    expect(store.get().rightPanel).toBeNull();
    expect(store.get().npOpen).toBe(true);
    w.history.back();                                // Back again: player closes, page stays
    expect(store.get().npOpen).toBe(false);
    expect(w.location.href).toBe('https://x/library');
    // closing with a button takes the extra entry off again
    store.set({ menu: { items: [] } });
    const depth = w.index;
    store.set({ menu: null });
    vi.advanceTimersByTime(100);
    expect(w.index).toBe(depth - 1);
    vi.useRealTimers();
  });

  it("a layer opened while our own Back is on its way stays open", async () => {
    vi.useFakeTimers();
    vi.resetModules();
    const fresh = await import('./backclose');
    const w = fakeWindow();
    const queued = [];
    const syncBack = w.history.back;
    w.history.back = () => { queued.push(syncBack); };       // the browser delivers popstate a moment later
    fresh.startBackToClose(w);
    store.set({ menu: { items: [] } });
    store.set({ menu: null });
    vi.advanceTimersByTime(100);                             // our Back to take the menu's entry off is sent
    store.set({ npOpen: true });                             // the player is tapped before it arrives
    queued.shift()();
    expect(store.get().npOpen).toBe(true);
    expect(w.history.state.songsGuard).toBe(true);           // and Back still closes it
    store.set({ npOpen: false });
    vi.useRealTimers();
  });

  it('a page change right after a menu closes is not undone (Log out, then the sign-in page)', async () => {
    vi.useFakeTimers();
    vi.resetModules();
    const fresh = await import('./backclose');
    const w = fakeWindow();
    fresh.startBackToClose(w);
    store.set({ menu: { items: [] } });
    store.set({ menu: null });                               // the menu closes as its item is picked...
    w.history.pushState({ key: 'login' }, '', 'https://x/login');   // ...and the app moves on before 50 ms
    vi.advanceTimersByTime(100);
    expect(w.location.href).toBe('https://x/login');
    vi.useRealTimers();
  });

  it('a page change made while our own Back is on its way is put back', async () => {
    vi.useFakeTimers();
    vi.resetModules();
    const fresh = await import('./backclose');
    const w = fakeWindow();
    const queued = [];
    const syncBack = w.history.back;
    w.history.back = () => { queued.push(syncBack); };
    fresh.startBackToClose(w);
    store.set({ menu: { items: [] } });
    store.set({ menu: null });
    vi.advanceTimersByTime(100);                             // our Back is sent
    w.history.pushState({ key: 'login' }, '', 'https://x/login');   // the app moves on (Log out answered)
    queued.shift()();                                        // our Back arrives and takes the page away...
    expect(w.location.href).toBe('https://x/login');         // ...and is undone
    vi.useRealTimers();
  });

  it('leaving the page cancels the clean-up (a typed address, a full reload)', async () => {
    vi.useFakeTimers();
    vi.resetModules();
    const fresh = await import('./backclose');
    const w = fakeWindow();
    fresh.startBackToClose(w);
    store.set({ menu: { items: [] } });
    const at = w.index;
    store.set({ menu: null });
    w.fire('beforeunload');
    vi.advanceTimersByTime(100);
    expect(w.index).toBe(at);                                // no Back was sent
    vi.useRealTimers();
  });
});
