import React, { useState, useEffect, useRef } from 'react';
import { useStore } from '../lib/store';
import { settingsStore, authStore, updateSettings, applyTheme, setUi, toast, toastError } from '../lib/stores';
import { api } from '../lib/api';
import { useApi } from '../lib/hooks';
import { dateOnly } from '../lib/fmt';
import { bytes } from '../lib/fmt';
import { useDocTitle } from '../lib/hooks';
import { useDownloads, removeDownload, clearAll, offlineSupported } from '../lib/offline';
import Icon from '../components/Icon';
import { Confirm } from '../components/Modal';
import { askFirst } from '../components/ContextMenu';
import { installStore, installMode, installSteps } from '../lib/install';
import { startInstall, InstallSteps, StoreButton, useAndroidApp, WindowsButton, useWindowsApp, useWindowsUpdate } from '../shell/InstallDialog';
import { desktopVersion, inDesktopApp } from '../lib/desktop';
import './pages.css';
import { privateSession, privateUntil, setPrivateSession } from '../player/sync';

const CAPS = [[256, '256 MB'], [512, '512 MB'], [1024, '1 GB'], [2048, '2 GB'], [5120, '5 GB'], [10240, '10 GB']];
const QUALITIES = [['auto', 'Auto (saves data on mobile networks)'], ['original', 'Original (lossless / source)'], ['high', 'High'], ['normal', 'Normal'], ['low', 'Low (saves data)']];

function Section({ id, title, children }) {
  return (
    <section className="card set-section" aria-labelledby={`set-${id}`}>
      <h2 className="h-sec" id={`set-${id}`} style={{ marginTop: 0 }}>{title}</h2>
      {children}
    </section>
  );
}

function Toggle({ id, label, hint, checked, onChange, testid }) {
  return (
    <div className="set-row">
      <label htmlFor={id} className="set-label"><span>{label}</span>{hint && <span className="hint muted">{hint}</span>}</label>
      <input id={id} type="checkbox" role="switch" className="switch" checked={!!checked} onChange={(e) => onChange(e.target.checked)} data-testid={testid} />
    </div>
  );
}

function Segmented({ label, value, options, onChange, testid }) {
  return (
    <div className="set-row" role="radiogroup" aria-label={label} data-testid={testid}>
      <span className="set-label"><span>{label}</span></span>
      <div className="row wrap" style={{ gap: 6 }}>
        {options.map(([v, text]) => (
          <button key={v} type="button" role="radio" aria-checked={value === v} className={`chip ${value === v ? 'on' : ''}`} onClick={() => onChange(v)}>{text}</button>
        ))}
      </div>
    </div>
  );
}

