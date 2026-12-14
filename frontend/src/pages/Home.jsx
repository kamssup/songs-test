import React, { useState } from 'react';
import { Link } from 'react-router-dom';
import { useApi, useDocTitle } from '../lib/hooks';
import { Async, SkeletonShelf, Empty } from '../components/States';
import { Shelf } from '../components/Cards';
import Cover from '../components/Cover';
import Icon from '../components/Icon';
import { playContext, playTracks, cmd } from '../player/sync';
import { useStore } from '../lib/store';
import { authStore } from '../lib/stores';

const KINDS = [['all', 'All'], ['tracks', 'Songs'], ['albums', 'Albums'], ['mixes', 'Mixes'], ['playlists', 'Playlists'], ['artists', 'Artists']];
const artistOf = (x) => (x == null ? '' : typeof x === 'string' ? x : x.name || '');

/** The teal "on air" feature at the top of Home: the album you were last into, or the newest song. */
function Feature({ greeting, shelves }) {
  const album = shelves.find((s) => s.id === 'jump_back_in')?.items?.[0];
  const fresh = shelves.find((s) => s.id === 'recently_added')?.items || [];
  if (album) {
    return (
      <section className="feat home-feat" aria-labelledby="feat-title" data-testid="home-feature">
        <div className="feat-art"><Cover id={album.cover_id} color={album.color} size={300} label={album.title} alt={`Cover of ${album.title}`} /></div>
        <div className="ftext">
          <p className="kicker" data-testid="greeting">{greeting}</p>
          <h1 id="feat-title">{album.title}</h1>
          <p>Pick up where you left off{artistOf(album.album_artist || album.artist) ? ` with ${artistOf(album.album_artist || album.artist)}` : ''}.</p>
          <div className="feat-acts">
            <button className="pill" onClick={() => playContext('album', album.id, 0, album.title)}><Icon name="play" size={18} /> Play album</button>
            <Link className="pill ghost" to={`/album/${album.id}`}>Open</Link>
          </div>
        </div>
      </section>
    );
  }
  const t = fresh[0];
  return (
    <section className="feat home-feat" aria-labelledby="feat-title" data-testid="home-feature">
      <div className="feat-art">{t ? <Cover id={t.cover_id} color={t.color} size={300} label={t.album?.title || t.title} /> : <div className="cover cov-ph"><Icon name="radio" size="46%" /></div>}</div>
      <div className="ftext">
        <p className="kicker" data-testid="greeting">{greeting}</p>
        <h1 id="feat-title">{t ? 'Fresh on the shelf' : 'Welcome to Gaia Songs'}</h1>
        <p>{t ? `${t.title} by ${artistOf(t.artist)} is the newest song here.` : 'Your own little radio station. Add music to get it on air.'}</p>
        <div className="feat-acts">
          {t && <button className="pill" onClick={() => playTracks(fresh, 0)}><Icon name="play" size={18} /> Play what's new</button>}
          {t && <button className="pill ghost" onClick={() => playContext('library', 'all', 0, 'All songs').then(() => cmd('shuffle', { value: true }))}><Icon name="shuffle" size={18} /> Shuffle all</button>}
        </div>
      </div>
    </section>
  );
}

export default function Home() {
  useDocTitle('Home');
  const state = useApi('/api/home');
  const user = useStore(authStore, (s) => s.user);
  const [kind, setKind] = useState('all');
  return (
    <div className="page">
      <Async state={state} skeleton={<><SkeletonShelf /><SkeletonShelf /></>}>
        {(d) => {
          const all = d.shelves || [];
          const kinds = KINDS.filter(([k]) => k === 'all' || all.some((x) => x.kind === k));
          const shelves = kind === 'all' ? all : all.filter((x) => x.kind === kind);
          return (
            <>
              <Feature greeting={d.greeting || 'Welcome'} shelves={all} />
              {kinds.length > 2 && (
                <div className="chips-row" role="group" aria-label="Show on home" data-testid="home-filter">
                  {kinds.map(([k, label]) => <button key={k} className={`sg ${kind === k ? 'on' : ''}`} aria-pressed={kind === k} onClick={() => setKind(k)}>{label}</button>)}
                </div>
              )}
              {all.length === 0 && (
                <Empty icon="album" title="Your library is empty">
                  {user && user.role === 'admin' ? <>Upload some music in <Link to="/admin/upload">Admin</Link> to get started.</> : <>No music has been published yet. You can <Link to="/contribute">contribute a track</Link>.</>}
                </Empty>
              )}
              {shelves.map((s) => <Shelf key={s.id} id={s.id} title={s.title} kind={s.kind} items={s.items} scroll />)}
            </>
          );
        }}
      </Async>
    </div>
  );
}
