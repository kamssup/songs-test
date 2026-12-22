// Pure fade / gapless decision logic.
// "Crossfade" (the setting's old name) works like the app's "Fade between songs": each song fades out over its last
// seconds and the next fades in over its first, but the next song starts only when this one has ended. Songs never
// overlap (with an overlap the next song started 12 s before the end and the end of every song was lost).

export const MAX_CROSSFADE_MS = 12000;

/** Effective crossfade length: never more than half the shorter track. */
export function effectiveCrossfadeMs(crossfadeSec, durationMs, nextDurationMs = Infinity) {
  const want = Math.max(0, Math.min(12, Number(crossfadeSec) || 0)) * 1000;
  const cap = Math.min(durationMs || 0, nextDurationMs || Infinity) / 2;
  return Math.max(0, Math.min(want, cap));
}

/** Equal-power gains for progress p in [0,1]. */
export function fadeGains(p) {
  const x = Math.max(0, Math.min(1, p));
  return { out: Math.cos(x * Math.PI / 2), in: Math.sin(x * Math.PI / 2) };
}

/** Volume factor for the fade at a position: rises over the first fadeMs, falls over the last fadeMs, never below
 *  8% (the same curve as the app), 1 with the fade off. */
export const FADE_FLOOR = 0.08;
export function fadeFactor(positionMs, durationMs, fadeMs) {
  if (!(fadeMs > 0)) return 1;
  const inF = Math.max(0, Math.min(1, positionMs / fadeMs));
  const outF = durationMs > 0 ? Math.max(0, Math.min(1, (durationMs - positionMs) / fadeMs)) : 1;
  return Math.max(FADE_FLOOR, Math.min(inF, outF));
}

/**
 * Decide what to do as the current track plays.
 * returns 'none' | 'preload' | 'gapless'   (no 'crossfade': the fade never starts the next song early)
 */
export function transitionPlan({ positionMs, durationMs, crossfadeMs, gapless, hasNext, preloadMs = 15000 }) {
  if (!hasNext || !durationMs || durationMs <= 0) return 'none';
  const remaining = durationMs - positionMs;
  if (gapless && remaining <= 250) return 'gapless';
  if (remaining <= Math.max(preloadMs, crossfadeMs + 5000)) return 'preload';
  return 'none';
}
