import React, { useEffect, useRef, useState } from 'react';
import { Link, NavLink, useLocation, useNavigate } from 'react-router-dom';
import Icon, { Logo } from '../components/Icon';
import { useStore } from '../lib/store';
import { authStore, logout, netStore, settingsStore, updateSettings, setUi } from '../lib/stores';
import { openMenu } from '../components/ContextMenu';
import { go } from '../lib/nav';
import { coverUrl } from '../lib/api';
import { useDebounced } from '../lib/hooks';
import { useDownloadJobs } from '../lib/offline';
import { installStore, installMode } from '../lib/install';
import { startInstall } from './InstallDialog';

export function Avatar({ user, size = 36 }) {
  const [bad, setBad] = useState(false);
  const initial = (user.display_name || user.email || '?').trim().charAt(0).toUpperCase();
  return <span className="avatar" style={{ width: size, height: size, fontSize: size * 0.42 }}>{user.avatar_id && !bad ? <img src={coverUrl(user.avatar_id, 96)} alt="" onError={() => setBad(true)} /> : initial}</span>;
}

export const NAV = [['/', 'Home', 'home', true], ['/library', 'Library', 'library'], ['/downloads', 'Downloads', 'download']];

export function accountItems(user, theme) {
  const items = [
    { label: 'Account', icon: 'user', onClick: () => go('/account') },
    { label: 'Settings', icon: 'settings', onClick: () => go('/settings') },
    { label: 'Your stats', icon: 'chart', onClick: () => go('/stats') },
    { label: 'Wrapped', icon: 'sparkle', onClick: () => go('/wrapped') },
    { label: 'Activity', icon: 'clock', onClick: () => go('/activity') },
    { label: 'Contribute music', icon: 'upload', onClick: () => go('/contribute') },
  ];
  if (user && user.role === 'admin') items.push({ label: 'Admin', icon: 'shield', onClick: () => go('/admin') });
  items.push({ hr: true },
    { label: theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme', icon: 'moon', onClick: () => updateSettings({ theme: theme === 'dark' ? 'light' : 'dark' }) },
    { label: 'Keyboard shortcuts', icon: 'info', onClick: () => setUi({ shortcutsOpen: true }) },
    ...(installMode() !== 'installed' && installMode() !== 'none' ? [{ label: 'Install app', icon: 'download', onClick: () => startInstall() }] : []),
    { hr: true },
    { label: 'Log out', icon: 'logout', onClick: async () => { await logout(); go('/login'); } });
  return items;
}

/** Download progress for collections, shown in the header so it is visible on every page. */
function DownloadPill() {
  const jobs = Object.values(useDownloadJobs()).filter(Boolean);
  const run = jobs.filter((j) => j.state === 'running');
  if (!jobs.length) return null;
  const done = run.reduce((s, j) => s + (j.done || 0), 0), total = run.reduce((s, j) => s + (j.total || 0), 0);
  const last = jobs[jobs.length - 1];
  const text = run.length ? `Downloading ${done}/${total || '…'}` : last.state === 'done' ? 'Downloaded' : last.state === 'error' ? 'Download stopped' : 'Cancelled';
  return (
    <Link to="/downloads" className={`dl-pill ${run.length ? 'run' : last.state}`} role="status" aria-live="polite" data-testid="download-pill">
      <Icon name={run.length ? 'download' : last.state === 'done' ? 'check' : 'warn'} size={16} /><span>{text}</span>
    </Link>
  );
}

/** One tap to install, shown where the browser says the app can be installed (not once it is). */
function InstallButton() {
  const st = useStore(installStore);
  if (st.installed || !st.canPrompt) return null;
  return (
    <button className="dl-pill install-pill" onClick={() => startInstall()} aria-label="Install Songs as an app" data-testid="install-btn">
      <Icon name="download" size={16} /><span>Install</span>
    </button>
  );
}

export default function Header() {
  const user = useStore(authStore, (s) => s.user);
  const theme = useStore(settingsStore, (s) => s.theme);
  const online = useStore(netStore, (s) => s.online);
  const nav = useNavigate();
  const loc = useLocation();
  const onSearch = loc.pathname === '/search';
  const [q, setQ] = useState(onSearch ? new URLSearchParams(loc.search).get('q') || '' : '');
  const dq = useDebounced(q, 250);
  const first = useRef(true);
  useEffect(() => { if (!onSearch) setQ(''); else setQ(new URLSearchParams(loc.search).get('q') || ''); }, [onSearch]); // eslint-disable-line
  useEffect(() => {
    if (first.current) { first.current = false; return; }
    const cur = new URLSearchParams(window.location.search).get('q') || '';
    if (dq === cur && window.location.pathname === '/search') return;
    if (!dq && window.location.pathname !== '/search') return;
    nav(`/search${dq ? `?q=${encodeURIComponent(dq)}` : ''}`, { replace: window.location.pathname === '/search' });
  }, [dq]); // eslint-disable-line

  const deep = !['/', '/search', '/library', '/downloads', '/account'].includes(loc.pathname);
  return (
    <header className="top" data-testid="topbar">
      <div className="top-row">
        {deep && <button className="icon-btn back-btn" aria-label="Go back" onClick={() => (window.history.state?.idx > 0 ? nav(-1) : nav('/'))} data-testid="nav-back"><Icon name="back" /></button>}
        <Link to="/" className="brand"><Logo /></Link>
        <form className="srch" role="search" onSubmit={(e) => { e.preventDefault(); nav(`/search?q=${encodeURIComponent(q)}`); }}>
          <Icon name="search" />
          <label htmlFor="global-search" className="sr-only">Search songs, artists, albums and playlists</label>
          <input id="global-search" type="search" placeholder="Find a song, artist or album" value={q} onChange={(e) => setQ(e.target.value)} autoComplete="off" data-testid="search-input"
            onFocus={() => { if (!onSearch) nav('/search'); }} />
          <kbd aria-hidden="true">/</kbd>
        </form>
        <nav className="seg" aria-label="Main" data-testid="main-nav">
          {NAV.map(([to, label, icon, end]) => (
            <NavLink key={to} to={to} end={end} className={({ isActive }) => `sg ${isActive ? 'on' : ''}`}><Icon name={icon} size={18} /><span>{label}</span></NavLink>
          ))}
        </nav>
        <div className="top-end">
          {!online && <Link to="/downloads" className="off-pill" role="status" data-testid="offline-pill"><Icon name="offline" size={16} /><span>Offline</span></Link>}
          <DownloadPill />
          <InstallButton />
          <button className="acct" aria-label="Account menu" aria-haspopup="menu" onClick={(e) => openMenu(e, accountItems(user, theme), { anchor: true, alignRight: true })} data-testid="account-menu">
            {user ? <Avatar user={user} /> : <Icon name="user" />}
          </button>
        </div>
      </div>
    </header>
  );
}
