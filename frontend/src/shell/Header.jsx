import React, { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { Link, NavLink, useLocation, useNavigate } from 'react-router-dom';
import Icon, { Logo } from '../components/Icon';
import { useStore } from '../lib/store';
import { authStore, logout, netStore, setUi } from '../lib/stores';
import { openMenu, openDialog } from '../components/ContextMenu';
import { go, primarySection } from '../lib/nav';
import { coverUrl } from '../lib/api';
import { useDownloadJobs } from '../lib/offline';
import { installStore, installMode, detectPlatform } from '../lib/install';
import { startInstall, useAndroidApp, storeLink, openStore } from './InstallDialog';
import { inDesktopApp, onWindowsBrowser, desktopUpdate } from '../lib/desktop';

export function Avatar({ user, size = 36 }) {
  const [bad, setBad] = useState(false);
  useEffect(() => setBad(false), [user.avatar_id]);
  const initial = (user.display_name || user.email || '?').trim().charAt(0).toUpperCase();
  return <span className="avatar" style={{ width: size, height: size, fontSize: size * 0.42 }}>{user.avatar_id && !bad ? <img src={coverUrl(user.avatar_id, 96)} alt="" onError={() => setBad(true)} /> : initial}</span>;
}

export const NAV = [['/', 'Home', 'home', true], ['/library', 'Library', 'library'], ['/downloads', 'Downloads', 'download']];

export function accountItems(user) {
  const touch = typeof window !== 'undefined' && window.matchMedia?.('(pointer: coarse)').matches;
  const android = detectPlatform().android && authStore.get().config?.android;
  const items = [
    // no "Account" row of its own: the profile at the top of the menu opens it (as in the app's drawer)
    ...(user ? [] : [{ label: 'Account', icon: 'user', onClick: () => go('/account') }]),
    { label: 'Settings', icon: 'settings', onClick: () => go('/settings') },
    { label: 'Your stats', icon: 'chart', onClick: () => go('/stats') },
    ...((authStore.get().config?.wrapped_years || []).length ? [{ label: 'Wrapped', icon: 'sparkle', onClick: () => go('/wrapped') }] : []),
    { label: 'Activity', icon: 'clock', onClick: () => go('/activity') },
  ];
  if (user && user.role === 'admin') items.push({ label: 'Admin', icon: 'shield', onClick: () => go('/admin') });
  items.push({ hr: true },
    // no keyboard on a phone: the shortcuts would only be noise there
    ...(touch ? [] : [{ label: 'Keyboard shortcuts', icon: 'info', onClick: () => setUi({ shortcutsOpen: true }) }]),
    // on Android with the app available, the APK is the one way to install (two download rows looked the same)
    ...(!android && !inDesktopApp() && installMode() !== 'installed' && installMode() !== 'none' ? [{ label: 'Install app', icon: 'download', onClick: () => startInstall() }] : []),
    ...(authStore.get().config.windows && onWindowsBrowser() ? [{ label: 'Get the Windows app', icon: 'download', onClick: () => { window.location.href = authStore.get().config.windows.url; } }] : []),
    ...(desktopUpdate(authStore.get().config.windows) ? [{ label: 'Update the Windows app', icon: 'download', onClick: () => { window.location.href = authStore.get().config.windows.url; } }] : []),
    ...(authStore.get().config.android ? [{ label: 'Get the Android app', icon: 'download', onClick: () => { openStore(); } }] : []),
    { hr: true },
    { label: 'Log out', icon: 'logout', onClick: async () => { await logout(); go('/login'); } });
  return items;
}

/** The top of the account menu: the picture and name, opening the account page (like the app's drawer). */
export function accountProfile(user) {
  if (!user) return null;
  return { node: <Avatar user={user} size={44} />, name: user.display_name || user.email, sub: 'View profile', onClick: () => go('/account') };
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
    <Link to="/downloads" className={`dl-pill ${run.length ? 'run' : last.state}`} role="status" aria-live="polite" aria-label={text} title={text} data-testid="download-pill">
      <Icon name={run.length ? 'download' : last.state === 'done' ? 'check' : 'warn'} size={16} /><span>{text}</span>
    </Link>
  );
}

/** One tap to the Android app in the Gaia Store, on Android phones (not inside the installed web app). */
function ApkPill() {
  const app = useAndroidApp();
  const st = useStore(installStore);
  if (!app || st.installed || !detectPlatform().android) return null;
  return (
    <a className="dl-pill install-pill" href={storeLink(app)} aria-label="Get the Songs Android app on Gaia Store" data-testid="apk-pill">
      <Icon name="download" size={16} /><span>Get app</span>
    </a>
  );
}

function InstallButton() {
  const st = useStore(installStore);
  const app = useAndroidApp();
  if (st.installed || !st.canPrompt) return null;
  // On Android with the app available, the APK pill is the one way in: two download icons side by side (their
  // labels are hidden on phones) looked like the same button twice.
  if (app && detectPlatform().android) return null;
  return (
    <button className="dl-pill install-pill" onClick={() => startInstall()} aria-label="Install Songs as an app" data-testid="install-btn">
      <Icon name="download" size={16} /><span>Install</span>
    </button>
  );
}

const TAB_TITLES = { '/search': 'Search', '/library': 'Your Library', '/downloads': 'Downloads' };

