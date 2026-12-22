import React, { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { uiStore, authStore } from '../lib/stores';
import { useStore } from '../lib/store';
import { isLiked, toggleLike } from '../lib/likes';
import { addToQueue, playTracks } from '../player/sync';
import { jamStore } from '../lib/jam';
import Cover from './Cover';
import { go } from '../lib/nav';
import Icon from './Icon';
import { downloadTrack, isDownloaded, removeDownload, offlineSupported } from '../lib/offline';
import { toast, toastError } from '../lib/stores';
import { del, get } from '../lib/api';

export function openDialog(kind, props = {}) { uiStore.set({ dialog: { kind, props }, menu: null }); }
export function closeDialog() { uiStore.set({ dialog: null }); }
/** Ask before anything that removes, deletes or can't be undone: a warning with Cancel and a red button that does it. */
export function askFirst({ title, message, confirmLabel = 'Remove', onConfirm }) { openDialog('confirm', { title, message, confirmLabel, onConfirm }); }
export function closeMenu() { if (uiStore.get().menu) uiStore.set({ menu: null }); }

export function openMenu(e, items, opts = {}) {
  e.preventDefault();
  e.stopPropagation();
  let x = e.clientX, y = e.clientY;
  if ((!x && !y) || opts.anchor) {
    const r = e.currentTarget.getBoundingClientRect();
    x = opts.alignRight ? r.right - 220 : r.left; y = r.bottom;
  }
  uiStore.set({ menu: { x, y, items, song: items.song || null, profile: opts.profile || null, title: items.song || opts.profile ? null : (opts.title || null), returnFocus: document.activeElement } });
}

/** Opens a menu at a point, for a menu that follows another one (the first one's event is gone by then). */
export function openMenuAt(x, y, items, opts = {}) {
  uiStore.set({ menu: { x: Math.max(8, x), y, items, song: items.song || null, title: opts.title || null, returnFocus: document.activeElement } });
}

/** Phones and small windows get the menu as a sheet along the bottom of the screen, not a popup by the button. */
export function menuAsSheet(win = typeof window !== 'undefined' ? window : null) {
  return !!(win && win.matchMedia && win.matchMedia('(max-width: 759px)').matches);
}

/** Where a popup menu goes: next to the point asked for, kept fully on screen. */
export function menuPosition(x, y, w, h, vw, vh, pad = 8) {
  return { left: Math.max(pad, Math.min(x, vw - w - pad)), top: Math.max(pad, Math.min(y, vh - h - pad)) };
}

/** Shares a song with the phone's share sheet, or copies its link where there is none. The link opens the song. */
export async function shareTrack(track) {
  const names = artistNames(track);
  const url = `${window.location.origin}/track/${track.id}`;
  const text = names ? `${track.title} by ${names}` : track.title;
  try {
    if (navigator.share) { await navigator.share({ title: track.title, text, url }); return; }
    await navigator.clipboard.writeText(`${text}\n${url}`);
    toast('Link copied');
  } catch (e) { if (e && e.name !== 'AbortError') toast('Could not share this song'); }
}

export function artistNames(track) {
  return (track.artists && track.artists.length ? track.artists : track.artist ? [track.artist] : []).map((a) => a.name).filter(Boolean).join(', ');
}

/** Song radio: the song, then songs like it. */
export async function startRadio(track) {
  try {
    const r = await get(`/api/tracks/${track.id}/radio`);
    if (r && r.items && r.items.length) { playTracks(r.items, 0); toast(`Playing ${r.name}`); }
  } catch (e) { toastError(e); }
}

/** The menu for one song. The same order everywhere (lists, the player, cards), like a phone music app:
 *  what you do with the song first, then where it leads, then saving it. */
export function trackMenuItems(track, ctx = {}) {
  const user = authStore.get().user;
  const liked = isLiked(track);
  const artists = track.artists && track.artists.length ? track.artists : track.artist ? [track.artist] : [];
  const items = [
    { label: 'Share', icon: 'share', onClick: () => shareTrack(track) },
    { label: liked ? 'Remove from Liked Songs' : 'Save to Liked Songs', icon: liked ? 'heart-fill' : 'heart', onClick: () => toggleLike(track) },
    { label: 'Add to playlist', icon: 'plus', onClick: () => openDialog('addToPlaylist', { tracks: [track] }) },
  ];
  if (ctx.playlist && ctx.entryId != null) {
    items.push({
      label: 'Remove from this playlist', icon: 'minus',
      onClick: () => askFirst({ title: 'Remove from this playlist?', confirmLabel: 'Remove', message: `"${track.title}" will be taken out of this playlist.`,
        onConfirm: async () => { try { await del(`/api/playlists/${ctx.playlist}/tracks/${ctx.entryId}`); toast('Removed from playlist'); ctx.onChanged && ctx.onChanged(); } catch (e) { toastError(e); } } }),
    });
    if (ctx.moveUp) items.push({ label: 'Move up', icon: 'chevup', onClick: ctx.moveUp });
    if (ctx.moveDown) items.push({ label: 'Move down', icon: 'chevdown', onClick: ctx.moveDown });
  }
  items.push(
    { label: 'Play next', icon: 'queue', onClick: () => addToQueue([track], true) },
    { label: 'Add to queue', icon: 'list', onClick: () => addToQueue([track], false) },
    { label: 'Go to queue', icon: 'queue', onClick: () => uiStore.set({ rightPanel: 'queue', npOpen: false, menu: null }) },
    { hr: true },
  );
  if (track.album) items.push({ label: 'Go to album', icon: 'album', onClick: () => go(`/album/${track.album.id}`) });
  artists.forEach((a) => items.push({ label: artists.length > 1 ? `Go to artist: ${a.name}` : 'Go to artist', icon: 'user', onClick: () => go(`/artist/${a.id}`) }));
  items.push({ label: 'Start song radio', icon: 'radio', onClick: () => startRadio(track) });
  if (!jamStore.get().active) items.push({ label: 'Start a Jam', icon: 'people', onClick: () => openDialog('jam') });
  if (ctx.sleep) items.push({ label: 'Sleep timer', icon: 'moon', onClick: ctx.sleep });
  items.push({ label: 'View song credits', icon: 'info', onClick: () => openDialog('trackInfo', { track }) }, { hr: true });
  if (isDownloaded(track.id)) items.push({ label: 'Remove download', icon: 'offline', onClick: () => askFirst({ title: 'Remove this download?', confirmLabel: 'Remove download', message: `"${track.title}" will be removed from this device and won't play offline.`, onConfirm: () => removeDownload(track.id).then(() => toast('Download removed')) }) });
  else if (offlineSupported()) items.push({ label: 'Download for offline', icon: 'download', onClick: async () => { try { toast('Downloading…'); await downloadTrack(track, undefined); toast(`"${track.title}" is ready offline`, 'success'); } catch (e) { toastError(e); } } });
  const cfg = authStore.get().config || {};
  if (user && (user.role === 'admin' || cfg.downloads !== false)) {
    items.push({ label: 'Save file to this device', icon: 'save', onClick: () => {
      const a = document.createElement('a');
      a.href = `/api/tracks/${track.id}/download`; a.download = '';
      document.body.appendChild(a); a.click(); a.remove();
    } });
  }
  if (user && user.role === 'admin') items.push({ label: 'Edit in admin', icon: 'edit', onClick: () => go(`/admin/tracks?edit=${track.id}`) });
  items.song = track;          // the menu shows the song at its top
  return items;
}

export default function ContextMenu() {
  const menu = useStore(uiStore, (s) => s.menu);
  const ref = useRef(null);
  const [pos, setPos] = useState({ left: 0, top: 0 });
  const sheet = !!menu && menuAsSheet();
  useLayoutEffect(() => {
    if (!menu || !ref.current) return;
    if (!sheet) {
      // offsetWidth/Height report the final dimensions even during the opening scale animation.
      // The visual viewport is what is really on screen (the address bar and on-screen keyboard excluded).
      const vv = window.visualViewport;
      const vw = Math.min(window.innerWidth, document.documentElement.clientWidth || window.innerWidth, vv ? vv.width : Infinity);
      const vh = Math.min(window.innerHeight, vv ? vv.height : Infinity);
      const { offsetWidth, offsetHeight } = ref.current;
      setPos(menuPosition(menu.x, menu.y, offsetWidth, offsetHeight, vw, vh));
    }
    const first = ref.current.querySelector('button, a');
    first && first.focus({ preventScroll: true });
  }, [menu, sheet]);
  useEffect(() => {
    if (!menu) return undefined;
    const close = () => { closeMenu(); };
    const onKey = (e) => {
      if (e.key === 'Escape') { closeMenu(); menu.returnFocus && menu.returnFocus.focus && menu.returnFocus.focus(); }
      if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
        e.preventDefault();
        const els = [...(ref.current?.querySelectorAll('button') || [])];
        if (!els.length) return;
        const i = els.indexOf(document.activeElement);
        els[(i + (e.key === 'ArrowDown' ? 1 : -1) + els.length) % els.length].focus();
      }
    };
    // A tap on the sheet's backdrop closes it on click instead, so the tap doesn't fall through to the page.
    const onDown = (e) => { if (ref.current && !ref.current.contains(e.target) && !(e.target.closest && e.target.closest('.menu-back'))) close(); };
    window.addEventListener('keydown', onKey);
    window.addEventListener('pointerdown', onDown);
    window.addEventListener('blur', close);
    window.addEventListener('resize', close);
    return () => { window.removeEventListener('keydown', onKey); window.removeEventListener('pointerdown', onDown); window.removeEventListener('blur', close); window.removeEventListener('resize', close); };
  }, [menu]);
  if (!menu) return null;
  const items = menu.items.map((it, i) => it.hr ? <hr key={i} /> : it.header ? <div className="grp" key={i}>{it.header}</div> : (
    <button key={i} role="menuitem" onClick={() => { closeMenu(); it.onClick && it.onClick(); }}>
      {it.icon && <Icon name={it.icon} size={18} />}<span>{it.label}</span>
    </button>
  ));
  // the account menu starts with the person: picture, name and "View profile" (the "Account" row of before)
  const profile = menu.profile ? (
    <button role="menuitem" className="menu-profile" aria-label={`Account: ${menu.profile.name}, view profile`} data-testid="menu-profile"
      onClick={() => { closeMenu(); menu.profile.onClick(); }}>
      {menu.profile.node}
      <span className="menu-profile-text"><b className="ell">{menu.profile.name}</b><small className="muted">{menu.profile.sub}</small></span>
    </button>
  ) : null;
  const song = menu.song ? (
    <div className="menu-song" data-testid="menu-song">
      <Cover id={menu.song.cover_id} color={menu.song.color} size={96} className="menu-song-cover" label={menu.song.title} />
      <div className="menu-song-text"><div className="ell">{menu.song.title}</div><div className="muted ell">{[artistNames(menu.song), menu.song.album && menu.song.album.title].filter(Boolean).join(' · ')}</div></div>
    </div>
  ) : null;
  if (sheet) {
    return (
      <>
        <div className="menu-back" aria-hidden="true" onClick={(e) => { e.preventDefault(); e.stopPropagation(); closeMenu(); }} data-testid="menu-backdrop" />
        <div className="menu sheet" role="menu" aria-label={menu.title || (menu.song && menu.song.title) || 'Options'} ref={ref} data-testid="context-menu">
          <div className="menu-grab" aria-hidden="true" />
          {menu.title && <div className="menu-title ell">{menu.title}</div>}
          {profile}{song}
          {items}
        </div>
      </>
    );
  }
  return (
    <div className="menu" role="menu" aria-label={menu.title || (menu.song && menu.song.title) || undefined} ref={ref} style={{ left: pos.left, top: pos.top }} data-testid="context-menu">
      {profile}{song}
      {items}
    </div>
  );
}
