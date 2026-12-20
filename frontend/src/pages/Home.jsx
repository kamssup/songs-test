import React, { useState } from 'react';
import { Link } from 'react-router-dom';
import { useApi, useDocTitle } from '../lib/hooks';
import { Async, SkeletonShelf } from '../components/States';
import { Shelf, itemInfo, Mosaic } from '../components/Cards';
import Cover from '../components/Cover';
import Icon from '../components/Icon';
import { useStore } from '../lib/store';
import { authStore } from '../lib/stores';

const KINDS = [['all', 'All'], ['tracks', 'Songs'], ['albums', 'Albums'], ['mixes', 'Mixes'], ['playlists', 'Playlists'], ['artists', 'Artists']];

/**
 * The shortcuts at the top of Home, like the app's: Liked Songs and All songs first, then the playlists, mixes and
 * albums you were last into. Up to eight, two to a row on phones and four on wide screens.
 */
export function quickPicks(shelves, max = 8) {
  const out = [];
  const seen = new Set();
  const add = (kind, it) => {
    const f = itemInfo(kind, it);
    if (!f || !f.to || f.to === '#' || seen.has(f.to)) return;
    seen.add(f.to);
    out.push({ ...f, key: `${kind}:${f.to}` });
  };
  const of = (pred) => shelves.filter(pred).flatMap((s) => (s.items || []).map((it) => [s.kind, it]));
  const liked = (it) => it.type === 'likes' || it.id === 'liked';
  // Liked Songs and All songs lead, wherever the server put them.
  of((s) => s.kind === 'playlists').filter(([, it]) => liked(it)).forEach(([k, it]) => add(k, it));
  if (!seen.has('/liked')) add('playlists', { type: 'likes', id: 'liked', name: 'Liked Songs' });   // always there, like the app
  of((s) => s.kind === 'playlists').filter(([, it]) => it.type === 'library').forEach(([k, it]) => add(k, it));
  of((s) => s.id === 'jump_back_in' || s.kind === 'mixes').forEach(([k, it]) => add(k, it));
  of((s) => s.kind === 'playlists').forEach(([k, it]) => add(k, it));
  of((s) => s.kind === 'albums').forEach(([k, it]) => add(k, it));
  return out.slice(0, max);
}

function QuickTile({ f }) {
  return (
    <div className="qtile" data-testid="quick-pick">
      <div className="qtile-art">
        {f.icon ? <div className="cover" style={{ background: `linear-gradient(135deg, ${f.color}, #ff5e7e)`, color: '#ffffff' }}><Icon name={f.icon} size="48%" /></div>
          : f.covers && f.covers.length >= 4 ? <Mosaic ids={f.covers} /> : <Cover id={f.cover} color={f.color} round={f.round} size={96} label={f.title} />}
      </div>
      <Link to={f.to} className="qtile-t ell2">{f.title}</Link>
      {f.play && <button className="qtile-play" aria-label={`Play ${f.title}`} onClick={(e) => { e.preventDefault(); f.play(); }}><Icon name="play" size={16} /></button>}
    </div>
  );
}

/** No songs yet: a short card that says what to do, instead of a page-high empty state. */
function Welcome({ admin }) {
  return (
    <section className="home-empty" data-testid="home-empty">
      <div className="home-empty-art" aria-hidden="true"><Icon name="radio" size={30} /></div>
      <div className="home-empty-t">
        <h2>No songs here yet</h2>
        <p className="muted">{admin ? 'Add songs and they show up here, in the app and in your other music apps.' : 'Songs show up here once they are published.'}</p>
      </div>
      {admin ? <Link className="btn btn-primary" to="/admin/add-songs">Add songs</Link>
        : <Link className="btn" to="/contribute">Contribute a song</Link>}
    </section>
  );
}

export default function Home() {
  useDocTitle('Home');
  const state = useApi('/api/home');
  const user = useStore(authStore, (s) => s.user);
  const [kind, setKind] = useState('all');
  return (
    <div className="page home">
      <Async state={state} skeleton={<><SkeletonShelf /><SkeletonShelf /></>}>
        {(d) => {
          const all = d.shelves || [];
          const kinds = KINDS.filter(([k]) => k === 'all' || all.some((x) => x.kind === k));
          const shelves = kind === 'all' ? all : all.filter((x) => x.kind === kind);
          const picks = quickPicks(all);
          const hasSongs = all.some((s) => s.kind !== 'playlists' && (s.items || []).length);
          return (
            <>
              <h1 className="home-greet" data-testid="greeting">{d.greeting || 'Welcome'}</h1>
              {kinds.length > 2 && (
                <div className="chips-row" role="group" aria-label="Show on home" data-testid="home-filter">
                  {kinds.map(([k, label]) => <button key={k} className={`sg ${kind === k ? 'on' : ''}`} aria-pressed={kind === k} onClick={() => setKind(k)}>{label}</button>)}
                </div>
              )}
              {kind === 'all' && picks.length > 0 && (
                <div className="qgrid" data-testid="quick-picks">{picks.map((f) => <QuickTile key={f.key} f={f} />)}</div>
              )}
              {!hasSongs && <Welcome admin={user && user.role === 'admin'} />}
              {shelves.map((s) => <Shelf key={s.id} id={s.id} title={s.title} kind={s.kind} items={s.items} scroll />)}
            </>
          );
        }}
      </Async>
    </div>
  );
}
