import React, { useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { useApi, useDocTitle } from '../lib/hooks';
import { usePagedTracks, asList } from '../lib/paged';
import { Async, SkeletonShelf, Empty, ErrorState } from '../components/States';
import { MediaCard } from '../components/Cards';
import Tabs from '../components/Tabs';
import TrackTable from '../components/TrackTable';
import { playContext, playTracks, shuffleContext } from '../player/sync';
import { openDialog, openMenu } from '../components/ContextMenu';
import { go } from '../lib/nav';
import Icon from '../components/Icon';
import { useStore } from '../lib/store';
import { netStore } from '../lib/stores';
import { useDownloads } from '../lib/offline';
import { plural } from '../lib/fmt';

/** Songs on this device, A to Z, for when there is no connection. */
function OfflineSongs() {
  const { list } = useDownloads();
  const tracks = useMemo(() => list.map((m) => m.track).filter(Boolean)
    .sort((a, b) => String(a.title).localeCompare(String(b.title), undefined, { sensitivity: 'base' })), [list]);
  return (
    <>
      <p className="muted lib-note" data-testid="library-offline-note">You're offline. {tracks.length ? `These ${plural(tracks.length, 'downloaded song')} play without a connection.` : 'Songs you download show here and play without a connection.'}</p>
      {tracks.length > 0 && <TrackTable tracks={tracks} columns={['num', 'title', 'album', 'duration']} showCover onPlayIndex={(i) => playTracks(tracks, i)} />}
    </>
  );
}

export function Songs() {
  const online = useStore(netStore, (s) => s.online);
  return online ? <OnlineSongs /> : <OfflineSongs />;
}

/** Every song, A to Z. Songs downloaded to this device show at full strength; the rest are grayed out. */
function OnlineSongs() {
  const [sort, setSort] = useState({ key: 'title', order: 'asc' });
  const p = usePagedTracks('/api/tracks', { sort: sort.key, order: sort.order });
  const saved = useDownloads().list.length;
  const onSort = (key) => setSort((s) => (s.key === key ? { key, order: s.order === 'asc' ? 'desc' : 'asc' } : { key, order: 'asc' }));
  const onPlayIndex = (i) => {
    if (sort.key === 'title' && sort.order === 'asc') return playContext('library', 'all', i, 'All songs');
    const list = []; let start = 0;
    for (let j = Math.max(0, i - 50); j < i + 450; j++) { const t = p.getTrack(j); if (!t) { if (j > i) break; continue; } if (j === i) start = list.length; list.push(t); }
    return playTracks(list, start);
  };
  if (p.loading) return <SkeletonShelf />;
  if (p.error) return <ErrorState error={p.error} onRetry={p.reload} />;
  return (
    <>
      {p.total > 0 && (
        <p className="muted lib-note" data-testid="library-downloaded-note">
          {saved ? `${plural(Math.min(saved, p.total), 'song')} of ${p.total} downloaded to this device. The rest are grayed out.` : 'No songs downloaded to this device yet. Grayed-out songs need a connection.'}
        </p>
      )}
      <TrackTable total={p.total ?? 0} getTrack={p.getTrack} onRange={p.onRange} columns={['num', 'title', 'artist', 'album', 'year', 'duration']}
        sort={sort} onSort={onSort} onPlayIndex={onPlayIndex} showCover dimUnsaved
        emptyMessage={p.total === 0 ? <Empty icon="album" title="No songs yet">Published songs will show up here.</Empty> : null} />
    </>
  );
}

/** All songs: one playlist that always holds every published song. */
export function SongsPage() {
  useDocTitle('All songs');
  const count = useApi('/api/tracks?limit=1');
  const n = count.data?.total;
  return (
    <div className="page">
      <div className="songs-head">
        <div>
          <h1 className="h-page">All songs</h1>
          <p className="muted" data-testid="all-songs-count">{n == null ? 'Every song here, A to Z.' : `${n} ${n === 1 ? 'song' : 'songs'}, A to Z. New uploads join on their own.`}</p>
        </div>
        {n > 0 && (
          <div className="songs-acts">
            <button className="pill" onClick={() => playContext('library', 'all', 0, 'All songs')} data-testid="all-songs-play"><Icon name="play" size={18} /> Play</button>
            <button className="pill ghost" onClick={() => shuffleContext('library', 'all', 'All songs')} data-testid="all-songs-shuffle"><Icon name="shuffle" size={18} /> Shuffle</button>
          </div>
        )}
      </div>
      <Songs />
    </div>
  );
}

function Grid({ state, kind, keys, empty }) {
  return (
    <Async state={state} skeleton={<SkeletonShelf />} empty={(d) => (asList(d, ...keys).length ? null : empty)}>
      {(d) => <div className="cards">{asList(d, ...keys).map((it) => <MediaCard key={it.id ?? it.name} kind={kind} item={it} />)}</div>}
    </Async>
  );
}

function Playlists() {
  const state = useApi('/api/playlists');
  const downloaded = useDownloads().list.length;
  return (
    <>
      <div className="cards">
        <MediaCard kind="playlists" item={{ id: 'all', type: 'library', name: 'All songs' }} />
        <MediaCard kind="playlists" item={{ id: 'liked', type: 'likes', name: 'Liked Songs' }} />
        <MediaCard kind="playlists" item={{ id: 'downloads', type: 'downloads', name: 'Downloaded', track_count: downloaded }} />
        {asList(state.data, 'playlists').map((p) => <MediaCard key={p.id} kind="playlists" item={p} />)}
      </div>
      {state.error && <ErrorState error={state.error} onRetry={state.reload} />}
    </>
  );
}

function Genres() {
  const state = useApi('/api/genres');
  return (
    <Async state={state} skeleton={<SkeletonShelf />} empty={(d) => (asList(d).length ? null : <Empty icon="album" title="No genres yet">Genres appear once songs are tagged.</Empty>)}>
      {(d) => <div className="genre-grid">{asList(d).map((g) => <Link key={g.name} className="genre-tile" style={{ background: g.color }} to={`/genre/${encodeURIComponent(g.name)}`}>{g.name}<span className="sr-only"> ({g.count} songs)</span></Link>)}</div>}
    </Async>
  );
}

const TABS = [['playlists', 'Playlists'], ['albums', 'Albums'], ['artists', 'Artists'], ['genres', 'Genres'], ['songs', 'Songs']];

export default function Library() {
  useDocTitle('Library');
  const [sp, setSp] = useSearchParams();
  const online = useStore(netStore, (s) => s.online);
  // Offline, Library opens on the songs this device can play.
  const tab = TABS.some((t) => t[0] === sp.get('tab')) ? sp.get('tab') : (online ? 'playlists' : 'songs');
  const albums = useApi(tab === 'albums' ? '/api/albums?limit=500&sort=title' : null);
  const artists = useApi(tab === 'artists' ? '/api/artists?limit=500' : null);
  const createMenu = (e) => openMenu(e, [
    { label: 'Create a playlist', icon: 'plus', onClick: () => openDialog('playlistEdit', { onSaved: (p) => go(`/playlist/${p.id || p.playlist?.id}`) }) },
    { label: 'Import M3U playlist', icon: 'upload', onClick: () => openDialog('importM3U') },
  ], { anchor: true });
  return (
    <div className="page">
      <div className="page-title-row" style={{ marginTop: 8 }}>
        <h1 className="h-page" style={{ margin: 0 }}>Library</h1>
        <span className="spacer" />
        <button className="btn btn-sm" onClick={createMenu} aria-haspopup="menu"><Icon name="plus" size={16} /> New</button>
      </div>
      <div className="library-tabs" style={{ marginTop: 16 }}><Tabs tabs={TABS} value={tab} onChange={(v) => setSp({ tab: v }, { replace: true })} label="Library sections" /></div>
      {tab === 'playlists' && <Playlists />}
      {tab === 'albums' && <Grid state={albums} kind="albums" keys={['albums']} empty={<Empty icon="album" title="No albums yet" />} />}
      {tab === 'artists' && <Grid state={artists} kind="artists" keys={['artists']} empty={<Empty icon="user" title="No artists yet" />} />}
      {tab === 'genres' && <Genres />}
      {tab === 'songs' && <Songs />}
    </div>
  );
}
