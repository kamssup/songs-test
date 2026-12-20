import { describe, it, expect } from 'vitest';
import { sortTracks } from './TrackTable';
import { autoKeyPath } from '../lib/offline';

const t = (id, title, artist, ms, album) => ({ id, title, duration_ms: ms, artists: artist ? [{ id, name: artist }] : [], album: album ? { id, title: album } : null });
const list = [t(1, 'Banana', 'Zed', 300, 'B'), t(2, 'apple', null, 100, null), t(3, 'Cherry', 'Amy', 200, 'A')];

describe('sortTracks', () => {
  it('keeps the list order by default and reverses it', () => {
    expect(sortTracks(list, 'default').map((x) => x.id)).toEqual([1, 2, 3]);
    expect(sortTracks(list, 'reverse').map((x) => x.id)).toEqual([3, 2, 1]);
  });
  it('sorts by title ignoring case, artist and album with blanks last, and length', () => {
    expect(sortTracks(list, 'title').map((x) => x.id)).toEqual([2, 1, 3]);
    expect(sortTracks(list, 'artist').map((x) => x.id)).toEqual([3, 1, 2]);
    expect(sortTracks(list, 'album').map((x) => x.id)).toEqual([3, 1, 2]);
    expect(sortTracks(list, 'duration').map((x) => x.id)).toEqual([2, 3, 1]);
  });
  it('does not change the original list', () => {
    sortTracks(list, 'title');
    expect(list.map((x) => x.id)).toEqual([1, 2, 3]);
  });
});

describe('auto-download', () => {
  it('works for Liked Songs and playlists only', () => {
    expect(autoKeyPath('likes')).toBe('/api/likes');
    expect(autoKeyPath('playlist:7')).toBe('/api/playlists/7');
    expect(autoKeyPath('album:3')).toBe(null);
  });
});
