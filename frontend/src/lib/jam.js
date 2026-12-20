// Jam: listen together. The server keeps the Jam and copies its queue and song into each member's player,
// so playback needs nothing extra here. This store only holds who is in the Jam and what the code is.
import { createStore } from './store';
import { get, post } from './api';
import { toast, toastError, uiStore } from './stores';

export const jamStore = createStore({ active: false });

const CODE = /^[A-Z2-9]{6}$/;
/** "abc 234" or "ABC-234" -> "ABC234"; "" when it can't be a Jam code. */
export function normalizeCode(raw) {
  const c = String(raw || '').replace(/[\s-]/g, '').toUpperCase();
  return CODE.test(c) ? c : '';
}

/** The full invite link for a code, on this server's own address. */
export const jamLink = (code) => `${window.location.origin}/jam/${code}`;

export function applyJam(info) {
  if (!info || typeof info !== 'object') return;
  jamStore.set(info.active ? info : { active: false });
}

export async function loadJam() {
  try { applyJam(await get('/api/jam')); } catch { /* offline: keep what we know */ }
}

async function deviceId() {
  const { playerStore } = await import('../player/sync');
  return playerStore.get().deviceId;
}

export async function startJam() {
  try { applyJam(await post('/api/jam', { device_id: await deviceId() })); return true; } catch (e) { toastError(e); return false; }
}

export async function joinJam(raw) {
  const code = normalizeCode(raw);
  if (!code) { toast('A Jam code is 6 letters and numbers.'); return false; }
  try { applyJam(await post('/api/jam/join', { device_id: await deviceId(), code })); return true; } catch (e) { toastError(e); return false; }
}

export async function leaveJam() {
  try { applyJam(await post('/api/jam/leave', {})); toast('You left the Jam. The music keeps playing here.'); } catch (e) { toastError(e); }
}

export async function setJamControl(everyone) {
  try { applyJam(await post('/api/jam/control', { control: everyone ? 'everyone' : 'host' })); } catch (e) { toastError(e); }
}

export async function shareJam(code) {
  const url = jamLink(code);
  const text = `Join my Jam on Songs (code ${code})`;
  try {
    if (navigator.share) { await navigator.share({ title: 'Join my Jam', text, url }); return; }
  } catch (e) { if (e && e.name === 'AbortError') return; }
  try { await navigator.clipboard.writeText(url); toast('Invite link copied'); } catch { toast(url); }
}

export async function copyCode(code) {
  try { await navigator.clipboard.writeText(code); toast('Code copied'); } catch { toast(code); }
}

export const openJam = (props = {}) => uiStore.set({ dialog: { kind: 'jam', props }, menu: null });

/** In a Jam a listener may use play, pause, seek and skip only when they host or the host lets everyone. */
export const mayControl = (j = jamStore.get()) => !j.active || !!j.can_control;
