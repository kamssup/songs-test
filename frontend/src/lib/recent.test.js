import { describe, it, expect } from 'vitest';
import { mergeRecent, MAX_RECENT } from './recent';
import { normalizeCode } from './jam';
import { playedBars } from './waveform';

describe('recent searches', () => {
  it('puts the newest first without case-insensitive duplicates', () => {
    expect(mergeRecent(['rain', 'Moon'], 'moon')).toEqual(['moon', 'rain']);
    expect(mergeRecent([], '  hello ')).toEqual(['hello']);
    expect(mergeRecent(['a'], '   ')).toEqual(['a']);
  });
  it('keeps at most 8', () => {
    const many = Array.from({ length: 12 }, (_, i) => `q${i}`);
    expect(mergeRecent(many, 'new')).toHaveLength(MAX_RECENT);
    expect(mergeRecent(many, 'new')[0]).toBe('new');
  });
  it('ignores junk from storage', () => {
    expect(mergeRecent(null, 'x')).toEqual(['x']);
    expect(mergeRecent(['ok', 5, '', null], '')).toEqual(['ok']);
  });
});

describe('jam codes and waveform', () => {
  it('normalises codes people type', () => {
    expect(normalizeCode('abc 234')).toBe('ABC234');
    expect(normalizeCode('AB-C2-34')).toBe('ABC234');
    expect(normalizeCode('ABC23')).toBe('');
    expect(normalizeCode('ABC10O')).toBe('');
  });
  it('counts played bars', () => {
    expect(playedBars(80, 0)).toBe(0);
    expect(playedBars(80, 0.5)).toBe(40);
    expect(playedBars(80, 2)).toBe(80);
    expect(playedBars(80, NaN)).toBe(0);
  });
});
