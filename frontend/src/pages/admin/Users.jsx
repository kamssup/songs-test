import { Avatar } from '../../shell/Header';
import React, { useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { Async, Empty, SkeletonRows } from '../../components/States';
import { del, patch, post, qs } from '../../lib/api';
import Icon from '../../components/Icon';
import Tabs from '../../components/Tabs';
import { RANGES } from '../Stats';
import { RANGE_IDS } from './UserStats';
import { useApi } from '../../lib/hooks';
import { ago, durLong, plural } from '../../lib/fmt';
import { toast, toastError } from '../../lib/stores';
import { PageTitle, Field, StatusBadge, toList } from './common';

const SORTS = { plays: (u) => u.range_plays || 0, ms: (u) => u.range_ms || 0, seen: (u) => u.last_seen || 0 };

// A column header that sorts the table (most first; click again for least first).
function SortTh({ id, sort, setSort, children, right }) {
  const on = sort.key === id;
  return (
    <th aria-sort={on ? (sort.desc ? 'descending' : 'ascending') : undefined} style={right ? { textAlign: 'right' } : undefined}>
      <button type="button" className="adm-sort" onClick={() => setSort(on ? { key: id, desc: !sort.desc } : { key: id, desc: true })}>
        {children}{on && <Icon name={sort.desc ? 'chevdown' : 'chevup'} size={12} />}
      </button>
    </th>
  );
}

const abs = (s) => (s && s.startsWith('/') ? `${window.location.origin}${s}` : s);

function Secret({ title, value, link, onClose }) {
  const copy = (t) => navigator.clipboard && navigator.clipboard.writeText(t).then(() => toast('Copied', 'success')).catch(() => {});
  return (
    <div className="adm-secret" role="status" data-testid="secret-box">
      <strong>{title}</strong>
      <p className="muted" style={{ margin: '4px 0 8px' }}>Copy this now. It will not be shown again.</p>
      {value && <code className="adm-code">{value}</code>}
      {link && <code className="adm-code" style={{ marginTop: 6 }}>{link}</code>}
      <div className="row" style={{ marginTop: 8 }}>
        <button className="btn btn-sm" onClick={() => copy(link || value)}>Copy</button>
        <button className="btn btn-sm" onClick={onClose}>Dismiss</button>
      </div>
    </div>
  );
}

export default function Users() {
  const [params, setParams] = useSearchParams();
  const range = RANGE_IDS.includes(params.get('range')) ? params.get('range') : 'month';
  const [sort, setSort] = useState({ key: null, desc: true });
  const users = useApi(`/api/admin/users${qs({ range, limit: 500 })}`);
  const invites = useApi('/api/admin/invites');
  const [secret, setSecret] = useState(null);
  const [inv, setInv] = useState({ email: '', role: 'user', note: '' });

  const upd = async (u, body) => { try { await patch(`/api/admin/users/${u.id}`, body); toast('User updated', 'success'); users.reload(); } catch (e) { toastError(e); } };
  const reset = async (u) => {
    try {
      const r = await post(`/api/admin/users/${u.id}/reset-link`);
      const link = r.link || r.url || (r.token ? `${window.location.origin}/reset?token=${r.token}` : '');
      setSecret({ title: `Password reset link for ${u.email}`, link: abs(link), value: link ? '' : JSON.stringify(r) });
    } catch (e) { toastError(e); }
  };
  const createInvite = async (e) => {
    e.preventDefault();
    try {
      const body = { role: inv.role };
      if (inv.email) body.email = inv.email;
      if (inv.note) body.note = inv.note;
      const r = await post('/api/admin/invites', body);
      const code = r.code || r.token || r.invite || (r.invite && r.invite.code) || '';
      const link = r.link || r.url || (code ? `${window.location.origin}/register?invite=${encodeURIComponent(code)}` : '');
      setSecret({ title: 'Invite created', value: code, link: abs(link) });
      setInv({ email: '', role: 'user', note: '' });
      invites.reload();
    } catch (er) { toastError(er); }
  };
  const decline = async (u) => {
    if (!window.confirm(`Decline ${u.email}? Their sign-up request is removed.`)) return;
    try { await del(`/api/admin/users/${u.id}`); toast('Sign-up declined', 'success'); users.reload(); } catch (e) { toastError(e); }
  };
  const revoke = async (i) => { try { await del(`/api/admin/invites/${i.id}`); toast('Invite revoked', 'success'); invites.reload(); } catch (e) { toastError(e); } };

  return (
    <div>
      <PageTitle title="Users and invites" />
      {secret && <Secret {...secret} onClose={() => setSecret(null)} />}
      <Async state={users} skeleton={<SkeletonRows n={4} />}>
        {(d) => {
          const all = toList(d, 'users');
          const waiting = all.filter((u) => u.approved === false);
          let items = all.filter((u) => u.approved !== false);
          if (sort.key) {
            const f = SORTS[sort.key];
            items = [...items].sort((a, b) => (sort.desc ? f(b) - f(a) : f(a) - f(b)) || a.id - b.id);
          }
          if (!all.length) return <Empty icon="user" title="No users" />;
          return (
            <>
            {waiting.length > 0 && (
              <div className="card adm-waiting" data-testid="waiting-signups">
                <h4 style={{ marginBottom: 6 }}>Waiting for approval ({waiting.length})</h4>
                <p className="muted small" style={{ margin: '0 0 10px' }}>Approve once and they can sign in any time after that.</p>
                {waiting.map((u) => (
                  <div className="row adm-wait-row" key={u.id} style={{ gap: 10, alignItems: 'center', padding: '6px 0' }}>
                    <Avatar user={u} size={32} /><span style={{ flex: 1, minWidth: 0 }}><strong>{u.display_name || u.email}</strong><div className="muted">{u.email} · asked {ago(u.created_at)}</div></span>
                    <button className="btn btn-sm btn-primary" onClick={() => upd(u, { approved: true })} data-testid={`approve-${u.id}`}>Approve</button>
                    <button className="btn btn-sm" onClick={() => decline(u)}>Decline</button>
                  </div>
                ))}
              </div>
            )}
            <div className="row wrap adm-users-tools">
              <span className="muted small">Plays and listening time for</span>
              <Tabs tabs={RANGES} value={range} onChange={(r) => setParams({ range: r }, { replace: true })} label="Stats time range" />
            </div>
            <div className="table-wrap" tabIndex={0} role="region" aria-label="Table (scrolls sideways)">
              <table className="table" data-testid="users-table">
                <thead><tr>
                  <th>User</th><th>Role</th><th>Status</th>
                  <SortTh id="plays" sort={sort} setSort={setSort} right>Plays</SortTh>
                  <SortTh id="ms" sort={sort} setSort={setSort} right>Listening</SortTh>
                  <SortTh id="seen" sort={sort} setSort={setSort}>Last seen</SortTh>
                  <th><span className="sr-only">Actions</span></th>
                </tr></thead>
                <tbody>
                  {items.map((u) => {
                    const disabled = !!(u.disabled || u.is_disabled || u.active === false);
                    return (
                      <tr key={u.id}>
                        <td>
                          <Link className="row adm-user-link" to={`/admin/users/${u.id}${qs({ range })}`} data-testid={`user-stats-${u.id}`}>
                            <Avatar user={u} size={32} />
                            <span style={{ minWidth: 0, flex: 1 }}><strong>{u.display_name || u.email}</strong><div className="muted">{u.email}</div><div className="muted small adm-user-mini" aria-hidden="true">{plural(u.range_plays || 0, 'play')}{u.range_ms ? ` · ${durLong(u.range_ms)}` : ''}</div><span className="sr-only"> (listening stats)</span></span>
                            <Icon name="forward" size={16} className="muted" />
                          </Link>
                        </td>
                        <td>
                          <select className="select" aria-label={`Role for ${u.email}`} value={u.role || 'user'} onChange={(e) => upd(u, { role: e.target.value })} style={{ width: 110 }}>
                            <option value="user">user</option><option value="admin">admin</option>
                          </select>
                        </td>
                        <td><StatusBadge status={disabled ? 'disabled' : 'active'} /></td>
                        <td className="num">{(u.range_plays || 0).toLocaleString()}</td>
                        <td className="num">{u.range_ms ? durLong(u.range_ms) : '–'}</td>
                        <td>{ago(u.last_seen || u.last_login || u.last_login_at)}</td>
                        <td><div className="adm-actions">
                          <button className="btn btn-sm" onClick={() => upd(u, { disabled: !disabled })}>{disabled ? 'Enable' : 'Disable'}</button>
                          <button className="btn btn-sm" onClick={() => reset(u)}>Reset link</button>
                        </div></td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
            </>
          );
        }}
      </Async>

      <h3 className="h-sec">Invites</h3>
      <div className="adm-two">
        <form className="card" onSubmit={createInvite}>
          <h4 style={{ marginBottom: 10 }}>Create invite</h4>
          <Field label="Email (optional)"><input className="input" type="email" value={inv.email} onChange={(e) => setInv({ ...inv, email: e.target.value })} /></Field>
          <Field label="Role"><select className="select" value={inv.role} onChange={(e) => setInv({ ...inv, role: e.target.value })}><option value="user">user</option><option value="admin">admin</option></select></Field>
          <Field label="Note (optional)"><input className="input" value={inv.note} onChange={(e) => setInv({ ...inv, note: e.target.value })} /></Field>
          <button className="btn btn-primary" type="submit" data-testid="create-invite">Create invite</button>
        </form>
        <div>
          <Async state={invites} skeleton={<SkeletonRows n={2} />}>
            {(d) => {
              const items = toList(d, 'invites');
              if (!items.length) return <Empty icon="key" title="No active invites" />;
              return (
                <div className="table-wrap" tabIndex={0} role="region" aria-label="Table (scrolls sideways)"><table className="table">
                  <thead><tr><th>Invite</th><th>Status</th><th>Created</th><th><span className="sr-only">Actions</span></th></tr></thead>
                  <tbody>{items.map((i) => (
                    <tr key={i.id}>
                      <td>{i.email || i.note || (i.code_hint ? `…${i.code_hint}` : `#${i.id}`)}</td>
                      <td><StatusBadge status={i.used_at || i.used ? 'used' : i.status || 'active'} /></td>
                      <td>{ago(i.created_at)}</td>
                      <td><button className="btn btn-sm btn-danger" onClick={() => revoke(i)} aria-label="Revoke invite">Revoke</button></td>
                    </tr>))}
                  </tbody></table></div>
              );
            }}
          </Async>
        </div>
      </div>
    </div>
  );
}
