/* Keeps an installed or long-open Songs up to date. A phone can keep the app in memory for days, so after the server
   is updated it would go on running the old version. When the app comes back to the screen it asks the server which
   build is current; if it changed, it reloads straight away when nothing is playing here, or offers a Reload button. */
import { toast } from './stores';
import { getEngine } from '../player/engine';

/** The main script of a page: /assets/index-<hash>.js, or null. */
export function buildOf(html) {
  const m = /<script[^>]+src="(\/assets\/index-[^"]+\.js)"/.exec(html || '');
  return m ? m[1] : null;
}

/** What to do when the server's build is known: 'none', 'reload' or 'offer'. */
export function updateAction(current, latest, playingHere) {
  if (!current || !latest || current === latest) return 'none';
  return playingHere ? 'offer' : 'reload';
}

function currentBuild() {
  const el = document.querySelector('script[type="module"][src^="/assets/index-"]');
  return el ? el.getAttribute('src') : null;
}

function playingHere() {
  try { const e = getEngine(); return !!(e && e.track && e.el && !e.el.paused); } catch { return false; }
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
  const act = updateAction(currentBuild(), latest, playingHere());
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
