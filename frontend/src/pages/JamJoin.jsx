import React, { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import Icon from '../components/Icon';
import { useStore } from '../lib/store';
import { useDocTitle } from '../lib/hooks';
import { playerStore } from '../player/sync';
import { jamStore, joinJam, normalizeCode, openJam } from '../lib/jam';

// What an invite link (/jam/ABC234) opens: one question, then the Jam sheet.
export default function JamJoin() {
  const { code: raw } = useParams();
  const code = normalizeCode(raw);
  const nav = useNavigate();
  const ready = useStore(playerStore, (s) => !!s.deviceId);
  const j = useStore(jamStore, (s) => s);
  const [busy, setBusy] = useState(false);
  useDocTitle('Join a Jam');
  useEffect(() => {
    if (j.active && j.code === code) { nav('/', { replace: true }); openJam(); }
  }, [j.active, j.code, code]); // eslint-disable-line
  const join = async () => {
    setBusy(true);
    const ok = await joinJam(code);
    setBusy(false);
    if (ok) { nav('/', { replace: true }); openJam(); }
  };
  return (
    <div className="page">
      <div className="jam-invite card" data-testid="jam-invite">
        <span className="jam-invite-ic" aria-hidden="true"><Icon name="people" size={30} /></span>
        {code ? (
          <>
            <h1>Join the Jam {code}?</h1>
            <p className="muted">Everyone in a Jam hears the same song at the same time. {j.active ? "You'll leave the Jam you're in now." : ''}</p>
            <div className="row" style={{ justifyContent: 'center', gap: 10 }}>
              <button className="btn btn-primary" onClick={join} disabled={busy || !ready} data-testid="jam-invite-join">{ready ? 'Join the Jam' : 'Getting the player ready…'}</button>
              <button className="btn" onClick={() => nav('/', { replace: true })}>Not now</button>
            </div>
          </>
        ) : (
          <>
            <h1>That link doesn't have a Jam code</h1>
            <p className="muted">A Jam code is 6 letters and numbers. Ask for the link again, or type the code in the Jam sheet.</p>
            <button className="btn btn-primary" onClick={() => { nav('/', { replace: true }); openJam(); }}>Open the Jam sheet</button>
          </>
        )}
      </div>
    </div>
  );
}
