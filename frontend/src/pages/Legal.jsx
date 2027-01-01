import React from 'react';
import { Link } from 'react-router-dom';
import { Logo } from '../components/Icon';
import { useStore } from '../lib/store';
import { authStore } from '../lib/stores';
import { useDocTitle } from '../lib/hooks';

// The privacy policy and terms. Public pages (no sign-in needed), so people can read them before signing up.
// Every statement here matches what the server really does; change both together. The operator's name and contact
// come from Admin > Settings, because each Songs server is run by someone different.

const UPDATED = '31 December 2026';

function useOperator() {
  const cfg = useStore(authStore, (s) => s.config) || {};
  const op = cfg.operator || {};
  const name = op.name || 'the person who runs this Songs server';
  const contact = op.email
    ? <a href={`mailto:${op.email}`}>{op.email}</a>
    : <>the admin of this server</>;
  return { name, contact, site: window.location.host };
}

function LegalPage({ title, children }) {
  const user = useStore(authStore, (s) => s.user);
  return (
    <div className="auth-wrap legal-wrap">
      <main className="auth-card legal-card">
        <Link to={user ? '/' : '/login'} aria-label="Songs home"><Logo /></Link>
        <h1>{title}</h1>
        <p className="muted legal-date">Last updated {UPDATED}</p>
        {children}
        <nav className="legal-foot" aria-label="Legal">
          <Link to="/privacy">Privacy</Link>
          <Link to="/terms">Terms</Link>
          <Link to={user ? '/' : '/login'}>{user ? 'Back to Songs' : 'Log in'}</Link>
        </nav>
      </main>
    </div>
  );
}

export function Privacy() {
  useDocTitle('Privacy');
  const { name, contact, site } = useOperator();
  return (
    <LegalPage title="Privacy">
      <p className="legal-lead">
        Songs at {site} is a private music server run by {name}. It keeps only what it needs to play your music, shows no
        ads and has no analytics or trackers. Nothing about you is sold.
      </p>

      <h2>What Songs keeps</h2>
      <ul>
        <li><b>Your account:</b> email, display name and, if you add one, a profile picture. Your password is stored only as
          an Argon2 hash, never as text. If you sign in with Google, Songs gets your email, your name and a Google account
          number from Google, and nothing else.</li>
        <li><b>Your music:</b> likes, playlists, the songs you play (which song, when and for how long), your queue and
          place in a song, your settings, and Jam sessions you join. <i>Private session</i> in Settings stops plays being
          recorded.</li>
        <li><b>Your devices:</b> the name and type of each phone or browser you play on (like “Motorola Edge, phone”).</li>
        <li><b>Sign-ins:</b> for each signed-in device, its IP address and when it was last used. This is removed when you
          sign out or after 30 days.</li>
        <li><b>A security log</b> of actions like sign-ins, password changes and admin changes, with the IP address. The
          IP addresses are removed after one year.</li>
      </ul>

      <h2>Cookies and storage</h2>
      <p>
        Songs uses one cookie to keep you signed in (<code>gs_session</code>, up to 30 days), and two short-lived ones
        only while you link a Google account or sign in to the phone app. Your browser and the phone app also keep your
        settings and copies of songs and playlists for offline listening. There are no advertising or tracking cookies,
        so there is nothing to accept or reject.
      </p>

      <h2>Who sees your information</h2>
      <ul>
        <li><b>The admin</b> can see your email, name, when you signed in and your listening stats, to run the server and
          keep it safe.</li>
        <li><b>Other listeners</b> see your display name and picture in a Jam you join and on playlists you make public
          or share.</li>
        <li><b>Cloudflare</b> carries all traffic to this site and protects it, so it handles your IP address and requests.</li>
        <li><b>Google</b>, if you choose to sign in with Google. Also if you choose to cast: finding speakers and TVs uses
          Google's Cast software. Your browser loads it from Google when you choose <i>Cast to a speaker or TV</i> (so
          Google sees your IP address); in the phone app it is part of Google Play services and starts when you open the
          Connect list. If you play on a Chromecast or Google speaker, it
          gets the song's name, artist, cover and a temporary link to the audio, but not your account.</li>
        <li>When the admin turns on song lookups, Songs asks MusicBrainz and the Cover Art Archive about song and album
          names. Nothing about you is sent.</li>
        <li>If this server sends email (for a password reset), it goes through the mail service the admin set up.</li>
      </ul>

      <h2>Your choices</h2>
      <ul>
        <li><b>Download your data:</b> Settings, <i>Export my data</i>, gives you your playlists, likes, history and settings
          as a file.</li>
        <li><b>Delete your account:</b> Account, <i>Delete my account</i>. Your account, playlists, likes, history, devices,
          sign-ins and profile picture are deleted straight away. The security log keeps a note that an account was
          deleted, with the email hidden (like a***@example.com). The server's daily backups lose the data as older
          backups are replaced.</li>
        <li><b>Questions or corrections:</b> contact {contact}.</li>
      </ul>

      <h2>Children</h2>
      <p>Songs is for people aged 18 or over. Younger people need a parent or guardian's permission to have an account.</p>

      <h2>Keeping it safe</h2>
      <p>
        Every connection uses HTTPS, passwords are hashed and sign-in attempts are limited. If your information is
        ever exposed, you will be told as soon as possible.
      </p>

      <h2>Changes</h2>
      <p>If this page changes, the date at the top changes too.</p>
    </LegalPage>
  );
}

export function Terms() {
  useDocTitle('Terms');
  const { name, contact, site } = useOperator();
  return (
    <LegalPage title="Terms">
      <p className="legal-lead">
        Songs at {site} is a private music server run by {name}. By making an account or using Songs, you agree to these
        terms and to the <Link to="/privacy">privacy page</Link>.
      </p>

      <h2>Your account</h2>
      <ul>
        <li>You must be 18 or over, or have a parent or guardian's permission.</li>
        <li>One account per person. Keep your password to yourself; you are responsible for what happens on your account.</li>
        <li>Use a real email you can read, so you can get back into your account.</li>
      </ul>

      <h2>The music</h2>
      <ul>
        <li>The music here is for your own personal listening. Don't copy, share, sell, broadcast or publish it, or
          recordings of it.</li>
        <li>Songs saved on your phone for offline listening, and any song files the admin lets you save, are for you only.</li>
        <li>If you hold the rights to a song here and want it removed, contact {contact}. It will be taken down promptly.</li>
      </ul>

      <h2>Fair use of the service</h2>
      <ul>
        <li>Don't try to get into other people's accounts or data, or parts of Songs you were not given.</li>
        <li>Don't overload the server, scrape it, or use it to bother other people.</li>
        <li>Playlist names and descriptions you make public must be lawful and kind. The admin may remove them.</li>
      </ul>

      <h2>No promises</h2>
      <p>
        Songs is provided as it is, without payment and without a guarantee. It may be down at times, songs may be
        added or removed, and features may change. Keep your own copy of anything important (Settings, <i>Export my data</i>).
        As far as the law allows, the person running Songs is not responsible for losses from using it.
      </p>

      <h2>Ending</h2>
      <p>
        You can delete your account at any time in Account. The admin may suspend or remove accounts that break these
        terms, and may close the service.
      </p>

      <h2>Questions</h2>
      <p>Contact {contact}.</p>
    </LegalPage>
  );
}
