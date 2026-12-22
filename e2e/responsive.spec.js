import { test, expect, trackAudio, audioState, isPhone } from './fixtures.js';

test.beforeEach(async ({ context, freshUser }) => { await trackAudio(context); void freshUser; });

test('phone track actions fit narrow screens and keep navigation independent of playback', async ({ page }, ti) => {
  test.skip(!isPhone(ti), 'touch layout');
  await page.setViewportSize({ width: 320, height: 568 });
  await page.goto('/library?tab=songs');
  const row = page.getByTestId('track-row').first();
  await expect(row).toBeVisible();
  const more = row.getByRole('button', { name: /More options/ });
  const bounds = await more.boundingBox();
  expect(bounds.x + bounds.width).toBeLessThanOrEqual(320);
  await row.getByRole('link', { name: 'Nova Ensemble' }).tap();
  await expect(page).toHaveURL(/\/artist\/\d+/);
  await expect(page.getByTestId('mini-player')).toHaveCount(0);
  const state = await (await page.request.get('/api/player/state')).json();
  expect(state.track).toBeNull();
  await page.goto('/library?tab=songs');
  await row.locator('.tt-title').tap();
  await expect.poll(async () => (await audioState(page))?.paused).toBe(false);
  await page.getByTestId('mini-player').getByRole('button', { name: 'Pause' }).tap();   // rows have no play button of their own on phones
  await expect.poll(async () => (await audioState(page))?.paused).toBe(true);
  await more.tap();
  const menu = page.getByTestId('context-menu');
  await expect(menu).toBeVisible();
  await menu.evaluate((el) => Promise.all(el.getAnimations().map((a) => a.finished)));   // measure where it settles, not mid slide-up
  const rect = await menu.boundingBox();
  expect(rect.x + rect.width).toBeLessThanOrEqual(320);
  expect(rect.y + rect.height).toBeLessThanOrEqual(568);
  await page.keyboard.press('Escape');
  await expect(menu).toHaveCount(0);   // a tap while the menu is still closing lands on its backdrop
  await page.getByRole('button', { name: /Open now playing/ }).tap();
  const nowPlaying = page.getByTestId('now-playing');
  await expect(nowPlaying).toBeVisible();
  const title = await nowPlaying.locator('.np-title-row').boundingBox();
  const controls = await nowPlaying.locator('.np-ctl').boundingBox();
  expect(title.y + title.height).toBeLessThanOrEqual(controls.y + 1);
});

test('search input follows navigation and pending searches do not reopen it', async ({ page }) => {
  await page.goto('/search?q=Slow');
  const search = page.getByTestId('search-input');
  await expect(search).toHaveValue('Slow');
  // Dispatch the input and navigation in the same task to exercise a truly pending debounce.
  await search.evaluate((input) => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(input, 'Velvet');
    input.dispatchEvent(new Event('input', { bubbles: true }));
    document.querySelector('.top .brand').click();
  });
  await expect(page).toHaveURL(/\/$/);
  await page.waitForTimeout(400);
  await expect(page).toHaveURL(/\/$/);
  await page.goBack();
  await expect(search).toHaveValue('Slow');
});

test('admin sections navigate correctly and the table scrolls within its own container', async ({ page, loginAs }, ti) => {
  await loginAs('admin@example.com');
  if (isPhone(ti)) await page.setViewportSize({ width: 320, height: 568 });
  await page.goto('/admin/dashboard');
  if (isPhone(ti)) {
    await expect(page.getByTestId('admin-nav')).toBeHidden();
    await page.getByRole('combobox', { name: 'Admin section' }).selectOption('tracks');
  } else {
    await expect(page.getByRole('combobox', { name: 'Admin section' })).toHaveCount(0);
    await page.getByTestId('admin-nav').getByRole('link', { name: 'Tracks' }).click();
  }
  await expect(page).toHaveURL(/\/admin\/tracks$/);
  await expect(page.getByTestId('admin-tracks-table')).toBeVisible();
  const overflow = await page.locator('.main-scroll').evaluate((e) => e.scrollWidth - e.clientWidth);
  expect(overflow).toBeLessThanOrEqual(1);
});

test('malformed playlist paths show an error without crashing the app', async ({ page }, ti) => {
  await page.goto('/playlist/%25');
  await expect(page.getByRole('heading', { name: 'That did not work' })).toBeVisible();
  // a way on: phones show only the back button above a song list (like the app) and the tab bar below
  if (ti.project.name === 'phone') { await expect(page.getByTestId('nav-back')).toBeVisible(); await expect(page.getByTestId('tabbar')).toBeVisible(); }
  else await expect(page.getByTestId('account-menu')).toBeVisible();
});

test('short listening history shows accurate wrapped totals', async ({ page, context, playwright, baseURL }, ti) => {
  const H = { 'X-Request': 'GaiaSongs' };
  const result = await context.request.post('/api/history', { data: { track_id: 1, ms_played: 39000, completed: true }, headers: H });
  expect(result.ok()).toBe(true);
  // Wrapped stays hidden until an admin opens the year
  await page.goto('/wrapped');
  await expect(page.getByText("Wrapped isn't open yet")).toBeVisible();
  const admin = await playwright.request.newContext({ baseURL });
  expect((await admin.post('/api/auth/login', { data: { email: 'admin@example.com', password: 'e2e-password-123' }, headers: H })).ok()).toBe(true);
  const year = new Date().getUTCFullYear();
  expect((await admin.put('/api/admin/settings', { data: { wrapped_years: [year] }, headers: H })).ok()).toBe(true);
  if (isPhone(ti)) await page.setViewportSize({ width: 320, height: 568 });
  await page.goto('/wrapped');
  await expect(page.getByTestId('wrapped-minutes')).toHaveText('1');
  await expect(page.getByText('That is about 1 hour of music.')).toHaveCount(0);
  await page.getByTestId('wrapped-next').click();
  await expect(page.getByText(/Card 2 of/)).toBeVisible();
  expect(await page.locator('.main-scroll').evaluate((e) => e.scrollWidth - e.clientWidth)).toBeLessThanOrEqual(1);
  await admin.put('/api/admin/settings', { data: { wrapped_years: [] }, headers: H });
  await admin.dispose();
});
