import React from 'react';
import Modal from '../components/Modal';
import Icon from '../components/Icon';
import { useStore } from '../lib/store';
import { setUi } from '../lib/stores';
import { installStore, installMode, installSteps, promptInstall, detectPlatform } from '../lib/install';
import { authStore, toast } from '../lib/stores';
import { post } from '../lib/api';

export const APK_URL = '/api/app/android/songs.apk';

/** The published Android app ({version_code, version_name}), or null when the server has none. */
export function useAndroidApp() {
  return useStore(authStore, (s) => (s.user && s.config && s.config.android) || null);
}

/**
 * Starts the APK download with a link that works without the login cookie. Android's download manager (and some
 * browsers) fetch downloads without the site's cookies, so a plain link saved the "Sign in required" error as the
 * APK, and Android refused to install it.
 */
export async function downloadApk(event) {
  if (event) event.preventDefault();
  let url = APK_URL;
  try { url = (await post('/api/app/android/link')).url || APK_URL; } catch { /* fall back to the cookie link */ }
  window.location.assign(url);
  toast('Downloading Songs. When it finishes, open it from your notifications and tap Install.', 'info', 9000);
}

/** Downloads the Android app (APK). Shown only when the server has one published. */
export function ApkButton({ className = 'btn', testid = 'apk-btn' }) {
  const app = useAndroidApp();
  if (!app) return null;
  return (
    <a className={className} href={APK_URL} onClick={downloadApk} data-testid={testid}>
      <Icon name="download" size={18} /> Android app (APK)
    </a>
  );
}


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

function AndroidApk() {
  const app = useAndroidApp();
  if (!app || !detectPlatform().android) return null;
  return (
    <div className="install-apk" data-testid="install-apk">
      <p><strong>Android app.</strong> The full Songs app for Android (version {app.version_name}), with lock screen and Bluetooth controls. It updates itself.</p>
      <ApkButton className="btn btn-primary" testid="install-apk-btn" />
      <p className="muted small">When the download finishes, open it from your notifications or the Files app and tap Install. If Android asks, allow your browser to install apps.</p>
    </div>
  );
}
