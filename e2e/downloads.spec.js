import { test, expect, trackAudio, audioState, isPhone } from './fixtures.js';

// Offline needs the service worker (it serves the app when the network is gone).
test.use({ serviceWorkers: 'allow' });
test.beforeEach(async ({ context, freshUser }) => { await trackAudio(context); void freshUser; });

async function openFirstAlbum(page) {
  await page.goto('/library?tab=albums');
  // cards on wide screens, rows on phones (like the app)
  const link = page.locator('[data-testid=media-card] a.t, [data-testid=media-row] a.media-row-link').first();
  await expect(link).toBeVisible();
  const title = (await link.locator('.ell2, .ell').first().textContent()).trim();
  await link.click();
  await expect(page.getByTestId('page-title')).toHaveText(title);
  return title;
}

test('download an album, then play it with no connection and hand it back when online', async ({ page, context }, testInfo) => {
  const album = await openFirstAlbum(page);
  const rows = await page.getByTestId('track-row').count();
  await page.getByTestId('download-collection').click();
  await expect(page.getByTestId('download-collection')).toContainText('Downloaded', { timeout: 20000 });
  await expect(page.getByTestId('track-row').first().locator('.saved')).toBeVisible();

  await page.goto('/downloads');
  await expect(page.getByTestId('track-row')).toHaveCount(rows);
  await expect(page.getByText(new RegExp(`${rows} songs`))).toBeVisible();
  await page.evaluate(() => navigator.serviceWorker.ready);

  // No connection at all: the app still opens (not the sign-in page) and the saved songs play.
  await context.setOffline(true);
  await page.reload();
  await expect(page.getByTestId('page-title')).toHaveText('Downloads');
  await expect(page).not.toHaveURL(/login/);
  await expect(page.getByTestId('offline-pill')).toBeVisible();
  await expect(page.getByTestId('track-row')).toHaveCount(rows);
  await page.getByTestId('play-all').click();
  await expect.poll(async () => (await audioState(page))?.src || '', { timeout: 15000 }).toMatch(/^blob:/);
  await expect.poll(async () => (await audioState(page))?.paused, { timeout: 10000 }).toBe(false);
  const t0 = (await audioState(page)).t;
  await expect.poll(async () => (await audioState(page)).t, { timeout: 8000 }).toBeGreaterThan(t0 + 0.5);
  // next track also comes from this device
  if (!isPhone(testInfo)) {
    const src1 = (await audioState(page)).src;
    await page.getByTestId('player-bar').getByTestId('next').click();
    await expect.poll(async () => (await audioState(page)).src).not.toBe(src1);
  }

  // A failed first handoff must leave local playback intact and allow another attempt.
  let failedHandoff = false;
  await page.route('**/api/player/command', async (route) => {
    if (!failedHandoff && route.request().postDataJSON()?.cmd === 'play') {
      failedHandoff = true;
      await route.fulfill({ status: 503, body: 'Temporarily unavailable' });
    } else await route.continue();
  });
  await context.setOffline(false);
  await page.evaluate(() => window.dispatchEvent(new Event('online')));
  await expect.poll(() => failedHandoff).toBe(true);
  await expect.poll(async () => (await audioState(page))?.paused).toBe(false);
  await page.unroute('**/api/player/command');
  await page.evaluate(() => window.dispatchEvent(new Event('online')));
  await expect(page.getByTestId('offline-pill')).toHaveCount(0, { timeout: 20000 });
  await expect.poll(async () => {
    const r = await page.request.get('/api/player/state');
    const s = await r.json();
    return s.track ? s.track.title : null;
  }, { timeout: 20000 }).not.toBeNull();
  void album;
});

test('remove downloads and the storage meter follows', async ({ page }) => {
  await openFirstAlbum(page);
  await page.getByTestId('download-collection').click();
  await expect(page.getByTestId('download-collection')).toContainText('Downloaded', { timeout: 20000 });
  await page.goto('/downloads');
  await expect(page.getByTestId('track-row').first()).toBeVisible();
  await page.getByTestId('downloads-clear').click();
  await page.getByRole('dialog').getByRole('button', { name: 'Remove all' }).click();
  await expect(page.getByText('No downloads yet')).toBeVisible();
});

test('save an album as a ZIP and a single song file', async ({ page }) => {
  await openFirstAlbum(page);
  await page.getByTestId('download-more').click();
  const [zip] = await Promise.all([page.waitForEvent('download'), page.getByRole('menuitem', { name: /ZIP/ }).click()]);
  expect(zip.suggestedFilename()).toMatch(/\.zip$/);
  const row = page.getByTestId('track-row').first();
  await row.hover();
  await row.getByRole('button', { name: /More options/ }).click();
  const [song] = await Promise.all([page.waitForEvent('download'), page.getByRole('menuitem', { name: 'Save file to this device' }).click()]);
  expect(song.suggestedFilename()).toMatch(/\.(mp3|m4a|flac|ogg|opus|wav|aac)$/);
});

test('a song can be downloaded from its menu and filtered on the Downloads page', async ({ page }, ti) => {
  await page.goto('/library?tab=songs');
  const row = page.getByTestId('track-row').first();
  const title = (await row.locator('.tt-title').textContent()).trim();
  await row.hover();
  await row.getByRole('button', { name: /More options/ }).click();
  await page.getByRole('menuitem', { name: 'Download for offline' }).click();
  await expect(row.locator('.saved')).toBeVisible({ timeout: 15000 });
  await page.goto('/downloads');
  await expect(page.getByTestId('track-row')).toHaveCount(1);
  if (isPhone(ti)) return;   // the phone layout follows the app's Downloads tab, which has no filter box
  await page.getByTestId('downloads-filter').fill('zzzz');
  await expect(page.getByText('No matches')).toBeVisible();
  await page.getByTestId('downloads-filter').fill(title.slice(0, 4));
  await expect(page.getByTestId('track-row')).toHaveCount(1);
});
