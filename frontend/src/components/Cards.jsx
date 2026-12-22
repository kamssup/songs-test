import React, { useEffect, useRef } from 'react';
import { Link } from 'react-router-dom';
import Cover from './Cover';
import Icon, { Equalizer } from './Icon';
import { setHeaderColor } from '../lib/stores';
import { useStore } from '../lib/store';
import { playContext, playTracks, playerStore, togglePlay } from '../player/sync';
import { openMenu, trackMenuItems } from './ContextMenu';
import { go } from '../lib/nav';
import { dur } from '../lib/fmt';
import { useLiked, toggleLike } from '../lib/likes';
import { StickyTitle } from './ListTools';

const nm = (x) => (x == null ? '' : typeof x === 'string' ? x : x.name || x.title || '');

/** Four different covers from the list (one cover when it has fewer than four different ones). */
export function Mosaic({ ids = [], color, label, size = 96 }) {
  const u = [...new Set(ids.filter(Boolean))].slice(0, 4);
  if (u.length < 4) return <Cover id={u[0]} color={color} icon="playlist" label={label} size={size * 2} />;
  return <div className="cover"><div className="mosaic">{u.map((id) => <Cover key={id} id={id} size={size} />)}</div></div>;
}

export function itemInfo(kind, it) {
  switch (kind) {
    case 'albums': return { to: `/album/${it.id}`, title: it.title, sub: [nm(it.album_artist) || nm(it.artist), it.year].filter(Boolean).join(' · '), cover: it.cover_id, color: it.color, play: () => playContext('album', it.id, 0, it.title) };
    case 'artists': return { to: `/artist/${it.id}`, title: it.name, sub: it.track_count != null ? `${it.track_count} ${it.track_count === 1 ? 'song' : 'songs'}` : 'Artist', cover: it.image_id ?? it.cover_id, color: it.color, round: true, play: () => playContext('artist', it.id, 0, it.name) };
    case 'playlists': if (it.type === 'downloads') return { to: '/downloads', title: it.name || 'Downloaded', sub: it.track_count != null ? `${it.track_count} ${it.track_count === 1 ? 'song' : 'songs'} on this device` : 'On this device', icon: 'download' };
      if (it.type === 'library') return { to: '/songs', title: it.name || 'All songs', sub: it.track_count != null ? `${it.track_count} ${it.track_count === 1 ? 'song' : 'songs'}` : 'Every song on Songs', covers: it.cover_ids, cover: it.cover_ids?.[0], icon: (it.cover_ids || []).length ? undefined : 'radio', play: () => playContext('library', 'all', 0, 'All songs') };
      if (it.type === 'likes' || it.id === 'liked') return { to: '/liked', title: it.name || 'Liked Songs', sub: it.track_count != null ? `${it.track_count} songs` : 'Playlist', cover: it.cover_id, icon: 'heart-fill', play: () => playContext('likes', 'liked', 0, 'Liked Songs') };
      return { to: `/playlist/${it.id}`, title: it.name || it.title, sub: it.collaborative ? `Collaborative · ${it.mine === false && it.owner_name ? it.owner_name : 'you'}` : it.mine === false && it.owner_name ? `Playlist · ${it.owner_name}` : it.description || (it.track_count != null ? `${it.track_count} songs` : 'Playlist'), cover: it.cover_id, covers: it.cover_ids || it.covers, color: it.color, play: () => playContext('playlist', it.id, 0, it.name || it.title) };
    case 'mixes': return { to: `/playlist/${it.id}`, title: it.title || it.name, sub: it.subtitle || it.description || 'Made for you', cover: it.cover_id ?? it.cover_ids?.[0], covers: it.cover_ids || it.covers, color: it.color, play: () => playContext(it.type || 'playlist', it.id, 0, it.title || it.name) };
    case 'genres': return { to: `/genre/${encodeURIComponent(it.name)}`, title: it.name, sub: it.count != null ? `${it.count} songs` : '', cover: null, color: it.color };
    default: return { to: it.album ? `/album/${it.album.id}` : '#', title: it.title, sub: nm(it.artist), cover: it.cover_id, color: it.color, track: it, play: () => playTracks([it], 0) };
  }
}

/** A card in the Echo style: artwork on a paper card with a press-down shadow, a round play button on the art. */
export function MediaCard({ kind, item }) {
  const f = itemInfo(kind, item);
  const onMenu = f.track ? (e) => openMenu(e, trackMenuItems(f.track)) : undefined;
  return (
    <div className={`cardx ${f.round ? 'is-round' : ''}`} onContextMenu={onMenu} data-testid="media-card">
      <div className="cardx-art">
        {f.icon ? <div className="cover icon-tile"><Icon name={f.icon} size="42%" /></div>
          : f.covers && f.covers.length >= 4 ? <Mosaic ids={f.covers} /> : <Cover id={f.cover} color={f.color} round={f.round} icon={kind === 'playlists' ? 'playlist' : 'album'} label={f.title} />}
        {f.play && <button className="fab" aria-label={`Play ${f.title}`} onClick={(e) => { e.preventDefault(); f.play(); }}><Icon name="play" size={18} /></button>}
      </div>
      <Link to={f.to} className="t" onClick={(e) => { if (f.to === '#') { e.preventDefault(); go('/'); } }}>
        <span className="ell2">{f.title}</span>
        <span className="sr-only"> ({kind.replace(/s$/, '')})</span>
      </Link>
      <div className="s ell">{f.sub}</div>
    </div>
  );
}

