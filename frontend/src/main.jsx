import React from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import './lib/install'; // listen for the browser's install prompt before the app renders
import App from './App';
import './lib/nowcolor'; // the song playing's colour, for the playing row and the playlist pages
import { applyTheme, settingsStore } from './lib/stores';
import { startBackToClose } from './lib/backclose';
import './styles.css';

applyTheme();
startBackToClose(); // the phone's Back button closes menus, dialogs and the full-screen player first
settingsStore.subscribe(applyTheme);
window.matchMedia('(prefers-color-scheme: light)').addEventListener?.('change', () => applyTheme());

createRoot(document.getElementById('root')).render(
  <BrowserRouter>
    <App />
  </BrowserRouter>,
);

if ('serviceWorker' in navigator && import.meta.env.PROD) {
  window.addEventListener('load', () => { navigator.serviceWorker.register('/sw.js').catch(() => {}); });
}
if (import.meta.env.PROD) import('./lib/appupdate').then((m) => m.startUpdateChecks()).catch(() => {});
