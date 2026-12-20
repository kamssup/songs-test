import React, { useCallback, useEffect, useState } from 'react';
import { Empty, ErrorState, SkeletonRows } from '../../components/States';
import { get, post, del } from '../../lib/api';
import { ago, dur } from '../../lib/fmt';
import { toast, toastError } from '../../lib/stores';
import { PageTitle, Field, Check, LICENCES, usePoll } from './common';
import YouTubeAccess from './YouTubeAccess';

// Find songs by name or link with Downtify (which runs inside Songs) and add them to the library.
const STATE_TEXT = {
  off: 'Downtify is turned off. Turn it on in Admin, Settings.',
  installing: 'Songs is installing Downtify. This happens once and takes a few minutes.',
  starting: 'Downtify is starting.',
  failed: 'Downtify could not start.',
};
const IMPORT_LABEL = { queued: 'Waiting', downloading: 'Downloading', importing: 'Adding', done: 'Added', failed: 'Failed' };
const IMPORT_TONE = { queued: 'warn', downloading: 'warn', importing: 'warn', done: 'ok', failed: 'bad' };
const ALREADY_HERE = 'Already in your library.';

// One song in Recent. A long message (a failure, mostly) is cut to a line; tapping it shows all of it.
function ImportRow({ i, onRetry }) {
  const [open, setOpen] = useState(false);
  const here = i.status === 'done' && i.message === ALREADY_HERE;
  const pct = typeof i.progress === 'number' && i.progress > 0 ? Math.round(i.progress * 100) : null;
  const msgClass = `small dt-msg ${i.status === 'failed' ? 'adm-err' : 'muted'} ${open ? 'open' : ''}`;
  return (
    <li className="dt-row dt-import">
      <Cover url={i.cover_url} />
      <span className="dt-t">
        <b className="ell">{i.title || 'Song'}</b>
        <span className="muted small ell">{i.artist}</span>
        {i.message && !here && (
          <button type="button" className={msgClass} onClick={() => setOpen((v) => !v)} aria-expanded={open}
            title={open ? 'Show less' : 'Show all'} data-testid="downtify-import-msg">{i.message}</button>
        )}
      </span>
      <span className="dt-st">
        <span className={`badge ${here ? '' : IMPORT_TONE[i.status] || ''}`}>{here ? 'In library' : IMPORT_LABEL[i.status] || i.status}</span>
        {i.status === 'downloading' && (
          <span className="dt-prog">
            <span className={`progress ${pct == null ? 'indeterminate' : ''}`} role="progressbar" aria-label={`Download of ${i.title}`}
              aria-valuenow={pct ?? undefined} aria-valuemin={0} aria-valuemax={100}><i style={{ width: `${pct ?? 0}%` }} /></span>
            {pct != null && <span className="muted small">{pct}%</span>}
          </span>
        )}
        <span className="muted small">{ago(i.updated_at)}</span>
        {i.status === 'failed' && <button className="btn btn-sm" onClick={() => onRetry(i)}>Try again</button>}
      </span>
    </li>
  );
}

export const coverSrc = (u) => (u ? `/api/admin/downtify/cover?url=${encodeURIComponent(u)}` : '');

function Cover({ url, size = 40 }) {
  const [bad, setBad] = useState(false);
  if (!url || bad) return <span className="dt-cover dt-cover-empty" style={{ width: size, height: size }} aria-hidden="true" />;
  return <img className="dt-cover" src={coverSrc(url)} alt="" width={size} height={size} loading="lazy" onError={() => setBad(true)} />;
}

