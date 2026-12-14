import React from 'react';
import { NavLink } from 'react-router-dom';
import Icon from '../components/Icon';

// Phones: the main destinations sit under the player, within thumb reach. Settings, stats and the rest are in "You".
const TABS = [['/', 'home', 'Home', true], ['/search', 'search', 'Search'], ['/library', 'library', 'Library'], ['/downloads', 'download', 'Downloads'], ['/account', 'user', 'You']];

export default function TabBar() {
  return (
    <nav className="tabbar" aria-label="Primary" data-testid="tabbar">
      {TABS.map(([to, icon, label, end]) => (
        <NavLink key={to} to={to} end={end} className={({ isActive }) => (isActive ? 'active' : '')}><Icon name={icon} size={21} /><span>{label}</span></NavLink>
      ))}
    </nav>
  );
}
