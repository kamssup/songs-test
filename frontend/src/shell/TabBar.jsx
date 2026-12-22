import React from 'react';
import { Link, useLocation } from 'react-router-dom';
import { primarySection } from '../lib/nav';
import Icon from '../components/Icon';

// Phones: the four main destinations sit under the player, within thumb reach, the same four as the header.
// Account, settings, stats and the rest open from the round account button at the top right.
const TABS = [['/', 'home', 'Home', true], ['/search', 'search', 'Search'], ['/library', 'library', 'Your Library'], ['/downloads', 'download', 'Downloads']];

export default function TabBar() {
  const { pathname } = useLocation();
  const section = primarySection(pathname);
  return (
    <nav className="tabbar" aria-label="Primary" data-testid="tabbar">
      {TABS.map(([to, icon, label]) => (
        <Link key={to} to={to} className={section === to ? 'active' : ''} aria-current={pathname === to ? 'page' : section === to ? 'location' : undefined}><span className="tpill"><Icon name={icon} size={22} /></span><span>{label}</span></Link>
      ))}
    </nav>
  );
}
