import React from 'react';
import Modal from '../components/Modal';
import Icon from '../components/Icon';
import { useStore } from '../lib/store';
import { setUi } from '../lib/stores';
import { installStore, installMode, installSteps, promptInstall, detectPlatform } from '../lib/install';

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
