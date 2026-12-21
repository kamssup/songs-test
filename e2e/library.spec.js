import { test, expect, trackAudio, audioState, playRow, controls, axe, isPhone } from './fixtures.js';

test.beforeEach(async ({ context, freshUser }) => { await trackAudio(context); void freshUser; });
const row = (page, title) => page.getByTestId('track-row').filter({ hasText: title });

test.describe('library features', () => {
  test('likes: like from a row, shows in Liked Songs, unlike', async ({ page }) => {
    await page.goto('/library?tab=songs');
    await expect(row(page, 'Slow Tide')).toBeVisible();
    await row(page, 'Slow Tide').getByRole('button', { name: 'Like Slow Tide' }).click();
    await expect(row(page, 'Slow Tide').getByRole('button', { name: 'Unlike Slow Tide' })).toHaveAttribute('aria-pressed', 'true');
    await page.reload();   // persisted on the server
    await expect(row(page, 'Slow Tide').getByRole('button', { name: 'Unlike Slow Tide' })).toBeVisible();
    await page.goto('/liked');
    await expect(row(page, 'Slow Tide')).toBeVisible();
    await row(page, 'Slow Tide').getByRole('button', { name: 'Unlike Slow Tide' }).click();
    await page.reload();
    await expect(row(page, 'Slow Tide')).toHaveCount(0);
  });

  test('rapid like and unlike requests preserve the final choice', async ({ page }) => {
    await page.goto('/library?tab=songs');
    const song = row(page, 'Slow Tide');
    let release;
    const delay = new Promise((resolve) => { release = resolve; });
    let firstStarted = false;
    let deleteStarted = false;
    await page.route('**/api/tracks/*/like', async (route) => {
      if (route.request().method() === 'POST') { firstStarted = true; await delay; }
      if (route.request().method() === 'DELETE') deleteStarted = true;
      await route.continue();
    });
    try {
      await song.getByRole('button', { name: 'Like Slow Tide' }).click();
      await expect.poll(() => firstStarted).toBe(true);
      await song.getByRole('button', { name: 'Unlike Slow Tide' }).click();
      await expect(song.getByRole('button', { name: 'Like Slow Tide' })).toBeVisible();
      expect(deleteStarted).toBe(false);
    } finally {
      const done = page.waitForResponse((r) => r.url().endsWith('/like') && r.request().method() === 'DELETE');
      release();
      await done;
    }
    await page.reload();
    await expect(song.getByRole('button', { name: 'Like Slow Tide' })).toBeVisible();
  });

  test('likes: heart in the player bar toggles the current track', async ({ page }, ti) => {
    await playRow(page, 0);
    const c = await controls(page, ti);
    const heart = c.getByTestId('like-current').first();
    await heart.click();
    await expect(heart).toHaveAttribute('aria-pressed', 'true');
    await heart.click();
    await expect(heart).toHaveAttribute('aria-pressed', 'false');
  });

  test('playlists: create, add tracks, reorder-free view, remove, delete', async ({ page }) => {
    await page.goto('/library?tab=songs');
    await row(page, 'Copper Streets').getByRole('button', { name: /More options/ }).click();
    await page.getByRole('menuitem', { name: /Add to playlist/ }).click();
    const dlg = page.getByRole('dialog', { name: 'Add to playlist' });
    await dlg.getByLabel('New playlist name').fill('Road Trip');
    await dlg.getByRole('button', { name: 'Create' }).click();
    await expect(page.getByText('Added to Road Trip')).toBeVisible();
    await row(page, 'Harbor Lights').getByRole('button', { name: /More options/ }).click();
    await page.getByRole('menuitem', { name: /Add to playlist/ }).click();
    await page.getByRole('dialog', { name: 'Add to playlist' }).getByRole('button', { name: /Road Trip/ }).click();
    await page.goto('/library');
    await page.getByRole('link', { name: /Road Trip/ }).first().click();
    await expect(page.getByTestId('page-title')).toHaveText('Road Trip');
    await expect(row(page, 'Copper Streets')).toBeVisible();
    await expect(row(page, 'Harbor Lights')).toBeVisible();
    await row(page, 'Copper Streets').getByRole('button', { name: /More options/ }).click();
    await page.getByRole('menuitem', { name: 'Remove from this playlist' }).click();
    await expect(row(page, 'Copper Streets')).toBeVisible();   // nothing goes before the warning is answered
    await page.getByTestId('confirm-ok').click();
    await expect(row(page, 'Copper Streets')).toHaveCount(0);
    await expect(row(page, 'Harbor Lights')).toBeVisible();
  });

  test('search: finds songs, artists, albums; empty state', async ({ page }) => {
    await page.goto('/search');
    await expect(page.getByText('Browse all')).toBeVisible();
    await page.getByTestId('search-input').fill('Velvet');
    await expect(row(page, 'Velvet Static').first()).toBeVisible();
    await page.getByTestId('search-input').fill('Okonkwo');
    await expect(page.getByRole('link', { name: 'Mira Okonkwo' }).first()).toBeVisible();
    await page.getByTestId('search-input').fill('Glass Hor');
    await expect(page.getByRole('link', { name: 'Glass Horizons' }).first()).toBeVisible();
    await page.getByTestId('search-input').fill('zzzzqqq');
    await expect(page.getByText(/No results for/)).toBeVisible();
    await page.goto('/search?q=Slow');
    await expect(row(page, 'Slow Tide').first()).toBeVisible();
  });

  test('queue: add, play next, reorder, remove, clear', async ({ page }, ti) => {
    await playRow(page, 0);   // Aurora Drift
    const add = async (title, item) => { await row(page, title).getByRole('button', { name: /More options/ }).click(); await page.getByRole('menuitem', { name: item }).click(); };
    await page.goto('/library?tab=songs');
    await add('Slow Tide', 'Add to queue');
    await add('Velvet Static', 'Add to queue');
    await add('Harbor Lights', 'Add to queue');
    if (isPhone(ti)) await (await controls(page, ti)).getByRole('button', { name: 'Queue', exact: true }).click();
    else await page.getByTestId('queue-toggle').click();
    const list = page.getByTestId('queue-list');
    // songs someone added are under "Next in queue"; the rest of the library follows under "Next from"
    const queued = list.getByRole('region', { name: 'Next in queue' }).locator('li');
    await expect(list.getByTestId('queue-now')).toBeVisible();
    await expect(queued).toHaveCount(3);
    const titles = async () => (await queued.locator('.t').allTextContents());
    expect(await titles()).toEqual(['Slow Tide', 'Velvet Static', 'Harbor Lights']);
    await queued.getByRole('button', { name: 'Move Harbor Lights up' }).click();
    await expect.poll(titles).toEqual(['Slow Tide', 'Harbor Lights', 'Velvet Static']);
    await queued.getByRole('button', { name: 'Move Harbor Lights up' }).click();
    await expect.poll(titles).toEqual(['Harbor Lights', 'Slow Tide', 'Velvet Static']);
    // drag and drop reorder (desktop pointer only)
    if (!isPhone(ti)) {
      await queued.nth(2).dragTo(queued.nth(0));
      await expect.poll(titles).toEqual(['Velvet Static', 'Harbor Lights', 'Slow Tide']);
    }
    await queued.first().getByRole('button', { name: /^Remove .* from queue$/ }).click();
    await expect(queued).toHaveCount(2);
    await page.getByTestId('queue-clear').click();   // "Clear queue" asks first; then the added songs go, the library carries on
    await expect(page.getByRole('dialog', { name: 'Clear the queue?' })).toBeVisible();
    await page.getByTestId('confirm-ok').click();
    await expect(queued).toHaveCount(0);
    await expect(list.getByRole('region', { name: 'Next from the list' }).locator('li').first()).toBeVisible();
    await axe(page);
  });

  test('lyrics: synced line highlights follow playback', async ({ page }, ti) => {
    await playRow(page, 0);   // Aurora Drift has LRC lyrics
    await controls(page, ti);
    if (!isPhone(ti)) await page.getByRole('button', { name: 'Lyrics' }).click();
    const box = page.getByTestId('lyrics-synced');
    await expect(box).toBeVisible();
    await expect(box.locator('p')).toHaveCount(14);
    const active = box.locator('p.on');
    await expect(active).toHaveCount(1);
    const first = await active.textContent();
    await expect.poll(async () => active.textContent(), { timeout: 12000 }).not.toBe(first);   // lines advance every 2s
    // clicking a line seeks to it
    await box.locator('p').nth(8).click();
    await expect.poll(async () => (await audioState(page)).t, { timeout: 8000 }).toBeGreaterThan(15);
  });

  test('theme: switch light/dark in settings and persists', async ({ page }) => {
    await page.goto('/settings');
    await expect(page.locator('html')).toHaveAttribute('data-theme', 'light');   // the paper theme is the default
    await page.getByTestId('settings-theme').getByText('Dark', { exact: true }).click();
    await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark');
    await page.reload();
    await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark');
    await axe(page);
    await page.getByTestId('settings-theme').getByText('Light', { exact: true }).click();
    await expect(page.locator('html')).toHaveAttribute('data-theme', 'light');
    await axe(page);
  });
});
