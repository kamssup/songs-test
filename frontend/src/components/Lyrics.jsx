import React, { useEffect, useMemo, useRef, useState } from 'react';
import { get } from '../lib/api';
import { peek, load, save } from '../lib/apicache';
import { parseLrc, activeLine } from '../player/lrc';
import { seekTo } from '../player/sync';
import { usePosition } from './PlayerParts';
import { useMedia } from '../lib/hooks';

/** Synced (LRC) or plain lyrics for a track. The current line follows playback; tap a line to jump there. */
export default function Lyrics({ track, compact = false }) {
  const [data, setData] = useState({ id: null, lrc: '', text: '', loading: true });
  const pos = usePosition(150);
  const box = useRef(null);
  const manual = useRef(0);
  const reduce = useMedia('(prefers-reduced-motion: reduce)');
  useEffect(() => {
    let live = true;
    const path = `/api/tracks/${track.id}/lyrics`;
    const show = (r) => { if (live && r) setData({ id: track.id, lrc: r.lrc || '', text: r.text || '', loading: false }); };
    // Saved lyrics show straight away (also offline); the server's copy replaces them when it comes.
    const kept = peek(path);
    setData(kept ? { id: track.id, lrc: kept.lrc || '', text: kept.text || '', loading: false } : { id: track.id, lrc: '', text: '', loading: true });
    if (!kept) load(path).then((r) => { if (live && r) setData((d) => (d.loading ? { id: track.id, lrc: r.lrc || '', text: r.text || '', loading: false } : d)); });
    get(path).then((r) => { show(r || {}); if (r) save(path, r); })
      .catch(() => load(path).then((r) => {
        if (live) setData((d) => (r ? { id: track.id, lrc: r.lrc || '', text: r.text || '', loading: false } : d.loading ? { id: track.id, lrc: '', text: '', loading: false } : d));
      }));
    return () => { live = false; };
  }, [track.id]);
  const lines = useMemo(() => parseLrc(data.lrc || (/\[\d+:\d+/.test(data.text) ? data.text : '')), [data]);
  const idx = lines.length ? activeLine(lines, pos + 150) : -1;
  useEffect(() => {
    if (idx < 0 || !box.current || Date.now() - manual.current < 3000) return;
    const el = box.current.children[idx];
    if (!el) return;
    const behavior = reduce ? 'auto' : 'smooth';
    const lyrics = box.current;
    if (lyrics.scrollHeight > lyrics.clientHeight) {
      lyrics.scrollTo({ top: el.offsetTop - lyrics.clientHeight / 2 + el.clientHeight / 2, behavior });
      return;
    }
    // On phones the full-screen player's outer container scrolls the lyrics.
    // Follow the current line only after the listener scrolls into that section.
    const outer = lyrics.closest('.np-inner');
    if (outer) {
      const bounds = outer.getBoundingClientRect();
      const rect = lyrics.getBoundingClientRect();
      if (rect.top < bounds.top + bounds.height / 2 && rect.bottom > bounds.top) {
        el.scrollIntoView({ block: 'center', behavior });
      }
    }
  }, [idx, reduce]);
  if (data.loading) return <div className="lyrics plain" aria-busy="true"><p>Loading lyrics…</p></div>;
  if (lines.length) {
    return (
      <div className={`lyrics ${compact ? 'compact' : ''}`} ref={box} onWheel={() => { manual.current = Date.now(); }} onTouchMove={() => { manual.current = Date.now(); }} data-testid="lyrics-synced" aria-label="Synced lyrics" role="list">
        {lines.map((l, i) => (
          <p key={i} role="listitem" className={i === idx ? 'on' : ''} aria-current={i === idx ? 'true' : undefined} tabIndex={0} onClick={() => seekTo(l.t)} onKeyDown={(e) => { if (e.key === 'Enter') seekTo(l.t); }}>{l.text || '♪'}</p>
        ))}
      </div>
    );
  }
  const plain = (data.text || '').trim();
  if (plain) return <div className="lyrics plain" data-testid="lyrics-plain" ref={box} style={{ padding: '10vh 0' }}>{plain.split(/\r?\n/).map((l, i) => <p key={i}>{l || ' '}</p>)}</div>;
  return <div className="lyrics plain" style={{ padding: 0, display: 'flex', alignItems: 'center' }}><p>No lyrics available for this track.</p></div>;
}

