import React, { useEffect, useState, useSyncExternalStore } from 'react';
import Icon from './Icon';
import { useStore } from '../lib/store';
import { authStore, toast, toastError } from '../lib/stores';
import { cancelCollection, downloadCollection, offlineSupported, removeTracks, downloadOwner, savedState, useDownloadJobs, useDownloads, autoDownloadOn, autoKeyPath, setAutoDownload, subscribeAuto } from '../lib/offline';
import { openMenu, askFirst } from './ContextMenu';

/** Can this person save song files (ZIP / single file)? Admins always can; listeners when the server allows it. */
export function useCanSave() {
  return useStore(authStore, (s) => !!s.user && (s.user.role === 'admin' || s.config?.downloads !== false));
}

function saveFile(href) {
  const a = document.createElement('a');
  a.href = href; a.download = '';
  document.body.appendChild(a); a.click(); a.remove();
}

/**
 * Offline download for a whole album / playlist / Liked Songs.
 *  key: 'album:12'   label: shown while it runs   tracks: what is on the page (may be partial)
 *  loadAll: async () => every track (for long lists that page in)   zip: URL of the server ZIP (optional)
 */
export default function DownloadButton({ dlKey, label, tracks, loadAll, zip, compact = false }) {
  useDownloads(); // re-render when downloads change
  const job = useDownloadJobs()[dlKey];
  const canSave = useCanSave();
  const [loadedTracks, setLoadedTracks] = useState(null);
  useEffect(() => { setLoadedTracks(null); }, [dlKey, tracks?.length]);
  // Every hook runs before any early return: a setting that changes whether this button shows must not change the
  // number of hooks between renders (React would throw and blank the page).
  const autoOn = useSyncExternalStore(subscribeAuto, () => autoDownloadOn(dlKey), () => false);
  if (!offlineSupported() && !(zip && canSave)) return null;
  const st = savedState(loadedTracks || tracks || []);
  const load = async () => {
    const all = loadAll ? await loadAll() : tracks || [];
    if (loadAll) setLoadedTracks(all);
    return all;
  };
  const running = job && job.state === 'running';
  // Liked Songs and playlists can keep their new songs downloaded (like the Android app's download switch).
  const autoable = offlineSupported() && !!autoKeyPath(dlKey);
  const start = async () => {
    if (!offlineSupported()) return;
    if (autoable && !autoOn) setAutoDownload(dlKey, label, true);
    const r = await downloadCollection(dlKey, label, load);
    if (r.cancelled) toast('Download cancelled');
    else if (r.error) toastError(r.error);
    else toast(autoable ? `${label} is ready offline. Songs added later download by themselves.` : `${label} is ready offline`, 'success');
  };
  const menu = (e) => openMenu(e, [
    ...(offlineSupported() && st.state !== 'all' ? [{ label: st.state === 'some' ? 'Download the rest' : 'Download for offline', icon: 'download', onClick: start }] : []),
    ...(autoable ? [{ label: autoOn ? 'Stop downloading new songs' : 'Download new songs automatically', icon: autoOn ? 'close' : 'refresh',
      onClick: () => { setAutoDownload(dlKey, label, !autoOn); toast(autoOn ? 'New songs will no longer download by themselves' : 'New songs will download by themselves'); } }] : []),
    ...(st.saved ? [{ label: 'Remove downloads', icon: 'trash', onClick: () => askFirst({ title: `Remove downloads of ${label}?`, confirmLabel: 'Remove downloads',
      message: `The ${st.saved === 1 ? 'downloaded song' : `${st.saved} downloaded songs`} of ${label} will be removed from this device and won't play offline${autoable ? ', and new songs stop downloading by themselves' : ''}. The ${label} list itself is not changed.`,
      // the account is taken when the removal is confirmed, before the list loads: a sign-in meanwhile can't redirect it
      onConfirm: async () => { const owner = downloadOwner(); try { if (autoable) setAutoDownload(dlKey, label, false); await removeTracks(await load(), owner); toast('Downloads removed'); } catch (e) { toastError(e); } } }) }] : []),
    ...(zip && canSave ? [{ hr: true }, { label: 'Save files to this device (ZIP)', icon: 'save', onClick: () => { saveFile(zip); toast('Preparing the ZIP. Your browser will save it.'); } }] : []),
  ], { anchor: true });

  if (running) {
    const pct = job.total ? Math.round((job.done / job.total) * 100) : 0;
    return (
      <button className={`dl-btn run ${compact ? 'compact' : ''}`} onClick={() => cancelCollection(dlKey)} data-testid="download-collection"
        aria-label={`Downloading ${job.done} of ${job.total || '…'}. Cancel download`} style={{ '--p': `${pct}%` }}>
        <span className="ring" aria-hidden="true" /><span className="dl-txt">{job.done}/{job.total || '…'}</span><Icon name="close" size={14} />
      </button>
    );
  }
  if (st.state === 'all') {
    return (
      <button className={`dl-btn done ${compact ? 'compact' : ''}`} onClick={menu} aria-haspopup="menu" data-testid="download-collection" aria-label="Downloaded. Download options">
        <Icon name="check" size={16} /><span className="dl-txt">{autoOn ? 'Downloaded · auto' : 'Downloaded'}</span>
      </button>
    );
  }
  return (
    <span className="dl-group">
      {offlineSupported() && (
        <button className={`dl-btn ${compact ? 'compact' : ''}`} onClick={start} data-testid="download-collection"
          aria-label={st.state === 'some' ? `Download the rest (${st.saved} of ${st.total} saved)` : 'Download for offline'}>
          <Icon name="download" size={16} /><span className="dl-txt">{st.state === 'some' ? `${st.saved}/${st.total} saved` : 'Download'}</span>
        </button>
      )}
      {(zip && canSave) || st.saved ? <button className="icon-btn" aria-label="More download options" aria-haspopup="menu" onClick={menu} data-testid="download-more"><Icon name="chevdown" /></button> : null}
    </span>
  );
}
