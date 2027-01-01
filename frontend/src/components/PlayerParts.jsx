import React, { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import Icon from './Icon';
import { useStore } from '../lib/store';
import { uiStore, setUi } from '../lib/stores';
import { playerStore, togglePlay, next, prev, seekTo, seekBy, cycleShuffle, shuffleMode, SHUFFLE_LABEL, cycleRepeat, setVolume, toggleMute, deviceVolume, currentPosition, isActive, setSleep } from '../player/sync';
import { getEngine } from '../player/output';
import { castStore } from '../player/cast-sdk';
import { dur } from '../lib/fmt';
import { useLiked, toggleLike } from '../lib/likes';
import { openMenu } from './ContextMenu';
import { jamStore, mayControl } from '../lib/jam';
import { cachedBars, loadBars, playedBars } from '../lib/waveform';

function usePositionState(interval = 250) {
  const [p, setP] = useState(0);
  const track = useStore(playerStore, (s) => s.state?.track);
  useEffect(() => {
    const f = () => setP(currentPosition());
    f();
    const t = setInterval(f, interval);
    return () => clearInterval(t);
  }, [interval, track?.id]);
  return [p, setP];
}

export function usePosition(interval = 250) {
  return usePositionState(interval)[0];
}

export const pct = (v, max) => `${max ? Math.min(100, Math.max(0, (v / max) * 100)) : 0}%`;

/** A track's artists that can be linked (songs uploaded without an artist tag have none). */
export const artistsOf = (track) => (track.artists && track.artists.length ? track.artists : track.artist ? [track.artist] : []).filter((a) => a && a.id != null && a.name);

export function ArtistLinks({ track, onClick }) {
  const artists = artistsOf(track);
  if (!artists.length) return <span>Unknown artist</span>;
  return <>{artists.map((a, i) => <React.Fragment key={a.id}>{i > 0 && ', '}<Link to={`/artist/${a.id}`} onClick={onClick}>{a.name}</Link></React.Fragment>)}</>;
}

export function SeekBar({ wave = false }) {
  const track = useStore(playerStore, (s) => s.state?.track);
  const canSeek = useStore(jamStore, (j) => mayControl(j));
  const [pos, setPos] = usePositionState();
  const [scrub, setScrub] = useState(null);
  const [bars, setBars] = useState(() => (wave && track ? cachedBars(track.id) : null));
  const input = useRef(null);
  const d = track?.duration_ms || 0;
  const v = scrub ?? pos;
  // Commit on the native change event only. Pointer, touch and keyboard end
  // events can all follow it and would otherwise send stale duplicate seeks.
  useEffect(() => {
    const el = input.current;
    if (!el) return undefined;
    const onChange = () => {
      const target = Number(el.value);
      seekTo(target);
      setPos(target);
      setScrub(null);
    };
    el.addEventListener('change', onChange);
    return () => el.removeEventListener('change', onChange);
  }, []);
  useEffect(() => { setScrub(null); }, [track?.id]);
  useEffect(() => {
    if (!wave || !track) { setBars(null); return undefined; }
    let live = true;
    setBars(cachedBars(track.id));
    loadBars(track.id).then((b) => { if (live) setBars(b); });
    return () => { live = false; };
  }, [wave, track?.id]);
  const shown = wave && bars && bars.length ? bars : null;
  const played = shown ? playedBars(shown.length, d ? v / d : 0) : 0;
  return (
    <div className={`pl-seek ${shown ? 'wave' : ''}`}>
      <span className="time" aria-hidden="true">{dur(v)}</span>
      <div className="seek-box">
        {shown && (
          <div className="wave-bars" aria-hidden="true" data-testid="waveform">
            {shown.map((h, i) => <i key={i} className={i < played ? 'on' : ''} style={{ height: `${Math.max(8, h)}%` }} />)}
          </div>
        )}
        <input ref={input} type="range" className="range" min={0} max={d || 1} step={250} value={Math.min(v, d || 1)} disabled={!track || !canSeek}
          aria-label="Seek" aria-valuetext={`${dur(v)} of ${dur(d)}`} style={{ '--p': pct(v, d) }} data-testid="seek"
          onChange={(e) => { if (e.nativeEvent.type === 'input') setScrub(Number(e.target.value)); }} onPointerCancel={() => setScrub(null)} />
      </div>
      <span className="time" aria-hidden="true">{dur(d)}</span>
    </div>
  );
}

export function Transport({ big, skip = true }) {
  const s = useStore(playerStore, (x) => x.state);
  const buffering = useStore(playerStore, (x) => x.buffering);
  const jam = useStore(jamStore, (j) => j);
  const ctl = mayControl(jam);
  const playing = !!s?.is_playing && !!s?.track;
  const repeat = s?.repeat || 'off';
  const off = jam.active ? ' is off during a Jam' : '';
  return (
    <div className="pl-ctl">
      <button className={`icon-btn shuf ${shuffleMode(s) !== 'off' ? 'on' : ''}`} aria-label="Shuffle" title={SHUFFLE_LABEL[shuffleMode(s)]}
        aria-pressed={shuffleMode(s) !== 'off'} onClick={cycleShuffle} data-testid="shuffle"><Icon name="shuffle" /></button>
      {/* the app's order: shuffle, back 10, previous, play, next, forward 10, repeat */}
      {skip && <button className="icon-btn skip10" aria-label="Back 10 seconds" title="Back 10 seconds" onClick={() => seekBy(-10000)} disabled={!s?.track || !ctl} data-testid="back10"><Icon name="back10" size={big ? 26 : 20} /></button>}
      <button className="icon-btn" aria-label="Previous track" onClick={prev} disabled={!s?.track || !ctl} data-testid="prev"><Icon name="prev" /></button>
      <button className="pl-play" aria-label={playing ? 'Pause' : 'Play'} onClick={togglePlay} disabled={!s?.track} data-testid="play-pause" style={big ? { width: 56, height: 56 } : undefined}>
        <Icon name={playing ? 'pause' : 'play'} size={big ? 26 : 18} />
        {buffering && playing && <span className="sr-only">Buffering</span>}
      </button>
      <button className="icon-btn" aria-label="Next track" onClick={next} disabled={!s?.track || !ctl} data-testid="next"><Icon name="next" /></button>
      {skip && <button className="icon-btn skip10" aria-label="Forward 10 seconds" title="Forward 10 seconds" onClick={() => seekBy(10000)} disabled={!s?.track || !ctl} data-testid="fwd10"><Icon name="fwd10" size={big ? 26 : 20} /></button>}
      <button className={`icon-btn ${repeat !== 'off' ? 'on' : ''}`} aria-label={`Repeat: ${repeat}${off}`} aria-pressed={repeat !== 'off'} onClick={cycleRepeat} disabled={jam.active} data-testid="repeat"><Icon name={repeat === 'one' ? 'repeat1' : 'repeat'} /></button>
    </div>
  );
}

export function VolumeControl() {
  const v = useStore(playerStore, (s) => { const st = s.state; if (!st) return 60; const d = (st.devices || []).find((x) => x.id === st.active_device_id); return d && d.volume != null ? d.volume : st.volume ?? 60; });
  return (
    <div className="row" style={{ gap: 4 }}>
      <button className="icon-btn" aria-label={v === 0 ? 'Unmute' : 'Mute'} onClick={toggleMute}><Icon name={v === 0 ? 'mute' : 'volume'} /></button>
      <input type="range" className="range vol" min={0} max={100} value={v} aria-label="Volume" style={{ '--p': `${v}%` }} onChange={(e) => setVolume(Number(e.target.value))} data-testid="volume" />
    </div>
  );
}

export function LikeButton({ track, className = '' }) {
  const liked = useLiked(track);
  if (!track) return null;
  return <button className={`icon-btn ${liked ? 'on' : ''} ${className}`} aria-label={liked ? 'Remove from Liked Songs' : 'Save to Liked Songs'} aria-pressed={liked} onClick={() => toggleLike(track)} data-testid="like-current"><Icon name={liked ? 'heart-fill' : 'heart'} /></button>;
}

export function ConnectButton({ children, testId = 'connect-btn' }) {
  const open = useStore(uiStore, (s) => s.deviceMenu);
  const s = useStore(playerStore, (x) => x.state);
  const me = useStore(playerStore, (x) => x.deviceId);
  const remote = s && s.active_device_id && s.active_device_id !== me;
  const speaker = useStore(castStore, (x) => (x.state === 'connected' ? x.name : null));
  return (
    <button className={`icon-btn ${remote || speaker ? 'on' : ''}`} aria-label={speaker ? `Devices: playing on ${speaker}` : 'Devices: connect to a device'} aria-haspopup="dialog" aria-expanded={open} data-testid={testId} onClick={(e) => { e.stopPropagation(); setUi({ deviceMenu: !open }); }}>
      <Icon name="devices" />{children}
    </button>
  );
}

export function sleepItems() {
  return [
    { header: 'Sleep timer' },
    ...[5, 10, 15, 30, 45].map((m) => ({ label: `${m} minutes`, icon: 'moon', onClick: () => setSleep(m) })),
    { label: '1 hour', icon: 'moon', onClick: () => setSleep(60) },
    { label: 'End of track', icon: 'moon', onClick: () => setSleep('end') },
    { label: 'Turn off timer', icon: 'close', onClick: () => setSleep(null) },
  ];
}
export function SleepButton({ className = '', children }) {
  const sl = useStore(playerStore, (s) => s.sleep);
  const eng = getEngine; void eng; void isActive; void deviceVolume;
  return <button className={`icon-btn ${sl ? 'on' : ''} ${className}`} aria-label="Sleep timer" aria-haspopup="menu" onClick={(e) => openMenu(e, sleepItems(), { anchor: true })}><Icon name="moon" />{children}</button>;
}
