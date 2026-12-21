// The queue rules used while offline, kept the same as the server's (player_state.py and shuffle.py), so a queue
// changed offline behaves the same as online and hands back to the server unchanged.

/** Remembers each song's place in the list it came from, so shuffle off can put the list back in order. */
export function numbered(entries) { return entries.map((e, i) => (e.o == null ? { ...e, o: i } : e)); }

/** Added songs go after the playing song and after songs added earlier, before the rest of the list. */
export function addAt(q, idx, next) {
  if (!q.length) return 0;
  let at = idx + 1;
  if (!next) while (at < q.length && q[at].source === 'queue') at++;
  return at;
}

/** Shuffle on: what comes after the playing song is mixed; songs someone added stay first, in their order. */
export function shuffleTail(q, idx, rnd = Math.random) {
  const head = q.slice(0, idx + 1), tail = q.slice(idx + 1);
  const added = tail.filter((e) => e.source === 'queue');
  const rest = tail.filter((e) => e.source !== 'queue');
  for (let i = rest.length - 1; i > 0; i--) { const j = Math.floor(rnd() * (i + 1)); [rest[i], rest[j]] = [rest[j], rest[i]]; }
  return [...head, ...added, ...rest];
}

/** Shuffle off: back to the list's own order from the playing song on; songs someone added stay next. */
export function unshuffleTail(q, idx) {
  const head = q.slice(0, idx + 1), tail = q.slice(idx + 1);
  const added = tail.filter((e) => e.source === 'queue');
  const rest = tail.filter((e) => e.source !== 'queue');
  const at = q[idx]?.o ?? -1;
  const byO = (a, b) => (a.o ?? 0) - (b.o ?? 0);
  return [...head, ...added, ...rest.filter((e) => (e.o ?? 0) > at).sort(byO), ...rest.filter((e) => (e.o ?? 0) <= at).sort(byO)];
}
