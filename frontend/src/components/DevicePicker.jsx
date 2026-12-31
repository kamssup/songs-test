import React, { useEffect, useRef, useState } from 'react';
import Icon, { Equalizer } from './Icon';
import { useStore } from '../lib/store';
import { uiStore, setUi } from '../lib/stores';
import { playerStore, transferTo, setVolume, renameDevice, resumeHere } from '../player/sync';
import { castStore, castSupported, castTo, stopCasting } from '../player/cast-sdk';

const typeIcon = (t) => (t === 'phone' || t === 'tablet' || t === 'mobile' ? 'phone' : t === 'speaker' || t === 'tv' ? 'speaker' : 'laptop');

/** Chromecasts and Google speakers, in browsers that can reach them (Chrome and the ones built on it). */
function CastRow() {
  const { state, name } = useStore(castStore, (s) => s);
  if (!castSupported()) return null;
  const on = state === 'connected';
  const note = { loading: 'Looking for speakers…', none: 'No speakers or TVs found on this Wi-Fi. Tap to look again', connecting: 'Connecting…', connected: 'Playing here. Tap to stop casting' }[state] || 'Chromecast, Google Nest, Google TV';
  return (
    <button className={`dev ${on ? 'active' : ''}`} disabled={state === 'loading' || state === 'connecting'} onClick={() => { if (on) stopCasting(); else castTo(); }} data-testid="cast-item">
      <Icon name="speaker" />
      <span style={{ flex: 1, minWidth: 0 }}>
        <span className="nm ell" style={{ display: 'block' }}>{on ? name : 'Cast to a speaker or TV'}</span>
        <span className="muted" style={{ fontSize: 12 }}>{note}</span>
      </span>
    </button>
  );
}

export default function DevicePicker() {
  const open = useStore(uiStore, (s) => s.deviceMenu);
  const st = useStore(playerStore, (s) => s.state);
  const devices = useStore(playerStore, (s) => s.devices);
  const me = useStore(playerStore, (s) => s.deviceId);
  const myName = useStore(playerStore, (s) => s.deviceName);
  const [name, setName] = useState('');
  const ref = useRef(null);
  useEffect(() => setName(myName), [myName, open]);
  useEffect(() => {
    if (!open) return undefined;
    const onDown = (e) => { if (ref.current && !ref.current.contains(e.target) && !e.target.closest('[data-testid=connect-btn], [data-testid=mini-connect]')) setUi({ deviceMenu: false }); };
    const onKey = (e) => { if (e.key === 'Escape') setUi({ deviceMenu: false }); };
    window.addEventListener('pointerdown', onDown);
    window.addEventListener('keydown', onKey);
    ref.current && ref.current.querySelector('button')?.focus();
    return () => { window.removeEventListener('pointerdown', onDown); window.removeEventListener('keydown', onKey); };
  }, [open]);
  if (!open) return null;
  const active = st?.active_device_id;
  const list = (devices && devices.length ? devices : st?.devices || []).filter((d) => d.online !== false);
  const canResume = st?.track && active !== me;
  return (
    <div className="devpick" role="dialog" aria-label="Connect to a device" ref={ref} style={{ right: 8, bottom: 'calc(var(--player-h) + var(--tabbar-h) + 16px)' }} data-testid="device-picker">
      <h3>Connect to a device</h3>
      {canResume && <button className="btn btn-primary btn-block" style={{ marginBottom: 8 }} onClick={() => { resumeHere(); setUi({ deviceMenu: false }); }} data-testid="resume-here">Resume here</button>}
      <ul style={{ listStyle: 'none', margin: 0, padding: 0 }}>
        {list.map((d) => (
          <li key={d.id}>
            <button className={`dev ${d.id === active ? 'active' : ''}`} aria-current={d.id === active ? 'true' : undefined} onClick={() => { if (d.id !== active) transferTo(d.id); }} data-testid="device-item">
              {d.id === active ? <Equalizer playing={!!st?.is_playing} /> : <Icon name={typeIcon(d.type)} />}
              <span style={{ flex: 1, minWidth: 0 }}>
                <span className="nm ell" style={{ display: 'block' }}>{d.name}{d.id === me ? ' (this device)' : ''}</span>
                <span className="muted" style={{ fontSize: 12 }}>{d.id === active ? 'Playing here' : 'Available'}</span>
              </span>
            </button>
            <div className="dev-vol"><Icon name="volume" size={16} />
              <input type="range" className="range" min={0} max={100} value={d.volume ?? 60} aria-label={`Volume for ${d.name}`} style={{ '--p': `${d.volume ?? 60}%` }} onChange={(e) => setVolume(Number(e.target.value), d.id)} />
            </div>
          </li>
        ))}
        {list.length === 0 && <li className="muted" style={{ padding: 8 }}>No other devices found. Open Songs on another device to control playback from here.</li>}
      </ul>
      <CastRow />
      <form onSubmit={(e) => { e.preventDefault(); renameDevice(name.trim() || myName); }} className="row" style={{ marginTop: 8 }}>
        <label htmlFor="devname" className="sr-only">This device name</label>
        <input id="devname" className="input" value={name} onChange={(e) => setName(e.target.value)} maxLength={40} />
        <button className="btn btn-sm" type="submit">Rename</button>
      </form>
    </div>
  );
}
