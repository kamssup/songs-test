import { describe, it, expect, vi } from 'vitest';

vi.mock('../components/Cards', () => ({
  itemInfo: (kind, it) => ({ to: it.to || (it.type === 'likes' ? '/liked' : undefined), title: it.title || it.name }),
  Shelf: () => null,
  Mosaic: () => null,
}));
vi.mock('../components/Cover', () => ({ default: () => null }));
vi.mock('../components/Icon', () => ({ default: () => null }));
vi.mock('../components/States', () => ({ Async: () => null, SkeletonShelf: () => null }));
vi.mock('../lib/hooks', () => ({ useApi: () => ({}), useDocTitle: () => {} }));
vi.mock('../lib/store', () => ({ useStore: () => null }));
vi.mock('../lib/stores', () => ({ authStore: {} }));
const { quickPicks } = await import('./Home');

describe('Home quick picks', () => {
  it('puts Liked Songs and All songs first, then what you were last into, without repeats', () => {
    const shelves = [
      { id: 'recently_added', kind: 'tracks', items: [{ title: 'Song', to: '/album/1' }] },
      { id: 'jump_back_in', kind: 'albums', items: [{ title: 'Glass Horizons', to: '/album/1' }] },
      { id: 'playlists', kind: 'playlists', items: [{ name: 'Road', to: '/playlist/4' }, { type: 'library', name: 'All songs', to: '/songs' }, { type: 'likes', name: 'Liked Songs', to: '/liked' }] },
      { id: 'mixes', kind: 'mixes', items: [{ title: 'Folk Mix', to: '/playlist/mix:folk' }] },
    ];
    expect(quickPicks(shelves).map((f) => f.title)).toEqual(['Liked Songs', 'All songs', 'Glass Horizons', 'Folk Mix', 'Road']);
    expect(quickPicks(shelves, 2)).toHaveLength(2);
    expect(quickPicks([]).map((f) => f.title)).toEqual(['Liked Songs']);   // shown even before the first like
  });
});
