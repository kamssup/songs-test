import React, { useEffect, useRef } from 'react';
import { Link } from 'react-router-dom';
import Cover from './Cover';
import Icon from './Icon';
import { useStore } from '../lib/store';
import { uiStore, setUi } from '../lib/stores';
import { playerStore, next, prev } from '../player/sync';
import { hashColor } from '../lib/fmt';
import { openMenu, openMenuAt, trackMenuItems } from './ContextMenu';
import Lyrics from './Lyrics';
import { SeekBar, Transport, VolumeControl, LikeButton, ConnectButton, ArtistLinks, SleepButton, sleepItems } from './PlayerParts';
import { useMedia } from '../lib/hooks';
import { useSwipe } from '../lib/swipe';
import JamButton from './JamButton';
import { JamPill } from './Jam';
import { openJam } from '../lib/jam';

// Caption under an icon in the phone action row (hidden on desktop, where the button's own label is enough).
const Cap = ({ children }) => <span className="np-act-label" aria-hidden="true">{children}</span>;

export default function NowPlaying() {
  const open = useStore(uiStore, (s) => s.npOpen);
  const s = useStore(playerStore, (x) => x.state);
  const rp = useStore(uiStore, (x) => x.rightPanel);
  const phone = useMedia('(max-width: 759px)');
  const t = s?.track;
  const ref = useRef(null);
  const lyrRef = useRef(null);
  const close = () => setUi({ npOpen: false });
  // Phones: swipe down on the header to close, left or right on the artwork to change track.
  const headSwipe = useSwipe({ down: close }, { ignore: 'button' });
  const artSwipe = useSwipe({ left: () => next(), right: () => prev() });
  useEffect(() => {
    if (!open) return undefined;
    const onKey = (e) => {
      if (e.key !== 'Escape') return;
      const u = uiStore.get();
      if (u.menu || u.dialog || u.deviceMenu) return;
      if (u.rightPanel && window.matchMedia('(max-width: 759px)').matches) { setUi({ rightPanel: null }); return; }
      close();
    };
    window.addEventListener('keydown', onKey);
    ref.current && ref.current.querySelector('button')?.focus();
    return () => window.removeEventListener('keydown', onKey);
  }, [open]);
  useEffect(() => { if (open && !t) close(); }, [open, t]);
  if (!open || !t) return null;
  // On a phone the queue opens as a sheet over this view; on a computer it opens in the side panel.
  const openQueue = () => (phone ? setUi({ rightPanel: 'queue' }) : setUi({ rightPanel: rp === 'queue' ? null : 'queue', npOpen: false }));
  const lyrics = (
    <section className="np-lyr" ref={lyrRef} aria-label="Lyrics">
      <h2 className="np-lyr-h">Lyrics</h2>
      <Lyrics track={t} />
    </section>
  );
  // Autoplay and songs added to the queue aren't part of the album or playlist that started playing.
  const src = (s.queue || [])[s.queue_index]?.source;
  const from = src === 'autoplay' ? (s.context?.title ? `Songs like ${s.context.title}` : 'Songs like what you played')
    : src === 'queue' ? 'Your queue' : (s.context?.title || t.album?.title || 'Your queue');
  // the app's wording: "Playing from your library" over "All songs"
  const fromLabel = src === 'autoplay' ? 'Autoplay' : s.context?.type === 'library' ? 'Playing from your library' : 'Playing from';
  const stage = (
    <>
      <div className="np-top" {...(phone ? headSwipe : {})}>
        <button className="icon-btn" onClick={close} aria-label="Close now playing"><Icon name="chevdown" size={26} /></button>
        <div className="np-from"><small>{fromLabel}</small><b className="ell">{from}</b><JamPill onOpen={() => openJam()} /></div>
        <button className="icon-btn" aria-label={`More options for ${t.title}`} aria-haspopup="menu" onClick={(e) => { const r = e.currentTarget.getBoundingClientRect(); openMenu(e, trackMenuItems(t, { sleep: () => setTimeout(() => openMenuAt(r.right - 240, r.bottom, sleepItems()), 0) }), { anchor: true, alignRight: true }); }}><Icon name="more" size={24} /></button>
      </div>
      <div className="np-body">
        <div className="np-art" {...(phone ? artSwipe : {})}>
          <Cover id={t.cover_id} color={t.color} size={800} alt={`Cover of ${t.album?.title || t.title}`} />
          <div className="np-title-row">
            <div className="art-meta">
              <h1 className="ell">{t.title}</h1>
              <div className="art-sub ell"><ArtistLinks track={t} onClick={close} />{t.album ? <> · <Link to={`/album/${t.album.id}`} onClick={close}>{t.album.title}</Link></> : null}</div>
            </div>
            <LikeButton track={t} />
          </div>
        </div>
        {!phone && lyrics}
      </div>
      <div className="np-ctl">
        <SeekBar wave />
        <Transport big />
        <div className="np-extra">
          <ConnectButton><Cap>Devices</Cap></ConnectButton>
          <span className="np-extra-gap" />
          {phone && <button className="icon-btn" aria-label="Show lyrics" onClick={() => lyrRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' })}><Icon name="lyrics" /><Cap>Lyrics</Cap></button>}
          {!phone && <SleepButton><Cap>Sleep</Cap></SleepButton>}
          <JamButton><Cap>Jam</Cap></JamButton>
          <button className={`icon-btn ${rp === 'queue' ? 'on' : ''}`} aria-label="Queue" aria-pressed={rp === 'queue'} onClick={openQueue}><Icon name="queue" /><Cap>Queue</Cap></button>
          {!phone && <div className="np-vol"><VolumeControl /></div>}
        </div>
      </div>
    </>
  );
  return (
    <div className={`np ${s.is_playing ? '' : 'paused'}`} role="dialog" aria-label="Now playing" aria-modal="false" ref={ref} style={{ '--npc': t.color || hashColor(String(t.album?.id ?? t.cover_id ?? t.id)) }} data-testid="now-playing">
      <div className="np-bg" aria-hidden="true" />
      <div className="np-inner">
        {phone ? <><div className="np-stage">{stage}</div>{lyrics}</> : stage}
      </div>
    </div>
  );
}
