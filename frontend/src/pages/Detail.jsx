import React, { useEffect, useMemo, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useApi, useDocTitle } from '../lib/hooks';
import { usePagedTracks } from '../lib/paged';
import { Async, Empty, ErrorState, SkeletonRows } from '../components/States';
import { PageHeader, PlayButton, Shelf, Mosaic } from '../components/Cards';
import Cover from '../components/Cover';
import Icon from '../components/Icon';
import { Avatar } from '../shell/Header';
import TrackTable from '../components/TrackTable';
import { useListTools, applyTools, ListActions, ListFind } from '../components/ListTools';
import { Confirm } from '../components/Modal';
import { openDialog, openMenu, artistNames, askFirst } from '../components/ContextMenu';
import SelectList from '../components/SelectList';
import { playContext, playTracks, addToQueue, playerStore, shuffleTracks, shuffleContext } from '../player/sync';
import DownloadButton from '../components/DownloadButton';
import { get } from '../lib/api';
import { useStore } from '../lib/store';
import { del, patch, post } from '../lib/api';
import { toast, toastError } from '../lib/stores';
import { durLong, plural, hashColor } from '../lib/fmt';
import { useNowColor } from '../lib/nowcolor';
import { sendOrQueue } from '../lib/outbox';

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
  const tools = useListTools();
  const shown = applyTools(all, tools);
  // Play and shuffle play the list as shown: the whole album, or only the songs matching the find text, in the chosen order
  const play = () => (tools.plain ? playContext('album', a.id, 0, a.title, all) : shown.length && playTracks(shown, 0));
  let offset = 0;
  return (
    <>
      <PageHeader kind="Album" title={a.title} color={a.color} onPlay={play} playing={playing}
        cover={<Cover id={a.cover_id} color={a.color} size={300} alt={`Cover of ${a.title}`} label={a.title} />}
        meta={<>{a.artist ? <Link to={`/artist/${a.artist.id}`}><strong>{a.artist.name}</strong></Link> : null}{[a.year, plural(all.length, 'song'), durLong(a.duration_ms)].filter(Boolean).map((x) => <span key={x}> · {x}</span>)}</>} />
      <div className="page">
        <ListActions onPlay={play} playing={playing} onShuffle={() => (tools.plain ? shuffleTracks(all, { type: 'album', id: a.id, title: a.title }) : shuffleTracks(shown))} tools={tools} defaultSortLabel="Album order"
          download={<DownloadButton dlKey={`album:${a.id}`} label={a.title} tracks={all} zip={`/api/albums/${a.id}/download.zip`} compact />}
          menu={[{ label: 'Add to queue', icon: 'queue', onClick: () => addToQueue(all) }, { label: 'Add to playlist', icon: 'plus', onClick: () => openDialog('addToPlaylist', { tracks: all }) }]} />
        <ListFind tools={tools} hint="Find in this album" />
        {tools.q && !shown.length && <p className="muted">No songs here match "{tools.find}".</p>}
        {tools.selecting ? <SelectList tracks={shown} onDone={tools.endSelect} actions={pickActions()} /> : tools.plain ? discs.map((dc) => {
          const start = offset; offset += dc.tracks.length;
          return (
            <section key={dc.disc_no} aria-label={`Disc ${dc.disc_no}`}>
              {discs.length > 1 && <h2 className="h-sec"><Icon name="album" size={18} /> Disc {dc.disc_no}</h2>}
              <TrackTable tracks={dc.tracks} columns={['num', 'title', 'plays', 'duration']} albumNumbers onPlayIndex={(i) => playContext('album', a.id, start + i, a.title, all)} />
            </section>
          );
        }) : <TrackTable tracks={shown} columns={['num', 'title', 'plays', 'duration']} albumNumbers onPlayIndex={(i) => playTracks(shown, i)} />}
      </div>
    </>
  );
}

/** What every page offers for picked songs; pages add their own (Remove, Unlike). */
function pickActions(extra = []) {
  return [
    { label: 'Add to playlist', icon: 'plus', onClick: (ts) => openDialog('addToPlaylist', { tracks: ts }) },
    { label: 'Add to queue', icon: 'list', onClick: (ts) => addToQueue(ts) },
    ...extra,
  ];
}

