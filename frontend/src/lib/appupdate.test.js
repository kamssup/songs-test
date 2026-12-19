import { describe, it, expect, vi } from 'vitest';

vi.mock('./stores', () => ({ toast: vi.fn(), uiStore: { get: () => ({}) } }));
vi.mock('./upload', () => ({ isUploading: () => false }));
vi.mock('./offline', () => ({ downloadsBusy: () => false }));
vi.mock('../player/engine', () => ({ getEngine: () => null }));
const { buildOf, updateAction } = await import('./appupdate');

describe('app update check', () => {
  it('reads the build from the page', () => {
    expect(buildOf('<script type="module" crossorigin src="/assets/index-Do6at1kP.js"></script>')).toBe('/assets/index-Do6at1kP.js');
    expect(buildOf('<html></html>')).toBeNull();
  });
  it('reloads a phone left on an old version, but never cuts off a song playing here', () => {
    expect(updateAction('/assets/index-a.js', '/assets/index-b.js', false)).toBe('reload');
    expect(updateAction('/assets/index-a.js', '/assets/index-b.js', true)).toBe('offer');
    expect(updateAction('/assets/index-a.js', '/assets/index-a.js', false)).toBe('none');
    expect(updateAction(null, '/assets/index-b.js', false)).toBe('none');   // dev server or unreadable page
    expect(updateAction('/assets/index-a.js', null, false)).toBe('none');   // offline or error page
  });
});
