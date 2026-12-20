import React, { useEffect, useRef, useState } from 'react';
import { Avatar } from '../shell/Header';
import Modal from './Modal';
import Icon from './Icon';
import { useStore } from '../lib/store';
import { closeDialog } from './ContextMenu';
import { jamStore, startJam, joinJam, leaveJam, setJamControl, shareJam, copyCode, normalizeCode } from '../lib/jam';

// The Jam sheet: start one, join one with a code, or see who is listening and invite more people.
export default function JamDialog({ code: preset = '' }) {
  const j = useStore(jamStore, (s) => s);
  const [code, setCode] = useState(preset);
  const [busy, setBusy] = useState(false);
  const [everyone, setEveryone] = useState(null);   // the switch moves at once; the server's answer then takes over
  const run = async (fn) => { setBusy(true); try { await fn(); } finally { setBusy(false); } };
  // Starting, joining or leaving swaps the sheet's contents, which drops the focused button: put focus back inside,
  // so Escape and Tab keep working.
  const box = useRef(null);
  useEffect(() => {
    const el = box.current;
    if (el && !el.contains(document.activeElement)) el.querySelector('[data-focus-first]')?.focus();
  }, [j.active]);
  if (!j.active) {
    const ok = !!normalizeCode(code);
    return (
      <Modal title="Jam" onClose={closeDialog}>
        <div className="jam" data-testid="jam-sheet" ref={box}>
          <p className="jam-lead"><Icon name="people" size={22} /> Everyone in a Jam hears the same song at the same time. Start one and share the code, or join a friend's.</p>
          <button className="btn btn-primary jam-wide" disabled={busy} onClick={() => run(startJam)} data-testid="jam-start" data-focus-first=""><Icon name="people" size={18} />Start a Jam</button>
          <div className="jam-or"><span>or join with a code</span></div>
          <form className="row jam-join" onSubmit={(e) => { e.preventDefault(); if (ok) run(() => joinJam(code)); }}>
            <label className="sr-only" htmlFor="jam-code">Jam code</label>
            <input id="jam-code" className="input jam-code-in" value={code} maxLength={8} placeholder="CODE" autoCapitalize="characters" autoComplete="off" spellCheck="false"
              onChange={(e) => setCode(e.target.value.toUpperCase())} data-testid="jam-code-input" />
            <button className="btn" type="submit" disabled={!ok || busy} data-testid="jam-join">Join</button>
          </form>
        </div>
      </Modal>
    );
  }
  const host = (j.members || []).find((m) => m.host);
  return (
    <Modal title="Jam" onClose={closeDialog}>
      <div className="jam" data-testid="jam-sheet" ref={box}>
        <p className="jam-lead">Everyone here hears the same song at the same time. Share the code or the link to bring friends in.</p>
        <div className="jam-code" aria-label={`Jam code ${j.code.split('').join(' ')}`} data-testid="jam-code">
          {j.code.split('').map((c, i) => <span key={i} aria-hidden="true">{c}</span>)}
        </div>
        <div className="row jam-actions">
          <button className="btn" onClick={() => copyCode(j.code)}><Icon name="copy" size={18} />Copy code</button>
          <button className="btn btn-primary" onClick={() => shareJam(j.code)} data-testid="jam-invite" data-focus-first=""><Icon name="share" size={18} />Invite</button>
        </div>
        <h3 className="jam-h">Listening ({(j.members || []).length})</h3>
        <ul className="jam-members" data-testid="jam-members">
          {(j.members || []).map((m) => (
            <li key={m.id} className={m.online ? '' : 'away'}>
              <span className="jam-av-wrap" aria-hidden="true"><Avatar user={{ display_name: m.name, avatar_id: m.avatar_id }} size={32} /></span>
              <span className="jam-name ell">{m.name}{m.you ? ' (you)' : ''}</span>
              {m.host && <span className="badge">Host</span>}
              {!m.online && <span className="muted jam-away">away</span>}
            </li>
          ))}
        </ul>
        {j.you_are_host ? (
          <label className="jam-switch">
            <span>Let everyone control playback<small className="muted">Otherwise only you can play, pause and skip. Everyone can add songs.</small></span>
            <input type="checkbox" role="switch" className="switch" checked={everyone ?? j.control === 'everyone'} onChange={(e) => { const v = e.target.checked; setEveryone(v); setJamControl(v).finally(() => setEveryone(null)); }} data-testid="jam-control" />
          </label>
        ) : (
          <p className="muted jam-note">{j.control === 'everyone' ? 'Everyone can play, pause and skip.' : `${host ? host.name : 'The host'} controls playback. You can add songs to the queue.`}</p>
        )}
        <button className="btn btn-danger jam-wide" disabled={busy} onClick={() => run(leaveJam)} data-testid="jam-leave">Leave Jam</button>
      </div>
    </Modal>
  );
}

/** A small "Jam · ABC234" button shown in the player while you're in a Jam. */
export function JamPill({ onOpen, className = '' }) {
  const j = useStore(jamStore, (s) => s);
  if (!j.active) return null;
  return (
    <button className={`jam-pill ${className}`} onClick={onOpen} aria-label={`Jam ${j.code}, ${(j.members || []).length} listening. Open the Jam`} data-testid="jam-pill">
      <Icon name="people" size={16} /><span>Jam · {j.code}</span>
    </button>
  );
}