/** Library's create menu (the + in the phone's top bar and the New button on wide screens). */
export function libraryCreateMenu(e) {
  openMenu(e, [
    { label: 'Create a playlist', icon: 'plus', onClick: () => openDialog('playlistEdit', { onSaved: (p) => go(`/playlist/${p.id || p.playlist?.id}`) }) },
    { label: 'Import M3U playlist', icon: 'upload', onClick: () => openDialog('importM3U') },
  ], { anchor: true });
}

export default function Header() {
  const user = useStore(authStore, (s) => s.user);
  const online = useStore(netStore, (s) => s.online);
  const nav = useNavigate();
  const loc = useLocation();
  const onSearch = loc.pathname === '/search';
  const [q, setQ] = useState(onSearch ? new URLSearchParams(loc.search).get('q') || '' : '');
  const searchTimer = useRef(null);
  useLayoutEffect(() => {
    clearTimeout(searchTimer.current);
    setQ(onSearch ? new URLSearchParams(loc.search).get('q') || '' : '');
    return () => clearTimeout(searchTimer.current);
  }, [loc.pathname, loc.search, onSearch]);
  useEffect(() => {
    const cancelForNavigation = (event) => {
      const link = event.target.closest?.('a[href]');
      if (link && link.origin === window.location.origin && link.href !== window.location.href) {
        clearTimeout(searchTimer.current);
      }
    };
    document.addEventListener('pointerdown', cancelForNavigation, true);
    document.addEventListener('click', cancelForNavigation, true);
    return () => {
      document.removeEventListener('pointerdown', cancelForNavigation, true);
      document.removeEventListener('click', cancelForNavigation, true);
    };
  }, []);
  const search = (value) => {
    clearTimeout(searchTimer.current);
    nav(`/search${value ? `?q=${encodeURIComponent(value)}` : ''}`, { replace: onSearch });
  };
  const changeSearch = (value) => {
    setQ(value);
    clearTimeout(searchTimer.current);
    const origin = window.location.href;
    searchTimer.current = setTimeout(() => {
      if (window.location.href === origin) search(value);
    }, 250);
  };

  const deep = !['/', '/search', '/library', '/downloads'].includes(loc.pathname);
  // Phones: the tabs other than Home get the app's top bar: the tab's name on the left and the profile picture on the right
  // (and on Your Library a + to create). Home keeps the logo; song-list pages only the back button.
  const tabTitle = TAB_TITLES[loc.pathname];
  // Song-list pages (playlists, albums, Liked Songs, All songs...) start with their cover on phones, like the app:
  // just the back button and the profile picture above it, no logo or search bar.
  const list = /^\/(songs|liked|album|artist|playlist(?!\/join)|genre|mix)(\/|$)/.test(loc.pathname);
  return (
    <header className={`top ${list ? 'on-list' : ''} ${tabTitle ? `on-tab tab-${loc.pathname.slice(1)}` : ''}`} data-testid="topbar">
      <div className="top-row">
        {/* the page's own heading stays the h1 (hidden on phones); this is the app-style name in the bar */}
        {tabTitle && <p className="app-title" aria-hidden="true" data-testid="app-title">{tabTitle}</p>}
        {loc.pathname === '/library' && <button className="icon-btn app-plus" aria-label="Create" aria-haspopup="menu" onClick={libraryCreateMenu} data-testid="app-create"><Icon name="plus" size={26} /></button>}
        {deep && <button className="icon-btn back-btn" aria-label="Go back" onClick={() => (window.history.state?.idx > 0 ? nav(-1) : nav('/'))} data-testid="nav-back"><Icon name="back" /></button>}
        <Link to="/" className="brand"><Logo /></Link>
        <form className="srch" role="search" onSubmit={(e) => { e.preventDefault(); search(q); }}>
          <Icon name="search" />
          <label htmlFor="global-search" className="sr-only">Search songs, artists, albums and playlists</label>
          <input id="global-search" type="search" placeholder="Search your library" value={q} onChange={(e) => changeSearch(e.target.value)} autoComplete="off" data-testid="search-input"
            onFocus={() => { if (!onSearch) nav('/search'); }} />
          <kbd aria-hidden="true">/</kbd>
        </form>
        <nav className="seg" aria-label="Main" data-testid="main-nav">
          {NAV.map(([to, label, icon, end]) => (
            <NavLink key={to} to={to} end={end} className={({ isActive }) => `sg ${isActive || primarySection(loc.pathname) === to ? 'on' : ''}`}><Icon name={icon} size={18} /><span>{label}</span></NavLink>
          ))}
        </nav>
        <div className="top-end">
          {!online && <Link to="/downloads" className="off-pill" role="status" aria-label="Offline" title="Offline" data-testid="offline-pill"><Icon name="offline" size={16} /><span>Offline</span></Link>}
          <DownloadPill />
          <InstallButton />
          <ApkPill />
          <button className="acct" aria-label="Account menu" aria-haspopup="menu" onClick={(e) => openMenu(e, accountItems(user), { anchor: true, alignRight: true, profile: accountProfile(user) })} data-testid="account-menu">
            {user ? <Avatar user={user} /> : <Icon name="user" />}
          </button>
        </div>
      </div>
    </header>
  );
}
