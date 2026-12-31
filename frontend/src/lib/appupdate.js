/* Keeps an installed or long-open Songs up to date. A phone can keep the app in memory for days, so after the server
   is updated it would go on running the old version. When the app comes back to the screen it asks the server which
   build is current; if it changed, it reloads straight away when nothing would be cut off, or offers a Reload button (a song playing, an upload or
   download running, a dialog open). */
import { getEngine } from '../player/output';
import { isUploading } from './upload';
import { downloadsBusy } from './offline';
import { uiStore, toast } from './stores';

/** The main script of a page: /assets/index-<hash>.js, or null. */
export function buildOf(html) {
  const m = /<script[^>]+src="(\/assets\/index-[^"]+\.js)"/.exec(html || '');
  return m ? m[1] : null;
}

/** What to do when the server's build is known: 'none', 'reload' or 'offer' (when a reload would cut something off). */
export function updateAction(current, latest, busy) {
  if (!current || !latest || current === latest) return 'none';
  return busy ? 'offer' : 'reload';
}

function currentBuild() {
  const el = document.querySelector('script[type="module"][src^="/assets/index-"]');
  return el ? el.getAttribute('src') : null;
}

/** Something on this device that a reload would cut off: a song playing, files uploading or saving, an open dialog. */
function busyHere() {
  try {
    const e = getEngine();
    if (e && e.track && ((e.el && !e.el.paused) || (e.casting && e.playing))) return true;
  } catch { /* no player yet */ }
  const u = uiStore.get();
  // .modal-back also covers dialogs that pages open themselves, like the admin song editor with unsaved changes.
  return isUploading() || downloadsBusy() || !!(u.dialog || u.menu) || !!document.querySelector('.modal-back');
}

let lastCheck = 0, offered = false;
export async function checkForUpdate({ force = false } = {}) {
  const now = Date.now();
  if (!force && now - lastCheck < 60_000) return 'none';
  lastCheck = now;
  if (typeof navigator !== 'undefined' && navigator.onLine === false) return 'none';
  let latest = null;
  try {
    // /index.html, not /: the service worker answers / from its cache, but leaves this address to the network.
    const r = await fetch('/index.html', { cache: 'no-store', credentials: 'same-origin' });
    if (!r.ok) return 'none';
    latest = buildOf(await r.text());
  } catch { return 'none'; }
  const act = updateAction(currentBuild(), latest, busyHere());
  if (act === 'reload') window.location.reload();
  else if (act === 'offer' && !offered) {
    offered = true;
    toast('A new version of Songs is ready.', 'info', 20000, { label: 'Reload', onClick: () => window.location.reload() });
  }
  return act;
}

export function startUpdateChecks() {
  document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible') checkForUpdate(); });
  window.addEventListener('online', () => checkForUpdate({ force: true }));
  setInterval(() => { if (document.visibilityState === 'visible') checkForUpdate(); }, 30 * 60_000);
}