function Offline({ s }) {
  const { list, usage } = useDownloads();
  const [est, setEst] = useState(null);
  const [confirm, setConfirm] = useState(false);
  useEffect(() => {
    if (navigator.storage && navigator.storage.estimate) navigator.storage.estimate().then(setEst).catch(() => {});
  }, [usage]);
  const cap = (Number(s.offlineCap) || 2048) * 1024 * 1024;
  const pct = Math.min(100, (usage / cap) * 100);
  return (
    <Section id="offline" title="Offline and storage">
      {!offlineSupported() && <p className="muted">Offline downloads are not available in this browser (or this page is not served securely).</p>}
      <div className="set-row">
        <label htmlFor="set-cap" className="set-label"><span>Storage limit</span><span className="hint muted">Downloads stop when this is reached</span></label>
        <select id="set-cap" className="select" value={CAPS.some((c) => c[0] === s.offlineCap) ? s.offlineCap : 2048}
          onChange={(e) => updateSettings({ offlineCap: Number(e.target.value) })} data-testid="settings-offline-cap">
          {CAPS.map(([v, t]) => <option key={v} value={v}>{t}</option>)}
        </select>
      </div>
      <div style={{ margin: '8px 0 16px' }}>
        <div className="progress" role="progressbar" aria-label="Offline storage used" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(pct)}><i style={{ width: `${pct}%` }} /></div>
        <p className="muted" style={{ margin: '6px 0 0' }} data-testid="settings-offline-usage">
          {bytes(usage) || '0 B'} of {bytes(cap)} used by {list.length} downloaded {list.length === 1 ? 'track' : 'tracks'}
          {est && est.quota ? ` · Browser storage: ${bytes(est.usage)} of ${bytes(est.quota)}` : ''}
        </p>
      </div>
      {list.length === 0 ? <p className="muted">No downloaded tracks. Use the download option on a track, album or playlist to listen offline.</p> : (
        <ul className="dl-list">
          {list.map((m) => (
            <li key={m.id} className="dl-item">
              <span className="dl-t ell"><b>{(m.track && m.track.title) || `Track ${m.id}`}</b> <span className="muted">{m.track && m.track.artist && m.track.artist.name}</span></span>
              <span className="muted small">{bytes(m.bytes)}</span>
              <button className="icon-btn" aria-label={`Remove download ${(m.track && m.track.title) || m.id}`} onClick={() => askFirst({ title: 'Remove this download?', confirmLabel: 'Remove download', message: `"${(m.track && m.track.title) || 'This song'}" will be removed from this device and won't play offline.`, onConfirm: () => removeDownload(m.id).catch(toastError) })}><Icon name="trash" /></button>
            </li>
          ))}
        </ul>
      )}
      <div className="row" style={{ marginTop: 12 }}>
        <button className="btn btn-danger" disabled={!list.length} onClick={() => setConfirm(true)} data-testid="settings-clear-downloads">Clear all downloads</button>
      </div>
      {confirm && <Confirm title="Clear all downloads" danger confirmLabel="Clear all" message="Remove every downloaded song from this device? Automatic downloads turn off too, so they don't come back. Your library is not affected."
        onClose={() => setConfirm(false)} onConfirm={() => clearAll().then(() => toast('Downloads cleared', 'success')).catch(toastError)} />}
    </Section>
  );
}

function AppSection() {
  const st = useStore(installStore);
  const mode = installMode(st);
  return (
    <Section id="app" title="App">
      {/* inside the Windows app, Songs is already an app: no "install" row there */}
      {!inDesktopApp() && <div className="set-row" data-testid="settings-install">
        <span className="set-label">
          <span>Install Songs</span>
          <span className="hint muted">
            {mode === 'installed' ? 'Installed: Songs opens in its own window from your home screen or app list.'
              : 'Add Songs to your home screen or app list. It opens in its own window and plays in the background.'}
          </span>
        </span>
        {mode === 'prompt' && <button className="btn btn-primary" onClick={() => startInstall()} data-testid="settings-install-btn"><Icon name="download" size={18} /> Install</button>}
        {mode === 'installed' && <span className="row" style={{ gap: 6 }}><Icon name="check" size={18} /> Installed</span>}
      </div>}
      {!inDesktopApp() && mode === 'steps' && <InstallSteps />}
      {!inDesktopApp() && mode === 'none' && <p className="muted">{installSteps()[0]}</p>}
      <AndroidRow />
      <WindowsRow />
    </Section>
  );
}

function WindowsRow() {
  const win = useWindowsApp();
  const update = useWindowsUpdate();
  const have = desktopVersion();
  if (have) {
    // inside the Windows app: which version this is, and a newer one to download when there is one
    return (
      <div className="set-row" data-testid="settings-windows">
        <span className="set-label">
          <span>Windows app</span>
          <span className="hint muted">
            {update
              ? `Version ${have}. Version ${update.version} is out: download it and run it to update. You stay signed in.`
              : `Version ${have}, the newest. Closing the window while a song plays keeps it playing in the tray.`}
          </span>
        </span>
        {update && (
          <a className="btn btn-primary" href={update.url} download data-testid="settings-windows-update">
            <Icon name="download" size={18} /> Download update
          </a>
        )}
      </div>
    );
  }
  if (!win) return null;
  return (
    <div className="set-row" data-testid="settings-windows">
      <span className="set-label">
        <span>Windows app</span>
        <span className="hint muted">Version {win.version}. Songs in its own window on Windows 10 and 11. The music and your library update by themselves.</span>
      </span>
      <WindowsButton className="btn btn-primary" testid="settings-windows-btn" />
    </div>
  );
}

function AndroidRow() {
  const app = useAndroidApp();
  if (!app) return null;
  return (
    <div className="set-row" data-testid="settings-apk">
      <span className="set-label">
        <span>Android app</span>
        <span className="hint muted">Version {app.version_name}. Install it on your Android phone with the Gaia Store app; after that it updates itself.</span>
      </span>
      <StoreButton className="btn btn-primary" testid="settings-apk-btn" />
    </div>
  );
}