export function Artist() {
  const { id } = useParams();
  const state = useApi(`/api/artists/${id}`);
  useDocTitle(state.data?.artist?.name);
  return (
    <div>
      <Async state={state} skeleton={<div className="page"><SkeletonRows /></div>}>
        {(d) => <ArtistView d={d} />}
      </Async>
    </div>
  );
}

function ArtistView({ d }) {
  const a = d.artist;
  const top = d.top_tracks || [];
  const tools = useListTools();
  const shown = applyTools(top, tools);
  // the whole artist when the list is as it comes, or only the songs shown when it is sorted or found in
  const play = () => (tools.plain ? playContext('artist', a.id, 0, a.name, top) : shown.length && playTracks(shown, 0));
  return (
    <>
      <PageHeader kind="Artist" title={a.name} round meta={a.track_count != null ? plural(a.track_count, 'song') : null} onPlay={top.length ? play : null}
        cover={<Cover id={a.image_id} round size={300} alt={a.name} label={a.name} />} />
      <div className="page">
        <ListActions onPlay={play} onShuffle={a.track_count > 1 ? () => (tools.plain ? shuffleContext('artist', a.id, a.name, top) : shuffleTracks(shown)) : null} tools={tools} defaultSortLabel="Most played"
          canPlay={top.length > 0} download={top.length > 0 ? <DownloadButton dlKey={`artist:${a.id}`} label={`${a.name}: popular`} tracks={top} compact /> : null} />
        <ListFind tools={tools} hint="Find in popular songs" />
        {top.length > 0 && (
          <section aria-label="Popular"><h2 className="h-sec" style={{ marginTop: 0 }}>Popular</h2>
            {tools.selecting ? <SelectList tracks={shown} onDone={tools.endSelect} actions={pickActions()} />
              : <TrackTable tracks={shown} columns={['num', 'title', 'album', 'duration']} showCover onPlayIndex={(i) => playTracks(shown, i)} />}</section>
        )}
        <div style={{ marginTop: 24 }}>
          <Shelf id="ar-albums" title="Albums" kind="albums" items={d.albums} />
          <Shelf id="ar-appears" title="Appears on" kind="albums" items={d.appears_on} />
        </div>
        {a.bio && <section><h2 className="h-sec">About</h2><p className="bio">{a.bio}</p></section>}
      </div>
    </>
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
      {(d) => <MixView id={id} d={d} />}
    </Async>
  );
}

function MixView({ id, d }) {
  const ts = d.tracks || [];
  const tools = useListTools();
  const shown = applyTools(ts, tools);
  const playing = useIsPlayingContext('mix', id);
  const play = () => (tools.plain ? playContext('mix', id, 0, d.title, ts) : shown.length && playTracks(shown, 0));
  return (
    <>
      <PageHeader kind="Made for you" title={d.title} meta={plural(ts.length, 'song')} cover={<Mosaic size={160} ids={ts.map((t) => t.cover_id)} label={d.title} />} onPlay={play} playing={playing} />
      <div className="page">
        <ListActions onPlay={play} playing={playing} onShuffle={() => (tools.plain ? shuffleContext('mix', id, d.title, ts) : shuffleTracks(shown))} tools={tools} defaultSortLabel="Mix order"
          download={<DownloadButton dlKey={`mix:${id}`} label={d.title} tracks={ts} compact />} />
        <ListFind tools={tools} hint="Find in this mix" />
        {tools.selecting ? <SelectList tracks={shown} onDone={tools.endSelect} actions={pickActions()} />
          : tools.plain ? <TrackTable tracks={ts} columns={['num', 'title', 'album', 'duration']} showCover context={{ type: 'mix', id, title: d.title }} />
            : <TrackTable tracks={shown} columns={['num', 'title', 'album', 'duration']} showCover onPlayIndex={(i) => playTracks(shown, i)} />}
      </div>
    </>
  );
}

