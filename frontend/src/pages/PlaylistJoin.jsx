import React, { useState } from 'react';
import { useParams } from 'react-router-dom';
import { useApi, useDocTitle } from '../lib/hooks';
import { Async, SkeletonRows, Empty } from '../components/States';
import Cover from '../components/Cover';
import { post } from '../lib/api';
import { go } from '../lib/nav';
import { toastError } from '../lib/stores';
import { plural } from '../lib/fmt';

/** Where a collaborative playlist's invite link leads: shows the playlist, and joins it on one press. */
export default function PlaylistJoin() {
  const { code } = useParams();
  useDocTitle('Join a playlist');
  const state = useApi(`/api/playlists/invite/${encodeURIComponent(code)}`);
  const [busy, setBusy] = useState(false);
  const join = async (p) => {
    setBusy(true);
    try { await post('/api/playlists/join', { code }); go(`/playlist/${p.id}`); } catch (e) { toastError(e); setBusy(false); }
  };
  return (
    <div className="page">
      <Async state={state} skeleton={<SkeletonRows n={2} />}
        error={() => <Empty icon="playlist" title="This invite link doesn't work">Ask for a new link. The owner may have made a new one or stopped sharing the playlist.</Empty>}>
        {(p) => (
          <section className="card join-card" data-testid="playlist-invite">
            <Cover id={p.cover_id} size={300} className="join-cover" label={p.name} />
            <div>
              <p className="muted small">{p.owner_name ? `${p.owner_name} invited you to add songs to` : 'You were invited to add songs to'}</p>
              <h1 className="h-page" style={{ margin: '4px 0' }}>{p.name}</h1>
              <p className="muted">{plural(p.track_count || 0, 'song')}{p.member_count ? ` · ${plural(p.member_count + 1, 'person', 'people')}` : ''}</p>
              {p.joined
                ? <button className="pill" onClick={() => go(`/playlist/${p.id}`)}>Open the playlist</button>
                : <button className="pill" disabled={busy} onClick={() => join(p)} data-testid="playlist-join">Join the playlist</button>}
            </div>
          </section>
        )}
      </Async>
    </div>
  );
}
