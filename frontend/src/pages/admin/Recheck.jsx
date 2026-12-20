import React, { useState } from 'react';
import { ErrorState } from '../../components/States';
import { coverUrl, get, post } from '../../lib/api';
import { dur, plural } from '../../lib/fmt';
import { toast, toastError } from '../../lib/stores';
import { PageTitle } from './common';

// Recheck songs: find songs that are in the library more than once, show which copy stays, and remove the rest.
const sound = (s) => [s.codec ? s.codec.toUpperCase() : '', s.bitrate ? `${Math.round(s.bitrate / 1000)} kbps` : ''].filter(Boolean).join(' ');

function Song({ s }) {
  const cover = coverUrl(s.cover_id, 96);
  const facts = [s.album, s.duration_ms ? dur(s.duration_ms) : '', sound(s), s.status !== 'published' ? s.status : '',
    s.likes ? plural(s.likes, 'like') : '', s.plays ? plural(s.plays, 'play') : ''].filter(Boolean).join(' · ');
  return (
    <li className={`rc-song ${s.keep ? 'keep' : 'gone'}`}>
      {cover ? <img className="dt-cover" src={cover} alt="" width={40} height={40} loading="lazy" /> : <span className="dt-cover dt-cover-empty" aria-hidden="true" />}
      <span className="dt-t">
        <b className="ell">{s.title}</b>
        <span className="muted small ell">{s.artists.join(', ') || 'No artist'}</span>
        <span className="muted small ell">{facts}</span>
      </span>
      <span className="dt-st">
        <span className={`badge ${s.keep ? 'ok' : 'bad'}`}>{s.keep ? 'Keep' : 'Remove'}</span>
        {!s.keep && s.reason && <span className="muted small">{s.reason}</span>}
      </span>
    </li>
  );
}

export default function Recheck() {
  const [data, setData] = useState(null);
  const [err, setErr] = useState(null);
  const [checking, setChecking] = useState(false);
  const [skip, setSkip] = useState(new Set());
  const [busy, setBusy] = useState(false);

  const check = async () => {
    setChecking(true);
    setErr(null);
    try { setData(await get('/api/admin/recheck')); setSkip(new Set()); } catch (e) { setErr(e); } finally { setChecking(false); }
  };
  const groups = data ? data.groups : [];
  const chosen = groups.filter((g) => !skip.has(g.keep));
  const count = chosen.reduce((n, g) => n + g.remove.length, 0);
  const toggle = (k) => setSkip((s) => { const n = new Set(s); if (n.has(k)) n.delete(k); else n.add(k); return n; });
  const remove = async () => {
    setBusy(true);
    try {
      const r = await post('/api/admin/recheck', { groups: chosen.map((g) => ({ keep: g.keep, remove: g.remove })) });
      toast(`Removed ${plural(r.removed, 'duplicate')}${r.skipped ? `. ${plural(r.skipped, 'song')} changed since the check and stayed.` : ''}`, 'success');
      await check();
    } catch (e) { toastError(e); } finally { setBusy(false); }
  };

  return (
    <div data-testid="admin-recheck">
      <PageTitle title="Recheck songs" />
      <section className="card">
        <p style={{ marginTop: 0 }}>Finds songs that are in your library more than once and keeps one copy of each.</p>
        <p className="muted small">A copy counts as the same song when it has the same file, the same sound or the same ISRC, came from the same song in Add songs, or has the same title by the same artist and the same length. The copy that stays is the published one with the better sound and more details. Its likes, playlist places and plays move to it. Removed copies can be restored from Tracks for 30 days.</p>
        <button className="btn btn-primary" onClick={check} disabled={checking || busy} data-testid="recheck-run">{checking ? 'Checking…' : data ? 'Check again' : 'Recheck songs'}</button>
      </section>

      {err && <ErrorState error={err} onRetry={check} />}
      {data && !groups.length && <section className="card"><p className="muted" style={{ margin: 0 }}>No duplicates. Every song is in the library once.</p></section>}
      {data && groups.length > 0 && (
        <section className="card">
          <div className="row wrap" style={{ gap: 8 }}>
            <b>{plural(data.total_groups, 'song')} {data.total_groups === 1 ? 'is' : 'are'} here more than once.</b>
            <span className="spacer" />
            <button className="btn btn-danger" onClick={remove} disabled={busy || !count} data-testid="recheck-remove">
              {busy ? 'Removing…' : `Remove ${plural(count, 'copy', 'copies')}`}
            </button>
          </div>
          {data.total_groups > groups.length && <p className="muted small">Showing the first {groups.length}. Check again after removing these.</p>}
          <ul className="rc-groups" data-testid="recheck-groups">
            {groups.map((g) => (
              <li key={g.keep} className={`rc-group ${skip.has(g.keep) ? 'skipped' : ''}`}>
                <label className="rc-pick">
                  <input type="checkbox" checked={!skip.has(g.keep)} onChange={() => toggle(g.keep)} aria-label={`Remove the extra copies of ${g.songs[0].title}`} />
                  <span className="small muted">{skip.has(g.keep) ? 'Left as it is' : 'Remove the extra copies'}</span>
                </label>
                <ul className="dt-list">{g.songs.map((s) => <Song key={s.id} s={s} />)}</ul>
              </li>
            ))}
          </ul>
        </section>
      )}
    </div>
  );
}
