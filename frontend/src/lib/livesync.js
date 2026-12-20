// Live sync with the listener's other devices (the phone app, other tabs).
// The server sends a "library" event on the realtime stream after a like, a playlist change, a settings change,
// a profile change or a change to the catalogue; this page then shows it at once.
import { applyRemoteLike } from './likes';
import { loadServerSettings, refreshMe } from './stores';

let syncTimer;
/** Asks every page that shows library data to reload it (debounced, so a burst of changes reloads once). */
export function requestSync(ms = 250) {
  clearTimeout(syncTimer);
  syncTimer = setTimeout(() => {
    window.dispatchEvent(new CustomEvent('gs:sync'));
    window.dispatchEvent(new CustomEvent('gs:library'));
  }, ms);
}

export function handleLibraryEvent(d, myDeviceId) {
  if (!d || typeof d !== 'object') return;
  const mine = !!(d.device_id && myDeviceId && d.device_id === myDeviceId);
  switch (d.kind) {
    case 'likes':
      if (!mine) applyRemoteLike(d.track_id, d.liked);
      window.dispatchEvent(new CustomEvent('gs:likes'));
      requestSync(600);
      break;
    case 'playlists':
    case 'catalog':
      requestSync();
      break;
    case 'settings':
      if (!mine) loadServerSettings();
      break;
    case 'profile':
      refreshMe().catch(() => {});
      break;
    default:
      break;
  }
}
