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
  const pushGuard = () => { try { win.history.pushState({ ...(win.history.state || {}), songsGuard: true }, '', win.location.href); } catch { /* ignore */ } };
  let closingByBack = false;
  let selfBack = false;   // a Back we started ourselves (taking our entry off), not one the person pressed
  let wasOpen = anyOpen();
  if (wasOpen) pushGuard();

  uiStore.subscribe(() => {
    const open = anyOpen();
    if (open && !wasOpen && !isGuard(win.history.state)) pushGuard();
    if (!open && wasOpen && !closingByBack) {
      // Closed with a button: take our entry back off, unless the close came with a move to another page.
      const href = win.location.href;
      setTimeout(() => { if (!anyOpen() && isGuard(win.history.state) && win.location.href === href) { selfBack = true; win.history.back(); } }, 50);
    }
    wasOpen = open;
  });

  win.addEventListener('popstate', () => {
    if (selfBack) {
      // Our own Back arrives after a moment; something opened meanwhile (the player tapped right after a menu
      // closed) must stay open, with its entry back on top.
      selfBack = false;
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
