// The last answer to each page's reads, kept per account in this browser (IndexedDB, with a copy in memory), so a page
// opens at once with what it showed last time and refreshes quietly. Only that account's own reads are kept, and
// another account signing in here never sees them.
import { accountKey } from './stores';

const DB = 'gs-cache';
const STORE = 'reads';
const MAX_BYTES = 2_000_000;      // one answer; bigger ones (a huge library page) aren't kept
const mem = new Map();            // `${account}|${path}` -> data
let dbp = null;

function open() {
  if (dbp) return dbp;
  dbp = new Promise((resolve) => {
    try {
      if (typeof indexedDB === 'undefined') { resolve(null); return; }
      const req = indexedDB.open(DB, 1);
      req.onupgradeneeded = () => { req.result.createObjectStore(STORE); };
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => resolve(null);
      req.onblocked = () => resolve(null);
    } catch { resolve(null); }
  });
  return dbp;
}

/** Reads that are about the moment (player, Jam, admin, search), never kept. */
export function cacheable(path) {
  return !!path && path.startsWith('/api/') && !/^\/api\/(player|realtime|devices|jam|admin|search|auth|uploads|app\/)/.test(path);
}

const k = (path) => `${accountKey()}|${path}`;

/** What was kept in memory for `path`, straight away (no waiting), or undefined. */
export function peek(path) { return cacheable(path) ? mem.get(k(path)) : undefined; }

/** What was kept for `path` in this browser, or undefined. */
export async function load(path) {
  if (!cacheable(path)) return undefined;
  const key = k(path);
  if (mem.has(key)) return mem.get(key);
  const db = await open();
  if (!db) return undefined;
  return new Promise((resolve) => {
    try {
      const r = db.transaction(STORE, 'readonly').objectStore(STORE).get(key);
      r.onsuccess = () => { if (r.result !== undefined) mem.set(key, r.result); resolve(r.result); };
      r.onerror = () => resolve(undefined);
    } catch { resolve(undefined); }
  });
}

/** Keeps the server's latest answer for `path`. */
export async function save(path, data) {
  if (!cacheable(path) || data == null) return;
  const key = k(path);
  mem.set(key, data);
  if (mem.size > 300) mem.delete(mem.keys().next().value);
  try { if (JSON.stringify(data).length > MAX_BYTES) return; } catch { return; }
  const db = await open();
  if (!db) return;
  try { db.transaction(STORE, 'readwrite').objectStore(STORE).put(data, key); } catch { /* storage full or off */ }
}
