import React, { useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { useApi, useDocTitle } from '../lib/hooks';
import { usePagedTracks, asList } from '../lib/paged';
import { Async, SkeletonShelf, Empty, ErrorState } from '../components/States';
import { MediaCard, MediaRow } from '../components/Cards';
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

/** Songs on this device, A to Z, for when there is no connection and no list was loaded. */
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

/** Every song, A to Z. Offline, songs that aren't downloaded are grayed out (they can't play without a connection);
 *  with no list loaded yet and no connection, the downloaded songs show instead. */
export function Songs() {
  const online = useStore(netStore, (s) => s.online);
  const [sort, setSort] = useState({ key: 'title', order: 'asc' });
  const p = usePagedTracks('/api/tracks', { sort: sort.key, order: sort.order });
  const onSort = (key) => setSort((s) => (s.key === key ? { key, order: s.order === 'asc' ? 'desc' : 'asc' } : { key, order: 'asc' }));
  const onPlayIndex = (i) => {
    if (sort.key === 'title' && sort.order === 'asc') return playContext('library', 'all', i, 'All songs', undefined, p.getTrack(i));
    const list = []; let start = 0;
    for (let j = Math.max(0, i - 50); j < i + 450; j++) { const t = p.getTrack(j); if (!t) { if (j > i) break; continue; } if (j === i) start = list.length; list.push(t); }
    return playTracks(list, start);
  };
  if (!online && !p.total) return <OfflineSongs />;
  if (p.loading) return <SkeletonShelf />;
  if (p.error) return <ErrorState error={p.error} onRetry={p.reload} />;
  return (
    <>
      {!online && p.total > 0 && (
        <p className="muted lib-note" data-testid="library-offline-note">You're offline. Songs that aren't downloaded are grayed out until the connection is back.</p>
      )}
      <TrackTable total={p.total ?? 0} getTrack={p.getTrack} onRange={p.onRange} columns={['num', 'title', 'artist', 'album', 'year', 'duration']}
        sort={sort} onSort={onSort} onPlayIndex={onPlayIndex} showCover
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

/** Library shows items as a grid or a list (remembered on this device), sorted by when they changed or by name. */
const VIEW_KEY = 'gs.libView';
const SORT_KEY = 'gs.libSort';
function useStored(key, initial) {
  const [v, setV] = useState(() => { try { return localStorage.getItem(key) || initial; } catch { return initial; } });
  const set = (x) => { setV(x); try { localStorage.setItem(key, x); } catch { /* storage off */ } };
  return [v, set];
}
const byName = (a, b) => String(a.name || a.title || '').localeCompare(String(b.name || b.title || ''), undefined, { sensitivity: 'base' });
function sortItems(list, sort, kind) {
  const l = list.slice();
  if (sort === 'name') return l.sort(byName);
  if (sort === 'creator' && kind === 'playlists') return l.sort((a, b) => String(a.owner_name || '').localeCompare(String(b.owner_name || '')) || byName(a, b));
  if (kind === 'playlists') return l.sort((a, b) => (b.updated_at || 0) - (a.updated_at || 0));
  return l;
}

function Items({ kind, items, view }) {
  if (view === 'list') return <ul className="media-rows">{items.map((it) => <MediaRow key={`${it.type || ''}${it.id ?? it.name}`} kind={kind} item={it} />)}</ul>;
  return <div className="cards">{items.map((it) => <MediaCard key={`${it.type || ''}${it.id ?? it.name}`} kind={kind} item={it} />)}</div>;
}

function Grid({ state, kind, keys, empty, view, sort }) {
  return (
    <Async state={state} skeleton={<SkeletonShelf />} empty={(d) => (asList(d, ...keys).length ? null : empty)}>
      {(d) => <Items kind={kind} view={view} items={sortItems(asList(d, ...keys), sort, kind)} />}
    </Async>
  );
}

function Playlists({ view, sort, filter }) {
  const state = useApi('/api/playlists');
  const downloaded = useDownloads().list.length;
  const fixed = [
    { id: 'all', type: 'library', name: 'All songs' },
    { id: 'liked', type: 'likes', name: 'Liked Songs' },
    { id: 'downloads', type: 'downloads', name: 'Downloaded', track_count: downloaded },
  ];
  let mine = sortItems(asList(state.data, 'playlists'), sort, 'playlists');
  if (filter === 'yours') mine = mine.filter((p) => p.mine !== false);
  if (filter === 'shared') mine = mine.filter((p) => p.collaborative || p.mine === false);
  return (
    <>
      <Items kind="playlists" view={view} items={filter === 'all' ? [...fixed, ...mine] : mine} />
      {filter !== 'all' && !mine.length && state.data && <p className="muted">{filter === 'shared' ? 'Collaborative playlists you make or join show here.' : 'Playlists you make show here.'}</p>}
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
  const [view, setView] = useStored(VIEW_KEY, 'grid');
  const [sort, setSort] = useStored(SORT_KEY, 'recent');
  const [filter, setFilter] = useState('all');
  const hasTools = tab === 'playlists' || tab === 'albums' || tab === 'artists';
  const albums = useApi(tab === 'albums' ? '/api/albums?sort=title' : null, [], { all: true });
  const artists = useApi(tab === 'artists' ? '/api/artists' : null, [], { all: true });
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
      {hasTools && (
        <div className="lib-tools" data-testid="library-tools">
          {tab === 'playlists' && (
            <div className="chips" role="group" aria-label="Show">
              {[['all', 'All'], ['yours', 'By you'], ['shared', 'Collaborative']].map(([k, l]) => (
                <button key={k} className={`chip ${filter === k ? 'on' : ''}`} aria-pressed={filter === k} onClick={() => setFilter(k)}>{l}</button>
              ))}
            </div>
          )}
          <span className="spacer" />
          <label className="sort-select"><span className="sr-only">Sort by</span>
            <select className="select" value={sort} onChange={(e) => setSort(e.target.value)} data-testid="library-sort">
              <option value="recent">{tab === 'playlists' ? 'Recents' : 'Default order'}</option>
              <option value="name">Alphabetical</option>
              {tab === 'playlists' && <option value="creator">Creator</option>}
            </select>
          </label>
          <button className="icon-btn" aria-label={view === 'grid' ? 'Show as a list' : 'Show as a grid'} onClick={() => setView(view === 'grid' ? 'list' : 'grid')} data-testid="library-view">
            <Icon name={view === 'grid' ? 'list' : 'grid'} size={20} />
          </button>
        </div>
      )}
      {tab === 'playlists' && <Playlists view={view} sort={sort} filter={filter} />}
      {tab === 'albums' && <Grid state={albums} kind="albums" keys={['albums']} view={view} sort={sort} empty={<Empty icon="album" title="No albums yet" />} />}
      {tab === 'artists' && <Grid state={artists} kind="artists" keys={['artists']} view={view} sort={sort} empty={<Empty icon="user" title="No artists yet" />} />}
      {tab === 'genres' && <Genres />}
      {tab === 'songs' && <Songs />}
    </div>
  );
}
