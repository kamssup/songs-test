import React, { useMemo, useState } from 'react';
import Cover from './Cover';
import Icon from './Icon';
import { artistNames } from './ContextMenu';

/** Pick many songs at once, then act on them together (add to a playlist or the queue, download, remove).
 *  `actions` is a list of {label, icon, onClick(selectedTracks), danger}. */
export default function SelectList({ tracks, actions, onDone }) {
  const [picked, setPicked] = useState(() => new Set());
  const keyOf = (t, i) => (t.entry_id != null ? `e${t.entry_id}` : `t${t.id}-${i}`);
  const all = picked.size === tracks.length && tracks.length > 0;
  const chosen = useMemo(() => tracks.filter((t, i) => picked.has(keyOf(t, i))), [tracks, picked]);
  const toggle = (k) => setPicked((s) => { const n = new Set(s); if (n.has(k)) n.delete(k); else n.add(k); return n; });
  return (
    <div className="select-list" data-testid="select-list">
      <div className="select-bar">
        <button className="btn btn-sm" onClick={() => setPicked(all ? new Set() : new Set(tracks.map(keyOf)))}>{all ? 'Select none' : 'Select all'}</button>
        <span className="muted grow" aria-live="polite">{picked.size ? `${picked.size} selected` : 'Tap songs to select them'}</span>
        <button className="btn btn-sm" onClick={onDone} data-testid="select-done">Done</button>
      </div>
      <ul className="select-rows" role="listbox" aria-multiselectable="true" aria-label="Songs">
        {tracks.map((t, i) => {
          const k = keyOf(t, i);
          const on = picked.has(k);
          return (
            <li key={k} role="option" aria-selected={on} className={on ? 'on' : ''} onClick={() => toggle(k)}
              onKeyDown={(e) => { if (e.key === ' ' || e.key === 'Enter') { e.preventDefault(); toggle(k); } }} tabIndex={0}>
              <span className={`select-box ${on ? 'on' : ''}`} aria-hidden="true">{on && <Icon name="check" size={14} />}</span>
              <Cover id={t.cover_id} color={t.color} size={96} className="select-cover" label={t.title} />
              <span className="select-text"><span className="ell">{t.title}</span><span className="muted ell">{artistNames(t)}</span></span>
            </li>
          );
        })}
      </ul>
      {picked.size > 0 && (
        <div className="select-actions" role="toolbar" aria-label="Selected songs">
          {actions.map((a) => (
            <button key={a.label} className={`pill ${a.danger ? 'danger' : 'ghost'}`} onClick={async () => { await a.onClick(chosen); setPicked(new Set()); }}>
              <Icon name={a.icon} size={18} /> {a.label}
            </button>
          ))}
        </div>
      )}
    </div>
  );
}
