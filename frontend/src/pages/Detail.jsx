import React, { useEffect, useMemo, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useApi, useDocTitle } from '../lib/hooks';
import { usePagedTracks } from '../lib/paged';
import { Async, Empty, ErrorState, SkeletonRows } from '../components/States';
import { PageHeader, PlayButton, Shelf, Mosaic } from '../components/Cards';
import Cover from '../components/Cover';
import Icon from '../components/Icon';
import TrackTable, { SortSelect, sortTracks } from '../components/TrackTable';
import { Confirm } from '../components/Modal';
import { openDialog, openMenu, artistNames } from '../components/ContextMenu';
import SelectList from '../components/SelectList';
import { playContext, playTracks, addToQueue, playerStore, shuffleTracks, shuffleContext } from '../player/sync';
import DownloadButton from '../components/DownloadButton';
import { get } from '../lib/api';
import { useStore } from '../lib/store';
import { del, patch, post } from '../lib/api';
import { toast, toastError } from '../lib/stores';
import { durLong, plural, hashColor } from '../lib/fmt';

const nm = (x) => (x == null ? '' : typeof x === 'string' ? x : x.name || x.title || '');

function useIsPlayingContext(type, id) {
  return useStore(playerStore, (s) => {
    const c = s.state?.context;
    return !!(c && c.type === type && String(c.id) === String(id) && s.state.is_playing);
  });
}

export function Album() {
  const { id } = useParams();
  const state = useApi(`/api/albums/${id}`);
  useDocTitle(state.data?.album?.title);
  return (
    <div>
      <Async state={state} skeleton={<div className="page"><SkeletonRows /></div>}>
        {(d) => <AlbumView d={d} />}
      </Async>
    </div>
  );
}

function AlbumView({ d }) {
  const a = d.album;
  const discs = d.discs || [];
  const all = discs.flatMap((x) => x.tracks);
  const playing = useIsPlayingContext('album', a.id);
  let offset = 0;
  return (
    <>
              <PageHeader kind="Album" title={a.title} color={a.color} cover={<Cover id={a.cover_id} color={a.color} size={300} alt={`Cover of ${a.title}`} label={a.title} />}
                meta={<>{a.artist ? <Link to={`/artist/${a.artist.id}`}><strong>{a.artist.name}</strong></Link> : null}{[a.year, plural(all.length, 'song'), durLong(a.duration_ms)].filter(Boolean).map((x) => <span key={x}> · {x}</span>)}</>}
                actions={<>
                  <PlayButton onClick={() => playContext('album', a.id, 0, a.title, all)} playing={playing} />
                  <button className="pill ghost" onClick={() => shuffleTracks(all, { type: 'album', id: a.id, title: a.title })}><Icon name="shuffle" size={18} /> Shuffle</button>
                  <button className="pill ghost" onClick={() => addToQueue(all)}><Icon name="queue" size={18} /> Queue</button>
                  <DownloadButton dlKey={`album:${a.id}`} label={a.title} tracks={all} zip={`/api/albums/${a.id}/download.zip`} />
                </>} />
              <div className="page">
                {discs.map((dc) => {
                  const start = offset; offset += dc.tracks.length;
                  return (
                    <section key={dc.disc_no} aria-label={`Disc ${dc.disc_no}`}>
                      {discs.length > 1 && <h2 className="h-sec"><Icon name="album" size={18} /> Disc {dc.disc_no}</h2>}
                      <TrackTable tracks={dc.tracks} columns={['num', 'title', 'plays', 'duration']} onPlayIndex={(i) => playContext('album', a.id, start + i, a.title, all)} />
                    </section>
                  );
                })}
              </div>
    </>
  );
}

export function Artist() {
  const { id } = useParams();
  const state = useApi(`/api/artists/${id}`);
  useDocTitle(state.data?.artist?.name);
  return (
    <div>
      <Async state={state} skeleton={<div className="page"><SkeletonRows /></div>}>
        {(d) => {
          const a = d.artist;
          const top = d.top_tracks || [];
          return (
            <>
              <PageHeader kind="Artist" title={a.name} round meta={a.track_count != null ? plural(a.track_count, 'song') : null}
                cover={<Cover id={a.image_id} round size={300} alt={a.name} label={a.name} />}
                actions={<>
                  <PlayButton onClick={() => playContext('artist', a.id, 0, a.name, top)} />
                  {a.track_count > 1 && <button className="pill ghost" onClick={() => shuffleContext('artist', a.id, a.name, top)}><Icon name="shuffle" size={18} /> Shuffle</button>}
                  {top.length > 0 && <DownloadButton dlKey={`artist:${a.id}`} label={`${a.name}: popular`} tracks={top} />}
                </>} />
              <div className="page">
                {top.length > 0 && (
                  <section aria-label="Popular"><h2 className="h-sec" style={{ marginTop: 0 }}>Popular</h2>
                    <TrackTable tracks={top} columns={['num', 'title', 'album', 'duration']} showCover onPlayIndex={(i) => playTracks(top, i)} /></section>
                )}
                <div style={{ marginTop: 24 }}>
                  <Shelf id="ar-albums" title="Albums" kind="albums" items={d.albums} />
                  <Shelf id="ar-appears" title="Appears on" kind="albums" items={d.appears_on} />
                </div>
                {a.bio && <section><h2 className="h-sec">About</h2><p className="bio">{a.bio}</p></section>}
              </div>
            </>
          );
        }}
      </Async>
    </div>
  );
}

