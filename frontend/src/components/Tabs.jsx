import React from 'react';
// <Tabs tabs={[['id','Label'],...]} value onChange />
export default function Tabs({ tabs, value, onChange, label = 'Sections' }) {
  const onKey = (e) => {
    const i = tabs.findIndex((t) => t[0] === value);
    let next;
    if (e.key === 'ArrowRight') next = (i + 1) % tabs.length;
    else if (e.key === 'ArrowLeft') next = (i - 1 + tabs.length) % tabs.length;
    else if (e.key === 'Home') next = 0;
    else if (e.key === 'End') next = tabs.length - 1;
    else return;
    e.preventDefault();
    onChange(tabs[next][0]);
    e.currentTarget.querySelectorAll('[role=tab]')[next]?.focus();
  };
  return (
    <div className="tabs" role="tablist" aria-label={label} onKeyDown={onKey}>
      {tabs.map(([id, text]) => (
        <button key={id} role="tab" aria-selected={value === id} tabIndex={value === id ? 0 : -1} className={`tab ${value === id ? 'on' : ''}`} onClick={() => onChange(id)}>{text}</button>
      ))}
    </div>
  );
}
