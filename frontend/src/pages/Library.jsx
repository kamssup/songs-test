import React, { useEffect, useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { useApi, useDocTitle, getAllPages, useMedia } from '../lib/hooks';
import { usePagedTracks, asList } from '../lib/paged';
import { Async, SkeletonShelf, Empty, ErrorState } from '../components/States';
import { MediaCard, MediaRow, PageHeader, Mosaic } from '../components/Cards';
import { useListTools, ListActions, ListFind } from '../components/ListTools';
import SelectList from '../components/SelectList';
import DownloadButton from '../components/DownloadButton';
import Tabs from '../components/Tabs';
import TrackTable from '../components/TrackTable';
import { playContext, playTracks, shuffleContext, shuffleTracks, addToQueue } from '../player/sync';
import { openDialog, openMenu } from '../components/ContextMenu';
import { go } from '../lib/nav';
import Icon from '../components/Icon';
import { libraryCreateMenu } from '../shell/Header';
import { useStore } from '../lib/store';
import { netStore } from '../lib/stores';
import { get } from '../lib/api';
import { useDownloads } from '../lib/offline';
import { plural } from '../lib/fmt';
import { useNowColor } from '../lib/nowcolor';

/** Songs on this device, A to Z, for when there is no connection and no list was loaded. */
function OfflineSongs() {
  const { list } = useDownloads();
  const tracks = useMemo(() => list.map((m) => m.track).filter(Boolean)
    .sort((a, b) => String(a.title).localeCompare(String(b.title), undefined, { sensitivity: 'base' })), [list]);
  if (!tracks.length) return <ErrorState error={{ status: 0, code: 'network' }} />;
  return (
    <>
      <p className="muted lib-note" data-testid="library-offline-note">You're offline. These {plural(tracks.length, 'downloaded song')} play without a connection.</p>
      {tracks.length > 0 && <TrackTable tracks={tracks} columns={['num', 'title', 'album', 'duration']} showCover onPlayIndex={(i) => playTracks(tracks, i)} />}
    </>
  );
}

/** Every song, A to Z. Offline, songs that aren't downloaded are grayed out (they can't play without a connection);
 *  with no list loaded yet and no connection, the downloaded songs show instead. `sort` and `q` come from the page. */
export function Songs({ sort: outer, q = '' } = {}) {
  const online = useStore(netStore, (s) => s.online);
  const [own, setOwn] = useState({ key: 'title', order: 'asc' });
  const sort = outer || own;
  const p = usePagedTracks('/api/tracks', { sort: sort.key, order: sort.order, ...(q ? { q } : {}) });
  const onSort = outer ? undefined : (key) => setOwn((s) => (s.key === key ? { key, order: s.order === 'asc' ? 'desc' : 'asc' } : { key, order: 'asc' }));
  const onPlayIndex = (i) => {
    if (sort.key === 'title' && sort.order === 'asc' && !q) return playContext('library', 'all', i, 'All songs', undefined, p.getTrack(i));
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
      {q && p.total === 0 && <p className="muted">No songs match "{q}".</p>}
      <TrackTable total={p.total ?? 0} getTrack={p.getTrack} onRange={p.onRange} columns={['num', 'title', 'artist', 'album', 'year', 'duration']}
        sort={onSort ? sort : undefined} onSort={onSort} onPlayIndex={onPlayIndex} showCover
        emptyMessage={p.total === 0 && !q ? <Empty icon="album" title="No songs yet">Published songs will show up here.</Empty> : null} />
    </>
  );
}

const ALL_SORTS = { default: ['title', 'asc'], reverse: ['title', 'desc'], artist: ['artist', 'asc'], album: ['album', 'asc'], added: ['added', 'desc'], duration: ['duration', 'asc'] };

/** All songs: one playlist that always holds every published song, laid out like every other playlist. */
export function SongsPage() {
  useDocTitle('All songs');
  const count = useApi('/api/tracks?limit=40&sort=added&order=desc');
  const nowC = useNowColor(null);
  const n = count.data?.total;
  const covers = (count.data?.items || []).map((t) => t.cover_id);
  const tools = useListTools();
  const [q, setQ] = useState('');
  useEffect(() => { const t = setTimeout(() => setQ(tools.q), tools.q ? 300 : 0); return () => clearTimeout(t); }, [tools.q]);
  const [key, order] = ALL_SORTS[tools.sort] || ALL_SORTS.default;
  const plain = tools.sort === 'default' && !q;
  const loadAll = () => getAllPages('/api/tracks?sort=title&order=asc').then((r) => r.items);
  // Play plays the list as shown: every song A to Z, or the first 500 in the chosen order or matching the find text.
  const playShown = () => (plain ? playContext('library', 'all', 0, 'All songs')
    : get(`/api/tracks?sort=${key}&order=${order}&limit=500${q ? `&q=${encodeURIComponent(q)}` : ''}`).then((r) => r.items?.length && playTracks(r.items, 0)).catch(() => {}));
  const [picking, setPicking] = useState(null);
  useEffect(() => {
    if (!tools.selecting) { setPicking(null); return undefined; }
    let live = true;
    getAllPages(`/api/tracks?sort=${key}&order=${order}${q ? `&q=${encodeURIComponent(q)}` : ''}`).then((r) => { if (live) setPicking(r.items); }).catch(() => {});
    return () => { live = false; };
  }, [tools.selecting, key, order, q]);
  return (
    <>
      <PageHeader kind="Library" title="All songs" color={nowC || count.data?.items?.[0]?.color || '#3a3a40'} onPlay={n > 0 ? () => playContext('library', 'all', 0, 'All songs') : null}
        meta={<span data-testid="all-songs-count">{n == null ? 'Every song here, A to Z.' : `${plural(n, 'song')}. New uploads join on their own.`}</span>}
        cover={<Mosaic size={160} ids={covers} label="All songs" />} />
      <div className="page">
        <ListActions onPlay={playShown} canPlay={n > 0} tools={tools} shuffleId="all-songs-shuffle"
          onShuffle={() => (plain ? shuffleContext('library', 'all', 'All songs')
            : get(`/api/tracks?sort=${key}&order=${order}&limit=500${q ? `&q=${encodeURIComponent(q)}` : ''}`).then((r) => r.items?.length && shuffleTracks(r.items)).catch(() => {}))}
          sortOptions={[['default', 'Title'], ['reverse', 'Title, Z to A'], ['artist', 'Artist'], ['album', 'Album'], ['added', 'Recently added'], ['duration', 'Length']]}
          download={n > 0 ? <DownloadButton dlKey="library:all" label="All songs" tracks={[]} loadAll={loadAll} compact /> : null} />
        <ListFind tools={tools} hint="Find in all songs" />
        {tools.selecting ? (!picking ? <SkeletonShelf /> : <SelectList tracks={picking} onDone={tools.endSelect} actions={[
          { label: 'Add to playlist', icon: 'plus', onClick: (ts) => openDialog('addToPlaylist', { tracks: ts }) },
          { label: 'Add to queue', icon: 'list', onClick: (ts) => addToQueue(ts) },
        ]} />) : <Songs sort={{ key, order }} q={q} />}
      </div>
    </>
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
  // the same order as the app: Liked Songs, All songs, Downloaded
  const fixed = [
    { id: 'liked', type: 'likes', name: 'Liked Songs' },
    { id: 'all', type: 'library', name: 'All songs' },
    { id: 'downloads', type: 'downloads', name: 'Downloaded', track_count: downloaded },
  ];
  let mine = sortItems(asList(state.data, 'playlists'), sort, 'playlists');
  if (filter === 'yours') mine = mine.filter((p) => p.mine !== false);
  if (filter === 'shared') mine = mine.filter((p) => p.collaborative);
  if (filter === 'saved') mine = mine.filter((p) => p.saved);
  return (
    <>
      <Items kind="playlists" view={view} items={filter === 'all' ? [...fixed, ...mine] : mine} />
      {filter !== 'all' && !mine.length && state.data && <p className="muted">{filter === 'shared' ? 'Collaborative playlists you make or join show here.' : filter === 'saved' ? 'Playlists you add from Home or Search (Songs picks and other people\'s public playlists) show here.' : 'Playlists you make show here.'}</p>}
      {state.error && <ErrorState error={state.error} onRetry={state.reload} />}
    </>
  );
}

function Genres() {
  const state = useApi('/api/genres');
  return (
    <Async state={state} skeleton={<SkeletonShelf />} empty={(d) => (asList(d).length ? null : <Empty icon="album" title="No genres yet">Genres appear once songs are tagged.</Empty>)}>
      {(d) => <div className="genre-grid">{asList(d).map((g) => <Link key={g.name} className="genre-tile" style={{ background: g.color }} to={`/genre/${encodeURIComponent(g.name)}`}>{g.name}<span className="gt-ic" aria-hidden="true"><Icon name="album" size={30} /></span><span className="sr-only"> ({g.count} songs)</span></Link>)}</div>}
    </Async>
  );
}

const TABS = [['playlists', 'Playlists'], ['albums', 'Albums'], ['artists', 'Artists'], ['genres', 'Genres'], ['songs', 'Songs']];

export default function Library() {
  useDocTitle('Library');
  const [sp, setSp] = useSearchParams();
  const online = useStore(netStore, (s) => s.online);
  // Offline, Library opens on the songs this device can play.
  // Phones: the app's four sections (genres are under Search there) and rows by default, like the app.
  const phone = useMedia('(max-width: 759px)');
  const tabs = phone ? TABS.filter(([k]) => k !== 'genres') : TABS;
  const tab = TABS.some((t) => t[0] === sp.get('tab')) ? sp.get('tab') : (online ? 'playlists' : 'songs');
  const [view, setView] = useStored(VIEW_KEY, phone ? 'list' : 'grid');
  const [sort, setSort] = useStored(SORT_KEY, 'recent');
  const [filter, setFilter] = useState('all');
  const hasTools = tab === 'playlists' || tab === 'albums' || tab === 'artists';
  const albums = useApi(tab === 'albums' ? '/api/albums?sort=title' : null, [], { all: true });
  const artists = useApi(tab === 'artists' ? '/api/artists' : null, [], { all: true });
  const createMenu = libraryCreateMenu;
  const sortOptions = [['recent', tab === 'playlists' ? 'Recents' : 'Default order'], ['name', 'Alphabetical'], ...(tab === 'playlists' ? [['creator', 'Creator']] : [])];
  const viewToggle = (
    <button className="icon-btn lib-view" aria-label={view === 'grid' ? 'Show as a list' : 'Show as a grid'} onClick={() => setView(view === 'grid' ? 'list' : 'grid')} data-testid="library-view">
      <Icon name={view === 'grid' ? 'list' : 'grid'} size={20} />
    </button>
  );
  return (
    <div className="page library-page">
      <div className="page-title-row" style={{ marginTop: 8 }}>
        <h1 className="h-page" style={{ margin: 0 }}>Library</h1>
        <span className="spacer" />
        <button className="btn btn-sm" onClick={createMenu} aria-haspopup="menu"><Icon name="plus" size={16} /> New</button>
      </div>
      <div className="library-tabs" style={{ marginTop: 16 }}>
        <Tabs tabs={tabs} value={tab} onChange={(v) => setSp({ tab: v }, { replace: true })} label="Library sections" />
        {phone && hasTools && viewToggle}
      </div>
      {hasTools && (
        <div className="lib-tools" data-testid="library-tools">
          {tab === 'playlists' && (
            <div className="chips" role="group" aria-label="Show">
              {[['all', 'All'], ['yours', 'By you'], ['saved', 'Saved'], ['shared', 'Collaborative']].map(([k, l]) => (
                <button key={k} className={`chip ${filter === k ? 'on' : ''}`} aria-pressed={filter === k} onClick={() => setFilter(k)}>{l}</button>
              ))}
            </div>
          )}
          <span className="spacer" />
          {phone ? (
            // the app's quiet "≡ Recents" text button, opening the choices
            <button className="lib-sort-btn" aria-haspopup="menu" data-testid="library-sort-btn"
              onClick={(e) => openMenu(e, sortOptions.map(([k, l]) => ({ label: l, icon: sort === k ? 'check' : undefined, onClick: () => setSort(k) })), { anchor: true })}>
              <Icon name="sort" size={18} /><span>{(sortOptions.find(([k]) => k === sort) || sortOptions[0])[1]}</span>
            </button>
          ) : (
            <label className="sort-select"><span className="sr-only">Sort by</span>
              <select className="select" value={sort} onChange={(e) => setSort(e.target.value)} data-testid="library-sort">
                {sortOptions.map(([k, l]) => <option key={k} value={k}>{l}</option>)}
              </select>
            </label>
          )}
          {!phone && viewToggle}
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
