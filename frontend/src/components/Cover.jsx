import React, { useEffect, useRef, useState } from 'react';
import { coverUrl } from '../lib/api';
import { hashColor } from '../lib/fmt';
import { getOfflineCoverUrl } from '../lib/offline';
import Icon from './Icon';

const PALETTE = [['#e2622b', '#e9b44c'], ['#2f6f6a', '#8fbf9f'], ['#b5452b', '#f0a868'], ['#253c78', '#7a8fd1'], ['#7a3e65', '#e9b44c'], ['#3b2a20', '#e2622b']];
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
 * Artwork, or a sunburst with the title's initials when there is none. Offline it falls back to the cover saved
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
  const [a, b] = color ? [color, '#e9b44c'] : pair(String(label || id || hashColor('x')));
  const text = initials(label);
  return (
    <div className={`cover cov-ph ${round ? 'round' : ''} ${className}`} style={{ '--a': a, '--b': b }} role={alt ? 'img' : undefined} aria-label={alt || undefined}>
      {/* initials are drawn by CSS (attr) so they never become part of a button's accessible name */}
      {text ? <span className="cov-txt" data-t={text} aria-hidden="true" /> : <Icon name={round ? 'user' : icon} size="40%" className="cover-ph" />}
    </div>
  );
}
