import React from 'react';
import Icon from './Icon';

export function Skeleton({ w, h = 16, r, style, className = '' }) {
  return <span className={`skeleton ${className}`} style={{ width: w, height: h, borderRadius: r, display: 'block', ...style }} aria-hidden="true" />;
}
export function SkeletonRows({ n = 8 }) {
  return (
    <div role="status" aria-label="Loading" className="sk-rows">
      {Array.from({ length: n }).map((_, i) => (
        <div className="sk-row" key={i}><Skeleton w={40} h={40} r={4} /><div style={{ flex: 1 }}><Skeleton w="40%" /><Skeleton w="25%" h={12} style={{ marginTop: 6 }} /></div></div>
      ))}
    </div>
  );
}
export function SkeletonShelf() {
  return (
    <div className="shelf" role="status" aria-label="Loading">
      <Skeleton w={200} h={24} style={{ marginBottom: 12 }} />
      <div className="cards">{Array.from({ length: 6 }).map((_, i) => <div key={i}><Skeleton h={160} r={8} /><Skeleton w="70%" style={{ marginTop: 8 }} /></div>)}</div>
    </div>
  );
}
export function Empty({ icon = 'sparkle', title, children, action }) {
  return (
    <div className="empty">
      <Icon name={icon} size={40} />
      <h3>{title}</h3>
      {children && <p>{children}</p>}
      {action}
    </div>
  );
}
export function ErrorState({ error, onRetry }) {
  // no connection and nothing kept in this browser: a calm message in the middle of the page, not an error at the top
  if (error && (error.status === 0 || error.code === 'network')) return (
    <div className="empty offline-state" role="status" data-testid="offline-state">
      <Icon name="offline" size={40} />
      <h3>You're offline</h3>
      <p>Downloaded songs still play, and playlists and lyrics you've opened before are kept here. This page opens again when you're back online.</p>
      <span className="offline-acts">
        {onRetry && <button className="btn" onClick={onRetry}>Try again</button>}
        <a className="btn" href="/downloads">Open Downloads</a>
      </span>
    </div>
  );
  return (
    <div className="empty" role="alert">
      <Icon name="warn" size={40} />
      <h3>That did not work</h3>
      <p>{(error && error.message) || 'Something went wrong.'}</p>
      {onRetry && <button className="btn" onClick={onRetry}>Try again</button>}
    </div>
  );
}
// <Async state={useApi(...)} skeleton={<SkeletonRows/>}>{data => ...}</Async>
export function Async({ state, skeleton = <SkeletonRows />, children, empty, error }) {
  if (state.loading && !state.data) return skeleton;
  if (state.error) return error && state.error.status === 404 ? error(state.error) : <ErrorState error={state.error} onRetry={state.reload} />;
  if (!state.data) return null;
  if (empty && empty(state.data)) return empty(state.data);
  return children(state.data);
}
