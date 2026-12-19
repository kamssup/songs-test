import React, { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import Cover from './Cover';
import Icon, { Equalizer } from './Icon';
import Lyrics from './Lyrics';
import { useStore } from '../lib/store';
import { uiStore, setUi } from '../lib/stores';
import { playerStore, removeFromQueue, moveInQueue, clearQueue, cmd, togglePlay, shuffleContext } from '../player/sync';
import { ArtistLinks, LikeButton } from './PlayerParts';
import { get } from '../lib/api';
import { dur } from '../lib/fmt';
import { openMenu, trackMenuItems } from './ContextMenu';
import { useDownloads } from '../lib/offline';
import Tabs from './Tabs';

const names = (t) => (t.artists?.length ? t.artists : [t.artist]).map((a) => a?.name).filter(Boolean).join(', ');

function Credits({ track }) {
  const [info, setInfo] = useState(null);
  const [artist, setArtist] = useState(null);
  const artistId = (track.artists?.[0] || track.artist)?.id;
  useEffect(() => {
    const ac = new AbortController();
    setInfo(null);
    get(`/api/tracks/${track.id}`, { signal: ac.signal }).then((r) => { if (!ac.signal.aborted) setInfo(r.info || {}); }).catch(() => { if (!ac.signal.aborted) setInfo({}); });
    return () => ac.abort();
  }, [track.id]);
  useEffect(() => {
    const ac = new AbortController();
    setArtist(null);
    if (artistId) get(`/api/artists/${artistId}`, { signal: ac.signal }).then((r) => { if (!ac.signal.aborted) setArtist(r.artist || null); }).catch(() => {});
    return () => ac.abort();
  }, [artistId]);
  const rows = info ? [['Album', track.album?.title], ['Year', track.year], ['Licence', info.licence], ['Credit', info.credit_text], ['Composer', info.composer], ['Label', info.label],
    ['Format', [info.codec, info.bitrate ? `${Math.round(info.bitrate / 1000)} kbps` : null].filter(Boolean).join(' · ')]].filter(([, v]) => v) : [];
  return (
    <div className="credits" data-testid="np-details">
      {artist && (
        <Link to={`/artist/${artist.id}`} className="artist-chip" data-testid="np-artist">
          <Cover id={artist.image_id} round size={160} label={artist.name} />
          <span><small>About the artist</small><b className="ell">{artist.name}</b><small>{artist.track_count} {artist.track_count === 1 ? 'song' : 'songs'}</small></span>
        </Link>
      )}
      {artist?.bio && <p className="bio-sm">{artist.bio}</p>}
      {info === null ? <p className="muted">Loading…</p> : rows.length ? <dl>{rows.map(([k, v]) => <React.Fragment key={k}><dt>{k}</dt><dd>{v}</dd></React.Fragment>)}</dl> : <p className="muted">No credits for this song.</p>}
    </div>
  );
}

function UpNext({ s }) {
  const [drag, setDrag] = useState(null);
  const [over, setOver] = useState(null);
  const { isDownloaded } = useDownloads();
  const q = s?.queue || [];
  const idx = s?.queue_index ?? -1;
  const upcoming = q.map((e, i) => ({ e, i })).filter((x) => x.i > idx);
  const jump = async (e, i) => { if (i !== idx + 1) await moveInQueue(e.qid, idx + 1); cmd('next'); };
  return (
    <>
      <div className="ep-head">
        <h3>Up next <small>{upcoming.length ? `${upcoming.length} ${upcoming.length === 1 ? 'song' : 'songs'}` : ''}</small></h3>
        {upcoming.length > 0 && <button className="btn btn-sm btn-ghost" onClick={clearQueue} data-testid="queue-clear">Clear</button>}
      </div>
      {upcoming.length === 0 && <p className="muted ep-empty">Nothing queued. Use “Play next” or “Add to queue” from any song’s menu.</p>}
      <ol className="elist" data-testid="queue-list">
        {upcoming.map(({ e, i }) => (
          <li key={e.qid} className={`ep ${over === e.qid ? 'drop-before' : ''}`} draggable
            onDragStart={(ev) => { setDrag(e.qid); ev.dataTransfer.effectAllowed = 'move'; ev.dataTransfer.setData('text/plain', e.track.title); }}
            onDragOver={(ev) => { if (drag != null) { ev.preventDefault(); setOver(e.qid); } }}
            onDragEnd={() => { setDrag(null); setOver(null); }}
            onDrop={(ev) => { ev.preventDefault(); if (drag != null && drag !== e.qid) moveInQueue(drag, i); setDrag(null); setOver(null); }}
            onContextMenu={(ev) => openMenu(ev, trackMenuItems(e.track))}>
            <button className="pb" onClick={() => jump(e, i)} aria-label={`Play ${e.track.title}`}><Icon name="play" size={15} /></button>
            <div className="ep-t">
              <b className="ell t">{e.track.title}</b>
              <small className="ell">{names(e.track)} · {dur(e.track.duration_ms)}{e.source === 'queue' ? ' · Queued' : e.source === 'autoplay' ? ' · Autoplay' : ''}{isDownloaded(e.track.id) ? ' · Saved' : ''}</small>
            </div>
            <button className="icon-btn sm" aria-label={`Move ${e.track.title} up`} onClick={() => moveInQueue(e.qid, Math.max(idx + 1, i - 1))} disabled={i <= idx + 1}><Icon name="chevup" size={16} /></button>
            <button className="icon-btn sm" aria-label={`Remove ${e.track.title} from queue`} onClick={() => removeFromQueue(e.qid)} data-testid="queue-remove"><Icon name="close" size={16} /></button>
          </li>
        ))}
      </ol>
    </>
  );
}

/**
 * The "On air" panel: what is playing, what comes next, lyrics and credits.
 * Wide screens: a card beside the page that is always there. Smaller screens: a drawer / bottom sheet opened with
 * the queue button.
 */
export default function OnAir({ sheet = false }) {
  const rp = useStore(uiStore, (x) => x.rightPanel);
  const s = useStore(playerStore, (x) => x.state);
  const local = useStore(playerStore, (x) => x.local);
  const tab = rp === 'lyrics' || rp === 'details' ? rp : 'queue';
  const t = s?.track;
  const setTab = (v) => setUi({ rightPanel: v === 'queue' && !sheet ? null : v });
  return (
    <aside className={`onair ${sheet ? 'sheet' : 'side'}`} aria-label="On air: now playing and queue" data-testid="right-panel">
      <div className="shead">
        {t ? <Cover id={t.cover_id} color={t.color} size={300} label={t.album?.title || t.title} className="sm" /> : <div className="cover sm cov-ph idle-dial" aria-hidden="true"><Icon name="radio" size="46%" /></div>}
        <div className="shead-t">
          <p className="kicker">{local ? 'Offline · this device' : t ? (s.is_playing ? 'On air now' : 'Paused') : 'Off air'}</p>
          <h2 className="ell" data-testid="onair-title">{t ? t.title : 'Nothing playing'}</h2>
          <p className="by ell">{t ? <ArtistLinks track={t} /> : 'Pick a song, album or playlist'}</p>
        </div>
        {sheet && <button className="icon-btn" aria-label="Close panel" onClick={() => setUi({ rightPanel: null })}><Icon name="close" /></button>}
      </div>
      {t ? (
        <div className="shead-acts">
          <button className="sub" onClick={togglePlay}>{s.is_playing ? <><Icon name="pause" size={16} /> Pause</> : <><Icon name="play" size={16} /> Play</>}</button>
          <LikeButton track={t} />
          <button className="icon-btn" aria-label={`More options for ${t.title}`} aria-haspopup="menu" onClick={(e) => openMenu(e, trackMenuItems(t), { anchor: true, alignRight: true })}><Icon name="more" /></button>
          {s.is_playing && <Equalizer playing />}
        </div>
      ) : (
        <button className="sub" onClick={() => shuffleContext('library', 'all', 'All songs')} data-testid="shuffle-all"><Icon name="shuffle" size={16} /> Shuffle all songs</button>
      )}
      <Tabs tabs={[['queue', 'Up next'], ['lyrics', 'Lyrics'], ['details', 'Credits']]} value={tab} onChange={setTab} label="On air panel" />
      <div className="onair-body">
        {tab === 'queue' && <UpNext s={s} />}
        {tab === 'lyrics' && (t ? <Lyrics track={t} compact /> : <p className="muted ep-empty">Lyrics show here while a song plays.</p>)}
        {tab === 'details' && (t ? <Credits track={t} /> : <p className="muted ep-empty">Credits show here while a song plays.</p>)}
      </div>
    </aside>
  );
}
