// The colour of the song playing (from its cover), or of the last song played when nothing is playing. The song is
// the one thing in Songs with a colour of its own: the playing row, the lyrics line and the playlist pages take it,
// everything else is black, graphite and white.
import { useEffect, useState } from 'react';
import { playerStore } from '../player/sync';

const KEY = 'gs.nowColor';
const HEX = /^#[0-9a-f]{6}$/i;
let current = null;
try { const v = localStorage.getItem(KEY); if (HEX.test(v || '')) current = v; } catch { /* storage off */ }
const subs = new Set();

function apply(c) {
  if (typeof document === 'undefined') return;
  const root = document.documentElement.style;
  if (c) root.setProperty('--now', c); else root.removeProperty('--now');
}

/** Called with each player state: remembers the playing song's colour (kept when playback stops). */
export function trackNowColor(state) {
  const c = state?.track?.color;
  if (!HEX.test(c || '') || c === current) return;
  current = c;
  try { localStorage.setItem(KEY, c); } catch { /* storage off */ }
  apply(c);
  subs.forEach((f) => f(c));
}

export function nowColor() { return current; }

/** The colour to paint playlist pages with: the song playing, else the last one played, else `fallback`. */
export function useNowColor(fallback = '#3a3a40') {
  const [c, setC] = useState(current);
  useEffect(() => { subs.add(setC); setC(current); return () => subs.delete(setC); }, []);
  return c || fallback;
}

apply(current);
playerStore.subscribe(() => trackNowColor(playerStore.get().state));