export function Playlist() {
  const { id } = useParams();
  const isMix = /^(genre|decade):/.test(id || '');
  return isMix ? <Mix id={id} /> : <PlaylistView id={id} />;
}

function Mix({ id }) {
  const state = useApi(`/api/mixes/${encodeURIComponent(id)}`);
  useDocTitle(state.data?.title);
  return (
    <Async state={state} skeleton={<div className="page"><SkeletonRows /></div>}>
      {(d) => {
        const ts = d.tracks || [];
        return (
          <>
            <PageHeader kind="Made for you" title={d.title} meta={plural(ts.length, 'song')} cover={<Mosaic ids={ts.map((t) => t.cover_id)} label={d.title} />}
              actions={<>
                <PlayButton onClick={() => playContext('mix', id, 0, d.title, ts)} />
                <button className="pill ghost" onClick={() => shuffleContext('mix', id, d.title, ts)}><Icon name="shuffle" size={18} /> Shuffle</button>
                <DownloadButton dlKey={`mix:${id}`} label={d.title} tracks={ts} />
              </>} />
            <div className="page"><TrackTable tracks={ts} columns={['num', 'title', 'album', 'duration']} showCover context={{ type: 'mix', id, title: d.title }} /></div>
          </>
        );
      }}
    </Async>
  );
}

