import React, { useEffect, useRef, useState } from 'react';
import { coverUrl } from '../lib/api';
import { hashColor } from '../lib/fmt';
import { getOfflineCoverUrl } from '../lib/offline';
import Icon from './Icon';

// Graphite pairs only (the same shades as the app's generated covers): two colours in the whole design, graphite and
// the accent, so songs without art differ by shade, not by hue.
const PALETTE = [['#3a3a40', '#232328'], ['#44444b', '#2a2a2f'], ['#34343a', '#1f1f23'], ['#4c4c53', '#2e2e33'], ['#3f3f46', '#26262b'], ['#48484f', '#2b2b30']];
function pair(seed) {
  let h = 0;
  for (let i = 0; i < seed.length; i++) h = (h * 31 + seed.charCodeAt(i)) >>> 0;
  return PALETTE[h % PALETTE.length];
}
export function initials(label = '') {
  const w = String(label).replace(/[^\p{L}\p{N} ]/gu, ' ').trim().split(/\s+/).filter(Boolean);
  return (w.length > 1 ? w[0][0] + w[1][0] : (w[0] || '').slice(0, 2)).toUpperCase();
}

/**
 * <Cover id={cover_id} label="Album title" size={300} round />
 * Artwork, or a graphite tile with the title's initials when there is none. Offline it falls back to the cover saved
 * with a downloaded song.
 */
export default function Cover({ id, color, size = 300, round = false, className = '', alt = '', icon = 'album', label }) {
  const [src, setSrc] = useState(id ? coverUrl(id, size) : null);
  const [bad, setBad] = useState(false);
  const request = useRef(0);
  useEffect(() => {
    request.current++;
    setSrc(id ? coverUrl(id, size) : null);
    setBad(false);
    return () => { request.current++; };
  }, [id, size]);
  useEffect(() => () => { if (src?.startsWith('blob:')) URL.revokeObjectURL(src); }, [src]);
  const onError = async () => {
    const current = ++request.current;
    const off = id && !String(src).startsWith('blob:') ? await getOfflineCoverUrl(id) : null;
    if (current !== request.current) { if (off) URL.revokeObjectURL(off); return; }
    if (off) setSrc(off); else setBad(true);
  };
  if (src && !bad) {
    return (
      <div className={`cover ${round ? 'round' : ''} ${className}`} style={color ? { background: color } : undefined}>
        <img src={src} alt={alt} loading="lazy" decoding="async" onError={onError} draggable="false" />
      </div>
    );
  }
  const [a, b] = color ? [color, `color-mix(in oklab, ${color} 55%, #000)`] : pair(String(label || id || hashColor('x')));
  const text = initials(label);
  return (
    <div className={`cover cov-ph ${round ? 'round' : ''} ${className}`} style={{ '--a': a, '--b': b }} role={alt ? 'img' : undefined} aria-label={alt || undefined}>
      {/* initials are drawn by CSS (attr) so they never become part of a button's accessible name */}
      {text ? <span className="cov-txt" data-t={text} aria-hidden="true" /> : <Icon name={round ? 'user' : icon} size="40%" className="cover-ph" />}
    </div>
  );
}
