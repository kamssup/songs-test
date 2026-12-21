import { createStore } from './store';
import { get, put, post, setServerTranscodes, setStreamFormats } from './api';

const LS = (k, d) => { try { const v = localStorage.getItem(k); return v ? JSON.parse(v) : d; } catch { return d; } };
const LSset = (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); } catch { /* ignore */ } };

// ---- connection
// `online` is false while the server cannot be reached (no network, server down). The app then keeps working
// with what is on this device: the last signed-in account and downloaded songs.
export const netStore = createStore({ online: true });
export function setOnline(v) { if (netStore.get().online !== v) netStore.set({ online: v }); }
if (typeof window !== 'undefined') {
  window.addEventListener('gs:network', (e) => setOnline(!!e.detail));
  window.addEventListener('offline', () => setOnline(false));
}

// ---- auth
const ME_KEY = 'gs.me';
/**
 * Who the data kept before 1.7 belongs to (one shared list of downloads, searches and settings). Decided once, from the
 * account that was signed in here when this version first opened. With nobody signed in then, the owner is unknown and
 * that data goes to no account (Downloads offers to remove it). "u<id>", "unknown", or null when there is none.
 */
export function legacyOwner() {
  try {
    const known = localStorage.getItem('gs.offline.legacyOwner') || localStorage.getItem('gs.legacyOwner');
    if (known) return known;
    if (!['gs.offline.meta', 'gs.autoDownload', 'gs.settings', 'gs.privateUntil'].some((k) => localStorage.getItem(k) != null)) return null;
    const me = JSON.parse(localStorage.getItem(ME_KEY) || 'null');
    const owner = me && me.id != null ? `u${me.id}` : 'unknown';
    localStorage.setItem('gs.legacyOwner', owner);
    return owner;
  } catch { return null; }
}
legacyOwner();   // now, before this version stores the account that signs in next

/** End of this account's private session on this device (ms), 0 for none. Each account here has its own. */
const privateKey = () => `gs.privateUntil.${accountKey()}`;
export function getPrivateUntil() {
  try {
    const v = localStorage.getItem(privateKey());
    if (v != null) return Number(v) || 0;
    // the one from before 1.7.1, kept for the account it belonged to
    const old = localStorage.getItem('gs.privateUntil');
    if (old != null && legacyOwner() === accountKey()) { localStorage.setItem(privateKey(), old); localStorage.removeItem('gs.privateUntil'); return Number(old) || 0; }
  } catch { /* storage off */ }
  return 0;
}
export function setPrivateUntil(until) { try { localStorage.setItem(privateKey(), String(Number(until) || 0)); } catch { /* storage off */ } }
export const authStore = createStore({ loaded: false, user: null, config: { registration: false, google: false, setup_needed: false, downloads: true } });
/** Names the account whose things on this device (settings, downloads) are in use: "u<id>", or "anon" signed out.
 *  Before the server answers, the account last signed in here. */
export function accountKey() {
  const st = authStore.get();
  const u = st.loaded ? st.user : LS(ME_KEY, null);
  return u && u.id != null ? `u${u.id}` : 'anon';
}
export async function loadAuth() {
  // The account last signed in here opens the app at once (its pages from what this browser kept); the server's
  // answer follows and signs out only if the session really ended.
  const cachedUser = LS(ME_KEY, null);
  const keptCfg = LS('gs.config', null);
  if (keptCfg) { setServerTranscodes(keptCfg.transcoding !== false); setStreamFormats(keptCfg.stream_formats); authStore.set({ config: { ...authStore.get().config, ...keptCfg } }); }
  if (cachedUser && !authStore.get().loaded) authStore.set({ user: cachedUser, loaded: true });
  const cfg = get('/api/auth/config').then((c) => {
    setServerTranscodes(c.transcoding !== false); setStreamFormats(c.stream_formats);
    authStore.set({ config: { ...authStore.get().config, ...c } });
    LSset('gs.config', c);
  }).catch(() => {
    const c = LS('gs.config', null);
    if (c) { setServerTranscodes(c.transcoding !== false); setStreamFormats(c.stream_formats); authStore.set({ config: { ...authStore.get().config, ...c } }); }
  });
  const me = get('/api/me').then((r) => {
    LSset(ME_KEY, r.user);
    authStore.set({ user: r.user, loaded: true });
    loadServerSettings();
  }).catch((e) => {
    // No connection: keep the account last used on this device so downloads still play.
    const offline = e && e.status === 0;
    if (!offline) { try { localStorage.removeItem(ME_KEY); } catch { /* ignore */ } }
    authStore.set({ user: offline ? cachedUser : null, loaded: true });
  });
  await Promise.all([cfg, me]);
}
export async function refreshMe() {
  const r = await get('/api/me');
  LSset(ME_KEY, r.user);
  authStore.set({ user: r.user });
  return r.user;
}
export async function logout() {
  try { await post('/api/auth/logout'); } catch { /* ignore */ }
  try { localStorage.removeItem(ME_KEY); } catch { /* ignore */ }
  authStore.set({ user: null });
}