/** The same item as a list row (Library's list view): cover, name and one line under it. */
export function MediaRow({ kind, item }) {
  const f = itemInfo(kind, item);
  return (
    <li className="media-row" data-testid="media-row">
      <Link to={f.to} className="media-row-link">
        <span className={`media-row-art ${f.round ? 'is-round' : ''}`}>
          {f.icon ? <span className="cover icon-tile"><Icon name={f.icon} size="46%" /></span>
            : f.covers && f.covers.length >= 4 ? <Mosaic ids={f.covers} /> : <Cover id={f.cover} color={f.color} size={96} round={f.round} icon={kind === 'playlists' ? 'playlist' : 'album'} label={f.title} />}
        </span>
        <span className="media-row-text"><span className="ell">{f.title}</span><span className="muted ell">{f.sub}</span></span>
      </Link>
    </li>
  );
}

/** A song as an Echo "episode" row: round play button, title, artist and length. */
export function SongRow({ track, list, index }) {
  const cur = useStore(playerStore, (s) => s.state?.track?.id === track.id);
  const playing = useStore(playerStore, (s) => !!s.state?.is_playing);
  const liked = useLiked(track);
  const artists = (track.artists?.length ? track.artists : [track.artist]).filter((a) => a && a.id != null && a.name);
  return (
    <li className={`ep song ${cur ? 'on' : ''}`} onClick={(e) => { if (e.target.closest('button, a') || !window.matchMedia?.('(max-width: 759px)').matches) return; if (cur) togglePlay(); else playTracks(list, index); }} onContextMenu={(e) => openMenu(e, trackMenuItems(track), { title: track.title })} data-testid="song-row">
      <button className="pb" aria-label={cur && playing ? `Pause ${track.title}` : `Play ${track.title}`} onClick={() => (cur ? togglePlay() : playTracks(list, index))}>
        <Icon name={cur && playing ? 'pause' : 'play'} size={15} />
      </button>
      <Cover id={track.cover_id} color={track.color} size={96} label={track.album?.title || track.title} />
      <div className="ep-t">
        <b className="ell">{track.title}</b>
        <small className="ell">{artists.map((a, k) => <React.Fragment key={a.id}>{k > 0 && ', '}<Link to={`/artist/${a.id}`}>{a.name}</Link></React.Fragment>)}</small>
      </div>
      {cur && <Equalizer playing={playing} />}
      {liked && <Icon name="heart-fill" size={14} className="liked-dot" title="Liked" />}
      <span className="ep-dur">{dur(track.duration_ms)}</span>
      {/* phones: the app's heart button (the play button and length are hidden there; tapping the row plays) */}
      <button className={`icon-btn sm ep-like ${liked ? 'on' : ''}`} aria-label={liked ? `Unlike ${track.title}` : `Like ${track.title}`} aria-pressed={liked}
        onClick={(e) => { e.stopPropagation(); toggleLike(track); }}><Icon name={liked ? 'heart-fill' : 'heart'} size={20} /></button>
      <button className="icon-btn sm" aria-label={`More options for ${track.title}`} aria-haspopup="menu" onClick={(e) => openMenu(e, trackMenuItems(track), { anchor: true, alignRight: true, title: track.title })}><Icon name="more" size={18} /></button>
    </li>
  );
}

export function Shelf({ title, kind, items, to, scroll = false, id }) {
  if (!items || !items.length) return null;
  const hid = `sh-${id || title}`;
  if (kind === 'tracks') {
    return (
      <section className="shelf" aria-labelledby={hid} data-testid="shelf">
        <h2 className="h" id={hid}>{title} <small>{items.length} {items.length === 1 ? 'song' : 'songs'}</small></h2>
        <ol className="song-grid">{items.slice(0, 12).map((t, i) => <SongRow key={t.id} track={t} list={items} index={i} />)}</ol>
      </section>
    );
  }
  return (
    <section className="shelf" aria-labelledby={hid} data-testid="shelf">
      <h2 className="h" id={hid}>{to ? <Link to={to}>{title}</Link> : title}</h2>
      <div className={`cards ${scroll ? 'row-scroll' : ''}`}>
        {items.slice(0, scroll ? 30 : 60).map((it) => <MediaCard key={`${kind}-${it.id}`} kind={kind} item={it} />)}
      </div>
    </section>
  );
}

/**
 * Page header: the artwork, a small line saying what the page is, the title, details and the page's main actions,
 * on a soft wash of the item's colour that fades into the page (like the app).
 */
export function PageHeader({ kind, title, meta, cover, color, children, actions, onPlay, playing }) {
  useEffect(() => { setHeaderColor(color || null); return () => setHeaderColor(null); }, [color]);
  const ref = useRef(null);
  return (
    <>
    <StickyTitle title={title} onPlay={onPlay} playing={playing} watch={ref} />
    <header className="feat page-hdr" ref={ref} style={color ? { '--fc': color } : undefined}>
      <div className="feat-art">{cover}</div>
      <div className="ftext">
        <p className="kicker">{kind}</p>
        <h1 data-testid="page-title">{title}</h1>
        {meta && <div className="fmeta">{meta}</div>}
        {children}
        {actions && <div className="feat-acts">{actions}</div>}
      </div>
    </header>
    </>
  );
}

export function PlayButton({ onClick, label = 'Play', playing }) {
  return <button className="pill" onClick={playing ? togglePlay : onClick} aria-label={playing ? 'Pause' : label} data-testid="play-all"><Icon name={playing ? 'pause' : 'play'} size={18} /><span aria-hidden="true">{playing ? 'Pause' : 'Play'}</span></button>;
}
