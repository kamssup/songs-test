import React from 'react';
import { Link, useParams } from 'react-router-dom';
import { useApi, useDocTitle } from '../lib/hooks';
import { Async, SkeletonRows } from '../components/States';
import { PageHeader, PlayButton } from '../components/Cards';
import Cover from '../components/Cover';
import Icon from '../components/Icon';
import { openMenu, trackMenuItems, startRadio, shareTrack } from '../components/ContextMenu';
import { playTracks, playerStore } from '../player/sync';
import { useStore } from '../lib/store';
import { useLiked, toggleLike } from '../lib/likes';
import { dur } from '../lib/fmt';

/** One song: where a shared link (/track/<id>) leads. Play it, like it, or go on to its album, artist or radio. */
export default function Track() {
  const { id } = useParams();
  const state = useApi(`/api/tracks/${id}`);
  useDocTitle(state.data?.title);
  return (
    <Async state={state} skeleton={<div className="page"><SkeletonRows /></div>}>
      {(t) => <TrackView t={t} />}
    </Async>
  );
}

function TrackView({ t }) {
  const playing = useStore(playerStore, (s) => s.state?.track?.id === t.id && s.state.is_playing);
  const liked = useLiked(t);
  const artists = t.artists && t.artists.length ? t.artists : t.artist ? [t.artist] : [];
  return (
    <>
      <PageHeader kind="Song" title={t.title} color={t.color}
        cover={<Cover id={t.cover_id} color={t.color} size={300} alt={`Cover of ${t.title}`} label={t.title} />}
        meta={<>
          {artists.map((a, i) => <React.Fragment key={a.id}>{i > 0 && ', '}<Link to={`/artist/${a.id}`}><strong>{a.name}</strong></Link></React.Fragment>)}
          {t.album && <> · <Link to={`/album/${t.album.id}`}>{t.album.title}</Link></>}
          {t.year ? <span> · {t.year}</span> : null}
          {t.duration_ms ? <span> · {dur(t.duration_ms)}</span> : null}
        </>}
        actions={<>
          <PlayButton onClick={() => playTracks([t], 0)} playing={playing} />
          <button className={`icon-btn ${liked ? 'on' : ''}`} aria-label={liked ? 'Remove from Liked Songs' : 'Save to Liked Songs'} aria-pressed={liked} onClick={() => toggleLike(t)} data-testid="track-like"><Icon name={liked ? 'heart-fill' : 'heart'} /></button>
          <button className="pill ghost" onClick={() => startRadio(t)} data-testid="track-radio"><Icon name="radio" size={18} /> Song radio</button>
          <button className="pill ghost" onClick={() => shareTrack(t)}><Icon name="share" size={18} /> Share</button>
          <button className="icon-btn" aria-label={`More options for ${t.title}`} aria-haspopup="menu" onClick={(e) => openMenu(e, trackMenuItems(t), { anchor: true })}><Icon name="more" size={22} /></button>
        </>} />
    </>
  );
}
