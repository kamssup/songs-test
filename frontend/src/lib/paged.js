import { useCallback, useEffect, useRef, useState } from 'react';
import { get, qs } from './api';
import { peek, load, save } from './apicache';

const PAGE = 100;

// Lazy paged loader for virtualised tables. usePagedTracks('/api/tracks', {sort, order, genre}) ->
// {total, getTrack(i), onRange(start,end), error, loading}
export function usePagedTracks(path, params = {}) {
  const key = path + qs(params);
  const [revision, setRevision] = useState(0);
  const reload = useCallback(() => setRevision((n) => n + 1), []);
  const [st, setSt] = useState({ total: null, version: 0, error: null });
  const items = useRef(new Map());
  const pending = useRef(new Set());
  const gen = useRef(0);

  useEffect(() => {
    gen.current += 1;
    items.current = new Map();
    pending.current = new Set();
    // the first page as it was last time, so the list shows at once while it refreshes
    const kept = peek(`${key}#p0`);
    if (kept) { kept.items.forEach((t, i) => items.current.set(i, t)); setSt({ total: kept.total, version: 1, error: null }); }
    else {
      setSt({ total: null, version: 0, error: null });
      const g0 = gen.current;
      load(`${key}#p0`).then((d) => {
        if (!d || g0 !== gen.current || items.current.size) return;
        d.items.forEach((t, i) => items.current.set(i, t));
        // also when the request already failed for want of a connection: the saved first page is still worth showing
        setSt((s) => (s.total == null || (s.error && s.error.status === 0) ? { total: d.total, version: s.version + 1, error: null } : s));
      });
    }
    loadPage(0);
    return () => { gen.current += 1; };
  }, [key, revision]); // eslint-disable-line

  function loadPage(p) {
    if (pending.current.has(p)) return;
    pending.current.add(p);
    const g = gen.current;
    get(`${path}${qs({ ...params, offset: p * PAGE, limit: PAGE })}`).then((r) => {
      if (g !== gen.current) return;
      const list = Array.isArray(r) ? r : r.items || r.tracks || [];
      list.forEach((t, i) => items.current.set(p * PAGE + i, t));
      const total = Array.isArray(r) ? list.length : r.total ?? list.length;
      if (p === 0) { for (const i of [...items.current.keys()]) if (i >= total) items.current.delete(i); save(`${key}#p0`, { total, items: list }); }
      setSt((s) => ({ total, version: s.version + 1, error: null }));
    }).catch((error) => {
      if (g !== gen.current) return;
      pending.current.delete(p);
      // offline with the saved first page showing: no error over it
      if (error.status === 0 && items.current.size) return;
      setSt((s) => ({ ...s, total: s.total ?? 0, error }));
    });
  }
  const onRange = useCallback((a, b) => {
    for (let p = Math.floor(a / PAGE); p <= Math.floor(Math.max(a, b - 1) / PAGE); p++) if (!pending.current.has(p) && p * PAGE < (st.total ?? 1)) loadPage(p);
  }, [st.total, key, revision]); // eslint-disable-line
  const getTrack = useCallback((i) => items.current.get(i), [st.version]); // eslint-disable-line
  const all = useCallback(() => [...items.current.entries()].sort((a, b) => a[0] - b[0]).map((e) => e[1]), []);
  return { total: st.total, getTrack, onRange, reload, error: st.error, loading: st.total === null && !st.error, all, version: st.version };
}

// array of {id}-ish items from various list response shapes
export const asList = (r, ...keys) => {
  if (Array.isArray(r)) return r;
  if (!r) return [];
  for (const k of ['items', ...keys]) if (Array.isArray(r[k])) return r[k];
  return [];
};
