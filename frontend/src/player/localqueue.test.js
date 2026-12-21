import { describe, expect, it } from 'vitest';
import { numbered, addAt, shuffleTail, unshuffleTail } from './localqueue';

const list = (ids, source = 'context') => numbered(ids.map((id) => ({ qid: `q${id}`, track: { id }, source })));
const ids = (q) => q.map((e) => e.track.id);

describe('the offline queue follows the same rules as the server', () => {
  it('a song added while offline plays next, after songs added earlier, before the rest of the list', () => {
    let q = list([1, 2, 3, 4]);
    const add = (id) => { const at = addAt(q, 0, false); q = [...q.slice(0, at), { qid: `a${id}`, track: { id }, source: 'queue' }, ...q.slice(at)]; };
    add(5);
    expect(ids(q)).toEqual([1, 5, 2, 3, 4]);
    add(6);
    expect(ids(q)).toEqual([1, 5, 6, 2, 3, 4]);
  });
  it('shuffle off puts the list back in its own order, with added songs still next', () => {
    let q = list([1, 2, 3, 4]);
    q = [...q.slice(0, 1), { qid: 'a5', track: { id: 5 }, source: 'queue' }, ...q.slice(1)];
    let n = 0;
    const rnd = () => [0.9, 0.1, 0.5][n++ % 3];
    const on = shuffleTail(q, 0, rnd);
    expect(ids(on)[1]).toBe(5);
    expect(ids(on).slice(2).sort()).toEqual([2, 3, 4]);
    expect(ids(unshuffleTail(on, 0))).toEqual([1, 5, 2, 3, 4]);
  });
});
