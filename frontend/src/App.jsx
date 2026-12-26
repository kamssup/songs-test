import React, { Suspense, lazy, useEffect, useRef } from 'react';
import { Navigate, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import { useStore } from './lib/store';
import { authStore, loadAuth, uiStore, setUi, netStore } from './lib/stores';
import { warmOfflineCopies } from './lib/warm';
import { setNavigate } from './lib/nav';
import { startPlayer, stopPlayer, playerStore } from './player/sync';
import { syncAutoDownloads } from './lib/offline';
import { get } from './lib/api';
import { hashColor } from './lib/fmt';
import { useMedia } from './lib/hooks';
import Header from './shell/Header';
import TabBar from './shell/TabBar';
import ShortcutsDialog from './shell/ShortcutsDialog';
import InstallDialog from './shell/InstallDialog';
import useHotkeys from './shell/useHotkeys';
import PlayerBar from './components/PlayerBar';
import OnAir from './components/OnAir';
import NowPlaying from './components/NowPlaying';
import DevicePicker from './components/DevicePicker';
import ContextMenu from './components/ContextMenu';
import Dialogs from './components/Dialogs';
import Toasts from './components/Toasts';
import { Empty, SkeletonRows } from './components/States';
import { Login, Register, Forgot, ResetPassword } from './pages/Auth';
import { Privacy, Terms } from './pages/Legal';
import Home from './pages/Home';
import Search from './pages/Search';
import Library, { SongsPage } from './pages/Library';
import { Album, Artist, Playlist, Liked, Genre } from './pages/Detail';
import Account from './pages/Account';
import Settings from './pages/Settings';
import Stats from './pages/Stats';
import Wrapped from './pages/Wrapped';
import Track from './pages/Track';
import PlaylistJoin from './pages/PlaylistJoin';
import Activity from './pages/Activity';
import JamJoin from './pages/JamJoin';
import Downloads from './pages/Downloads';

const AdminRoutes = lazy(() => import('./pages/admin/AdminRoutes'));

function NotFound() {
  return <div className="page"><Empty icon="warn" title="Page not found">That page does not exist.</Empty></div>;
}

function Shell() {
  const loc = useLocation();
  const user = useStore(authStore, (s) => s.user);
  const rp = useStore(uiStore, (s) => s.rightPanel);
  const hdr = useStore(uiStore, (s) => s.headerColor);
  const shortcuts = useStore(uiStore, (s) => s.shortcutsOpen);
  const installOpen = useStore(uiStore, (s) => s.installOpen);
  const amb = useStore(playerStore, (s) => { const t = s.state?.track; return t ? (t.color || hashColor(String(t.album?.id ?? t.cover_id ?? t.id))) : null; });
  const wide = useMedia('(min-width: 1180px)');
  const scroller = useRef(null);
  useHotkeys();
  // Coming back online after opening the app offline: check the session again and pick up server state.
  const online = useStore(netStore, (s) => s.online);
  const wasOffline = useRef(!online);
  useEffect(() => { if (online && wasOffline.current) loadAuth(); wasOffline.current = !online; }, [online]);
  useEffect(() => {
    if (scroller.current) scroller.current.scrollTop = 0;
    setUi({ npOpen: false, menu: null, deviceMenu: false, ...(wide ? {} : { rightPanel: null }) });
  }, [loc.pathname]);
  const isAdmin = user && user.role === 'admin';
  const roomy = loc.pathname.startsWith('/admin') || loc.pathname.startsWith('/wrapped');
  const side = wide && !roomy;
  const style = { ...(amb ? { '--amb': amb } : {}), ...(hdr ? { '--hdr': hdr } : {}) };
  return (
    <div className={`app ${side ? 'with-side' : ''} ${amb ? '' : 'no-track'}`} style={style}>
      <a className="skip" href="#main">Skip to content</a>
      <div className="main-scroll" ref={scroller}>
        <Header />
        <div className="frame">
          <main className="main" id="main" tabIndex={-1}>
            <Routes>
              <Route path="/" element={<Home />} />
              <Route path="/search" element={<Search />} />
              <Route path="/library" element={<Library />} />
              <Route path="/songs" element={<SongsPage />} />
              <Route path="/liked" element={<Liked />} />
              <Route path="/downloads" element={<Downloads />} />
              <Route path="/album/:id" element={<Album />} />
              <Route path="/track/:id" element={<Track />} />
              <Route path="/playlist/join/:code" element={<PlaylistJoin />} />
              <Route path="/artist/:id" element={<Artist />} />
              <Route path="/playlist/liked" element={<Navigate to="/liked" replace />} />
              <Route path="/playlist/:id" element={<Playlist />} />
              <Route path="/genre/:name" element={<Genre />} />
              <Route path="/account" element={<Account />} />
              <Route path="/settings" element={<Settings />} />
              <Route path="/stats" element={<Stats />} />
              <Route path="/wrapped" element={<Wrapped />} />
              <Route path="/activity" element={<Activity />} />
              <Route path="/jam/:code" element={<JamJoin />} />
              <Route path="/admin/*" element={isAdmin ? <Suspense fallback={<div className="page"><SkeletonRows /></div>}><AdminRoutes /></Suspense> : <div className="page"><Empty icon="shield" title="Admins only">You do not have access to this area.</Empty></div>} />
              <Route path="*" element={<NotFound />} />
            </Routes>
          </main>
          {side && <OnAir />}
        </div>
      </div>
      {!side && rp && <><div className="sheet-back" aria-hidden="true" onClick={() => setUi({ rightPanel: null })} /><OnAir sheet /></>}
      <PlayerBar><TabBar /></PlayerBar>
      <NowPlaying />
      <DevicePicker />
      <ContextMenu />
      <Dialogs />
      {shortcuts && <ShortcutsDialog />}
      {installOpen && <InstallDialog />}
    </div>
  );
}

function Gate() {
  const { loaded, user } = useStore(authStore, (s) => ({ loaded: s.loaded, user: s.user }));
  const loc = useLocation();
  useEffect(() => {
    if (!user) return undefined;
    startPlayer();
    return undefined;
  }, [user]);
  useEffect(() => { if (loaded && !user) stopPlayer(); }, [loaded, user]);
  // Playlists with auto-download on: download their new songs at start, after library changes and when back online.
  useEffect(() => {
    if (!user) return undefined;
    let t = 0;
    const soon = (ms = 2500) => { clearTimeout(t); t = setTimeout(() => { syncAutoDownloads((u) => get(u)).catch(() => {}); }, ms); };
    soon(5000);
    const on = () => soon();
    window.addEventListener('gs:library', on); window.addEventListener('gs:likes', on); window.addEventListener('online', on);
    return () => { clearTimeout(t); window.removeEventListener('gs:library', on); window.removeEventListener('gs:likes', on); window.removeEventListener('online', on); };
  }, [user]);
  // A copy of Home, the playlists and lyrics for offline: a little after start, after changes, when back online.
  useEffect(() => {
    if (!user) return undefined;
    let t = 0;
    const soon = (ms = 4000, force = true) => { clearTimeout(t); t = setTimeout(() => { warmOfflineCopies({ force }); }, ms); };
    soon(8000, false);
    const on = () => soon();
    window.addEventListener('gs:library', on); window.addEventListener('online', on);
    return () => { clearTimeout(t); window.removeEventListener('gs:library', on); window.removeEventListener('online', on); };
  }, [user]);
  // Only on a first visit (no account kept in this browser yet): the Songs mark for the moment the server takes.
  if (!loaded) return <div className="boot" role="status" aria-label="Opening Songs"><img src="/favicon.svg?v=5" alt="" width="64" height="64" /></div>;
  if (!user) return <Navigate to={`/login${loc.pathname !== '/' ? `?next=${encodeURIComponent(loc.pathname + loc.search)}` : ''}`} replace />;
  return <Shell />;
}

export default function App() {
  const nav = useNavigate();
  useEffect(() => { setNavigate((p) => nav(p)); }, [nav]);
  useEffect(() => { loadAuth(); }, []);
  useEffect(() => {
    const f = () => authStore.set({ user: null });
    window.addEventListener('gs:unauthorized', f);
    return () => window.removeEventListener('gs:unauthorized', f);
  }, []);
  return (
    <>
      <Routes>
        <Route path="/login" element={<Login />} />
        <Route path="/register" element={<Register />} />
        <Route path="/forgot-password" element={<Forgot />} />
        <Route path="/reset-password" element={<ResetPassword />} />
        <Route path="/privacy" element={<Privacy />} />
        <Route path="/terms" element={<Terms />} />
        <Route path="/*" element={<Gate />} />
      </Routes>
      <Toasts />
    </>
  );
}