function PlaylistView({ id }) {
  const nav = useNavigate();
  const state = useApi(`/api/playlists/${encodeURIComponent(id)}`);
  const [confirm, setConfirm] = useState(false);
  const [order, setOrder] = useState(null);
  const [sort, setSort] = useState('default');
  const [find, setFind] = useState('');
  const [selecting, setSelecting] = useState(false);
  const d = state.data;
  useDocTitle(d?.playlist?.name);
  useEffect(() => { setOrder(null); }, [d]);
  const tracks = order || d?.tracks || [];
  const playing = useIsPlayingContext('playlist', id);
  if (state.loading && !d) return <div className="page"><SkeletonRows /></div>;
  if (state.error) return <div className="page"><ErrorState error={state.error} onRetry={state.reload} /></div>;
  if (!d) return null;
  const p = d.playlist || d;
  const mine = p.mine !== false;
  const canSongs = p.can_edit_songs != null ? p.can_edit_songs : mine && !p.is_smart;   // owner, or someone who joined
  const q = find.trim().toLowerCase();
  const found = q ? tracks.filter((t) => [t.title, artistNames(t), t.album && t.album.title].some((x) => x && x.toLowerCase().includes(q))) : tracks;
  const canReorder = canSongs && !q;
  const sorted = sort === 'default' ? found : sortTracks(found, sort);
  const reload = () => { state.reload(); window.dispatchEvent(new CustomEvent('gs:library')); };
  const onReorder = async (from, to) => {
    if (from === to || from < 0 || to < 0 || from >= tracks.length || to >= tracks.length) return;
    const next = tracks.slice();
    const [m] = next.splice(from, 1);
    next.splice(to, 0, m);
    setOrder(next);
    const body = to < next.length - 1 ? { before_id: next[to + 1].entry_id } : { after_id: next[to - 1].entry_id };
    try { await patch(`/api/playlists/${p.id}/tracks/${m.entry_id}`, body); } catch (e) { toastError(e); setOrder(null); state.reload(); }
  };
  const remove = async () => {
    try { await del(`/api/playlists/${p.id}`); toast('Playlist deleted'); window.dispatchEvent(new CustomEvent('gs:library')); nav('/library'); } catch (e) { toastError(e); }
  };
  const duplicate = async () => {
    try { const r = await post(`/api/playlists/${p.id}/duplicate`); toast('Playlist duplicated'); window.dispatchEvent(new CustomEvent('gs:library')); nav(`/playlist/${r.id || r.playlist?.id}`); } catch (e) { toastError(e); }
  };
  return (
    <>
      <PageHeader kind={p.is_smart ? 'Smart playlist' : p.collaborative ? 'Collaborative playlist' : 'Playlist'} title={p.name}
        meta={<>{p.description ? <div>{p.description}</div> : null}{p.collaborative && p.owner_name && !mine ? `By ${p.owner_name} · ` : ''}{p.collaborative && p.member_count ? `${plural(p.member_count + 1, 'person', 'people')} · ` : ''}{plural(tracks.length, 'song')}{p.duration_ms ? ` · ${durLong(p.duration_ms)}` : ''}</>}
        cover={p.cover_id ? <Cover id={p.cover_id} size={300} icon="playlist" label={p.name} /> : <Mosaic ids={tracks.map((t) => t.cover_id)} label={p.name} />}
        actions={<>
          <PlayButton onClick={() => playContext('playlist', p.id, 0, p.name, tracks)} playing={playing} />
          {tracks.length > 1 && <button className="pill ghost" onClick={() => shuffleTracks(tracks, { type: 'playlist', id: p.id, title: p.name })}><Icon name="shuffle" size={18} /> Shuffle</button>}
          {tracks.length > 0 && <DownloadButton dlKey={`playlist:${p.id}`} label={p.name} tracks={tracks} zip={`/api/playlists/${p.id}/download.zip`} />}
          <button className="icon-btn on-feat" aria-label="Playlist options" aria-haspopup="menu" data-testid="playlist-menu" onClick={(e) => openMenu(e, [
            ...(mine ? [{ label: 'Edit details', icon: 'edit', onClick: () => openDialog('playlistEdit', { playlist: p, onSaved: reload }) }] : []),
            ...(mine && !p.is_smart ? [{ label: p.collaborative ? 'Invite people' : 'Make collaborative', icon: 'people', onClick: () => openDialog('collaborate', { playlist: p, onSaved: reload }) }] : []),
            ...(p.member ? [{ label: 'Invite people', icon: 'people', onClick: () => openDialog('collaborate', { playlist: p, onSaved: reload }) }] : []),
            ...(tracks.length > 1 ? [{ label: 'Select songs', icon: 'check', onClick: () => setSelecting(true) }] : []),
            { label: 'Duplicate', icon: 'copy', onClick: duplicate },
            { label: 'Export M3U', icon: 'external', onClick: () => { const x = document.createElement('a'); x.href = `/api/playlists/${p.id}/export.m3u`; x.download = ''; document.body.appendChild(x); x.click(); x.remove(); } },
            ...(mine ? [{ hr: true }, { label: 'Delete playlist', icon: 'trash', onClick: () => setConfirm(true) }] : []),
            ...(p.member ? [{ hr: true }, { label: 'Leave playlist', icon: 'logout', onClick: async () => { try { await post(`/api/playlists/${p.id}/leave`); toast('You left the playlist'); window.dispatchEvent(new CustomEvent('gs:library')); nav('/library'); } catch (e) { toastError(e); } } }] : []),
          ], { anchor: true })}><Icon name="more" /></button>
        </>} />
      <div className="page">
        {tracks.length === 0 ? <Empty icon="playlist" title="This playlist is empty">{p.is_smart ? 'No tracks match the rules yet.' : 'Use "Add to playlist" from any song menu.'}</Empty> : selecting ? (
          <SelectList tracks={sorted} onDone={() => setSelecting(false)} actions={[
            { label: 'Add to playlist', icon: 'plus', onClick: (ts) => openDialog('addToPlaylist', { tracks: ts }) },
            { label: 'Add to queue', icon: 'list', onClick: (ts) => addToQueue(ts) },
            ...(canSongs ? [{ label: 'Remove', icon: 'minus', danger: true, onClick: async (ts) => {
              try {
                for (const t of ts) if (t.entry_id != null) await del(`/api/playlists/${p.id}/tracks/${t.entry_id}`);
                toast(`Removed ${plural(ts.length, 'song')}`); reload();
              } catch (e) { toastError(e); reload(); }
            } }] : []),
          ]} />
        ) : (
          <>
            {tracks.length > 1 && (
              <div className="list-tools">
                <label className="find"><Icon name="search" size={16} /><span className="sr-only">Find in playlist</span>
                  <input value={find} onChange={(e) => setFind(e.target.value)} placeholder="Find in playlist" data-testid="playlist-find" type="search" /></label>
                <SortSelect value={sort} onChange={setSort} defaultLabel="Custom order" />
                <button className="btn btn-sm" onClick={() => setSelecting(true)} data-testid="playlist-select"><Icon name="check" size={16} /> Select</button>
              </div>
            )}
            {q && !found.length && <p className="muted">No songs here match "{find}".</p>}
            {sort === 'default' && !q ? (
              <TrackTable tracks={tracks} columns={['num', 'title', 'album', 'duration']} showCover context={{ type: 'playlist', id: p.id, title: p.name }}
                reorderable={canReorder} onReorder={onReorder}
                menuCtx={canSongs ? (i, t) => ({ playlist: p.id, entryId: t.entry_id, onChanged: reload,
                  moveUp: i > 0 ? () => onReorder(i, i - 1) : undefined,
                  moveDown: i < tracks.length - 1 ? () => onReorder(i, i + 1) : undefined }) : undefined} />
            ) : (
              <TrackTable tracks={sorted} columns={['num', 'title', 'album', 'duration']} showCover onPlayIndex={(i) => playTracks(sorted, i)}
                menuCtx={canSongs ? (i, t) => ({ playlist: p.id, entryId: t.entry_id, onChanged: reload }) : undefined} />
            )}
          </>
        )}
      </div>
      {confirm && <Confirm title="Delete playlist?" message={`"${p.name}" will be permanently deleted.`} confirmLabel="Delete" danger onConfirm={remove} onClose={() => setConfirm(false)} />}
    </>
  );
}

