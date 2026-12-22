import React, { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useDocTitle, useMedia } from '../lib/hooks';
import { ListActions } from '../components/ListTools';
import { useStore } from '../lib/store';
import { netStore, settingsStore, toast, toastError } from '../lib/stores';
import { useDownloads, useDownloadJobs, cancelCollection, clearAll, offlineSupported, unclaimedOldDownloads, removeUnclaimedOldDownloads } from '../lib/offline';
import { playTracks, shuffleTracks } from '../player/sync';
import TrackTable from '../components/TrackTable';
import Icon from '../components/Icon';
import { Empty } from '../components/States';
import { Confirm } from '../components/Modal';
import { askFirst } from '../components/ContextMenu';
import { bytes, plural, durLong } from '../lib/fmt';

/** Everything saved on this device. Works with no connection: this is where offline listening starts. */
export default function Downloads() {
  useDocTitle('Downloads');
  const { list, usage } = useDownloads();
  const jobs = Object.values(useDownloadJobs()).filter((j) => j && j.state === 'running');
  const online = useStore(netStore, (s) => s.online);
  const cap = (Number(useStore(settingsStore, (s) => s.offlineCap)) || 2048) * 1024 * 1024;
  const [q, setQ] = useState('');
  const [confirm, setConfirm] = useState(false);
  const [oldCount, setOldCount] = useState(() => unclaimedOldDownloads());
  const tracks = useMemo(() => list.map((m) => m.track).filter(Boolean), [list]);
  const shown = useMemo(() => {
    const s = q.trim().toLowerCase();
    if (!s) return tracks;
    return tracks.filter((t) => [t.title, t.artist?.name, t.album?.title, ...(t.artists || []).map((a) => a.name)].filter(Boolean).join(' ').toLowerCase().includes(s));
  }, [tracks, q]);
  const pct = Math.min(100, (usage / cap) * 100);
  const total = tracks.reduce((s, t) => s + (t.duration_ms || 0), 0);
  const ctx = null; // a plain list of songs: the server has no "downloads" context
  // Phones: laid out like the app's Downloads tab (the title is in the top bar): a line of totals, Remove all on the
  // left and shuffle and Play on the right, then "On this phone" and the songs.
  const phone = useMedia('(max-width: 759px)');

  return (
    <div className="page">
      {phone ? (
        <div className="dl-phone">
          <h1 className="sr-only" data-testid="page-title">Downloads</h1>
          <p className="muted dl-sum" data-testid="downloads-summary">{tracks.length ? `${plural(tracks.length, 'song')} on this phone · ${bytes(usage) || '0 B'}` : 'Download songs, albums or playlists to play them without a connection.'}</p>
          {tracks.length > 0 && <ListActions onPlay={() => playTracks(tracks, 0, ctx)} onShuffle={() => shuffleTracks(tracks, ctx)}
            download={<button className="icon-btn" aria-label="Remove all downloads" onClick={() => setConfirm(true)} data-testid="downloads-clear"><Icon name="trash" size={22} /></button>} />}
        </div>
      ) : (
      <section className="feat dl-feat" aria-labelledby="dl-title">
        <div className="feat-art" aria-hidden="true"><Icon name="download" size="44%" /></div>
        <div className="ftext">
          <p className="kicker">{online ? 'On this device' : "You're offline: these still play"}</p>
          <h1 id="dl-title" data-testid="page-title">Downloads</h1>
          <p>{tracks.length ? `${plural(tracks.length, 'song')} · ${durLong(total)} · ${bytes(usage) || '0 B'} of ${bytes(cap)}` : 'Songs you download play without a connection.'}</p>
          <div className="meter" role="progressbar" aria-label="Offline storage used" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(pct)}><i style={{ width: `${pct}%` }} /></div>
          {tracks.length > 0 && (
            <div className="feat-acts">
              <button className="pill" onClick={() => playTracks(tracks, 0, ctx)} data-testid="play-all"><Icon name="play" size={18} /> Play all</button>
              <button className="pill ghost" onClick={() => shuffleTracks(tracks, ctx)}><Icon name="shuffle" size={18} /> Shuffle</button>
            </div>
          )}
        </div>
      </section>
      )}

      {oldCount > 0 && (
        <p className="note" data-testid="old-downloads">
          {plural(oldCount, 'song')} downloaded before the last update can't be matched to an account, so nobody sees them.{' '}
          <button className="link" onClick={() => askFirst({ title: 'Remove old downloads?', confirmLabel: 'Remove', message: `${oldCount === 1 ? 'The old downloaded song' : `The ${oldCount} old downloaded songs`} that belong to no account will be removed from this device.`, onConfirm: () => removeUnclaimedOldDownloads().then(() => { setOldCount(0); toast('Old downloads removed'); }).catch(toastError) })}>Remove them</button>
        </p>
      )}
      {!offlineSupported() && <p className="note warn">This browser can't keep songs offline (private windows and pages not served over HTTPS can't). You can still save song files from any album or playlist menu.</p>}

      {jobs.length > 0 && (
        <section aria-label="Downloading now" className="jobs">
          <h2 className="h">Downloading now</h2>
          {jobs.map((j) => (
            <div key={j.key} className="job">
              <div style={{ flex: 1, minWidth: 0 }}>
                <b className="ell">{j.label}</b>
                <div className="meter sm" role="progressbar" aria-label={`Downloading ${j.label}`} aria-valuemin={0} aria-valuemax={j.total || 1} aria-valuenow={j.done}><i style={{ width: `${j.total ? (j.done / j.total) * 100 : 0}%` }} /></div>
              </div>
              <span className="muted small">{j.done}/{j.total || '…'}</span>
              <button className="btn btn-sm" onClick={() => cancelCollection(j.key)}>Cancel</button>
            </div>
          ))}
        </section>
      )}

      {tracks.length === 0 ? (
        <Empty icon="download" title="No downloads yet">
          Press Download on an album, a playlist or <Link to="/liked">Liked Songs</Link>, or in a song’s menu. Downloads play here with no connection.
        </Empty>
      ) : (
        <>
          {phone ? <h2 className="h dl-h">On this phone</h2> : <div className="h-row">
            <h2 className="h">Saved songs <small>{shown.length !== tracks.length ? `${shown.length} of ${tracks.length}` : ''}</small></h2>
            <span className="spacer" />
            <label className="mini-srch"><Icon name="search" size={16} /><span className="sr-only">Filter downloads</span>
              <input type="search" placeholder="Filter" value={q} onChange={(e) => setQ(e.target.value)} data-testid="downloads-filter" /></label>
            <button className="btn btn-sm btn-ghost" onClick={() => setConfirm(true)} data-testid="downloads-clear"><Icon name="trash" size={16} /> Remove all</button>
          </div>}
          <TrackTable tracks={shown} columns={['num', 'title', 'album', 'duration']} showCover context={ctx}
            onPlayIndex={(i) => playTracks(shown, i, ctx)}
            emptyMessage={<Empty icon="search" title="No matches">No downloaded song matches “{q}”.</Empty>} />
        </>
      )}
      {confirm && <Confirm title="Remove all downloads?" danger confirmLabel="Remove all" message="Every downloaded song is removed from this device, and automatic downloads turn off so they don't come back. Your library on the server is not affected."
        onClose={() => setConfirm(false)} onConfirm={() => clearAll().then(() => toast('Downloads removed')).catch(toastError)} />}
    </div>
  );
}
