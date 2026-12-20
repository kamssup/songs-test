import React from 'react';
import Icon from './Icon';
import { useStore } from '../lib/store';
import { jamStore, openJam } from '../lib/jam';

/** Opens the Jam sheet. Lit while you're in a Jam. */
export default function JamButton({ children }) {
  const active = useStore(jamStore, (j) => !!j.active);
  return (
    <button className={`icon-btn ${active ? 'on' : ''}`} aria-label={active ? 'Jam: listening together' : 'Jam: listen together'} aria-pressed={active}
      onClick={() => openJam()} data-testid="jam-button">
      <Icon name="people" />{children}
    </button>
  );
}
