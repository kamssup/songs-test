import React, { useEffect, useRef, useState } from 'react';
import { api, get, post, del } from '../../lib/api';
import { ago } from '../../lib/fmt';
import { toast, toastError } from '../../lib/stores';
import { Check } from './common';

// What helps when YouTube refuses downloads: SoundCloud as a second source, and signing Downtify in to YouTube.
const STATE = {
  valid: 'Signed in. YouTube accepts these cookies.',
  signed_out: 'YouTube signed these cookies out. Export new ones and upload them.',
  no_account: 'These cookies are not signed in to a Google account. Export them while signed in.',
  error: 'Songs could not reach YouTube to check them. It tries again by itself.',
  unknown: 'Not checked yet.',
};

export default function YouTubeAccess({ ready }) {
  const [cookies, setCookies] = useState(null);
  const [sc, setSc] = useState(null);
  const [busy, setBusy] = useState(false);
  const file = useRef(null);

  const load = () => {
    get('/api/admin/downtify/cookies').then(setCookies).catch(() => setCookies(null));
    get('/api/admin/downtify/sources').then((r) => setSc(r.soundcloud)).catch(() => setSc(null));
  };
  useEffect(() => { if (ready) load(); }, [ready]);

  const setSoundcloud = async (on) => {
    try { const r = await post('/api/admin/downtify/sources', { soundcloud: on }); setSc(r.soundcloud); } catch (e) { toastError(e); }
  };
  const upload = async (e) => {
    const f = e.target.files && e.target.files[0];
    e.target.value = '';
    if (!f) return;
    setBusy(true);
    try {
      const r = await api('/api/admin/downtify/cookies', { method: 'POST', body: f, headers: { 'Content-Type': 'text/plain' } });
      setCookies(r);
      toast('Cookies saved. Downtify checks them now.', 'success');
      setTimeout(load, 8000);
    } catch (err) { toastError(err); } finally { setBusy(false); }
  };
  const check = async () => {
    setBusy(true);
    try { setCookies(await post('/api/admin/downtify/cookies/check')); } catch (e) { toastError(e); } finally { setBusy(false); }
  };
  const remove = async () => {
    if (!window.confirm('Remove the YouTube cookies from Downtify?')) return;
    try { await del('/api/admin/downtify/cookies'); toast('Cookies removed', 'success'); load(); } catch (e) { toastError(e); }
  };

  if (!ready) return null;
  return (
    <section className="card" data-testid="youtube-access">
      <h3 style={{ marginTop: 0 }}>When YouTube refuses downloads</h3>
      <p className="muted small">
        If YouTube asks this server to prove it isn&apos;t a bot, Songs pauses downloads, waits (20 minutes at first, longer if it happens again) and then tries the songs again by itself.
        Two things make it happen less.
      </p>

      {sc !== null && (
        <>
          <Check label="Also look on SoundCloud when YouTube can't give a song" checked={!!sc} onChange={setSoundcloud} testid="downtify-soundcloud" />
          <p className="muted small" style={{ margin: '2px 0 12px' }}>SoundCloud needs no sign-in, but its copies are often lower quality (about 128 kbps) and are sometimes covers or remixes.</p>
        </>
      )}

      <b>YouTube sign-in</b>
      {cookies && cookies.configured ? (
        <p className="small" style={{ margin: '4px 0' }}>
          {STATE[cookies.state] || cookies.message || STATE.unknown}
          {cookies.checked_at && <span className="muted"> Checked {ago(Date.parse(cookies.checked_at) / 1000)}.</span>}
        </p>
      ) : (
        <p className="muted small" style={{ margin: '4px 0' }}>Not signed in. Downtify downloads from YouTube without an account.</p>
      )}
      <div className="row wrap" style={{ gap: 8 }}>
        <input ref={file} type="file" accept=".txt,text/plain" hidden onChange={upload} data-testid="cookies-file" />
        <button className="btn btn-sm" onClick={() => file.current && file.current.click()} disabled={busy || (cookies && cookies.locked)}>
          {cookies && cookies.configured ? 'Upload new cookies.txt' : 'Upload cookies.txt'}
        </button>
        {cookies && cookies.configured && <button className="btn btn-sm" onClick={check} disabled={busy}>Check now</button>}
        {cookies && cookies.configured && !cookies.locked && <button className="btn btn-sm" onClick={remove} disabled={busy}>Remove</button>}
      </div>
      <details style={{ marginTop: 8 }}>
        <summary className="small">What signing in means for your Google account</summary>
        <ul className="small muted" style={{ paddingLeft: 18 }}>
          <li>A cookies.txt is your signed-in YouTube session. Anyone who has the file can use that Google account until it signs out, so keep it private and never paste it into a chat.</li>
          <li>Use a separate Google account made only for this, not your main one. Google can limit or close an account it sees downloading a lot.</li>
          <li>To make the file: open a private browser window, sign in to YouTube with that account, export the cookies with a cookies.txt browser extension, then close the window without signing out.</li>
          <li>The file goes only to Downtify on this server, which keeps it signed in by itself. Remove it here at any time; signing out of that account in Google also ends it.</li>
        </ul>
      </details>
    </section>
  );
}
