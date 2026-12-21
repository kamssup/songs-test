/* The phone's Back button (or the browser's) closes what is open on top (a menu, a dialog, the full-screen player,
   the queue sheet) instead of leaving the page or the installed app. While anything is open, one extra history
   entry with the same address sits on top; Back removes it and we close the top layer. */
import { uiStore } from './stores';

const WIDE = '(min-width: 1180px)';

/** The layer that Back should close first, with the change that closes it; null when nothing is open. */
export function topOverlay(s, wide) {
  if (s.menu) return { menu: null };
  if (s.dialog) return { dialog: null };
  if (s.installOpen) return { installOpen: false };
  if (s.shortcutsOpen) return { shortcutsOpen: false };
  if (s.deviceMenu) return { deviceMenu: false };
  if (s.rightPanel && !wide) return { rightPanel: null };
  if (s.npOpen) return { npOpen: false };
  return null;
}

let started = false;
export function startBackToClose(win = window) {
  if (started || !win.history || !win.history.pushState) return;
  started = true;
  const wide = () => !!(win.matchMedia && win.matchMedia(WIDE).matches);
  const isGuard = (st) => !!(st && st.songsGuard);
  const anyOpen = () => !!topOverlay(uiStore.get(), wide());
  const H = win.history;
  const origPush = H.pushState.bind(H);
  const origReplace = H.replaceState.bind(H);
  const pushGuard = () => { try { origPush({ ...(H.state || {}), songsGuard: true }, '', win.location.href); } catch { /* ignore */ } };
  let closingByBack = false;
  let selfBack = false;   // a Back we started ourselves (taking our entry off), not one the person pressed
  let cleanup = null;     // the timer that takes our entry off after a layer closed with a button
  let navs = 0;           // page changes made by the app (router pushes, redirects)
  let navsAtBack = 0;
  let wasOpen = anyOpen();
  if (wasOpen) pushGuard();

  // A page change wins over taking our entry off: going Back then would undo it (Log out staying on Home, a move to
  // Library cut short). So the app's own pushes and redirects, and the page unloading, cancel a pending clean-up.
  const cancelCleanup = () => { clearTimeout(cleanup); cleanup = null; };
  const sameAddress = (url) => { try { return url == null || new URL(String(url), win.location.href).href === win.location.href; } catch { return true; } };
  H.pushState = function pushState(...args) { navs += 1; cancelCleanup(); return origPush(...args); };
  H.replaceState = function replaceState(...args) {
    if (!sameAddress(args[2])) { navs += 1; cancelCleanup(); }
    return origReplace(...args);
  };
  win.addEventListener('beforeunload', cancelCleanup);

  uiStore.subscribe(() => {
    const open = anyOpen();
    if (open && !wasOpen && !isGuard(win.history.state)) pushGuard();
    if (!open && wasOpen && !closingByBack) {
      // Closed with a button: take our entry back off, unless the close came with a move to another page.
      const href = win.location.href;
      cancelCleanup();
      cleanup = setTimeout(() => {
        cleanup = null;
        if (!anyOpen() && isGuard(H.state) && win.location.href === href) { selfBack = true; navsAtBack = navs; H.back(); }
      }, 50);
    }
    wasOpen = open;
  });

  win.addEventListener('popstate', () => {
    if (selfBack) {
      // Our own Back arrives after a moment; something opened meanwhile (the player tapped right after a menu
      // closed) must stay open, with its entry back on top.
      selfBack = false;
      if (navs !== navsAtBack) {
        // the app moved to another page while our Back was on its way, and the Back took it away again: go forward
        H.forward();
        return;
      }
      if (anyOpen() && !isGuard(win.history.state)) pushGuard();
      wasOpen = anyOpen();
      return;
    }
    const patch = topOverlay(uiStore.get(), wide());
    if (patch) {
      closingByBack = true;
      uiStore.set(patch);
      closingByBack = false;
      if (anyOpen()) pushGuard();            // more layers underneath: keep Back closing them one at a time
      wasOpen = anyOpen();
      return;
    }
    // Landed on an old entry of ours with nothing open (left behind by a page change): step past it.
    if (isGuard(win.history.state)) win.history.back();
  });
}
