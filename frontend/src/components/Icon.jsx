import React from 'react';

// 24x24 stroke/fill icons, inline SVG only.
const P = {
  home: 'M3 11l9-8 9 8v9a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z',
  search: 'M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zm9 16l-4-4',
  library: 'M4 4v16M9 4v16M14 6l6 14',
  play: 'M7 4.5v15l13-7.5z',
  pause: 'M6 4h4v16H6zM14 4h4v16h-4z',
  next: 'M6 5l10 7-10 7zM18 5v14',
  prev: 'M18 5L8 12l10 7zM6 5v14',
  shuffle: 'M3 7h4l10 10h4M3 17h4l3-3M14 10l3-3h4M18 4l3 3-3 3M18 14l3 3-3 3',
  'shuffle-smart': 'M3 7h4l10 10h4M3 17h4l3-3M14 10l3-3h1M18 14l3 3-3 3M19 2.5l.9 2.1 2.1.9-2.1.9-.9 2.1-.9-2.1-2.1-.9 2.1-.9z',
  repeat: 'M4 11V9a3 3 0 0 1 3-3h13l-3-3M20 13v2a3 3 0 0 1-3 3H4l3 3',
  repeat1: 'M4 11V9a3 3 0 0 1 3-3h13l-3-3M20 13v2a3 3 0 0 1-3 3H4l3 3M11 10l1.5-1v6',
  // the classic ❤ shape
  heart: 'M12 20.6l-1.3-1.2C6 15.2 3 12.5 3 9.1 3 6.4 5.1 4.3 7.8 4.3c1.6 0 3.1.7 4.2 1.9 1.1-1.2 2.6-1.9 4.2-1.9 2.7 0 4.8 2.1 4.8 4.8 0 3.4-3 6.1-7.7 10.3L12 20.6z',
  queue: 'M3 6h14M3 11h14M3 16h8M16 14v6l5-3z',
  volume: 'M4 9v6h4l5 4V5L8 9zM16.5 8.5a5 5 0 0 1 0 7M19 6a8.5 8.5 0 0 1 0 12',
  mute: 'M4 9v6h4l5 4V5L8 9zM17 9l5 6M22 9l-5 6',
  devices: 'M3 5h14v10H3zM8 19h4M10 15v4M19 9h2v10h-6',
  more: 'M5 12h.01M12 12h.01M19 12h.01',
  plus: 'M12 5v14M5 12h14',
  minus: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM8 12h8',
  close: 'M6 6l12 12M18 6L6 18',
  back: 'M15 5l-7 7 7 7',
  forward: 'M9 5l7 7-7 7',
  chevdown: 'M6 9l6 6 6-6',
  chevup: 'M6 15l6-6 6 6',
  user: 'M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21c0-4 4-6 8-6s8 2 8 6',
  settings: 'M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z',
  mic: 'M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM5 11a7 7 0 0 0 14 0M12 18v3',
  lyrics: 'M4 6h16M4 11h10M4 16h16M4 21h8',
  expand: 'M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5',
  nowplaying: 'M3 5h18v14H3zM14 5v14M16.5 9h2M16.5 12h2',
  download: 'M12 4v11M7 11l5 5 5-5M5 20h14',
  upload: 'M12 16V5M7 9l5-5 5 5M5 20h14',
  trash: 'M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3',
  edit: 'M4 20h4L19 9l-4-4L4 16zM14 6l4 4',
  check: 'M5 12l5 5L20 7',
  info: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 11v6M12 7.5v.01',
  chart: 'M4 20V10M10 20V4M16 20v-8M22 20H2',
  clock: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 7v5l3 2',
  moon: 'M20 14A8 8 0 0 1 10 4a8 8 0 1 0 10 10z',
  shield: 'M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z',
  key: 'M14 10a4 4 0 1 0-3.9 4L13 17h2v2h2v2h3v-3l-6-6',
  list: 'M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01',
  grid: 'M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z',
  sort: 'M7 4v16M3 16l4 4 4-4M17 20V4M13 8l4-4 4 4',
  pin: 'M12 17v5M8 3h8l-1 7 3 4H6l3-4z',
  logout: 'M9 4H5a1 1 0 0 0-1 1v14a1 1 0 0 0 1 1h4M16 8l4 4-4 4M20 12H9',
  external: 'M14 4h6v6M20 4l-9 9M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5',
  drag: 'M9 6h.01M9 12h.01M9 18h.01M15 6h.01M15 12h.01M15 18h.01',
  playlist: 'M3 6h13M3 11h13M3 16h8M18 12v7M15.5 19a2.5 2.5 0 1 0 5 0 2.5 2.5 0 0 0-5 0',
  album: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 14a2 2 0 1 0 0-4 2 2 0 0 0 0 4z',
  sparkle: 'M12 3l2 6 6 2-6 2-2 6-2-6-6-2 6-2z',
  warn: 'M12 3l10 18H2zM12 10v5M12 18v.01',
  copy: 'M9 9h11v11H9zM5 15V5h10',
  refresh: 'M20 11a8 8 0 0 0-14-4M4 4v4h4M4 13a8 8 0 0 0 14 4M20 20v-4h-4',
  offline: 'M5 12.5a10 10 0 0 1 3-2M2 8.8a15 15 0 0 1 4-2.6M9 16a5 5 0 0 1 6 0M12 20h.01M3 3l18 18',
  phone: 'M8 3h8a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM12 18h.01',
  laptop: 'M5 5h14v10H5zM2 19h20',
  save: 'M12 3v10M8 9l4 4 4-4M5 15v4a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-4',
  radio: 'M5.5 6h13a4 4 0 0 1 4 4v7a4 4 0 0 1-4 4h-13a4 4 0 0 1-4-4v-7a4 4 0 0 1 4-4zM4.5 13.5a3.5 3.5 0 1 0 7 0 3.5 3.5 0 1 0-7 0M14 11h5.5M14 13.5h5.5M14 16h3.5M7 6l7-4.5',
  people: 'M9 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7zM2.5 20c0-3.5 3-5.5 6.5-5.5s6.5 2 6.5 5.5M16 4.3a3.5 3.5 0 0 1 0 6.4M18 14.8c2.2.6 3.5 2.4 3.5 5.2',
  share: 'M12 15V3M8 7l4-4 4 4M5 12v7a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-7',
  back10: 'M3.5 12a8.5 8.5 0 1 0 2.6-6.1M3.5 3.5v4.5H8',
  fwd10: 'M20.5 12a8.5 8.5 0 1 1-2.6-6.1M20.5 3.5v4.5H16',
  'add-circle': 'M12 2.8a9.2 9.2 0 1 0 0 18.4 9.2 9.2 0 1 0 0-18.4zM12 8v8M8 12h8',
  added: 'M12 2.8a9.2 9.2 0 1 0 0 18.4 9.2 9.2 0 1 0 0-18.4z',
  globe: 'M12 3a9 9 0 1 0 0 18 9 9 0 1 0 0-18zM3 12h18M12 3c2.5 2.7 3.8 5.7 3.8 9s-1.3 6.3-3.8 9c-2.5-2.7-3.8-5.7-3.8-9S9.5 5.7 12 3z',
  lock: 'M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3',
  speaker: 'M7 3h10a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM12 8h.01M12 17a3 3 0 1 0 0-6 3 3 0 0 0 0 6z',
};
const FILLED = new Set(['play', 'pause', 'next', 'prev', 'heart-fill', 'added']);

