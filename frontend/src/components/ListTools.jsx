import React, { useEffect, useRef, useState } from 'react';
import Icon from './Icon';
import { openMenu, artistNames } from './ContextMenu';
import { sortTracks } from './TrackTable';
import { togglePlay, playerStore, shuffleMode, cycleShuffle } from '../player/sync';
import { useStore } from '../lib/store';
import { go } from '../lib/nav';

/** Find, sort and select for a page of songs, the same on every playlist, album and Liked Songs page. */
export function useListTools(defaultSort = 'default') {
  const [sort, setSort] = useState(defaultSort);
  const [find, setFind] = useState('');
  const [finding, setFinding] = useState(false);
  const [selecting, setSelecting] = useState(false);
  const q = find.trim().toLowerCase();
  return {
    sort, setSort, find, setFind, finding, selecting, q, defaultSort,
    plain: sort === defaultSort && !q,
    toggleFind: () => { setSelecting(false); setFinding((v) => { if (v) setFind(''); return !v; }); },
    toggleSelect: () => { setFinding(false); setFind(''); setSelecting((v) => !v); },
    endSelect: () => setSelecting(false),
  };
}

/** The songs that match the find text, in the chosen order. */
export function applyTools(tracks, tools) {
  const found = tools.q ? tracks.filter((t) => [t.title, artistNames(t), t.album && t.album.title].some((x) => x && x.toLowerCase().includes(tools.q))) : tracks;
  return tools.sort === 'default' ? found : sortTracks(found, tools.sort);
}

export const defaultSortOptions = (label) => [
  ['default', label], ['reverse', `${label}, reversed`], ['title', 'Title'], ['artist', 'Artist'], ['album', 'Album'], ['duration', 'Length'],
];

/**
 * The actions on every song-list page, like the app: download and ⋮ on the left, the shuffle switch and the round
 * Play button on the right; under them, named Sort, Find and Select buttons. Play starts at a random song while shuffle is on.
 *  download: the page's DownloadButton (or null)   menu: items for the ⋮ menu   sortOptions: [[key, label]]
 */
export function ListActions({ onPlay, playing, onShuffle, download, tools, sortOptions, defaultSortLabel = 'Custom order', menu = [], canPlay = true, shuffleId = 'shuffle-all' }) {
  const opts = sortOptions || defaultSortOptions(defaultSortLabel);
  const sortMenu = (e) => openMenu(e, opts.map(([k, label]) => ({ label, icon: k === tools.sort ? 'check' : undefined, onClick: () => tools.setSort(k) })), { anchor: true, title: 'Sort by' });
  const shuf = useStore(playerStore, (x) => shuffleMode(x.state) !== 'off');
  const play = playing ? togglePlay : (shuf && onShuffle ? onShuffle : onPlay);
  const sortLabel = (opts.find((o) => o[0] === tools?.sort) || opts[0])[1];
  const sorted = tools && !tools.plain && !tools.q && tools.sort !== 'default';
  return (
    <>
      <div className="list-acts" role="toolbar" aria-label="Actions for this list">
        {download}
        {menu.length > 0 && <button className="icon-btn" aria-label="More options" aria-haspopup="menu" data-testid="playlist-menu" onClick={(e) => openMenu(e, menu, { anchor: true })}><Icon name="more" /></button>}
        <span className="la-gap" />
        {canPlay && onShuffle && (
          <button className={`shuf-switch ${shuf ? 'on' : ''}`} onClick={cycleShuffle} aria-pressed={shuf} aria-label="Shuffle" title={shuf ? 'Shuffle on' : 'Shuffle off'} data-testid={shuffleId}>
            <Icon name="shuffle" size={22} />
          </button>
        )}
        {canPlay && (
          <button className="list-play" onClick={play} aria-label={playing ? 'Pause' : shuf && onShuffle ? 'Play in shuffle' : 'Play'} data-testid="play-all">
            <Icon name={playing ? 'pause' : 'play'} size={26} />
          </button>
        )}
      </div>
      {tools && canPlay && (
        // named buttons under the actions, like the app: Sort shows the order once another is picked
        <div className="list-pills" role="toolbar" aria-label="List tools">
          <button className={`tool-pill ${sorted ? 'on' : ''}`} onClick={sortMenu} aria-haspopup="menu" data-testid="list-sort"
            aria-label={`Sort: ${sortLabel}`}><Icon name="sort" size={16} /><span>{sorted ? sortLabel : 'Sort'}</span></button>
          <button className={`tool-pill ${tools.finding ? 'on' : ''}`} onClick={tools.toggleFind} aria-pressed={tools.finding} aria-label="Find in this list" data-testid="list-find-btn"><Icon name="search" size={16} /><span>Find</span></button>
          <button className={`tool-pill ${tools.selecting ? 'on' : ''}`} onClick={tools.toggleSelect} aria-pressed={tools.selecting} aria-label="Select songs" data-testid="playlist-select"><Icon name="check" size={16} /><span>Select</span></button>
        </div>
      )}
    </>
  );
}

/** The find box, shown under the actions while finding. */
export function ListFind({ tools, hint = 'Find in this list' }) {
  const ref = useRef(null);
  useEffect(() => { if (tools.finding) ref.current?.focus(); }, [tools.finding]);
  if (!tools.finding) return null;
  return (
    <div className="list-tools">
      <label className="find"><Icon name="search" size={16} /><span className="sr-only">{hint}</span>
        <input ref={ref} value={tools.find} onChange={(e) => tools.setFind(e.target.value)} placeholder={hint} data-testid="playlist-find" type="search"
          onKeyDown={(e) => { if (e.key === 'Escape') tools.toggleFind(); }} /></label>
    </div>
  );
}

/** A slim bar that takes the page's title once the header scrolls out of sight: with a play button on wide screens,
 *  and on phones the app's "← Title" bar (back arrow and title on the cover's colour). */
export function StickyTitle({ title, onPlay, playing, watch }) {
  const [shown, setShown] = useState(false);
  useEffect(() => {
    const el = watch?.current;
    if (!el || typeof IntersectionObserver === 'undefined') return undefined;
    const io = new IntersectionObserver(([e]) => setShown(!e.isIntersecting), { rootMargin: '-120px 0px 0px 0px' });
    io.observe(el);
    return () => io.disconnect();
  }, [watch]);
  return (
    <div className={`coll-bar ${shown ? 'on' : ''}`} aria-hidden={!shown} data-testid="coll-bar">
      <button className="icon-btn coll-back" tabIndex={shown ? 0 : -1} aria-label="Go back" onClick={() => (window.history.state?.idx > 0 ? window.history.back() : go('/'))} data-testid="coll-back"><Icon name="back" /></button>
      {onPlay && <button className="list-play small" tabIndex={shown ? 0 : -1} onClick={playing ? togglePlay : onPlay} aria-label={playing ? 'Pause' : 'Play'}><Icon name={playing ? 'pause' : 'play'} size={18} /></button>}
      <span className="ell">{title}</span>
    </div>
  );
}
