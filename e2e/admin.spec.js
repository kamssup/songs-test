import { test, expect, audioState, uniqueAudio, fixture, axe, secondDevice } from './fixtures.js';

const stamp = () => Math.random().toString(36).slice(2, 7);
// Admin form fields are <label class="field"><span>Name</span><input/></label>; hints live inside the label, so match the span.
const field = (scope, name) => scope.locator('label.field').filter({ hasText: new RegExp(`^${name}(?! artist)`) }).locator('input, select, textarea');

test.describe('admin upload and moderation', () => {
  test.setTimeout(45_000);
  test('upload, fill metadata + rights, publish (rights required), then listeners can play it', async ({ page, loginAs, browser, baseURL, external, freshUser }, ti) => {
    await loginAs('admin@example.com');
    const title = `Uploaded Song ${stamp()}`;
    await page.goto('/admin/upload');
    await expect(page.getByRole('heading', { name: 'Upload', exact: true })).toBeVisible();
    await axe(page);
    await page.getByTestId('upload-file-input').setInputFiles(uniqueAudio('upload-one.mp3'));
    const card = page.getByTestId('upload-list').locator('section.card').first();
    await expect(card.locator('.badge').first()).toHaveText(/done|complete|ready|success/i, { timeout: 40000 });
    await card.getByText('Metadata and rights').click();
    await field(card, 'Title').fill(title);
    await field(card, 'Artist').fill('E2E Artist');
    await field(card, 'Album').fill('E2E Album');
    await field(card, 'Year').fill('2024');
    await field(card, 'Genres').fill('Test, Synthetic');
    await field(card, 'Lyrics \\(plain').fill('line one\nline two');
    await card.locator('input[type=file][accept="image/*"]').setInputFiles(fixture('upload-cover.png'));
    await expect(page.getByText('Cover uploaded')).toBeVisible();
    // Publishing without confirmed rights must be refused.
    await card.getByRole('button', { name: 'Publish' }).click();
    await expect(page.getByRole('alert').or(page.locator('.toast')).filter({ hasText: /rights/i }).first()).toBeVisible();
    await expect(card.getByText('published', { exact: true })).toHaveCount(0);
    // Confirm rights, save, publish.
    await field(card, 'Licence').selectOption('CC BY');
    await field(card, 'Credit text').fill('Synthetic tone by e2e');
    await field(card, 'Rights holder').fill('E2E Labs');
    await card.getByLabel('I confirm we have the rights to publish this track').check();
    await card.getByRole('button', { name: 'Save metadata' }).click();
    await expect(page.getByText(/saved/i).first()).toBeVisible();
    await card.getByRole('button', { name: 'Publish' }).click();
    await expect(card.getByText('published', { exact: true })).toBeVisible();

    // A regular listener finds and plays it.
    const ctx = await secondDevice(browser, baseURL, freshUser, external);
    const u = await ctx.newPage();
    await u.goto(`/search?q=${encodeURIComponent(title)}`);
    const r = u.getByTestId('track-row').filter({ hasText: title }).first();
    await expect(r).toBeVisible();
    if (ti.project.name === 'phone') await r.locator('.tt-main').tap(); else await r.dblclick();   // search rows play on double click / tap
    await expect.poll(async () => (await audioState(u))?.paused, { timeout: 15000 }).toBe(false);
    await ctx.close();
  });

  test('batch details: rights ticked once, every song publishes itself when ready', async ({ page, loginAs }) => {
    test.setTimeout(120_000);   // two songs are processed one after the other; each may take up to 40 s on a slow runner
    await loginAs('admin@example.com');
    await page.goto('/admin/upload');
    const batch = page.getByRole('region', { name: 'Details for these uploads' });
    await field(batch, 'Album').fill(`Batch Album ${stamp()}`);
    await field(batch, 'Licence').selectOption('CC BY');
    await page.getByTestId('upload-rights').check();
    await expect(page.getByTestId('upload-autopublish')).toBeChecked();
    await expect(batch.getByRole('status')).toHaveText(/go live/i);
    await page.getByTestId('upload-file-input').setInputFiles([{ ...uniqueAudio('upload-one.mp3'), name: `zz-a-${stamp()}.mp3` }, { ...uniqueAudio('upload-one.mp3'), name: `zz-b-${stamp()}.mp3` }]);
    const cards = page.getByTestId('upload-list').locator('section.card');
    await expect(cards).toHaveCount(2);
    for (const i of [0, 1]) await expect(cards.nth(i).getByText('published', { exact: true })).toBeVisible({ timeout: 40000 });
  });

  test('admin pages have no serious a11y violations', async ({ page, loginAs }) => {
    await loginAs('admin@example.com');
    for (const p of ['dashboard', 'tracks', 'albums', 'artists', 'submissions', 'users', 'settings', 'jobs']) {
      await page.goto(`/admin/${p}`);
      await expect(page.getByTestId('admin-root')).toBeVisible();
      await page.waitForLoadState('networkidle');
      await axe(page);
    }
  });

  test("Users shows every listener's plays, and each user's full stats", async ({ page, context, loginAs, freshUser }) => {
    const H = { 'X-Request': 'GaiaSongs' };
    for (const ms of [120000, 60000]) expect((await context.request.post('/api/history', { data: { track_id: 1, ms_played: ms, completed: true }, headers: H })).ok()).toBe(true);
    await context.clearCookies();
    await loginAs('admin@example.com');
    await page.goto('/admin/users?range=week');
    const row = page.getByTestId('users-table').locator('tr').filter({ hasText: freshUser.email });
    await expect(row.locator('td.num').first()).toHaveText('2');
    await expect(row.locator('td.num').nth(1)).toHaveText('3 min');
    await page.getByRole('columnheader', { name: 'Listening' }).getByRole('button').click();
    await expect(page.getByRole('columnheader', { name: 'Listening' })).toHaveAttribute('aria-sort', 'descending');
    await axe(page);
    await row.getByRole('link').click();
    await expect(page).toHaveURL(/\/admin\/users\/\d+\?range=week$/);
    await expect(page.getByTestId('admin-user-stats').getByRole('heading', { name: freshUser.name })).toBeVisible();
    await expect(page.getByTestId('stats-total')).toHaveText('3 min');
    await expect(page.getByRole('tab', { name: 'Week' })).toHaveAttribute('aria-selected', 'true');
    await expect(page.getByTestId('admin-nav').locator('a[href="/admin/users"]')).toHaveClass(/active/);
    await expect(page.locator('select[aria-label="Admin section"]')).toHaveValue('users');
    await axe(page);
    await page.getByTestId('admin-user-stats').getByRole('link', { name: 'Users' }).click();
    await expect(page).toHaveURL(/\/admin\/users\?range=week$/);
  });

  test('non-admins cannot reach admin', async ({ page, freshUser }) => {
    await page.goto('/admin/dashboard');
    await expect(page.getByText('Admins only')).toBeVisible();
  });
});

test.describe('contribute', () => {
  test('listeners have no Contribute music page or menu item', async ({ page, loginAs }) => {
    await loginAs('contrib@example.com');
    await page.goto('/');
    await page.getByTestId('account-menu').click();
    await expect(page.getByRole('menuitem', { name: 'Settings' })).toBeVisible();
    await expect(page.getByRole('menuitem', { name: /Contribute/ })).toHaveCount(0);
  });
});
