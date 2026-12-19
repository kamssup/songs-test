import { describe, it, expect, vi } from 'vitest';

vi.mock('../player/sync', () => ({ playContext: vi.fn(() => Promise.resolve()), playTracks: vi.fn() }));
vi.mock('../lib/likes', () => ({ useLiked: () => false }));
vi.mock('./ContextMenu', () => ({ openMenu() {}, trackMenuItems: () => [] }));
vi.mock('../lib/nav', () => ({ go() {} }));

const { itemInfo } = await import('./Cards');
const { playContext } = await import('../player/sync');

describe('All songs card', () => {
  it('opens the All songs page and plays every song', () => {
    const f = itemInfo('playlists', { id: 'all', type: 'library', name: 'All songs', track_count: 412, cover_ids: [1, 2, 3, 4] });
    expect(f.to).toBe('/songs');
    expect(f.sub).toBe('412 songs');
    expect(f.covers).toEqual([1, 2, 3, 4]);
    f.play();
    expect(playContext).toHaveBeenCalledWith('library', 'all', 0, 'All songs');
  });
  it('shows a radio picture when no song has a cover yet', () => {
    expect(itemInfo('playlists', { id: 'all', type: 'library', track_count: 1, cover_ids: [] })).toMatchObject({ icon: 'radio', sub: '1 song' });
  });
});

describe('Downloaded card in Library', () => {
  it('opens Downloads and counts the songs on this device', () => {
    const f = itemInfo('playlists', { id: 'downloads', type: 'downloads', name: 'Downloaded', track_count: 3 });
    expect(f).toMatchObject({ to: '/downloads', title: 'Downloaded', sub: '3 songs on this device', icon: 'download' });
    expect(itemInfo('playlists', { type: 'downloads', track_count: 1 }).sub).toBe('1 song on this device');
  });
});
