import React, { useEffect, useState } from 'react';
import { Async, SkeletonRows } from '../../components/States';
import { put } from '../../lib/api';
import { useApi } from '../../lib/hooks';
import { toast, toastError, authStore } from '../../lib/stores';
import { get } from '../../lib/api';

// the header menu shows Wrapped from the site's config, so it follows a change at once
const refreshConfig = () => get('/api/auth/config').then((c) => authStore.set({ config: c })).catch(() => {});
import { PageTitle, Field, Check } from './common';
import TidyNames from './TidyNames';

const REG_LABEL = { invite: 'Invite only', approval: 'Anyone can ask; an admin approves', open: 'Anyone can sign up', closed: 'Closed to new people' };

/** Wrapped stays hidden until an admin opens a year here; it can be locked again any time. Saves at once. */
function WrappedCard({ years, onSaved }) {
  const now = new Date().getFullYear();
  const [open, setOpen] = useState(years || []);
  const [busy, setBusy] = useState(false);
  const flip = async (y) => {
    const next = open.includes(y) ? open.filter((x) => x !== y) : [...open, y];
    setBusy(true);
    try {
      const r = await put('/api/admin/settings', { wrapped_years: next });
      setOpen(r.wrapped_years || next);
      toast(next.includes(y) ? `Wrapped ${y} is open for everyone` : `Wrapped ${y} is locked`, 'success');
      onSaved && onSaved();
    } catch (e) { toastError(e); } finally { setBusy(false); }
  };
  return (
    <section className="card adm-narrow" data-testid="settings-wrapped">
      <h3>Wrapped</h3>
      <p className="muted small" style={{ marginTop: 0 }}>Each listener's year in music: top songs, artists, albums, genres and minutes. It stays hidden until you open a year.</p>
      {[now, now - 1].map((y) => {
        const isOpen = open.includes(y);
        return (
          <div className="set-row" key={y} style={{ display: 'flex', alignItems: 'center', gap: 10, padding: '8px 0' }}>
            <span className="grow"><b>{y}</b> <span className={`badge ${isOpen ? 'ok' : ''}`}>{isOpen ? 'Open' : 'Locked'}</span></span>
            <a className="btn btn-sm" href={`/wrapped?preview=1&year=${y}`}>Preview</a>
            <button type="button" className={`btn btn-sm ${isOpen ? '' : 'btn-primary'}`} disabled={busy} onClick={() => flip(y)} data-testid={`wrapped-${y}`}>{isOpen ? 'Lock' : 'Open for everyone'}</button>
          </div>
        );
      })}
    </section>
  );
}

