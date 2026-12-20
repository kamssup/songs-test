import React, { useCallback, useEffect, useState } from 'react';
import { get, post } from '../../lib/api';
import { ago } from '../../lib/fmt';
import { toast, toastError } from '../../lib/stores';
import { usePoll } from './common';

// Songs builds this website itself whenever its sources change (sitebuild.py). This card shows how that stands.
export function siteText(s) {
  if (!s) return '';
  if (s.state === 'building') return `Building the website: ${s.step || 'working'}.`;
  if (s.state === 'failed') return 'The last website build failed. The site keeps showing the last good build.';
  if (s.state === 'stopped') return 'A website build stopped when Songs restarted. It starts again by itself.';
  if (!s.built_hash) return s.enabled ? 'Songs will build the website in a moment.' : 'This server serves the website from the code folder.';
  if (!s.up_to_date) return s.enabled ? 'The website changed. Songs will build the new version in a moment.' : 'The website sources changed since the last build.';
  return 'The website is up to date.';
}

export default function SiteBuild() {
  const [s, setS] = useState(null);
  const [showLog, setShowLog] = useState(false);
  const load = useCallback(() => get('/api/admin/site').then(setS).catch(() => {}), []);
  useEffect(() => { load(); }, [load]);
  usePoll(load, s && (s.state === 'building' || !s.up_to_date) ? 3000 : 30000);
  if (!s) return null;
  const rebuild = async () => {
    try { await post('/api/admin/site/rebuild'); toast('Building the website again', 'success'); setTimeout(load, 1500); } catch (e) { toastError(e); }
  };
  return (
    <section className={`card ${s.state === 'failed' ? 'warn' : ''}`} style={{ marginTop: 16 }} aria-label="Website" data-testid="site-build" role="status">
      <div className="row"><h3 style={{ margin: 0 }}>Website</h3><span className="spacer" />
        {s.enabled && <button className="btn btn-sm" disabled={s.state === 'building'} onClick={rebuild}>Rebuild</button>}
      </div>
      <p style={{ margin: '8px 0 0' }}>{siteText(s)}</p>
      {s.error && <p className="adm-err">{s.error}</p>}
      <p className="muted small" style={{ margin: '6px 0 0' }}>
        {[s.built_at && `Built ${ago(s.built_at)}`, s.node && `Node ${s.node}`].filter(Boolean).join(' · ')}
      </p>
      {s.log && (
        <>
          <button className="btn btn-sm btn-ghost" style={{ marginTop: 8 }} onClick={() => setShowLog((v) => !v)} aria-expanded={showLog}>
            {showLog ? 'Hide the build log' : 'Show the build log'}
          </button>
          {showLog && <pre className="adm-log">{s.log}</pre>}
        </>
      )}
    </section>
  );
}
