import React from 'react';
import Modal from '../components/Modal';
import Icon from '../components/Icon';
import { useStore } from '../lib/store';
import { setUi } from '../lib/stores';
import { installStore, installMode, installSteps, promptInstall, detectPlatform } from '../lib/install';
import { authStore } from '../lib/stores';
import { inDesktopApp, onWindowsBrowser, desktopUpdate } from '../lib/desktop';

// People install the Android app with the Gaia Store app; the website never hands out the APK.
export const STORE_PAGE = 'https://store.gaiake.com/app/com.abinaavk.songs';
const STORE_PACKAGE = 'online.gaiasentinel.store';

/** The published Android app ({version_code, version_name, store_url}), or null when the server has none. */
export function useAndroidApp() {
  return useStore(authStore, (s) => (s.user && s.config && s.config.android) || null);
}

/** Browsers on Android that open intent: links (the same ones the Gaia Store website hands over from). */
function opensIntents() {
  const ua = navigator.userAgent || '';
  return /Android/i.test(ua) && /Chrome|SamsungBrowser|EdgA/i.test(ua) && !/Firefox/i.test(ua);
}

/**
 * Where "Get it on Gaia Store" goes. On Android it opens the Songs page in the Gaia Store app; when that app isn't
 * installed the browser follows the fallback, the store's web page, which says so and offers the Gaia Store app.
 * Elsewhere it is the store's web page.
 */
export function storeLink(app) {
  const page = (app && app.store_url) || STORE_PAGE;
  if (!opensIntents()) return page;
  const pkg = page.replace(/\/+$/, '').split('/').pop();
  const store = (app && app.store_package) || STORE_PACKAGE;
  return `intent://app/${encodeURIComponent(pkg)}#Intent;scheme=gaiastore;package=${store};S.browser_fallback_url=${encodeURIComponent(`${page}?nostore=1`)};end`;
}

/** Opens Songs in the Gaia Store (the app on Android, the store's page in a new tab elsewhere). */
export function openStore(app) {
  const url = storeLink(app || authStore.get().config.android);
  if (url.startsWith('intent:')) window.location.assign(url);
  else window.open(url, '_blank', 'noopener');
}

/** "Get it on Gaia Store". Shown only when the server has an Android app published. */
export function StoreButton({ className = 'btn', testid = 'store-btn' }) {
  const app = useAndroidApp();
  if (!app) return null;
  const url = storeLink(app);
  const ext = !url.startsWith('intent:');
  return (
    <a className={className} href={url} target={ext ? '_blank' : undefined} rel={ext ? 'noopener' : undefined} data-testid={testid}>
      <Icon name="download" size={18} /> Get it on Gaia Store
    </a>
  );
}


/** The Windows app on this server ({version, size, url}), or null. Not offered inside the Windows app itself. */
export function useWindowsApp() {
  const win = useStore(authStore, (s) => (s.config && s.config.windows) || null);
  return inDesktopApp() ? null : win;
}

/** Inside the Windows app: the newer Windows app on the server, if there is one. */
export function useWindowsUpdate() {
  const win = useStore(authStore, (s) => (s.config && s.config.windows) || null);
  return desktopUpdate(win);
}

/** "Download for Windows": the installer, served by this server (desktop/release). */
export function WindowsButton({ className = 'btn', testid = 'windows-btn' }) {
  const win = useWindowsApp();
  if (!win) return null;
  return (
    <a className={className} href={win.url} download data-testid={testid}>
      <Icon name="download" size={18} /> Download for Windows
    </a>
  );
}

const mb = (n) => `${Math.max(1, Math.round((n || 0) / 1048576))} MB`;

/** Opens the browser's install prompt when it can, and otherwise shows the steps for this browser. */
export async function startInstall() {
  if (installMode() === 'prompt') {
    const r = await promptInstall();
    if (r !== 'unavailable') return r;
  }
  setUi({ installOpen: true });
  return 'steps';
}

export function InstallSteps() {
  const steps = installSteps(detectPlatform());
  return <ol className="install-steps" data-testid="install-steps">{steps.map((s) => <li key={s}>{s}</li>)}</ol>;
}

export default function InstallDialog() {
  const mode = useStore(installStore, (s) => installMode(s));
  const close = () => setUi({ installOpen: false });
  return (
    <Modal title="Install Songs" onClose={close} footer={<button className="btn" onClick={close}>Done</button>}>
      <div className="install-dialog" data-testid="install-dialog">
        <p className="row" style={{ gap: 10, alignItems: 'center' }}>
          <img src="/icons/icon-192.png?v=5" alt="" width="48" height="48" style={{ borderRadius: 12 }} />
          <span>Songs opens in its own window, with no browser bar, plays in the background and keeps working with your downloads when you're offline.</span>
        </p>
        <AndroidApk />
        <WindowsApp />
        {mode === 'installed' ? (
          <p className="row" style={{ gap: 8 }}><Icon name="check" /> Songs is installed on this device.</p>
        ) : mode === 'prompt' ? (
          <button className="btn btn-primary" onClick={async () => { const r = await promptInstall(); if (r === 'accepted') close(); }} data-testid="install-now">
            <Icon name="download" size={18} /> Install
          </button>
        ) : (
          <InstallSteps />
        )}
      </div>
    </Modal>
  );
}

function WindowsApp() {
  const win = useWindowsApp();
  if (!win || !onWindowsBrowser()) return null;
  return (
    <div className="install-apk" data-testid="install-windows">
      <p><strong>Windows app.</strong> Songs in its own window on Windows 10 and 11 (version {win.version}, {mb(win.size)}), with media keys, a tray icon and sign-in through your browser.</p>
      <WindowsButton className="btn btn-primary" testid="install-windows-btn" />
      <p className="muted small">Windows may say it doesn't know the app the first time: choose More info, then Run anyway.</p>
    </div>
  );
}

function AndroidApk() {
  const app = useAndroidApp();
  if (!app || !detectPlatform().android) return null;
  return (
    <div className="install-apk" data-testid="install-apk">
      <p><strong>Android app.</strong> The full Songs app for Android (version {app.version_name}), with lock screen and Bluetooth controls. It updates itself.</p>
      <StoreButton className="btn btn-primary" testid="install-apk-btn" />
      <p className="muted small">Opens Songs in the Gaia Store app. If you don't have Gaia Store yet, its page offers it first.</p>
    </div>
  );
}
