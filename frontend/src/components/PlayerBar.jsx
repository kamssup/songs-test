import React, { useLayoutEffect, useRef } from 'react';
import Cover from './Cover';
import Icon from './Icon';
import { useStore } from '../lib/store';
import { uiStore, setUi } from '../lib/stores';
import { playerStore, togglePlay, resumeHere, next, prev } from '../player/sync';
import { useSwipe } from '../lib/swipe';
import { getEngine } from '../player/output';
import { castStore, stopCasting } from '../player/cast-sdk';
import JamButton from './JamButton';
import { JamPill } from './Jam';
import { openJam } from '../lib/jam';
import { SeekBar, Transport, VolumeControl, LikeButton, ConnectButton, ArtistLinks, SleepButton, usePosition, pct } from './PlayerParts';

const names = (t) => (t.artists?.length ? t.artists : [t.artist]).map((a) => a?.name).filter(Boolean).join(', ');

/** Phones: one compact row (cover, title, devices, like, play), tinted with the cover's colour, with a thin progress line. Swipe to change track, up to open. */
function Mini({ s }) {
  const t = s.track;
  const weak = useStore(playerStore, (x) => x.weak);
  const pos = usePosition(500);
  const swipe = useSwipe({ left: () => next(), right: () => prev(), up: () => setUi({ npOpen: true }) });
  if (!t) return null;
  return (
    <div className="mini" data-testid="mini-player" style={t.color ? { '--mc': t.color } : undefined} {...swipe}>
      <button className="mini-open" onClick={() => setUi({ npOpen: true })}>
        <Cover id={t.cover_id} color={t.color} size={96} label={t.album?.title || t.title} />
        <span className="ntxt"><b className="ell">{t.title}</b><small className={`ell ${weak ? 'weak-net' : ''}`}>{weak ? 'Weak connection · waiting for the song' : names(t)}</small><span className="sr-only"> Open now playing</span></span>
      </button>
      <ConnectButton testId="mini-connect" />
      <LikeButton track={t} />
      <button className="mini-play" aria-label={s.is_playing ? 'Pause' : 'Play'} onClick={togglePlay}><Icon name={s.is_playing ? 'pause' : 'play'} size={28} /></button>
      <div className="mini-bar" aria-hidden="true"><i style={{ width: pct(pos, t.duration_ms) }} /></div>
    </div>
  );
}

function Banner({ s, me, blocked, local }) {
  const t = s?.track;
  const activeDev = s && (s.devices || []).find((d) => d.id === s.active_device_id);
  const orphan = !local && s && t && (!s.active_device_id || (activeDev && activeDev.online === false));
  const remote = !local && s && s.active_device_id && s.active_device_id !== me && !orphan;
  const speaker = useStore(castStore, (x) => (x.state === 'connected' ? x.name : null));
  if (speaker && t && s.active_device_id === me) {
    return (
      <div className="connect-banner" role="status" data-testid="cast-banner">
        <Icon name="devices" size={16} /><span>Playing on {speaker}</span>
        <button onClick={() => stopCasting()}>Stop casting</button>
      </div>
    );
  }
  if (!remote && !orphan && !blocked) return null;
  return (
    <div className="connect-banner" role="status" data-testid="connect-banner">
      <Icon name="devices" size={16} />
      {remote && <span>Playing on {activeDev?.name || 'another device'}</span>}
      {!remote && orphan && <span>Playback is paused. Continue on this device?</span>}
      {!remote && !orphan && blocked && <span>Your browser blocked autoplay.</span>}
      {(remote || orphan) && <button onClick={() => resumeHere()}>Resume here</button>}
      {blocked && !remote && <button onClick={() => getEngine().play()}>Tap to play</button>}
    </div>
  );
}

export default function PlayerBar({ children }) {
  const s = useStore(playerStore, (x) => x.state);
  const me = useStore(playerStore, (x) => x.deviceId);
  const blocked = useStore(playerStore, (x) => x.blocked);
  const local = useStore(playerStore, (x) => x.local);
  const weakBar = useStore(playerStore, (x) => x.weak);
  const rp = useStore(uiStore, (x) => x.rightPanel);
  const t = s?.track;
  const dock = useRef(null);
  useLayoutEffect(() => {
    const el = dock.current;
    const app = el.closest('.app');
    const measure = () => {
      const bottom = parseFloat(getComputedStyle(el).bottom) || 0;
      app.style.setProperty('--dock-space', `${el.offsetHeight + bottom}px`);
    };
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(el);
    window.addEventListener('resize', measure);
    return () => {
      observer.disconnect();
      window.removeEventListener('resize', measure);
      app.style.removeProperty('--dock-space');
    };
  }, []);
  return (
    <div ref={dock} className={`dock ${s?.is_playing && t ? 'playing' : ''}`}>
      <Banner s={s} me={me} blocked={blocked} local={local} />
      <div className="player" role="region" aria-label="Player" data-testid="player-bar">
        <div className="now">
          {t ? (
            <>
              <button className="now-cover" onClick={() => setUi({ npOpen: true })} aria-label="Open now playing"><Cover id={t.cover_id} color={t.color} size={96} label={t.album?.title || t.title} /></button>
              <div className="ntxt">
                <b className="ell" data-testid="now-title">{t.title}</b>
                <small className="ell">{weakBar ? <span className="weak-net">Weak connection · waiting for the song</span> : <ArtistLinks track={t} />}</small>
                <JamPill className="small" onOpen={() => openJam()} />
              </div>
              <LikeButton track={t} />
            </>
          ) : (
            <div className="ntxt idle"><b>Nothing on air</b><small>Pick a song to start</small></div>
          )}
        </div>
        <div className="mid player-full"><Transport /><SeekBar /></div>
        <div className="extra player-full">
          <button className="icon-btn" aria-label="Lyrics" onClick={() => setUi({ npOpen: true })} disabled={!t}><Icon name="lyrics" /></button>
          <button className={`icon-btn q-toggle ${rp === 'queue' ? 'on' : ''}`} aria-label="Queue" aria-pressed={rp === 'queue'} onClick={() => setUi({ rightPanel: rp === 'queue' ? null : 'queue' })} data-testid="queue-toggle"><Icon name="queue" /></button>
          <SleepButton />
          <JamButton />
          <ConnectButton />
          <VolumeControl />
          <button className="icon-btn" aria-label="Full screen" onClick={() => setUi({ npOpen: true })} disabled={!t}><Icon name="expand" /></button>
        </div>
        {s && <Mini s={s} />}
        <span className="eq-deco" aria-hidden="true"><i /><i /><i /><i /></span>
      </div>
      {children}
    </div>
  );
}