export default function Icon({ name, size = 20, fill, className = '', title, ...rest }) {
  const isFill = fill ?? FILLED.has(name);
  const d = P[name === 'heart-fill' ? 'heart' : name];
  return (
    <svg className={`icon ${name === 'heart-fill' ? 'heart-on ' : ''}${className}`} width={size} height={size} viewBox="0 0 24 24" fill={isFill || name === 'heart-fill' ? 'currentColor' : 'none'}
      stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden={title ? undefined : 'true'} role={title ? 'img' : undefined} focusable="false" {...rest}>
      {title ? <title>{title}</title> : null}
      <path d={d} />
      {name === 'added' ? <path d="M8 12.2l2.8 2.8L16.2 9.4" fill="none" stroke="var(--bg)" strokeWidth="2.2" /> : null}
      {name === 'back10' || name === 'fwd10' ? <text x="12" y="15.6" textAnchor="middle" fontSize="8.5" fontWeight="700" fill="currentColor" stroke="none" fontFamily="inherit">10</text> : null}
    </svg>
  );
}

export function Equalizer({ playing = true }) {
  return (
    <span className={`eq ${playing ? '' : 'paused'}`} aria-hidden="true">
      <i /><i /><i />
    </span>
  );
}

export function Logo({ size = 40, text = true }) {
  // A little radio: the dial is the accent colour, the speaker grille is drawn in the text colour.
  return (
    <span className="logo">
      <svg className="dial" width={size} height={size} viewBox="0 0 48 48" aria-hidden="true">
        <rect x="3" y="12" width="42" height="30" rx="8" fill="none" stroke="currentColor" strokeWidth="2.6" />
        <circle cx="16" cy="27" r="7" fill="var(--mustard)" stroke="currentColor" strokeWidth="2.6" />
        <path d="M28 22h11M28 27h11M28 32h7M14 12l14-9" fill="none" stroke="currentColor" strokeWidth="2.6" strokeLinecap="round" />
      </svg>
      {text ? <span className="logo-text">Songs</span> : <span className="sr-only">Songs</span>}
    </span>
  );
}