// ---- settings (local first, mirrored to /api/settings)
export const SETTING_DEFAULTS = {
  theme: 'system', accent: '#ff5e7e', density: 'comfortable', crossfade: 0, gapless: true,
  normalize: true, quality: 'high', offlineCap: 2048, showLyrics: true, autoplayOnStart: false, autoplay: true,
  recentSearches: [],   // shared with the phone app: newest first, at most 8
};
export const ACCENTS = [
  ['Coral', '#ff5e7e'], ['Ultraviolet', '#7c5cff'], ['Sunbeam', '#ffb020'], ['Mint', '#14c79a'], ['Sky', '#3d8bff'], ['Magenta', '#d946ef'],
];
// Accents from the older looks (the first dark one and the warm "Echo" one) move to coral, so the new palette reads well.
const OLD_ACCENTS = new Set(['#2dd4bf', '#38bdf8', '#a78bfa', '#fb7185', '#fbbf24', '#a3e635', '#e2622b', '#e9b44c', '#2f8f87', '#9b4f86', '#c2452d', '#4b67c4']);
const migrate = (s) => (s && OLD_ACCENTS.has(String(s.accent).toLowerCase()) ? { ...s, accent: SETTING_DEFAULTS.accent } : s);
// Settings are kept per account on this device; the pre-1.7 shared copy goes to the first account that signs in.
const settingsKey = () => `gs.settings.${accountKey()}`;
function readSettings() {
  const k = accountKey();
  let own = LS(settingsKey(), null);
  if (!own && k !== 'anon') {
    const old = LS('gs.settings', null);
    if (old && legacyOwner() === k) {
      own = old;
      LSset(settingsKey(), own);
      try { localStorage.removeItem('gs.settings'); } catch { /* storage off */ }
    } else if (old) {
      // Another account's look (theme, accent) is harmless to start from; its searches and private session are not.
      const { recentSearches, privateUntil, ...look } = old;   // eslint-disable-line no-unused-vars
      own = look;
    }
  }
  return migrate({ ...SETTING_DEFAULTS, ...(own || {}) });
}
export const settingsStore = createStore(readSettings());
let saveTimer;
let unsaved = {};
export function updateSettings(patch, { remote = true } = {}) {
  settingsStore.set(patch);
  LSset(settingsKey(), settingsStore.get());
  if (remote && authStore.get().user) {
    // Send only what changed here, so an old tab can't put back settings changed since on the phone.
    unsaved = { ...unsaved, ...patch };
    clearTimeout(saveTimer);
    saveTimer = setTimeout(() => { const send = unsaved; unsaved = {}; put('/api/settings', send).catch(() => {}); }, 600);
  }
}
/** Drops settings changes not yet sent (signing out, or another account signing in). */
export function cancelSettingsSave() { clearTimeout(saveTimer); unsaved = {}; }

// When the account changes (sign out, or someone else signs in), drop the last account's unsent changes and show
// this account's own settings and recent searches, never the last one's.
let settingsAccount = accountKey();
authStore.subscribe(() => {
  const k = accountKey();
  if (k === settingsAccount) return;
  settingsAccount = k;
  cancelSettingsSave();
  settingsStore.set(readSettings());
  if (typeof document !== 'undefined') applyTheme();
});
export async function loadServerSettings() {
  // The account asked for; an answer that arrives after someone else signed in is that account's, not theirs, so it
  // is dropped (their saved searches and private session would show to the next person).
  const asked = accountKey();
  try {
    const s = await get('/api/settings');
    if (accountKey() !== asked) return;
    const blob = s && (s.settings || s);
    if (blob && typeof blob === 'object') {
      const clean = {};
      Object.keys(SETTING_DEFAULTS).forEach((k) => { if (blob[k] !== undefined) clean[k] = blob[k]; });
      if (Object.keys(clean).length) { settingsStore.set(migrate({ ...settingsStore.get(), ...clean })); LSset(settingsKey(), settingsStore.get()); applyTheme(); }
      // A private session started on another device (the phone) counts here too.
      // An account with no private session saved has none, whatever another account here had.
      setPrivateUntil(Number(blob.privateUntil) || 0);
    }
  } catch { /* ignore */ }
}
export function applyTheme() {
  const s = settingsStore.get();
  const dark = s.theme === 'system' ? !window.matchMedia('(prefers-color-scheme: light)').matches : s.theme !== 'light';
  const r = document.documentElement;
  r.dataset.theme = dark ? 'dark' : 'light';
  r.dataset.density = s.density;
  r.style.setProperty('--accent', s.accent);
  // Text on the accent: whichever of cream or dark brown reads better (WCAG contrast), so any accent stays legible.
  const L = luminance(s.accent);
  const ink = (1.05 / (L + 0.05)) >= ((L + 0.05) / 0.0592) ? '#ffffff' : '#17142b';
  r.style.setProperty('--accent-ink', ink);
  const m = document.querySelector('meta[name=theme-color]');
  if (m) m.content = dark ? '#100e1f' : '#f6f4ff';
}
function luminance(hex) {
  const n = parseInt(hex.slice(1), 16);
  const c = [(n >> 16) & 255, (n >> 8) & 255, n & 255].map((v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; });
  return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
}

// ---- ui
export const uiStore = createStore({
  sidebarW: LS('gs.sbw', 300), sidebarCollapsed: LS('gs.sbc', false),
  rightPanel: LS('gs.rp', null), npOpen: false, shortcutsOpen: false, menu: null,
  toasts: [], announce: '', libFilter: 'all', deviceMenu: false, headerColor: null,
});
export function setUi(p) {
  uiStore.set(p);
  const s = uiStore.get();
  LSset('gs.sbw', s.sidebarW); LSset('gs.sbc', s.sidebarCollapsed); LSset('gs.rp', s.rightPanel);
}
let tid = 1;
export function toast(message, kind = 'info', ms = 4000, action = null) {
  const id = tid++;
  uiStore.set((s) => ({ toasts: [...s.toasts, { id, message, kind, action }] }));
  setTimeout(() => uiStore.set((s) => ({ toasts: s.toasts.filter((t) => t.id !== id) })), ms);
}
export const toastError = (e) => toast((e && e.message) || 'Something went wrong.', 'error', 6000);
export const announce = (text) => uiStore.set({ announce: text });
export function setHeaderColor(c) { if (uiStore.get().headerColor !== c) uiStore.set({ headerColor: c }); }