function PlaylistView({ id }) {
  const nav = useNavigate();
  const state = useApi(`/api/playlists/${encodeURIComponent(id)}`);
  const [confirm, setConfirm] = useState(false);
  const [order, setOrder] = useState(null);
  const tools = useListTools();
  const d = state.data;
  useDocTitle(d?.playlist?.name);
  useEffect(() => { setOrder(null); }, [d]);
  const tracks = order || d?.tracks || [];
  const playing = useIsPlayingContext('playlist', id);
  const nowC = useNowColor();
  const [savedNow, setSavedNow] = useState(null);
  useEffect(() => { setSavedNow(null); }, [d]);
  if (state.loading && !d) return <div className="page"><SkeletonRows /></div>;
  if (state.error) return <div className="page"><ErrorState error={state.error} onRetry={state.reload} /></div>;
  if (!d) return null;
  const p = d.playlist || d;
  const mine = p.mine !== false;
  const canSongs = p.can_edit_songs != null ? p.can_edit_songs : mine && !p.is_smart;   // owner, or someone who joined
  const sorted = applyTools(tracks, tools);
  const canReorder = canSongs && !tools.q;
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
  const play = () => (tools.plain ? playContext('playlist', p.id, 0, p.name, tracks) : sorted.length && playTracks(sorted, 0));
  // someone else's public playlist or a Songs pick: add it to Your Library, or take it out again
  const canSave = !mine && !p.member;
  const saved = savedNow ?? !!p.saved;
  const toggleSave = async () => {
    const want = !saved;
    setSavedNow(want);
    try {
      const r = await sendOrQueue(want ? 'POST' : 'DELETE', `/api/playlists/${p.id}/save`);
      if (!r?.queued) toast(want ? 'Added to Your Library' : 'Removed from Your Library');
      window.dispatchEvent(new CustomEvent('gs:library'));
    } catch (e) { setSavedNow(!want); toastError(e); }
  };
  const setPublic = async (on) => {
    try { const r = await sendOrQueue('PATCH', `/api/playlists/${p.id}`, { is_public: on }); if (!r?.queued) toast(on ? 'Public: anyone on Songs can find and add it' : 'Private: only you can see it'); else state.setData((x) => ({ ...x, is_public: on, playlist: { ...(x.playlist || x), is_public: on } })); reload(); } catch (e) { toastError(e); }
  };
  const menu = [
    ...(canSave ? [{ label: saved ? 'Remove from Your Library' : 'Add to Your Library', icon: saved ? 'minus' : 'plus', onClick: toggleSave }] : []),
    ...(mine && !p.featured ? [{ label: p.is_public ? 'Make private' : 'Make public', icon: p.is_public ? 'lock' : 'globe', onClick: () => setPublic(!p.is_public) }] : []),
    ...(mine ? [{ label: 'Edit details', icon: 'edit', onClick: () => openDialog('playlistEdit', { playlist: p, onSaved: reload }) }] : []),
    ...(mine && !p.is_smart ? [{ label: p.collaborative ? 'Invite people' : 'Make collaborative', icon: 'people', onClick: () => openDialog('collaborate', { playlist: p, onSaved: reload }) }] : []),
    ...(p.member ? [{ label: 'Invite people', icon: 'people', onClick: () => openDialog('collaborate', { playlist: p, onSaved: reload }) }] : []),
    { label: 'Add to queue', icon: 'queue', onClick: () => addToQueue(tracks) },
    { label: 'Duplicate', icon: 'copy', onClick: duplicate },
    { label: 'Export M3U', icon: 'external', onClick: () => { const x = document.createElement('a'); x.href = `/api/playlists/${p.id}/export.m3u`; x.download = ''; document.body.appendChild(x); x.click(); x.remove(); } },
    ...(mine ? [{ hr: true }, { label: 'Delete playlist', icon: 'trash', onClick: () => setConfirm(true) }] : []),
    ...(p.member ? [{ hr: true }, { label: 'Leave playlist', icon: 'logout', onClick: () => askFirst({ title: 'Leave this playlist?', confirmLabel: 'Leave', message: `"${p.name}" will leave your library and you won't be able to add songs to it. You can join again only with a new invite.`, onConfirm: async () => { try { await post(`/api/playlists/${p.id}/leave`); toast('You left the playlist'); window.dispatchEvent(new CustomEvent('gs:library')); nav('/library'); } catch (e) { toastError(e); } } }) }] : []),
  ];
  return (
    <>
      <PageHeader kind={p.featured ? 'Songs pick' : p.is_smart ? 'Smart playlist' : p.collaborative ? 'Collaborative playlist' : mine && p.is_public ? 'Public playlist' : 'Playlist'} title={p.name} onPlay={tracks.length ? play : null} playing={playing}
        color={nowC}
        meta={<>{p.collaborative && (p.members || []).length > 0 && (
          <span className="av-stack" aria-label={`In this playlist: ${p.members.map((m) => m.name).join(', ')}`}>
            {p.members.slice(0, 5).map((m) => <Avatar key={m.id} user={{ display_name: m.name, avatar_id: m.avatar_id }} size={24} />)}
          </span>)}{p.owner_name && !mine ? `By ${p.owner_name} · ` : ''}{p.collaborative && p.member_count ? `${plural(p.member_count + 1, 'person', 'people')} · ` : ''}{plural(tracks.length, 'song')}{p.duration_ms ? ` · ${durLong(p.duration_ms)}` : ''}</>}
        cover={p.cover_id ? <Cover id={p.cover_id} size={300} icon="playlist" label={p.name} /> : <Mosaic size={160} ids={tracks.map((t) => t.cover_id)} label={p.name} />}>
        {p.description ? <p className="pl-desc">{p.description}</p> : null}
      </PageHeader>
      <div className="page">
        <ListActions onPlay={play} playing={playing} onShuffle={tracks.length > 1 ? () => (tools.plain ? shuffleTracks(tracks, { type: 'playlist', id: p.id, title: p.name }) : shuffleTracks(sorted)) : null}
          canPlay={tracks.length > 0} tools={tools} defaultSortLabel="Custom order" menu={menu}
          download={<>
            {canSave && <button className={`icon-btn save-btn ${saved ? 'on' : ''}`} onClick={toggleSave} aria-pressed={saved} data-testid="save-playlist"
              aria-label={saved ? 'Remove from Your Library' : 'Add to Your Library'} title={saved ? 'Remove from Your Library' : 'Add to Your Library'}><Icon name={saved ? 'added' : 'add-circle'} size={28} /></button>}
            {tracks.length > 0 ? <DownloadButton dlKey={`playlist:${p.id}`} label={p.name} tracks={tracks} zip={`/api/playlists/${p.id}/download.zip`} compact /> : null}
          </>} />
        <ListFind tools={tools} hint="Find in playlist" />
        {tracks.length === 0 ? <Empty icon="playlist" title="This playlist is empty">{p.is_smart ? 'No tracks match the rules yet.' : 'Use "Add to playlist" from any song menu.'}</Empty> : tools.selecting ? (
          <SelectList tracks={sorted} onDone={tools.endSelect} actions={pickActions(canSongs ? [{ label: 'Remove', icon: 'minus', danger: true, onClick: (ts) => askFirst({ title: `Remove ${plural(ts.length, 'song')}?`, confirmLabel: 'Remove', message: `${plural(ts.length, 'song')} will be taken out of "${p.name}".`, onConfirm: async () => {
            try {
              let queued = false;
              for (const t of ts) if (t.entry_id != null) queued = !!(await sendOrQueue('DELETE', `/api/playlists/${p.id}/tracks/${t.entry_id}`))?.queued || queued;
              if (queued) { const gone = new Set(ts.map((t) => t.entry_id)); setOrder(tracks.filter((t) => !gone.has(t.entry_id))); } else { toast(`Removed ${plural(ts.length, 'song')}`); reload(); }
            } catch (e) { toastError(e); reload(); }
          } }) }] : [])} />
        ) : (
          <>
            {tools.q && !sorted.length && <p className="muted">No songs here match "{tools.find}".</p>}
            {tools.plain ? (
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

function PagedList({ path, params, kind, title, color, cover, context, emptyTitle, emptyText, dlKey, zip, defaultSortLabel = 'Recently added' }) {
  const p = usePagedTracks(path, params);
  const tools = useListTools();
  // Sorting, finding and picking work on the whole list, so it loads in full the first time one is used.
  const [all, setAll] = useState(null);
  const needAll = !tools.plain || tools.selecting;
  useEffect(() => { setAll(null); }, [path, p.total]);
  useEffect(() => {
    if (!needAll || all) return undefined;
    let live = true;
    fetchAll(path).then((ts) => { if (live) setAll(ts); }).catch((e) => toastError(e));
    return () => { live = false; };
  }, [needAll, all, path]);
  useEffect(() => {
    if (context.type !== 'likes') return undefined;
    window.addEventListener('gs:likes', p.reload);
    return () => window.removeEventListener('gs:likes', p.reload);
  }, [context.type, p.reload]);
  const playing = useIsPlayingContext(context.type, context.id);
  useDocTitle(title);
  const onPlayIndex = (i) => playContext(context.type, context.id, i, title, p.all());
  const play = () => (needAll && all ? shown.length && playTracks(shown, 0) : playContext(context.type, context.id, 0, title, p.all()));
  const shown = all ? applyTools(all, tools) : [];
  return (
    <>
      <PageHeader kind={kind} title={title} color={color} cover={cover} meta={p.total != null ? plural(p.total, 'song') : null} onPlay={p.total > 0 ? play : null} playing={playing} />
      <div className="page">
        <ListActions onPlay={play} playing={playing} onShuffle={p.total > 1 ? () => (needAll && all ? shuffleTracks(shown) : shuffleContext(context.type, context.id, title, p.all())) : null}
          canPlay={p.total > 0} tools={tools} defaultSortLabel={defaultSortLabel}
          download={p.total > 0 ? <DownloadButton dlKey={dlKey} label={title} tracks={Array.from({ length: p.total }, (_, i) => p.getTrack(i) || { id: `not-loaded-${i}` })} loadAll={() => fetchAll(path)} zip={zip} compact /> : null} />
        <ListFind tools={tools} hint={`Find in ${title}`} />
        {p.error ? <ErrorState error={p.error} onRetry={p.reload} /> : needAll ? (
          !all ? <SkeletonRows /> : tools.selecting ? (
            <SelectList tracks={shown} onDone={tools.endSelect} actions={pickActions(context.type === 'likes' ? [{ label: 'Unlike', icon: 'heart', danger: true, onClick: (ts) => askFirst({ title: `Unlike ${plural(ts.length, 'song')}?`, confirmLabel: 'Unlike', message: `${plural(ts.length, 'song')} will be removed from Liked Songs.`, onConfirm: async () => {
              try { for (const t of ts) await del(`/api/tracks/${t.id}/like`); toast(`Removed ${plural(ts.length, 'song')} from Liked Songs`); window.dispatchEvent(new CustomEvent('gs:likes')); setAll(null); } catch (e) { toastError(e); } } }) }] : [])} />
          ) : (
            <>
              {tools.q && !shown.length && <p className="muted">No songs here match "{tools.find}".</p>}
              <TrackTable tracks={shown} columns={['num', 'title', 'album', 'duration']} showCover onPlayIndex={(i) => playTracks(shown, i)} />
            </>
          )
        ) : (
          <TrackTable total={p.total ?? 0} getTrack={p.getTrack} onRange={p.onRange} columns={['num', 'title', 'album', 'duration']} showCover onPlayIndex={onPlayIndex}
            emptyMessage={p.total === 0 ? <Empty icon="heart" title={emptyTitle}>{emptyText}</Empty> : null} />
        )}
      </div>
    </>
  );
}

/** Liked Songs' cover: its songs' covers as a grid, with a heart so it still reads as Liked Songs. */
function LikedCover() {
  const r = useApi('/api/likes?limit=12');
  const ids = [...new Set((r.data?.items || []).map((t) => t.cover_id).filter(Boolean))].slice(0, 4);
  return (
    <div className="liked-cover">
      {ids.length ? <Mosaic size={160} ids={ids} label="Liked Songs" /> : <div className="cover icon-tile"><Icon name="heart-fill" size="45%" /></div>}
      {ids.length > 0 && <span className="liked-badge" aria-hidden="true"><Icon name="heart-fill" size={18} /></span>}
    </div>
  );
}

export function Liked() {
  // playlist pages take the colour of the song playing (or the last one played), as in the app
  const first = useApi('/api/likes?limit=12');
  const nowC = useNowColor(null);
  return <PagedList path="/api/likes" params={{}} kind="Playlist" title="Liked Songs" color={nowC || first.data?.items?.[0]?.color || '#3a3a40'} context={{ type: 'likes', id: 'liked' }} dlKey="likes" zip="/api/likes/download.zip"
    cover={<LikedCover />}
    emptyTitle="Songs you like will appear here" emptyText="Save songs by tapping the heart." />;
}

export function Genre() {
  const { name } = useParams();
  const g = name || '';
  const color = useMemo(() => hashColor(g), [g]);
  return <PagedList key={g} path={`/api/genres/${encodeURIComponent(g)}`} params={{}} kind="Genre" title={g} color={color} context={{ type: 'genre', id: g }} dlKey={`genre:${g}`} defaultSortLabel="A to Z"
    cover={<Cover label={g} size={300} />}
    emptyTitle="No songs in this genre" emptyText="Nothing has been published under this genre yet." />;
}
