import React from 'react';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { Avatar } from '../../shell/Header';
import Icon from '../../components/Icon';
import Tabs from '../../components/Tabs';
import { Async } from '../../components/States';
import { qs } from '../../lib/api';
import { useApi, useDocTitle } from '../../lib/hooks';
import { ago, plural } from '../../lib/fmt';
import { RANGES, StatsBody, statsSkeleton } from '../Stats';
import { StatusBadge } from './common';
import '../pages.css';

export const RANGE_IDS = RANGES.map(([id]) => id);

// Admin > Users > one user: the same charts the listener sees on their own Stats page.
export default function UserStats() {
  const { id } = useParams();
  const [params, setParams] = useSearchParams();
  const range = RANGE_IDS.includes(params.get('range')) ? params.get('range') : 'month';
  const setRange = (r) => setParams({ range: r }, { replace: true });
  const state = useApi(`/api/admin/users/${id}/stats${qs({ range })}`);
  const u = state.data && state.data.user;
  const name = u ? (u.display_name || u.email) : '';
  useDocTitle(name ? `${name} · Users · Admin` : 'User · Admin');
  return (
    <div className="stats-page" data-testid="admin-user-stats">
      <Link className="adm-back muted" to={`/admin/users${qs({ range })}`}><Icon name="back" size={16} /> Users</Link>
      <div className="row adm-user-head">
        {u && <Avatar user={u} size={48} />}
        <div style={{ minWidth: 0, flex: 1 }}>
          <h2 className="h-sec ell" style={{ margin: 0 }}>{name || ' '}</h2>
          {u && (
            <div className="muted small adm-user-meta">
              {u.display_name ? `${u.email} · ` : ''}{u.role}{u.disabled ? ' · ' : ''}{u.disabled && <StatusBadge status="disabled" />}
              {' · '}joined {ago(u.created_at)}{u.last_seen ? ` · seen ${ago(u.last_seen)}` : ''}
            </div>
          )}
          {state.data && <div className="small adm-user-sum">{plural(state.data.plays || 0, 'play')} · {plural(state.data.unique_tracks || 0, 'different song')}</div>}
        </div>
      </div>
      <Tabs tabs={RANGES} value={range} onChange={setRange} label="Time range" />
      <Async state={state} skeleton={statsSkeleton}>
        {(data) => <StatsBody data={data} range={range} empty={`${name} hasn't played anything in this range.`} tracksTitle={`${name}'s top tracks`} />}
      </Async>
    </div>
  );
}
