import { describe, it, expect } from 'vitest';
import { readFileSync } from 'node:fs';

describe('bottom bar', () => {
  it('has the same four places as the header: Home, Search, Library, Downloads', () => {
    const src = readFileSync(new URL('./TabBar.jsx', import.meta.url), 'utf8');
    const tabs = [...src.matchAll(/\['(\/[a-z]*)', '[a-z]+', '([A-Za-z ]+)'/g)].map((m) => m[2]);
    expect(tabs).toEqual(['Home', 'Search', 'Your Library', 'Downloads']);
  });
});
