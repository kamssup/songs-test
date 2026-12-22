import React, { useEffect } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { useStore } from '../lib/store';
import { settingsStore } from '../lib/stores';
import { mergeRecent, rememberSearch, forgetSearch, clearSearches } from '../lib/recent';
import { useApi, useDocTitle } from '../lib/hooks';
import { qs, coverUrl } from '../lib/api';
import { Async, SkeletonRows, Empty } from '../components/States';
import { Shelf, itemInfo } from '../components/Cards';
import TrackTable from '../components/TrackTable';
import Cover from '../components/Cover';
import Icon from '../components/Icon';
import { playTracks, playContext } from '../player/sync';
import { asList } from '../lib/paged';
import { askFirst } from '../components/ContextMenu';

function Top({ top }) {
  if (!top || !top.item) return null;
  const kind = top.type === 'artist' ? 'artists' : top.type === 'album' ? 'albums' : 'tracks';
  const f = itemInfo(kind, top.item);
  return (
    <section aria-label="Top result">
      <h2 className="h-sec" style={{ marginTop: 0 }}>Top result</h2>
      <div className="hero-card" data-testid="top-result">
        <Cover id={f.cover} color={f.color} round={f.round} size={300} />
        <div style={{ minWidth: 0, flex: 1 }}>
          <Link to={f.to} style={{ fontSize: 22, fontWeight: 800 }} className="ell">{f.title}</Link>
          <div className="muted ell">{top.type === 'track' ? `Song · ${f.sub}` : top.type === 'artist' ? 'Artist' : `Album · ${f.sub}`}</div>
        </div>
        {f.play && <button className="play-big" aria-label={`Play ${f.title}`} onClick={f.play}><Icon name="play" size={24} /></button>}
      </div>
    </section>
  );
}

function Browse() {
  const g = useApi('/api/genres');
  return (
    <>
      <h2 className="h-sec" style={{ marginTop: 0 }}>Browse all</h2>
      <Async state={g} skeleton={<SkeletonRows n={4} />} empty={(d) => (asList(d).length ? null : <Empty icon="search" title="Search your library">Find songs, artists, albums and playlists.</Empty>)}>
        {(d) => (
          <div className="genre-grid">
            {asList(d).map((x) => <Link key={x.name} className="genre-tile" style={{ background: x.color }} to={`/genre/${encodeURIComponent(x.name)}`}>{x.name}<span className="gt-ic" aria-hidden="true"><Icon name="album" size={30} /></span></Link>)}
          </div>
        )}
      </Async>
    </>
  );
}

function Recent() {
  const list = useStore(settingsStore, (s) => mergeRecent(s.recentSearches, ''));
  const nav = useNavigate();
  if (!list.length) return null;
  return (
    <section aria-label="Recent searches" data-testid="recent-searches">
      <div className="recent-h">
        <h2>Recent searches</h2>
        <button className="btn btn-ghost btn-sm" onClick={() => askFirst({ title: 'Clear recent searches?', confirmLabel: 'Clear', message: 'Every recent search on this list will be removed.', onConfirm: clearSearches })} data-testid="recent-clear">Clear</button>
      </div>
      <ul className="recent-list">
        {list.map((q) => (
          <li key={q}>
            <button className="recent-q" onClick={() => nav(`/search${qs({ q })}`)}><Icon name="clock" size={18} /><span className="ell">{q}</span></button>
            <button className="icon-btn" aria-label={`Remove ${q} from recent searches`} onClick={() => forgetSearch(q)}><Icon name="close" size={18} /></button>
          </li>
        ))}
      </ul>
    </section>
  );
}

export default function Search() {
  const [sp] = useSearchParams();
  const q = (sp.get('q') || '').trim();
  useDocTitle(q ? `Search: ${q}` : 'Search');
  const state = useApi(q ? `/api/search${qs({ q })}` : null);
  // A search counts as "recent" once its results have been on screen for a moment (not every letter typed).
  const loaded = !!(state && state.data);
  useEffect(() => {
    if (!q || !loaded) return undefined;
    const t = setTimeout(() => rememberSearch(q), 1500);
    return () => clearTimeout(t);
  }, [q, loaded]);
  return (
    <div className="page">
      {!q ? <><Recent /><Browse /></> : (
        <Async state={state} skeleton={<SkeletonRows />}>
          {(d) => {
            const songs = d.songs || [];
            const none = !d.top && !songs.length && !(d.artists || []).length && !(d.albums || []).length && !(d.playlists || []).length;
            if (none) return <Empty icon="search" title={`No results for "${q}"`}>Check the spelling or try a different search.</Empty>;
            return (
              <>
                <div className="search-cols">
                  <Top top={d.top} />
                  {songs.length > 0 && (
                    <section aria-label="Songs">
                      <h2 className="h-sec" style={{ marginTop: 0 }}>Songs</h2>
                      <TrackTable tracks={songs.slice(0, 5)} columns={['title', 'duration']} showCover onPlayIndex={(i) => playTracks(songs, i)} />
                    </section>
                  )}
                </div>
                {songs.length > 5 && (
                  <section aria-label="All songs"><h2 className="h-sec">All songs</h2>
                    <TrackTable tracks={songs} columns={['num', 'title', 'album', 'duration']} showCover onPlayIndex={(i) => playTracks(songs, i)} /></section>
                )}
                <Shelf id="s-artists" title="Artists" kind="artists" items={d.artists} />
                <Shelf id="s-albums" title="Albums" kind="albums" items={d.albums} />
                <Shelf id="s-playlists" title="Playlists" kind="playlists" items={d.playlists} />
              </>
            );
          }}
        </Async>
      )}
    </div>
  );
}
void coverUrl; void playContext;