export default function Settings() {
  const state = useApi('/api/admin/settings');
  const [v, setV] = useState(null);
  const [busy, setBusy] = useState(false);
  const [tidyOpen, setTidyOpen] = useState(false);
  useEffect(() => { if (state.data) setV({ ...state.data }); }, [state.data]);
  const set = (p) => setV((x) => ({ ...x, ...p }));

  const save = async (e) => {
    e.preventDefault();
    const out = { ...v };
    delete out.registration_effective;
    delete out.ffmpeg_available;
    delete out.wrapped_years;            // saved by its own card
    ['aac_bitrate_k', 'transcode_cache_mb', 'max_queue'].forEach((k) => { if (k in out) out[k] = out[k] === '' ? null : Number(out[k]); });
    setBusy(true);
    try { await put('/api/admin/settings', out); toast('Settings saved', 'success'); state.reload(); refreshConfig(); } catch (er) { toastError(er); } finally { setBusy(false); }
  };

  return (
    <div>
      <PageTitle title="Settings" />
      <Async state={state} skeleton={<SkeletonRows n={5} />}>
        {() => v && (<>
          {tidyOpen && <TidyNames lookupOnline={v.lookup_online !== false} onClose={() => setTidyOpen(false)} />}
          <WrappedCard years={v.wrapped_years} onSaved={refreshConfig} />
          <form onSubmit={save} data-testid="settings-form" className="adm-settings">
            <section className="card">
              <h3>People</h3>
              <Field label="Who can create an account" hint={`Right now: ${REG_LABEL[v.registration_effective] || v.registration_effective || 'unknown'}`}>
                <select className="select" value={v.registration ?? ''} onChange={(e) => set({ registration: e.target.value || null })}>
                  <option value="">Use the server default</option>
                  <option value="approval">Anyone can ask; an admin approves</option>
                  <option value="invite">Invite only</option>
                  <option value="open">Anyone can sign up</option>
                  <option value="closed">Closed to new people</option>
                </select>
              </Field>
              <div className="form-grid" style={{ marginTop: 12, gridTemplateColumns: 'repeat(auto-fit, minmax(240px, 1fr))' }}>
                <Field label="Your name (Privacy and Terms pages)" hint="Who runs this server. Leave empty to say “the person who runs this Songs server”.">
                  <input className="input" maxLength={100} value={v.operator_name ?? ''} onChange={(e) => set({ operator_name: e.target.value })} data-testid="settings-operator" />
                </Field>
                <Field label="Contact email" hint="Shown on those pages for privacy questions and song removal requests.">
                  <input className="input" type="email" maxLength={254} value={v.contact_email ?? ''} onChange={(e) => set({ contact_email: e.target.value })} data-testid="settings-contact" />
                </Field>
              </div>
              <p className="muted small" style={{ margin: '4px 0 12px' }}><a href="/privacy" target="_blank" rel="noopener">See the Privacy page</a> · <a href="/terms" target="_blank" rel="noopener">Terms</a></p>
              <Check label="Let listeners save song files (single songs, albums and playlists as ZIP)" checked={v.allow_downloads !== false} onChange={(x) => set({ allow_downloads: x })} />
              <p className="muted small" style={{ margin: '4px 0 0' }}>Offline listening inside the app works either way. Only allow saving files for music whose licence permits sharing copies.</p>
            </section>
            <section className="card">
              <h3>Audio files</h3>
              <p className="muted" style={{ marginTop: 0 }}>
                {v.process_audio
                  ? 'Uploads are converted with ffmpeg and played at the quality each listener picks. This uses a lot of processor time.'
                  : 'Uploads are stored exactly as they are and play straight away. Nothing is converted, so this suits a small server.'}
              </p>
              <Check label="Convert uploads with ffmpeg (for a stronger server)" checked={!!v.process_audio} disabled={!v.process_audio && v.ffmpeg_available === false}
                onChange={(x) => set({ process_audio: x })} testid="settings-process-audio" />
              {v.ffmpeg_available === false && <p className="muted small" style={{ margin: '4px 0 0 30px' }}>ffmpeg isn't installed on this server, so conversion is not available.</p>}
              {v.process_audio && (
                <div className="adm-sub">
                  <Check label="Keep the original file of every upload" checked={!!v.keep_original} onChange={(x) => set({ keep_original: x })} />
                  <Check label="Also make an Opus copy (smaller, good on phones)" checked={!!v.make_opus} onChange={(x) => set({ make_opus: x })} />
                  <Check label="Also make a FLAC copy (lossless)" checked={!!v.make_flac} onChange={(x) => set({ make_flac: x })} />
                  <div className="form-grid" style={{ marginTop: 12 }}>
                    <Field label="AAC quality (kbps)" hint="64 to 512. 256 is close to CD quality.">
                      <input className="input" type="number" min="64" max="512" step="1" value={v.aac_bitrate_k ?? ''} onChange={(e) => set({ aac_bitrate_k: e.target.value })} />
                    </Field>
                    <Field label="Space for converted copies (MB)" hint="Older copies are removed when this fills up.">
                      <input className="input" type="number" min="0" step="1" value={v.transcode_cache_mb ?? ''} onChange={(e) => set({ transcode_cache_mb: e.target.value })} />
                    </Field>
                  </div>
                </div>
              )}
            </section>
            <section className="card">
              <h3>Song names</h3>
              <Check label='Tidy names on upload ("Tesher - Jalebi Baby (Official Video)" becomes Jalebi Baby by Tesher)' checked={v.tidy_names !== false}
                onChange={(x) => set({ tidy_names: x })} testid="settings-tidy-names" />
              <Check label="Look up a missing album, year and cover online (MusicBrainz) after each upload" checked={v.lookup_online !== false}
                onChange={(x) => set({ lookup_online: x })} testid="settings-lookup-online" />
              <p className="muted small" style={{ margin: '4px 0 10px' }}>Only empty details are filled in. A tag or name you typed is never changed.</p>
              <button type="button" className="btn" onClick={() => setTidyOpen(true)} data-testid="tidy-open">Tidy names of songs already here…</button>
            </section>
            <section className="card" data-testid="settings-parts">
              <h3>Other apps and adding songs</h3>
              <p className="muted" style={{ marginTop: 0 }}>Songs runs these itself. They start and stop with Songs; there is nothing else to install or run.</p>
              <Check label="Navidrome: let apps like Symfonium, Feishin and Tempo play the library" checked={v.navidrome_enabled !== false}
                onChange={(x) => set({ navidrome_enabled: x })} testid="settings-navidrome" />
              {v.navidrome_enabled !== false && (
                <div className="adm-sub">
                  <Check label="Write song names from Songs into the files, so other apps show the same names" checked={v.navidrome_write_tags !== false}
                    onChange={(x) => set({ navidrome_write_tags: x })} />
                </div>
              )}
              <Check label="Downtify: find songs by name or link in Admin, Add songs" checked={v.downtify_enabled !== false}
                onChange={(x) => set({ downtify_enabled: x })} testid="settings-downtify" />
            </section>
            <section className="card">
              <h3>Playback</h3>
              <Field label="Longest queue (songs)" hint="10 to 100000">
                <input className="input" type="number" min="10" max="100000" step="1" value={v.max_queue ?? ''} onChange={(e) => set({ max_queue: e.target.value })} />
              </Field>
            </section>
            <div className="row"><span className="spacer" /><button className="btn btn-primary" type="submit" disabled={busy}>Save settings</button></div>
          </form>
        </>)}
      </Async>
    </div>
  );
}
