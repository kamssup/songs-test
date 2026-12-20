import React, { useCallback, useEffect, useState } from 'react';
import { ErrorState, SkeletonRows } from '../../components/States';
import { get, post, del } from '../../lib/api';
import { ago } from '../../lib/fmt';
import { toast, toastError } from '../../lib/stores';
import { PageTitle, Stat, usePoll } from './common';

// Navidrome runs inside Songs so apps like Symfonium can play the library. This page shows how it is doing.
const STATE_TEXT = {
  off: 'Navidrome is turned off. Turn it on in Admin, Settings.',
  installing: 'Songs is downloading Navidrome. This happens once.',
  starting: 'Navidrome is starting.',
  running: 'Navidrome is running.',
  failed: 'Navidrome could not start.',
};

export default function Navidrome() {
  const [d, setD] = useState(null);
  const [err, setErr] = useState(null);
  const load = useCallback(() => get('/api/admin/navidrome').then((x) => { setD(x); setErr(null); }).catch(setErr), []);
  useEffect(() => { load(); }, [load]);
  usePoll(load, d && d.state !== 'running' ? 3000 : 10000);

  const act = async (path, msg) => { try { await post(path); toast(msg, 'success'); setTimeout(load, 1500); } catch (e) { toastError(e); } };
  const remove = async (a) => {
    if (!window.confirm(`Remove ${a.username}'s sign-in for other apps?`)) return;
    try { await del(`/api/admin/navidrome/accounts/${a.user_id}`); load(); } catch (e) { toastError(e); }
  };

  if (err && !d) return <div><PageTitle title="Navidrome" /><ErrorState error={err} onRetry={load} /></div>;
  if (!d) return <div><PageTitle title="Navidrome" /><SkeletonRows /></div>;
  const st = d.status || {};
  const r = d.last_sync_result;
  return (
    <div data-testid="admin-navidrome">
      <PageTitle title="Navidrome">
        <span className="muted small">Navidrome {d.server || d.version}</span>
        {d.ready && <a className="btn btn-sm" href={`${d.url}/`} target="_blank" rel="noopener">Open web player</a>}
      </PageTitle>

      <section className={`card ${st.state === 'failed' ? 'warn' : ''}`} role="status">
        <p style={{ marginTop: 0 }}><b>{STATE_TEXT[st.state] || st.state}</b></p>
        {st.detail && <p className="muted">{st.detail}</p>}
        {st.state === 'installing' && typeof st.progress === 'number' && (
          <div className="progress" role="progressbar" aria-label="Download of Navidrome" aria-valuenow={Math.round(st.progress * 100)} aria-valuemin={0} aria-valuemax={100}><i style={{ width: `${st.progress * 100}%` }} /></div>
        )}
        {st.error && <p className="adm-err">{st.error}</p>}
        <p className="muted small">
          Listeners get a password for other apps in Account, Other music apps. The server address for those apps is <code>{d.url}</code>.
          Songs stays in charge: new uploads, name changes and removals reach Navidrome within a minute.
        </p>
        <div className="row wrap" style={{ gap: 8 }}>
          <button className="btn btn-sm" disabled={!d.ready} onClick={() => act('/api/admin/navidrome/sync', 'Checking the library now')}>Check the library now</button>
          <button className="btn btn-sm" disabled={!d.available} onClick={() => act('/api/admin/navidrome/restart', 'Starting Navidrome again')}>Restart Navidrome</button>
        </div>
      </section>

      <div className="adm-grid" style={{ marginTop: 12 }}>
        <Stat label="Published songs" value={d.songs_published} />
        <Stat label="Songs in Navidrome" value={d.songs_linked} />
        <Stat label="Navidrome counted" value={d.scan ? d.scan.count : '–'} />
        <Stat label="Sign-ins for other apps" value={d.accounts.length} />
      </div>
      <p className="muted small">
        {d.last_sync ? `Last checked ${ago(d.last_sync)}` : 'Not checked yet'}
        {r && r.errors > 0 && ` · ${r.errors} songs could not be added because their file is missing`}
        {d.scan && d.scan.scanning && ' · Navidrome is reading new files'}
        {d.write_tags ? ' · Song names are written into the files' : ' · Song names are not written into the files (Admin, Settings)'}
      </p>

      <section className="card">
        <h3 style={{ marginTop: 0 }}>Sign-ins for other apps</h3>
        {!d.accounts.length && <p className="muted">Nobody has one yet.</p>}
        {d.accounts.length > 0 && (
          <div className="table-wrap" tabIndex={0} role="region" aria-label="Table (scrolls sideways)">
            <table className="table">
              <thead><tr><th>Username</th><th>Songs account</th><th>Password set</th><th><span className="sr-only">Actions</span></th></tr></thead>
              <tbody>
                {d.accounts.map((a) => (
                  <tr key={a.user_id}>
                    <td>{a.username}</td>
                    <td>{a.display_name || a.email || <span className="muted">Removed</span>}</td>
                    <td>{a.password_set_at ? ago(a.password_set_at) : '–'}</td>
                    <td><button className="btn btn-sm btn-danger" onClick={() => remove(a)}>Remove</button></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>

      {d.log && d.log.length > 0 && (
        <details className="card"><summary>Navidrome's log</summary><pre className="adm-log">{d.log.join('\n')}</pre></details>
      )}
    </div>
  );
}