/** Every track of a paged list (Liked Songs, a genre), for download and offline play. */
async function fetchAll(path) {
  const out = [];
  for (let off = 0; off < 20000; off += 500) {
    const r = await get(`${path}${path.includes('?') ? '&' : '?'}offset=${off}&limit=500`);
    const items = Array.isArray(r) ? r : r.items || r.tracks || [];
    out.push(...items);
    if (items.length < 500) break;
  }
  return out;
}

function PagedList({ path, params, kind, title, color, cover, context, emptyTitle, emptyText, dlKey, zip }) {
  const p = usePagedTracks(path, params);
  useEffect(() => {
    if (context.type !== 'likes') return undefined;
    window.addEventListener('gs:likes', p.reload);
    return () => window.removeEventListener('gs:likes', p.reload);
  }, [context.type, p.reload]);
  const playing = useIsPlayingContext(context.type, context.id);
  useDocTitle(title);
  const onPlayIndex = (i) => playContext(context.type, context.id, i, title, p.all());
  return (
    <>
      <PageHeader kind={kind} title={title} color={color} cover={cover} meta={p.total != null ? plural(p.total, 'song') : null}
        actions={<>
          <PlayButton onClick={() => playContext(context.type, context.id, 0, title, p.all())} playing={playing} label="Play" />
          {p.total > 1 && <button className="pill ghost" onClick={() => shuffleContext(context.type, context.id, title, p.all())}><Icon name="shuffle" size={18} /> Shuffle</button>}
          {p.total > 0 && <DownloadButton dlKey={dlKey} label={title} tracks={Array.from({ length: p.total }, (_, i) => p.getTrack(i) || { id: `not-loaded-${i}` })} loadAll={() => fetchAll(path)} zip={zip} />}
        </>} />
      <div className="page">
        {p.error ? <ErrorState error={p.error} onRetry={p.reload} /> : (
          <TrackTable total={p.total ?? 0} getTrack={p.getTrack} onRange={p.onRange} columns={['num', 'title', 'album', 'duration']} showCover onPlayIndex={onPlayIndex}
            emptyMessage={p.total === 0 ? <Empty icon="heart" title={emptyTitle}>{emptyText}</Empty> : null} />
        )}
      </div>
    </>
  );
}

export function Liked() {
  return <PagedList path="/api/likes" params={{}} kind="Playlist" title="Liked Songs" color="#7c5cff" context={{ type: 'likes', id: 'liked' }} dlKey="likes" zip="/api/likes/download.zip"
    cover={<div className="cover" style={{ background: 'linear-gradient(135deg, #7c5cff, #ff5e7e)', color: '#ffffff' }}><Icon name="heart-fill" size="45%" /></div>}
    emptyTitle="Songs you like will appear here" emptyText="Save songs by tapping the heart." />;
}

export function Genre() {
  const { name } = useParams();
  const g = name || '';
  const color = useMemo(() => hashColor(g), [g]);
  return <PagedList key={g} path={`/api/genres/${encodeURIComponent(g)}`} params={{}} kind="Genre" title={g} color={color} context={{ type: 'genre', id: g }} dlKey={`genre:${g}`}
    cover={<Cover label={g} size={300} />}
    emptyTitle="No songs in this genre" emptyText="Nothing has been published under this genre yet." />;
}
