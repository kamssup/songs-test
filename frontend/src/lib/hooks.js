import { useEffect, useState, useCallback } from 'react';
import { get } from './api';

// const {data, error, loading, reload, setData} = useApi('/api/home')  (pass null path to skip)
/** Every page of a paged list (`{total, items}`), `size` at a time, as one `{total, items}`. */
export async function getAllPages(path, opts = {}, size = 500) {
  const items = [];
  for (let off = 0; off < 100000; off += size) {
    const r = await get(`${path}${path.includes('?') ? '&' : '?'}offset=${off}&limit=${size}`, opts);
    const page = Array.isArray(r) ? r : r.items || [];
    items.push(...page);
    if (Array.isArray(r) || !page.length || items.length >= (r.total ?? 0)) break;
  }
  return { total: items.length, items };
}

export function useApi(path, deps = [], { all = false } = {}) {
  const [st, setSt] = useState({ path, data: null, error: null, loading: !!path });
  const [tick, setTick] = useState(0);
  const run = useCallback(() => {
    if (!path) { setSt({ path, data: null, error: null, loading: false }); return () => {}; }
    const ac = new AbortController();
    setSt((s) => ({ path, data: s.path === path ? s.data : null, loading: true, error: null }));
    (all ? getAllPages(path, { signal: ac.signal }) : get(path, { signal: ac.signal }))
      .then((data) => { if (!ac.signal.aborted) setSt({ path, data, error: null, loading: false }); })
      .catch((error) => { if (!ac.signal.aborted && error.name !== 'AbortError') setSt({ path, data: null, error, loading: false }); });
    return () => ac.abort();
  }, [path, all, ...deps]); // eslint-disable-line
  useEffect(() => run(), [run, tick]); // eslint-disable-line
  const reload = useCallback(() => setTick((n) => n + 1), []);
  // Live sync: a change made on another device (likes, playlists, new songs) reloads what this page shows.
  useEffect(() => {
    if (!path || path.startsWith('/api/admin') || path.startsWith('/api/search')) return undefined;
    const on = () => setTick((n) => n + 1);
    window.addEventListener('gs:sync', on);
    return () => window.removeEventListener('gs:sync', on);
  }, [path]);
  const setData = useCallback((fn) => setSt((s) => ({ ...s, data: typeof fn === 'function' ? fn(s.data) : fn })), []);
  const current = st.path === path ? st : { data: null, error: null, loading: !!path };
  return { ...current, reload, setData };
}

export function useMedia(q) {
  const [m, setM] = useState(() => window.matchMedia(q).matches);
  useEffect(() => {
    const mq = window.matchMedia(q);
    const f = () => setM(mq.matches);
    mq.addEventListener('change', f);
    f();
    return () => mq.removeEventListener('change', f);
  }, [q]);
  return m;
}

export function useDocTitle(t) {
  useEffect(() => { document.title = t ? `${t} · Songs` : 'Songs'; }, [t]);
}
