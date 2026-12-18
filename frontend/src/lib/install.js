// "Install as app" support. Chrome, Edge and Samsung Internet fire `beforeinstallprompt` when the app can be
// installed; we keep that event and show our own Install button. iPhones and iPads have no such event, so there we
// explain the Share > Add to Home Screen steps instead. Firefox on a computer can't install web apps at all.
import { createStore } from './store';

const LS = 'gs.install.hidden';
const nav = typeof navigator !== 'undefined' ? navigator : {};
const win = typeof window !== 'undefined' ? window : null;

export function detectPlatform(ua = nav.userAgent || '', touch = nav.maxTouchPoints || 0) {
  const ios = /iPhone|iPad|iPod/.test(ua) || (/Macintosh/.test(ua) && touch > 1);
  const android = /Android/.test(ua);
  const firefox = /Firefox\//.test(ua) || /FxiOS\//.test(ua);
  const samsung = /SamsungBrowser\//.test(ua);
  const edge = /Edg\//.test(ua);
  const chrome = /Chrome\//.test(ua) || /CriOS\//.test(ua);
  const safari = /Safari\//.test(ua) && !chrome && !firefox && !edge;
  const mobile = ios || android || /Mobi/.test(ua);
  return { ios, android, firefox, samsung, edge, chrome, safari, mobile };
}

export function isStandalone(w = win) {
  if (!w) return false;
  try {
    if (w.matchMedia && (w.matchMedia('(display-mode: standalone)').matches || w.matchMedia('(display-mode: minimal-ui)').matches
      || w.matchMedia('(display-mode: window-controls-overlay)').matches)) return true;
  } catch { /* ignore */ }
  return !!(w.navigator && w.navigator.standalone); // iOS home screen app
}

const hiddenNow = () => { try { return localStorage.getItem(LS) === '1'; } catch { return false; } };

export const installStore = createStore({ canPrompt: false, installed: isStandalone(), hidden: hiddenNow(), justInstalled: false });

let deferred = null;
if (win && win.addEventListener) {
  win.addEventListener('beforeinstallprompt', (e) => {
    e.preventDefault(); // we show our own Install button instead of the browser's banner
    deferred = e;
    installStore.set({ canPrompt: true });
  });
  win.addEventListener('appinstalled', () => {
    deferred = null;
    installStore.set({ canPrompt: false, installed: true, justInstalled: true });
  });
  try {
    win.matchMedia?.('(display-mode: standalone)').addEventListener?.('change', (e) => installStore.set({ installed: e.matches || isStandalone() }));
  } catch { /* ignore */ }
}

/** What the person can do here: 'prompt' (one tap), 'steps' (follow the browser's own menu), 'installed' or 'none'. */
export function installMode(st = installStore.get(), p = detectPlatform()) {
  if (st.installed) return 'installed';
  if (st.canPrompt) return 'prompt';
  if (p.ios || p.android || p.safari || p.chrome || p.edge || p.samsung) return 'steps';
  return 'none'; // e.g. Firefox on a computer
}

/** Steps for browsers where we can't show the install prompt ourselves. */
export function installSteps(p = detectPlatform()) {
  if (p.ios) {
    return ['Open Songs in Safari (on iOS 16.4 or later, Chrome and Edge work too).',
      'Tap the Share button (the square with an arrow pointing up).',
      'Scroll down and tap "Add to Home Screen", then tap Add.'];
  }
  if (p.android && p.firefox) return ['Tap the menu button (three dots).', 'Tap "Install" or "Add to Home screen".'];
  if (p.android && p.samsung) return ['Tap the menu button (three lines).', 'Tap "Add page to", then "Home screen".'];
  if (p.android) return ['Tap the menu button (three dots) at the top right.', 'Tap "Install app" or "Add to Home screen", then Install.'];
  if (p.safari) return ['In the menu bar, choose File, then "Add to Dock" (macOS Sonoma or later).'];
  if (p.chrome || p.edge) {
    return ['Click the install icon at the right end of the address bar,',
      'or open the browser menu and choose "Install Songs" (Edge: Apps, then "Install this site as an app").'];
  }
  return ['This browser can\'t install web apps. Open Songs in Chrome, Edge or Safari to install it.'];
}

/** Show the browser's install prompt. Resolves 'accepted', 'dismissed' or 'unavailable'. */
export async function promptInstall() {
  const e = deferred;
  if (!e) return 'unavailable';
  deferred = null; // the event can be used once
  installStore.set({ canPrompt: false });
  try {
    await e.prompt();
    const choice = await e.userChoice;
    return choice && choice.outcome === 'accepted' ? 'accepted' : 'dismissed';
  } catch { return 'unavailable'; }
}

export function hideInstallHint(v = true) {
  try { if (v) localStorage.setItem(LS, '1'); else localStorage.removeItem(LS); } catch { /* ignore */ }
  installStore.set({ hidden: v });
}