function PrivacySection() {
  const [, force] = useState(0);
  const on = privateSession();
  const left = Math.max(0, privateUntil() - Date.now());
  const hours = Math.floor(left / 3600000), mins = Math.round((left % 3600000) / 60000);
  return (
    <Section id="privacy" title="Privacy">
      <Toggle id="set-private" label="Private session" testid="settings-private"
        hint={on ? `On for ${hours ? `${hours} h ` : ''}${mins} min more. Plays on this browser aren't added to your stats.` : "Plays on this browser aren't added to your stats. Ends by itself after 6 hours."}
        checked={on} onChange={(v) => { setPrivateSession(v); force((n) => n + 1); }} />
    </Section>
  );
}

function DataSection() {
  const file = useRef(null);
  const [busy, setBusy] = useState(false);
  const doExport = async () => {
    setBusy(true);
    try {
      const data = await api('/api/me/export');
      const blob = new Blob([typeof data === 'string' ? data : JSON.stringify(data, null, 2)], { type: 'application/json' });
      const a = document.createElement('a');
      a.href = URL.createObjectURL(blob);
      a.download = `songs-export-${new Date().toISOString().slice(0, 10)}.json`;
      document.body.appendChild(a); a.click(); a.remove();
      setTimeout(() => URL.revokeObjectURL(a.href), 2000);
      toast('Export downloaded', 'success');
    } catch (e) { toastError(e); } finally { setBusy(false); }
  };
  const doImport = async (e) => {
    const f = e.target.files && e.target.files[0];
    e.target.value = '';
    if (!f) return;
    setBusy(true);
    try {
      const body = JSON.parse(await f.text());
      await api('/api/me/import', { method: 'POST', body });
      toast('Import complete', 'success');
    } catch (err) {
      toastError(err instanceof SyntaxError ? new Error('That file is not valid JSON.') : err);
    } finally { setBusy(false); }
  };
  return (
    <Section id="data" title="Your data">
      <p className="muted" style={{ marginTop: 0 }}>Export your playlists, likes and settings as a JSON file, or import a previous export.</p>
      <div className="row wrap">
        <button className="btn" onClick={doExport} disabled={busy} data-testid="settings-export"><Icon name="download" size={16} /> Export my data</button>
        <button className="btn" onClick={() => file.current && file.current.click()} disabled={busy} data-testid="settings-import"><Icon name="upload" size={16} /> Import data</button>
        <input ref={file} type="file" accept="application/json,.json" className="sr-only" tabIndex={-1} aria-label="Choose export file to import" onChange={doImport} />
      </div>
    </Section>
  );
}

/** Three quick switches at the top, for what people change most often. */
function QuickToggles({ s, set, transcodes }) {
  const [, force] = useState(0);
  const priv = privateSession();
  const tiles = [
    { id: 'private', label: 'Private session', on: priv, icon: 'shield', flip: () => { setPrivateSession(!priv); force((n) => n + 1); } },
    { id: 'autoplay', label: 'Autoplay', on: s.autoplay !== false, icon: 'radio', flip: () => set({ autoplay: s.autoplay === false }) },
  ];
  if (transcodes) tiles.unshift({ id: 'saver', label: 'Data saver', on: s.quality === 'low', icon: 'offline', flip: () => set({ quality: s.quality === 'low' ? 'auto' : 'low' }) });
  return (
    <div className="quick-toggles" role="group" aria-label="Quick settings" data-testid="settings-quick">
      {tiles.map((t) => (
        <button key={t.id} className={`quick-tile ${t.on ? 'on' : ''}`} aria-pressed={t.on} onClick={t.flip} data-testid={`quick-${t.id}`}>
          <Icon name={t.icon} size={22} /><span>{t.label}</span><small>{t.on ? 'On' : 'Off'}</small>
        </button>
      ))}
    </div>
  );
}

