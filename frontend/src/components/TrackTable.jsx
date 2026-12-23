import React, { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import Cover from './Cover';
import Icon, { Equalizer } from './Icon';
import { dur, dateOnly } from '../lib/fmt';
import { playTracks, playerStore, togglePlay } from '../player/sync';
import { useStore } from '../lib/store';
import { settingsStore, netStore } from '../lib/stores';
import { useLiked, toggleLike } from '../lib/likes';
import { openMenu, trackMenuItems } from './ContextMenu';
import { useMedia } from '../lib/hooks';
import { useDownloads } from '../lib/offline';

/**
 * Virtualised track table.
 *  array mode : <TrackTable tracks={[T]} context={{type,id,title}} columns={[...]} />
 *  paged mode : <TrackTable total={n} getTrack={(i)=>T|undefined} onRange={(start,end)=>void} />
 * columns: num title artist album year plays added duration   (+ like/more always)
 * num is the place in the list (1, 2, 3…); albumNumbers shows the album's own track numbers instead (album pages).
 * sorting: sort={{key,order}} onSort={(key)=>...}
 * reorder: reorderable onReorder={(from,to)=>...}   entries: entryIds={(i)=>id} playlistId
 */
const COLS = {
  num: ['#', '48px', null], title: ['Title', 'minmax(0,4fr)', 'title'], artist: ['Artist', 'minmax(0,2fr)', 'artist'],
  album: ['Album', 'minmax(0,2fr)', 'album'], year: ['Year', '64px', 'year'], plays: ['Plays', '72px', 'plays'],
  added: ['Added', '110px', 'added'], duration: ['Time', '64px', 'duration'],
};
const SM_HIDE = new Set(['artist', 'album', 'year', 'plays', 'added']);

function Row({ track, i, top, h, cols, cur, playing, onPlay, ctx, reorder, selected, onSelect, focused, ariaIndex, rowProps, saved, narrow, dim }) {
  const liked = useLiked(track);
  const artists = (track.artists && track.artists.length ? track.artists : track.artist ? [track.artist] : []).filter((a) => a && a.id != null && a.name);
  const showArtistSub = !cols.includes('artist');
  const menu = (e) => openMenu(e, trackMenuItems(track, ctx.menuCtx ? ctx.menuCtx(i, track) : {}), { title: track.title });
  const cell = (c) => {
    switch (c) {
      case 'num': return (
        <div className="tt-c tt-num" role="gridcell" key={c}>
          <span className="n">{cur ? <Equalizer playing={playing} /> : ((ctx.albumNumbers && track.track_no) || i + 1)}</span>
          <button className="pl icon-btn" style={{ width: 28, height: 28 }} aria-label={`${cur && playing ? 'Pause' : 'Play'} ${track.title}`} onClick={(e) => { e.stopPropagation(); onPlay(i); }}><Icon name={cur && playing ? 'pause' : 'play'} size={16} /></button>
        </div>);
      case 'title': return (
        <div className="tt-c tt-main" role="gridcell" key={c}>
          {ctx.showCover && <Cover id={track.cover_id} color={track.color} size={96} />}
          <div className="ell" style={{ minWidth: 0 }}>
            <div className="tt-title ell">{!showArtistSub && saved && <span className="saved" title="Downloaded: plays offline"><Icon name="download" size={12} /><span className="sr-only">Downloaded. </span></span>}{track.explicit && <span className="explicit" title="Explicit">E</span>}{track.title}{track.status && track.status !== 'published' && <span className="tag-draft" title="Only admins can see this song until it is published">{track.status === 'draft' || track.status === 'unpublished' ? 'Not published' : track.status}</span>}</div>
            {showArtistSub && <div className="tt-sub ell">{saved && <span className="saved" title="Downloaded: plays offline"><Icon name="download" size={12} /><span className="sr-only">Downloaded. </span></span>}{artists.map((a, k) => <React.Fragment key={a.id}>{k > 0 && ', '}<Link to={`/artist/${a.id}`}>{a.name}</Link></React.Fragment>)}</div>}
          </div>
        </div>);
      case 'artist': return <div className="tt-c tt-sub ell tt-hide-sm" role="gridcell" key={c}>{artists.map((a, k) => <React.Fragment key={a.id}>{k > 0 && ', '}<Link to={`/artist/${a.id}`}>{a.name}</Link></React.Fragment>)}</div>;
      case 'album': return <div className="tt-c tt-sub ell tt-hide-sm" role="gridcell" key={c}>{track.album ? <Link to={`/album/${track.album.id}`}>{track.album.title}</Link> : ''}</div>;
      case 'year': return <div className="tt-c tt-sub tt-hide-sm" role="gridcell" key={c}>{track.year || ''}</div>;
      case 'plays': return <div className="tt-c tt-sub tt-hide-sm" role="gridcell" key={c}>{track.play_count ?? ''}</div>;
      case 'added': return <div className="tt-c tt-sub tt-hide-sm" role="gridcell" key={c}>{dateOnly(track.added_at || track.created_at)}</div>;
      case 'duration': return <div className="tt-c tt-dur" role="gridcell" key={c}>{dur(track.duration_ms)}</div>;
      default: return null;
    }
  };
  const grid = gridTemplate(cols, narrow);
  const props = { ...rowProps };
  return (
    <div
      className={`tt-row ${cur ? 'cur' : ''} ${selected ? 'sel' : ''} ${dim && !saved ? 'unsaved' : ''}`}
      role="row" aria-rowindex={ariaIndex} aria-selected={selected}
      style={{ top, height: h, gridTemplateColumns: grid }}
      tabIndex={focused ? 0 : -1} data-testid="track-row" data-track-id={track.id}
      onClick={(e) => { if (e.target.closest('button, a')) return; onSelect(i); if (window.matchMedia && window.matchMedia('(hover: none)').matches) onPlay(i); }} onDoubleClick={(e) => { if (!e.target.closest('button, a') && !window.matchMedia('(hover: none)').matches) onPlay(i); }} onContextMenu={menu}
      onKeyDown={(e) => { if (e.key === 'Enter' && e.target === e.currentTarget) onPlay(i); if (e.key === 'ContextMenu' || (e.shiftKey && e.key === 'F10')) menu(e); }}
      draggable={reorder || undefined}
      {...props}
      onDragStart={(e) => { e.dataTransfer.setData('application/x-gs-track', String(track.id)); e.dataTransfer.setData('text/plain', track.title); e.dataTransfer.effectAllowed = 'copyMove'; props.onDragStart && props.onDragStart(e); }}
    >
      {cols.map(cell)}
      <div className="tt-c" role="gridcell" style={{ display: 'flex', gap: 2, justifyContent: 'flex-end' }}>
        {/* One tap to like, right beside the song's menu, on phones too. */}
        <button className={`icon-btn tt-act ${liked ? 'on' : ''}`} aria-label={liked ? `Unlike ${track.title}` : `Like ${track.title}`} aria-pressed={liked} data-testid="row-like" onClick={(e) => { e.stopPropagation(); toggleLike(track); }}><Icon name={liked ? 'heart-fill' : 'heart'} size={18} /></button>
        <button className="icon-btn tt-act" aria-label={`More options for ${track.title}`} aria-haspopup="menu" onClick={menu}><Icon name="more" size={18} /></button>
      </div>
    </div>
  );
}

/** Sorts songs on the page; "default" keeps the list's own order (a playlist's custom order, say). */
export function sortTracks(list, key) {
  const by = (f) => list.slice().sort((a, b) => { const x = f(a), y = f(b); return typeof x === 'number' ? x - y : String(x).localeCompare(String(y), undefined, { sensitivity: 'base' }); });
  const artist = (t) => (t.artists && t.artists.length ? t.artists : t.artist ? [t.artist] : []).map((a) => a.name).join(', ') || '\uffff';
  switch (key) {
    case 'reverse': return list.slice().reverse();
    case 'title': return by((t) => t.title || '');
    case 'artist': return by(artist);
    case 'album': return by((t) => (t.album && t.album.title) || '\uffff');
    case 'duration': return by((t) => t.duration_ms || 0);
    default: return list;
  }
}

/** The "Sort by" choice above a list of songs. */
export function SortSelect({ value, onChange, defaultLabel = 'Custom order' }) {
  return (
    <label className="sort-select">
      <Icon name="sort" size={16} />
      <span className="sr-only">Sort songs by</span>
      <select className="select" value={value} onChange={(e) => onChange(e.target.value)} data-testid="sort-select">
        <option value="default">{defaultLabel}</option>
        <option value="reverse">{defaultLabel}, reversed</option>
        <option value="title">Title</option>
        <option value="artist">Artist</option>
        <option value="album">Album</option>
        <option value="duration">Length</option>
      </select>
    </label>
  );
}

export function gridTemplate(cols, narrow) {
  return `${cols.map((c) => narrow && c === 'num' ? '44px' : narrow && c === 'duration' ? '44px' : COLS[c][1]).join(' ')} ${narrow ? '80px' : '84px'}`;
}

export default function TrackTable({
  tracks, total, getTrack, onRange, columns = ['num', 'title', 'album', 'duration'], context = null, showCover = false, albumNumbers = false,
  sort, onSort, reorderable = false, onReorder, menuCtx, onPlayIndex, emptyMessage = null, stickyTop = 0,
}) {
  // With no connection, songs that aren't downloaded can't play: they are grayed out until the connection is back.
  const offline = useStore(netStore, (s) => !s.online);
  const wrap = useRef(null);
  const [range, setRange] = useState({ start: 0, end: 30 });
  const [focusIdx, setFocusIdx] = useState(0);
  const [sel, setSel] = useState(-1);
  const [drop, setDrop] = useState(null);
  const dragFrom = useRef(null);
  const density = useStore(settingsStore, (s) => s.density);
  const { isDownloaded } = useDownloads();
  const cur = useStore(playerStore, (s) => s.state?.track?.id);
  const playing = useStore(playerStore, (s) => !!s.state?.is_playing);
  const count = tracks ? tracks.length : total || 0;
  const get = tracks ? (i) => tracks[i] : getTrack;
  const [rowH, setRowH] = useState(56);
  const narrow = useMedia('(max-width: 759px)');
  const small = useMedia('(max-width: 380px)');
  // Phones show what the app shows: the cover (or the track number on an album), title and artists, the heart and ⋮.
  // Tapping a row plays it, so there's no play button on each row.
  const cols = useMemo(() => narrow ? columns.filter((c) => !SM_HIDE.has(c) && c !== 'duration' && !(c === 'num' && showCover)) : columns, [columns.join(','), narrow, small, showCover]); // eslint-disable-line

  useLayoutEffect(() => {
    const v = parseInt(getComputedStyle(document.documentElement).getPropertyValue('--row-h'), 10);
    setRowH(v || 56);
  }, [density, narrow]);

  const scroller = useRef(null);
  const update = useCallback(() => {
    const sc = scroller.current, w = wrap.current;
    if (!sc || !w) return;
    const off = w.getBoundingClientRect().top - sc.getBoundingClientRect().top + sc.scrollTop; // table top within scroller
    const top = sc.scrollTop - off, vh = sc.clientHeight;
    const start = Math.min(count, Math.max(0, Math.floor((top - 40) / rowH) - 6));
    const end = Math.max(start, Math.min(count, Math.ceil((top + vh) / rowH) + 6));
    setRange((r) => (r.start === start && r.end === end ? r : { start, end }));
  }, [count, rowH]);

  useEffect(() => {
    scroller.current = wrap.current && (wrap.current.closest('.main-scroll') || document.scrollingElement);
    const sc = scroller.current;
    if (!sc) return undefined;
    update();
    let raf = 0;
    const on = () => { cancelAnimationFrame(raf); raf = requestAnimationFrame(update); };
    sc.addEventListener('scroll', on, { passive: true });
    window.addEventListener('resize', on);
    const observer = new ResizeObserver(on);
    observer.observe(sc);
    if (wrap.current) observer.observe(wrap.current);
    return () => { observer.disconnect(); sc.removeEventListener('scroll', on); window.removeEventListener('resize', on); cancelAnimationFrame(raf); };
  }, [update]);
  useEffect(() => { update(); }, [count, rowH, update]);
  useEffect(() => { onRange && count && onRange(range.start, Math.min(count, range.end)); }, [range.start, range.end, count, onRange]); // eslint-disable-line

  const onPlay = (i) => {
    const t = get(i);
    if (!t) return;
    if (cur === t.id) return togglePlay();
    if (onPlayIndex) return onPlayIndex(i);
    if (tracks) playTracks(tracks, i, context);
    else playTracks([t], 0, null);
  };

  const focusRow = (i) => {
    i = Math.max(0, Math.min(count - 1, i));
    setFocusIdx(i);
    const sc = scroller.current, w = wrap.current;
    if (sc && w) {
      const off = w.getBoundingClientRect().top - sc.getBoundingClientRect().top + sc.scrollTop + 40;
      const y = off + i * rowH;
      const head = (parseInt(getComputedStyle(document.documentElement).getPropertyValue('--sticky-top'), 10) || 0) + 40;
      if (y < sc.scrollTop + head) sc.scrollTop = y - head - 20; else if (y + rowH > sc.scrollTop + sc.clientHeight) sc.scrollTop = y + rowH - sc.clientHeight + 10;
    }
    requestAnimationFrame(() => { const el = wrap.current?.querySelector(`[aria-rowindex="${i + 2}"]`); el && el.focus(); });
  };
  const onKey = (e) => {
    if (e.target.closest('button, a') && e.key !== 'ArrowDown' && e.key !== 'ArrowUp') return;
    if (e.key === 'ArrowDown') { e.preventDefault(); focusRow(focusIdx + 1); }
    else if (e.key === 'ArrowUp') { e.preventDefault(); focusRow(focusIdx - 1); }
    else if (e.key === 'Home') { e.preventDefault(); focusRow(0); }
    else if (e.key === 'End') { e.preventDefault(); focusRow(count - 1); }
  };

  const rows = [];
  for (let i = range.start; i < Math.min(range.end, count); i++) {
    const t = get(i);
    if (!t) {
      rows.push(<div key={`sk${i}`} className="tt-row" role="row" style={{ top: i * rowH, height: rowH, gridTemplateColumns: gridTemplate(cols, narrow) }} aria-hidden="true"><div className="tt-c"><span className="skeleton" style={{ display: 'block', height: 14, width: '60%', borderRadius: 4 }} /></div></div>);
      continue;
    }
    const rowProps = reorderable ? {
      onDragStart: () => { dragFrom.current = i; },
      onDragOver: (e) => { if (dragFrom.current == null) return; e.preventDefault(); const r = e.currentTarget.getBoundingClientRect(); setDrop(e.clientY < r.top + r.height / 2 ? i : i + 1); },
      onDrop: (e) => { e.preventDefault(); const from = dragFrom.current; let to = drop ?? i; dragFrom.current = null; setDrop(null); if (from == null) return; if (to > from) to -= 1; if (to !== from) onReorder && onReorder(from, to); },
      onDragEnd: () => { dragFrom.current = null; setDrop(null); },
    } : {};
    rows.push(
      <Row key={t.id + ':' + i} track={t} i={i} top={i * rowH} h={rowH} cols={cols} cur={cur === t.id} playing={playing}
        onPlay={onPlay} ctx={{ showCover, menuCtx, albumNumbers }} reorder={reorderable} selected={sel === i} onSelect={(x) => { setSel(x); setFocusIdx(x); }}
        focused={focusIdx === i} ariaIndex={i + 2} rowProps={rowProps} saved={isDownloaded(t.id)} narrow={narrow} dim={offline} />,
    );
  }
  return (
    <div className="tt" ref={wrap} role="grid" aria-label="Tracks" aria-rowcount={count + 1} onKeyDown={onKey} data-testid="track-table">
      <div className="tt-head" role="row" aria-rowindex={1} style={{ gridTemplateColumns: gridTemplate(cols, narrow) }}>
        {cols.map((c) => {
          const [label, , key] = COLS[c];
          const sortable = onSort && key;
          const active = sort && sort.key === key;
          return (
            <div role="columnheader" key={c} className={`tt-c ${SM_HIDE.has(c) ? 'tt-hide-sm' : ''}`} aria-sort={active ? (sort.order === 'desc' ? 'descending' : 'ascending') : undefined} style={c === 'duration' ? { textAlign: 'right' } : c === 'num' ? { textAlign: 'center' } : undefined}>
              {sortable ? <button onClick={() => onSort(key)}>{label}{active && <Icon name={sort.order === 'desc' ? 'chevdown' : 'chevup'} size={12} />}</button> : (c === 'duration' ? <Icon name="clock" size={14} title="Duration" /> : label)}
            </div>
          );
        })}
        <div role="columnheader"><span className="sr-only">Actions</span></div>
      </div>
      <div style={{ height: count * rowH, position: 'relative' }} role="rowgroup">
        {rows}
        {drop != null && <div style={{ position: 'absolute', left: 0, right: 0, top: drop * rowH - 1, height: 2, background: 'var(--accent)', pointerEvents: 'none', zIndex: 2 }} />}
      </div>
      {count === 0 && emptyMessage}
    </div>
  );
}
