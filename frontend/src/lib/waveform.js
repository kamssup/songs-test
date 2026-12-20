// Waveform bars for the seek bar, from GET /api/tracks/<id>/waveform (worked out once per song on the server).
// Kept in memory for this tab; a song without bars (no ffmpeg on the server) is remembered so it isn't asked again.
import { get } from './api';

const cache = new Map();      // track id -> bars array | null (none) | Promise
const MAX = 300;

export function cachedBars(id) {
  const v = cache.get(id);
  return Array.isArray(v) ? v : null;
}

export function loadBars(id) {
  if (id == null) return Promise.resolve(null);
  const v = cache.get(id);
  if (Array.isArray(v) || v === null) return Promise.resolve(v);
  if (v) return v;
  const p = get(`/api/tracks/${id}/waveform`)
    .then((r) => {
      const bars = r && Array.isArray(r.bars) && r.bars.length ? r.bars.map((x) => Math.max(0, Math.min(100, Number(x) || 0))) : null;
      cache.set(id, bars);
      if (cache.size > MAX) cache.delete(cache.keys().next().value);
      return bars;
    })
    .catch((e) => { if (e && e.status === 404) cache.set(id, null); else cache.delete(id); return null; });
  cache.set(id, p);
  return p;
}

/** How many of `n` bars are played at `fraction` (0..1). */
export const playedBars = (n, fraction) => Math.max(0, Math.min(n, Math.round(n * (Number.isFinite(fraction) ? fraction : 0))));