/** Settings, About: the Songs version (one number for the server, the website and the app) and what's new. */
function About() {
  const v = useApi('/api/version');
  const d = v.data;
  const site = typeof __SONGS_VERSION__ !== 'undefined' ? __SONGS_VERSION__ : null;   // eslint-disable-line no-undef
  const built = typeof __SONGS_BUILT_AT__ !== 'undefined' ? __SONGS_BUILT_AT__ : null;  // eslint-disable-line no-undef
  return (
    <Section id="about" title="About">
      <dl className="about-list" data-testid="settings-about">
        <div><dt>Songs</dt><dd data-testid="about-version">{d ? d.version : site || '…'}</dd></div>
        {d && d.date && <div><dt>Released</dt><dd>{dateOnly(d.date)}</dd></div>}
        {built && <div><dt>Website built</dt><dd>{dateOnly(built)}</dd></div>}
        {d && d.android && <div><dt>Android app</dt><dd>{d.android.version_name} (build {d.android.version_code})</dd></div>}
      </dl>
      {d && site && d.version !== site && <p className="muted small">This page is from version {site}. Reload to get {d.version}.</p>}
      {d && d.whats_new && d.whats_new.length > 0 && (
        <>
          <h3 className="h-sec" style={{ fontSize: 16, margin: "14px 0 4px" }}>What's new in {d.version}</h3>
          <ul className="about-new">{d.whats_new.map((x) => <li key={x}>{x}</li>)}</ul>
        </>
      )}
    </Section>
  );
}

export default function Settings() {
  useDocTitle('Settings');
  const s = useStore(settingsStore);
  const transcodes = useStore(authStore, (a) => a.config?.transcoding !== false);
  const set = (patch, theme) => { updateSettings(patch); if (theme) applyTheme(); };
  return (
    <div className="page settings-page">
      <h1 className="h-page">Settings</h1>
      <QuickToggles s={s} set={set} transcodes={transcodes} />

      <AppSection />

      <Section id="appearance" title="Appearance">
        <Segmented label="Density" value={s.density} testid="settings-density" onChange={(v) => set({ density: v }, true)}
          options={[['comfortable', 'Comfortable'], ['compact', 'Compact']]} />
      </Section>

      <Section id="playback" title="Playback">
        <div className="set-row">
          <label htmlFor="set-xfade" className="set-label"><span>Fade between songs</span><span className="hint muted">Each song fades out at the end and the next fades in; songs never overlap</span></label>
          <div className="row" style={{ gap: 10 }}>
            <input id="set-xfade" type="range" min="0" max="12" step="1" value={s.crossfade} className="range"
              aria-valuetext={s.crossfade ? `${s.crossfade} seconds` : 'Off'} onChange={(e) => set({ crossfade: Number(e.target.value) })} data-testid="settings-crossfade" />
            <output htmlFor="set-xfade" style={{ minWidth: 44, textAlign: 'right' }}>{s.crossfade ? `${s.crossfade} s` : 'Off'}</output>
          </div>
        </div>
        <Toggle id="set-gapless" label="Gapless playback" hint="Remove silence between tracks" checked={s.gapless} onChange={(v) => set({ gapless: v })} testid="settings-gapless" />
        <Toggle id="set-autoplay" label="Autoplay" hint="When the queue ends, keep playing similar songs from the library" checked={s.autoplay !== false} onChange={(v) => set({ autoplay: v })} testid="settings-autoplay" />
        <Toggle id="set-norm" label="Normalize volume" hint="Use ReplayGain so tracks play at a similar loudness" checked={s.normalize} onChange={(v) => set({ normalize: v })} testid="settings-normalize" />
        {transcodes ? (
          <div className="set-row">
            <label htmlFor="set-quality" className="set-label"><span>Streaming quality</span></label>
            <select id="set-quality" className="select" value={s.quality} onChange={(e) => set({ quality: e.target.value })} data-testid="settings-quality">
              {QUALITIES.map(([v, t]) => <option key={v} value={v}>{t}</option>)}
            </select>
          </div>
        ) : (
          <div className="set-row">
            <span className="set-label"><span>Streaming quality</span><span className="hint muted">Songs play exactly as they were uploaded</span></span>
          </div>
        )}
      </Section>

      <Offline s={s} />
      <PrivacySection />
      <DataSection />

      <Section id="keys" title="Keyboard shortcuts">
        <button className="btn" onClick={() => setUi({ shortcutsOpen: true })} data-testid="settings-shortcuts"><Icon name="key" size={16} /> Show keyboard shortcuts</button>
      </Section>
      <About />
    </div>
  );
}