export default function AddSongs() {
  const [info, setInfo] = useState(null);
  const [err, setErr] = useState(null);
  const [q, setQ] = useState('');
  const [finding, setFinding] = useState(false);
  const [found, setFound] = useState(null);
  const [picked, setPicked] = useState({});
  const [licence, setLicence] = useState('');
  const [confirmed, setConfirmed] = useState(false);
  const [adding, setAdding] = useState(false);

  const load = useCallback(() => get('/api/admin/downtify').then((d) => { setInfo(d); setErr(null); }).catch(setErr), []);
  useEffect(() => { load(); }, [load]);
  const busy = info && (!info.ready || (info.imports || []).some((i) => ['queued', 'downloading', 'importing'].includes(i.status)));
  usePoll(load, busy ? 3000 : 15000);

  const find = async (text) => {
    const v = (text ?? q).trim();
    if (!v) return;
    setQ(v);
    setFinding(true);
    setFound(null);
    try {
      const r = await get(`/api/admin/downtify/find?q=${encodeURIComponent(v)}`);
      setFound(r);
      const all = {};
      if (r.kind !== 'search') r.songs.forEach((s, i) => { all[i] = true; });
      setPicked(all);
    } catch (e) { toastError(e); } finally { setFinding(false); }
  };

  const chosen = found ? found.songs.filter((_, i) => picked[i]) : [];
  const add = async () => {
    if (!chosen.length) return;
    setAdding(true);
    try {
      const rights = { licence: licence || 'Other', confirmed };
      const r = await post('/api/admin/downtify/add', { songs: chosen.map((s) => s.raw), rights });
      const more = r.already_coming ? ` ${r.already_coming} ${r.already_coming === 1 ? 'was' : 'were'} already on the way, so ${r.already_coming === 1 ? 'it was' : 'they were'} not added twice.` : '';
      toast(`${r.ids.length} ${r.ids.length === 1 ? 'song is' : 'songs are'} on the way.${more}`, 'success');
      setPicked({});
      load();
    } catch (e) { toastError(e); } finally { setAdding(false); }
  };
  const retry = async (i) => { try { await post(`/api/admin/downtify/imports/${i.id}/retry`); load(); } catch (e) { toastError(e); } };
  const clear = async () => { try { await del('/api/admin/downtify/imports'); load(); } catch (e) { toastError(e); } };
  const leftovers = async () => {
    try {
      const r = await post('/api/admin/downtify/import-folder', { rights: { licence: licence || 'Other', confirmed } });
      toast(`${r.queued} added, ${r.skipped_duplicates} were already here`, 'success');
      load();
    } catch (e) { toastError(e); }
  };
  const restart = async () => {
    const busyNow = (info?.imports || []).some((i) => ['downloading', 'importing'].includes(i.status));
    if (busyNow && !window.confirm('Songs are downloading right now. Restarting Downtify stops them, and they start again from the beginning. Restart anyway?')) return;
    try { await post('/api/admin/downtify/restart'); toast('Starting Downtify again', 'success'); load(); } catch (e) { toastError(e); } };
  const setup = async () => { try { await post('/api/admin/downtify/setup'); toast('Setting Downtify up again. This takes up to a minute.', 'success'); load(); } catch (e) { toastError(e); } };

  if (err && !info) return <div><PageTitle title="Add songs" /><ErrorState error={err} onRetry={load} /></div>;
  if (!info) return <div><PageTitle title="Add songs" /><SkeletonRows /></div>;
  const st = info.status || {};
  const imports = info.imports || [];
  const allOn = found && found.songs.length > 0 && found.songs.every((_, i) => picked[i]);

  return (
    <div data-testid="admin-add-songs">
      <PageTitle title="Add songs"><span className="muted small">Downtify {info.version}{info.ytdlp ? ` · yt-dlp ${info.ytdlp}` : ''}</span></PageTitle>

      {info.youtube_wait && (
        <section className="card warn row wrap" role="status" data-testid="youtube-wait">
          <span>YouTube asked this server to prove it isn&apos;t a bot, so downloads are paused until {new Date(info.youtube_wait.until * 1000).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}. Songs then tries the songs again by itself.</span>
          <span className="spacer" />
          <button className="btn btn-sm" onClick={async () => { try { await post('/api/admin/downtify/youtube-retry'); toast('Trying now', 'success'); load(); } catch (e) { toastError(e); } }}>Try now</button>
        </section>
      )}

      {!info.ready && (
        <section className={`card ${st.state === 'failed' ? 'warn' : ''}`} role="status" data-testid="downtify-status">
          <p style={{ marginTop: 0 }}><b>{STATE_TEXT[st.state] || 'Downtify is not running.'}</b></p>
          {st.detail && <p className="muted">{st.detail}</p>}
          {st.error && <p className="adm-err">{st.error}</p>}
          {st.state === 'failed' && <button className="btn btn-sm" onClick={restart}>Try again</button>}
        </section>
      )}

      <section className="card">
        <form className="row wrap dt-find" onSubmit={(e) => { e.preventDefault(); find(); }}>
          <Field label="Song name or link" hint="A name, or a Spotify, YouTube Music, Deezer or SoundCloud link to a song, album, playlist or artist." className="dt-q">
            <input className="input" value={q} onChange={(e) => setQ(e.target.value)} placeholder="Jalebi Baby, or paste a link" disabled={!info.ready} data-testid="downtify-q" />
          </Field>
          <button className="btn btn-primary" type="submit" disabled={!info.ready || finding || !q.trim()} data-testid="downtify-find">{finding ? 'Finding…' : 'Find'}</button>
        </form>

        {finding && <SkeletonRows n={4} />}
        {found && (
          <div className="dt-results" data-testid="downtify-results">
            {found.kind !== 'search' && (
              <div className="row dt-head">
                <Cover url={found.cover_url} size={56} />
                <div><b>{found.name}</b>{found.subtitle && <div className="muted small ell">{found.subtitle}</div>}</div>
              </div>
            )}
            {found.albums.length > 0 && (
              <ul className="dt-albums" aria-label="Albums">
                {found.albums.map((a) => (
                  <li key={a.url}><button type="button" className="btn btn-sm" onClick={() => find(a.url)}><Cover url={a.cover_url} size={28} /> {a.name}{a.year && ` (${a.year})`}</button></li>
                ))}
              </ul>
            )}
            {!found.songs.length && !found.albums.length && <Empty icon="search" title="Nothing found">Try other words, or paste a link.</Empty>}
            {found.songs.length > 0 && (
              <>
                <Check label={allOn ? 'Unselect all' : `Select all ${found.songs.length}`} checked={allOn}
                  onChange={(v) => setPicked(v ? Object.fromEntries(found.songs.map((_, i) => [i, true])) : {})} />
                <ul className="dt-list">
                  {found.songs.map((s, i) => (
                    <li key={`${s.id}-${i}`}>
                      <label className="dt-row">
                        <input type="checkbox" checked={!!picked[i]} onChange={(e) => setPicked((p) => ({ ...p, [i]: e.target.checked }))} aria-label={`Pick ${s.title}`} />
                        <Cover url={s.cover_url} />
                        <span className="dt-t ell"><b>{s.title}</b><span className="muted small ell">{[s.artists.join(', '), s.album].filter(Boolean).join(' · ')}</span></span>
                        <span className="muted small">{s.duration_ms ? dur(s.duration_ms) : ''}</span>
                      </label>
                    </li>
                  ))}
                </ul>
                <fieldset className="adm-rights">
                  <legend>Rights</legend>
                  <Field label="Licence">
                    <select className="select" value={licence} onChange={(e) => setLicence(e.target.value)}>
                      <option value="">Not specified</option>
                      {LICENCES.map((l) => <option key={l} value={l}>{l}</option>)}
                    </select>
                  </Field>
                  <Check label="I confirm we have the rights to publish these songs" checked={confirmed} onChange={setConfirmed} testid="downtify-rights" />
                  <p className="muted small" style={{ margin: '4px 0 0' }}>{confirmed ? 'Songs are published as soon as they are added.' : 'Without this, songs are added as drafts that only admins can see.'}</p>
                </fieldset>
                <div className="row" style={{ marginTop: 12 }}>
                  <span className="spacer" />
                  <button className="btn btn-primary" onClick={add} disabled={!chosen.length || adding} data-testid="downtify-add">
                    {adding ? 'Adding…' : `Add ${chosen.length || ''} ${chosen.length === 1 ? 'song' : 'songs'}`}
                  </button>
                </div>
              </>
            )}
          </div>
        )}
      </section>

      {info.waiting_files > 0 && (
        <section className="card row wrap">
          <span>{info.waiting_files} {info.waiting_files === 1 ? 'file is' : 'files are'} in Downtify's folder but not in the library yet.</span>
          <span className="spacer" />
          <button className="btn btn-sm" onClick={leftovers}>Add them</button>
        </section>
      )}

      <section className="card">
        <div className="row"><h3 style={{ margin: 0 }}>Recent</h3><span className="spacer" />
          {imports.some((i) => ['done', 'failed'].includes(i.status)) && <button className="btn btn-sm" onClick={clear}>Clear finished</button>}</div>
        {!imports.length && <p className="muted">Songs you add appear here while they download.</p>}
        <ul className="dt-list" data-testid="downtify-imports">
          {imports.map((i) => <ImportRow key={i.id} i={i} onRetry={retry} />)}
        </ul>
      </section>

      <YouTubeAccess ready={info.ready} />

      {info.available && (
        <section className="card" data-testid="downtify-tools">
          <h3 style={{ marginTop: 0 }}>Downtify</h3>
          <p className="muted small">If Find keeps failing, set Downtify up again. Songs signs in to Downtify afresh and resets Downtify's own account if it has to. Your library and the songs you added are not touched.</p>
          <div className="row wrap">
            <button className="btn btn-sm" onClick={setup} data-testid="downtify-setup">Set up Downtify again</button>
            <button className="btn btn-sm" onClick={restart}>Restart Downtify</button>
          </div>
          {info.log && info.log.length > 0 && (
            <details style={{ marginTop: 12 }}>
              <summary>Downtify's log</summary>
              <pre className="adm-log">{info.log.join('\n')}</pre>
            </details>
          )}
        </section>
      )}
    </div>
  );
}
