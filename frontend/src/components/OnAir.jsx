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
import { openMenu, trackMenuItems, askFirst } from './ContextMenu';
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

/** One song in the queue: cover, title and artists; tap to play it, drag the handle to move it, swipe or × to remove. */
function QueueRow({ e, i, idx, playing, drag, setDrag, over, setOver, saved, onDropAt, prevInPart }) {
  const [dx, setDx] = useState(0);
  const start = React.useRef(null);
  const now = i === idx;
  const jump = async () => { if (now) { togglePlay(); return; } if (i !== idx + 1) await moveInQueue(e.qid, idx + 1); cmd('next'); };
  // swipe left on a touch screen to remove
  const down = (ev) => { if (!now && ev.pointerType === 'touch') start.current = { x: ev.clientX, y: ev.clientY }; };
  const move = (ev) => { const st = start.current; if (!st) return; const x = ev.clientX - st.x; if (Math.abs(ev.clientY - st.y) > 24) { start.current = null; setDx(0); return; } setDx(Math.min(0, x)); };
  const up = () => { if (!start.current) return; start.current = null; if (dx < -90) removeFromQueue(e.qid); setDx(0); };
  const cancel = () => { start.current = null; setDx(0); };   // a swipe the browser took over (a scroll) never removes
  return (
    <li className={`qrow ${now ? 'on' : ''} ${over === e.qid ? 'drop-before' : ''}`} data-source={e.source}
      style={dx ? { transform: `translateX(${dx}px)`, opacity: 1 + dx / 240 } : undefined}
      draggable={!now} onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={cancel}
      onDragStart={(ev) => { setDrag(e.qid); ev.dataTransfer.effectAllowed = 'move'; ev.dataTransfer.setData('text/plain', e.track.title); }}
      onDragOver={(ev) => { if (drag != null && !now) { ev.preventDefault(); setOver(e.qid); } }}
      onDragEnd={() => { setDrag(null); setOver(null); }}
      onDrop={(ev) => { ev.preventDefault(); onDropAt(i); }}
      onContextMenu={(ev) => openMenu(ev, trackMenuItems(e.track))}>
      <button className="qmain" onClick={jump} data-testid={now ? 'queue-now' : 'queue-play'}>
        <span className="sr-only">{now && playing ? 'Pause' : 'Play'} </span>
        <span className="qcover"><Cover id={e.track.cover_id} color={e.track.color} size={96} label={e.track.title} />{now && <span className="qeq"><Equalizer playing={playing} /></span>}</span>
        <span className="ep-t">
          <b className="ell t">{e.track.title}</b>
          <small className="ell">{e.source === 'smart' && <span className="qtag" title="Suggested by Smart Shuffle"><Icon name="shuffle-smart" size={12} /> Suggested · </span>}{names(e.track)}{saved ? ' · Saved' : ''}</small>
        </span>
      </button>
      {!now && <>
        <span className="qhandle" aria-hidden="true" title="Drag to move"><Icon name="drag" size={18} /></span>
        <button className="icon-btn sm" aria-label={`Move ${e.track.title} up`} onClick={() => { const at = prevInPart(i); if (at != null) moveInQueue(e.qid, at); }} disabled={prevInPart(i) == null}><Icon name="chevup" size={16} /></button>
        <button className="icon-btn sm" aria-label={`Remove ${e.track.title} from queue`} onClick={() => removeFromQueue(e.qid)} data-testid="queue-remove"><Icon name="close" size={16} /></button>
      </>}
    </li>
  );
}

/** The queue, in three parts: Now playing, Next in queue (songs someone added) and Next from the album or playlist. */
function UpNext({ s }) {
  const [drag, setDrag] = useState(null);
  const [over, setOver] = useState(null);
  const { isDownloaded } = useDownloads();
  const q = s?.queue || [];
  const idx = s?.queue_index ?? -1;
  const playing = !!s?.is_playing;
  const rows = q.map((e, i) => ({ e, i }));
  const current = rows.find((x) => x.i === idx);
  const added = rows.filter((x) => x.i > idx && x.e.source === 'queue');
  const fromList = rows.filter((x) => x.i > idx && x.e.source !== 'queue' && x.e.source !== 'autoplay');
  const auto = rows.filter((x) => x.i > idx && x.e.source === 'autoplay');
  const ctxTitle = s?.context?.title;
  // A song moves within its own part (added songs among added songs, the list among the list), so the queue shown
  // and the order that plays always agree.
  const part = (x) => (x.source === 'queue' ? 'queue' : x.source === 'autoplay' ? 'autoplay' : 'list');
  const onDropAt = (i) => {
    if (drag != null) {
      const from = q.findIndex((e) => e.qid === drag);
      if (from >= 0 && from !== i && q[i] && part(q[from]) === part(q[i])) moveInQueue(drag, Math.max(idx + 1, i));
    }
    setDrag(null); setOver(null);
  };
  const prevInPart = (i) => { for (let k = i - 1; k > idx; k--) if (part(q[k]) === part(q[i])) return k; return null; };
  const row = ({ e, i }) => <QueueRow key={e.qid} e={e} i={i} idx={idx} playing={playing} drag={drag} setDrag={setDrag} over={over} setOver={setOver} saved={isDownloaded(e.track.id)} onDropAt={onDropAt} prevInPart={prevInPart} />;
  return (
    <div className="queue" data-testid="queue-list">
      {current && <section className="qsec"><h3>Now playing</h3><ol className="qlist">{row(current)}</ol></section>}
      {added.length > 0 && (
        <section className="qsec" aria-label="Next in queue">
          <div className="qsec-h"><h3>Next in queue</h3><button className="btn btn-sm btn-ghost" onClick={() => askFirst({ title: 'Clear the queue?', confirmLabel: 'Clear queue', message: `The ${added.length === 1 ? 'song' : `${added.length} songs`} you added to the queue will be removed. The song playing now keeps playing.`, onConfirm: () => clearQueue(true) })} data-testid="queue-clear">Clear queue</button></div>
          <ol className="qlist">{added.map(row)}</ol>
        </section>
      )}
      {fromList.length > 0 && (
        <section className="qsec" aria-label="Next from the list">
          <div className="qsec-h"><h3 className="ell">{ctxTitle ? <>Next from: <span>{ctxTitle}</span></> : 'Next up'}</h3>
            {!added.length && <button className="btn btn-sm btn-ghost" onClick={() => askFirst({ title: 'Clear what plays next?', confirmLabel: 'Clear', message: 'The songs after this one will be removed from what plays next. The song playing now keeps playing.', onConfirm: () => clearQueue(false) })} data-testid="queue-clear">Clear</button>}</div>
          <ol className="qlist">{fromList.map(row)}</ol>
        </section>
      )}
      {auto.length > 0 && <section className="qsec" aria-label="Autoplay"><div className="qsec-h"><h3>Autoplay: songs like these</h3></div><ol className="qlist">{auto.map(row)}</ol></section>}
      {!added.length && !fromList.length && !auto.length && <p className="muted ep-empty">Nothing queued. Use “Play next” or “Add to queue” from any song’s menu.</p>}
    </div>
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
