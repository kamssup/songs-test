import React, { useEffect, useState } from 'react';
import Modal from '../../components/Modal';
import { get, post } from '../../lib/api';
import { toast, toastError } from '../../lib/stores';

const artists = (a) => (a && a.length ? a.join(', ') : 'No artist');

/** Preview of the tidier names for songs already in the library; the admin ticks which to change. */
export default function TidyNames({ onClose, lookupOnline = true }) {
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);
  const [picked, setPicked] = useState(new Set());
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    get('/api/admin/tidy-names').then((d) => {
      setData(d);
      // Names split as "Artist - Song" may really be "Film - Song": those start unticked for a look first.
      setPicked(new Set(d.items.filter((r) => !r.artists_guess).map((r) => r.id)));
    }).catch(setError);
  }, []);
  const toggle = (id) => setPicked((s) => { const n = new Set(s); if (n.has(id)) n.delete(id); else n.add(id); return n; });
  const all = data ? data.items : [];
  const apply = async () => {
    setBusy(true);
    try {
      const r = await post('/api/admin/tidy-names', { ids: [...picked], lookup: lookupOnline });
      toast(`Tidied ${r.changed} ${r.changed === 1 ? 'song' : 'songs'}${r.lookups_queued ? '. Looking up missing albums and covers now.' : ''}`, 'success');
      onClose(true);
    } catch (e) { toastError(e); } finally { setBusy(false); }
  };
  return (
    <Modal title="Tidy song names" wide onClose={() => onClose(false)} footer={(
      <>
        <button className="btn" onClick={() => onClose(false)}>Cancel</button>
        <button className="btn btn-primary" onClick={apply} disabled={busy || !picked.size} data-testid="tidy-apply">
          Change {picked.size} {picked.size === 1 ? 'song' : 'songs'}
        </button>
      </>
    )}>
      {error && <p className="error">{error.message || 'Could not load the songs.'}</p>}
      {!data && !error && <p className="muted">Looking through your songs…</p>}
      {data && !all.length && <p className="muted">Every song name already looks tidy.</p>}
      {data && all.length > 0 && (
        <>
          <p className="muted" style={{ marginTop: 0 }}>
            {data.total} {data.total === 1 ? 'song has' : 'songs have'} a name that can be tidied. Names split as "Artist - Song" start unticked,
            because film songs are often named "Film - Song": tick them once the artist looks right.
            {lookupOnline ? ' After the change, missing albums, years and covers are looked up online.' : ''}
          </p>
          <div className="row" style={{ gap: 8, marginBottom: 8 }}>
            <button className="btn btn-sm" onClick={() => setPicked(new Set(all.map((r) => r.id)))}>Tick all</button>
            <button className="btn btn-sm" onClick={() => setPicked(new Set())}>Untick all</button>
          </div>
          <ul className="tidy-list" data-testid="tidy-list">
            {all.map((r) => (
              <li key={r.id}>
                <label>
                  <input type="checkbox" checked={picked.has(r.id)} onChange={() => toggle(r.id)} />
                  <span className="tidy-old">{r.old.title}</span>
                  <span className="tidy-new">
                    <b>{r.new.title}</b>
                    <small>{artists(r.new.artists)}{r.new.album ? ` · ${r.new.album}` : ''}{r.artists_guess ? ' · artist guessed from the name' : ''}</small>
                  </span>
                </label>
              </li>
            ))}
          </ul>
        </>
      )}
    </Modal>
  );
}
