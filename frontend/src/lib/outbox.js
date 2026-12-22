// Changes made with no connection (likes, adding and removing playlist songs, renaming, public or private, adding a
// playlist to Your Library) are kept in this browser, per account, and sent in order when the connection is back.
// What the person sees changes at once; the server catches up.
import { api } from './api';
import { accountKey, toast, netStore } from './stores';

const key = () => `gs.outbox.${accountKey()}`;
// only changes that are safe to send late, and in the order they were made
const QUEUEABLE = [
  /^\/api\/tracks\/\d+\/like$/,
  /^\/api\/playlists\/\d+\/tracks(\/\d+)?$/,
  /^\/api\/playlists\/\d+$/,
  /^\/api\/playlists\/\d+\/save$/,
];
export const queueable = (method, path) => method !== 'GET' && QUEUEABLE.some((r) => r.test(path));

function read() { try { const v = JSON.parse(localStorage.getItem(key()) || '[]'); return Array.isArray(v) ? v : []; } catch { return []; } }
function write(list) { try { localStorage.setItem(key(), JSON.stringify(list)); } catch { /* storage off */ } }
export const pendingCount = () => read().length;

/** Sends a change, or keeps it to send later when there's no connection. Resolves with the server's answer, or
 *  `{ queued: true }` when it was kept. Other errors (not allowed, not found) still throw. */
export async function sendOrQueue(method, path, body) {
  if (read().length && queueable(method, path)) { enqueue(method, path, body); flushSoon(); return { queued: true }; }   // keep the order
  try {
    return await api(path, { method, body });
  } catch (e) {
    if (e.status !== 0 || !queueable(method, path)) throw e;
    enqueue(method, path, body);
    return { queued: true };
  }
}

function enqueue(method, path, body) {
  const list = read();
  list.push({ method, path, body: body ?? null, at: Date.now() });
  write(list.slice(-500));
  if (list.length === 1) toast('Saved on this device. It syncs when you\'re back online.');
}

let flushing = false;
let timer = 0;
export function flushSoon(ms = 1500) { clearTimeout(timer); timer = setTimeout(flush, ms); }

/** Sends what was kept, oldest first. Stops at the first network failure; drops a change the server refuses. */
export async function flush() {
  if (flushing || !netStore.get().online) return;
  flushing = true;
  let sent = 0;
  try {
    for (;;) {
      const list = read();
      if (!list.length) break;
      const op = list[0];
      try { await api(op.path, { method: op.method, body: op.body ?? undefined }); sent++; } catch (e) {
        if (e.status === 0) break;           // still offline: try again later
      }
      write(read().slice(1));
    }
  } finally {
    flushing = false;
  }
  if (sent) {
    toast(`Synced ${sent === 1 ? 'a change' : `${sent} changes`} made offline`);
    if (typeof window !== 'undefined') {
      window.dispatchEvent(new CustomEvent('gs:library'));
      window.dispatchEvent(new CustomEvent('gs:likes'));
    }
  }
}

if (typeof window !== 'undefined') {
  window.addEventListener('online', () => flushSoon());
  setTimeout(() => flushSoon(0), 3000);
}
