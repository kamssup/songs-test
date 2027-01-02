// The Songs app for Windows (desktop/) is a window onto this website. It sets window.__SONGS_DESKTOP__ before the
// page's own scripts run, so the website can tell it is inside the app.
import { post } from './api';

export const inDesktopApp = () => typeof window !== 'undefined' && !!window.__SONGS_DESKTOP__;

/** The version of the Windows app this page is in (null in a browser). */
export const desktopVersion = () => (inDesktopApp() && window.__SONGS_DESKTOP__.version) || null;

/** true when version `a` is newer than `b` ("1.10.0" > "1.9.2"). */
export function newerVersion(a, b) {
  const p = (v) => String(v || '').split('.').map((n) => parseInt(n, 10) || 0);
  const x = p(a), y = p(b);
  for (let i = 0; i < Math.max(x.length, y.length); i++) {
    if ((x[i] || 0) !== (y[i] || 0)) return (x[i] || 0) > (y[i] || 0);
  }
  return false;
}

/** Inside the Windows app, when the server has a newer one: { version, url, size } to download. No auto-update:
    the person downloads and runs it when they choose (sign-in and settings stay). */
export function desktopUpdate(win) {
  const have = desktopVersion();
  return win && have && newerVersion(win.version, have) ? win : null;
}

/** A Windows computer in an ordinary browser: where "Get Songs for Windows" is offered. */
export const onWindowsBrowser = () => !inDesktopApp() && /Windows NT/.test(navigator.userAgent || '');

const VERIFIER = 'gs.appVerifier';
const b64url = (bytes) => btoa(String.fromCharCode(...new Uint8Array(bytes))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');

/**
 * Google refuses to sign in inside an app's window, so the app signs in through the computer's browser, the same way
 * the Android app does (routes/app_android.py): a secret stays here, the browser gets its hash, and the one-time code
 * the browser hands back (songs-desktop://auth?code=...) only works together with the secret.
 * The app opens /api/auth/app/start in the browser instead of following it in its window (desktop/src-tauri).
 */
export async function startDesktopGoogle() {
  const verifier = b64url(crypto.getRandomValues(new Uint8Array(32)));
  const challenge = b64url(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier)));
  try { localStorage.setItem(VERIFIER, verifier); } catch { /* private window: the sign-in then can't finish */ }
  window.location.href = `/api/auth/app/start?challenge=${challenge}&scheme=songs-desktop`;
}

/** Back from the browser with ?app_code=...: trade it (with the secret) for this window's own session. */
export async function finishDesktopGoogle(code) {
  let verifier = '';
  try { verifier = localStorage.getItem(VERIFIER) || ''; localStorage.removeItem(VERIFIER); } catch { /* ignore */ }
  await post('/api/auth/app/exchange', { code, verifier, device_name: 'Songs app on Windows' });
}
