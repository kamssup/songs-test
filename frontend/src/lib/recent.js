// Recent searches, newest first. Kept in the settings blob (key recentSearches), so the website and the phone app
// share them and live sync updates both.
import { settingsStore, updateSettings } from './stores';

export const MAX_RECENT = 8;

/** Adds `q` to the front of `list`: trimmed, no case-insensitive duplicates, at most MAX_RECENT. */
export function mergeRecent(list, q) {
  const t = String(q || '').trim().slice(0, 100);
  const cur = Array.isArray(list) ? list.filter((x) => typeof x === 'string' && x.trim()) : [];
  if (!t) return cur.slice(0, MAX_RECENT);
  return [t, ...cur.filter((x) => x.trim().toLowerCase() !== t.toLowerCase())].slice(0, MAX_RECENT);
}

export const recentSearches = () => mergeRecent(settingsStore.get().recentSearches, '');
export function rememberSearch(q) {
  const next = mergeRecent(settingsStore.get().recentSearches, q);
  if (JSON.stringify(next) !== JSON.stringify(settingsStore.get().recentSearches)) updateSettings({ recentSearches: next });
}
export function forgetSearch(q) {
  updateSettings({ recentSearches: recentSearches().filter((x) => x.toLowerCase() !== String(q).toLowerCase()) });
}
export function clearSearches() { updateSettings({ recentSearches: [] }); }
