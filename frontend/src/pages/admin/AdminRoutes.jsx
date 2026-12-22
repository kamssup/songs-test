import React from 'react';
import { NavLink, Navigate, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import './admin.css';
import Dashboard from './Dashboard';
import Upload from './Upload';
import Tracks from './Tracks';
import Albums from './Albums';
import Artists from './Artists';
import Submissions from './Submissions';
import Users from './Users';
import Tokens from './Tokens';
import Settings from './Settings';
import Audit from './Audit';
import Activity from './Activity';
import Jobs from './Jobs';
import AddSongs from './AddSongs';
import Navidrome from './Navidrome';
import Recheck from './Recheck';
import UserStats from './UserStats';

const NAV = [
  ['dashboard', 'Dashboard'], ['upload', 'Upload'], ['add-songs', 'Add songs'], ['tracks', 'Tracks'], ['recheck', 'Recheck songs'], ['albums', 'Albums'], ['artists', 'Artists'],
  ['submissions', 'Submissions'], ['users', 'Users'], ['tokens', 'API tokens'], ['settings', 'Settings'],
  ['navidrome', 'Navidrome'], ['audit', 'Audit log'], ['activity', 'Activity'], ['jobs', 'Jobs'],
];

export default function AdminRoutes() {
  const nav = useNavigate();
  const { pathname } = useLocation();
  const section = NAV.find(([p]) => pathname === `/admin/${p}` || pathname.startsWith(`/admin/${p}/`))?.[0] || 'dashboard';
  return (
    <div className="page" data-testid="admin-root">
      <h1 className="h-page">Admin</h1>
      <nav className="admin-nav" aria-label="Admin sections" data-testid="admin-nav">
        {NAV.map(([p, label]) => <NavLink key={p} to={`/admin/${p}`} className={({ isActive }) => (isActive ? 'active' : '')}>{label}</NavLink>)}
      </nav>
      <label className="field admin-section-select">
        <span>Admin section</span>
        <select className="select" aria-label="Admin section" value={section} onChange={(e) => nav(`/admin/${e.target.value}`)}>
          {NAV.map(([p, label]) => <option key={p} value={p}>{label}</option>)}
        </select>
      </label>
      <Routes>
        <Route index element={<Navigate to="/admin/dashboard" replace />} />
        <Route path="dashboard" element={<Dashboard />} />
        <Route path="upload" element={<Upload />} />
        <Route path="add-songs" element={<AddSongs />} />
        <Route path="tracks" element={<Tracks />} />
        <Route path="recheck" element={<Recheck />} />
        <Route path="albums" element={<Albums />} />
        <Route path="artists" element={<Artists />} />
        <Route path="submissions" element={<Submissions />} />
        <Route path="users" element={<Users />} />
        <Route path="users/:id" element={<UserStats />} />
        <Route path="tokens" element={<Tokens />} />
        <Route path="settings" element={<Settings />} />
        <Route path="navidrome" element={<Navidrome />} />
        <Route path="audit" element={<Audit />} />
        <Route path="activity" element={<Activity />} />
        <Route path="jobs" element={<Jobs />} />
        <Route path="*" element={<Navigate to="/admin/dashboard" replace />} />
      </Routes>
    </div>
  );
}
