// Songs 1.6 on the website: the fuller song menu, song pages, playlist tools, collaborative playlists, Library views,
// quick settings, About, and how fast a tapped song starts.
import { test, expect, trackAudio, audioState, isPhone, PASSWORD } from './fixtures.js';

const H = { 'X-Request': 'GaiaSongs' };
const shot = (page, ti, name) => page.screenshot({ path: `test-results/shots/${ti.project.name}-${name}.png` });

test.beforeEach(async ({ context, freshUser }) => { await trackAudio(context); void freshUser; });

async function songIds(page, n = 3) {
  const r = await page.request.get('/api/tracks?limit=50&sort=title');
  return (await r.json()).items.slice(0, n).map((t) => t.id);
}

test('a song menu starts with the song and offers radio, credits and sharing', async ({ page }, ti) => {
  await page.goto('/library?tab=songs');
  const row = page.getByTestId('track-row').first();
  await expect(row).toBeVisible();
  const title = (await row.locator('.tt-title').innerText()).split('\n')[0];
  if (!isPhone(ti)) await row.hover();
  await row.getByRole('button', { name: /More options/ }).click();
  const menu = page.getByTestId('context-menu');
  await expect(menu.getByTestId('menu-song')).toContainText(title);
  for (const name of ['Share', 'Add to playlist', 'Add to queue', 'Go to queue', 'Start song radio', 'Start a Jam', 'View song credits']) {
    await expect(menu.getByRole('menuitem', { name, exact: true })).toBeVisible();
  }
  // no item twice (the reference app lists "Remove from this playlist" twice)
  const labels = await menu.getByRole('menuitem').allInnerTexts();
  expect(new Set(labels).size).toBe(labels.length);
  await page.waitForTimeout(300);
  await shot(page, ti, 'song-menu');
  await menu.getByRole('menuitem', { name: 'Start song radio' }).click();
  await expect(page.getByText(/radio$/).first()).toBeVisible();
  await expect.poll(async () => (await audioState(page))?.paused, { timeout: 15000 }).toBe(false);
});

test('a shared song link opens the song and plays it', async ({ page }, ti) => {
  const [id] = await songIds(page, 1);
  await page.goto(`/track/${id}`);
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
  await expect(page.getByTestId('track-radio')).toBeVisible();
  await shot(page, ti, 'track-page');
  await page.getByTestId('play-all').click();
  await expect.poll(async () => (await audioState(page))?.paused, { timeout: 15000 }).toBe(false);
});

for (const delay of [0, 1500]) {
  test(`a tapped song starts quickly (server answers after ${delay} ms)`, async ({ page }, ti) => {
    // The song should not wait for the server's answer to the play command.
    await page.route('**/api/player/command', async (route) => {
      if (delay && route.request().postDataJSON()?.cmd === 'play') await new Promise((r) => setTimeout(r, delay));
      await route.continue();
    });
    await page.goto('/library?tab=songs');
    const row = page.getByTestId('track-row').nth(2);
    await expect(row).toBeVisible();
    const t0 = Date.now();
    if (isPhone(ti)) await row.locator('.tt-title').tap();
    else { await row.hover(); await row.getByRole('button', { name: /^Play / }).click(); }
    await expect.poll(async () => (await audioState(page))?.paused, { timeout: 15000, intervals: [50] }).toBe(false);
    const ms = Date.now() - t0;
    console.log(`START-TIME ${ti.project.name} ${ms} ms (play command answered after ${delay} ms)`);
    if (process.env.SONGS_BEFORE) return;
    // the same limit either way: the point is that the song doesn't wait for the server (a busy test machine
    // measured 1.0 to 1.2 s for both cases in one run, and 0.5 to 1.0 s in another)
    expect(ms).toBeLessThan(1500);
    // and the server agrees once it answers: the same song, still playing
    await page.waitForTimeout(delay + 500);
    expect((await audioState(page))?.paused).toBe(false);
  });
}

test('playlist tools: find, select many and remove', async ({ page }, ti) => {
  const ids = await songIds(page, 3);
  const p = await (await page.request.post('/api/playlists', { data: { name: 'Tools test', track_ids: ids }, headers: H })).json();
  await page.goto(`/playlist/${p.id}`);
  await expect(page.getByTestId('track-row')).toHaveCount(3);
  const first = (await page.getByTestId('track-row').first().locator('.tt-title').innerText()).split('\n')[0];
  await page.getByTestId('list-find-btn').click();
  await page.getByTestId('playlist-find').fill(first.slice(0, 6));
  await expect(page.getByTestId('track-row').first()).toContainText(first);
  await shot(page, ti, 'playlist-find');
  await page.getByTestId('playlist-find').fill('');
  await page.getByTestId('playlist-select').click();       // picking closes the find box
  await expect(page.getByTestId('select-list')).toBeVisible();
  await page.getByRole('option').nth(0).click();
  await page.getByRole('option').nth(1).click();
  await expect(page.getByText('2 selected')).toBeVisible();
  await shot(page, ti, 'playlist-select');
  await page.getByRole('toolbar', { name: 'Selected songs' }).getByRole('button', { name: /Remove/ }).click();
  await expect(page.getByRole('dialog', { name: 'Remove 2 songs?' })).toBeVisible();   // asks before removing
  await shot(page, ti, 'remove-confirm');
  await page.getByTestId('confirm-ok').click();
  await page.getByTestId('select-done').click();
  await expect(page.getByTestId('track-row')).toHaveCount(1);
});

test('collaborative playlist: share the link, a friend joins and adds songs', async ({ page, browser, baseURL }, ti) => {
  const ids = await songIds(page, 3);
  const p = await (await page.request.post('/api/playlists', { data: { name: 'Party mix', track_ids: [ids[0]] }, headers: H })).json();
  await page.goto(`/playlist/${p.id}`);
  await page.getByTestId('playlist-menu').click();
  await page.getByRole('menuitem', { name: 'Make collaborative' }).click();
  await page.getByTestId('collab-on').click();
  const link = page.getByTestId('collab-link');
  await expect(link).toHaveValue(/\/playlist\/join\//);
  await shot(page, ti, 'collab-dialog');
  const url = await link.inputValue();
  await page.keyboard.press('Escape');

  const friendCtx = await browser.newContext({ baseURL, ...ti.project.use });
  await friendCtx.route((u) => !/^(https?|ws):\/\/(127\.0\.0\.1|localhost)(:\d+)?(\/|$)/.test(u.href) && !/^(data|blob|about):/.test(u.href), (r) => r.abort('blockedbyclient'));
  const email = `friend${Date.now()}@example.com`;
  expect((await friendCtx.request.post('/api/auth/register', { data: { email, password: PASSWORD, display_name: 'Friend' }, headers: H })).ok()).toBe(true);
  const friend = await friendCtx.newPage();
  await friend.goto(new URL(url).pathname);
  await expect(friend.getByTestId('playlist-invite')).toContainText('Party mix');
  await shot(friend, ti, 'collab-invite');
  await friend.getByTestId('playlist-join').click();
  await expect(friend.getByRole('heading', { name: 'Party mix' })).toBeVisible();
  expect((await friendCtx.request.post(`/api/playlists/${p.id}/tracks`, { data: { track_ids: [ids[1]] }, headers: H })).status()).toBe(201);
  await friendCtx.close();
  await page.reload();
  await expect(page.getByTestId('track-row')).toHaveCount(2);
  await expect(page.getByText('Collaborative playlist')).toBeVisible();
});

test('Library shows a grid or a list, remembered', async ({ page }, ti) => {
  // phones start with rows (like the app), wide screens with the grid
  const phone = ti.project.name === 'phone';
  const [first, other] = phone ? ['media-row', 'media-card'] : ['media-card', 'media-row'];
  await page.goto('/library?tab=playlists');
  await expect(page.getByTestId(first).first()).toBeVisible();
  await page.getByTestId('library-view').click();
  await expect(page.getByTestId(other).first()).toBeVisible();
  await shot(page, ti, 'library-list');
  await page.reload();
  await expect(page.getByTestId(other).first()).toBeVisible();
  if (phone) {
    await page.getByTestId('library-sort-btn').click();
    await page.getByRole('menuitem', { name: 'Alphabetical' }).click();
    await expect(page.getByTestId('library-sort-btn')).toContainText('Alphabetical');
  } else await page.getByTestId('library-sort').selectOption('name');
  await page.getByTestId('library-view').click();
  await expect(page.getByTestId(first).first()).toBeVisible();
});

test('Settings: quick switches and About with the version', async ({ page }, ti) => {
  await page.goto('/settings');
  await expect(page.getByTestId('settings-quick')).toBeVisible();
  await page.getByTestId('quick-private').click();
  await expect(page.getByTestId('quick-private')).toHaveAttribute('aria-pressed', 'true');
  await page.getByTestId('quick-private').click();
  const v = await (await page.request.get('/api/version')).json();
  await page.getByTestId('settings-about').scrollIntoViewIfNeeded();
  await expect(page.getByTestId('about-version')).toHaveText(v.version);
  await expect(page.getByText(`What's new in ${v.version}`)).toBeVisible();
  await shot(page, ti, 'settings-about');
});

test('admin pages on this screen size', async ({ page, loginAs }, ti) => {
  await loginAs('admin@example.com');
  for (const [path, name] of [['/admin', 'admin-dashboard'], ['/admin/settings', 'admin-settings'], ['/admin/tracks', 'admin-tracks'], ['/admin/users', 'admin-users']]) {
    await page.goto(path);
    await page.waitForTimeout(900);
    expect(await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)).toBeLessThanOrEqual(1);
    await shot(page, ti, name);
  }
  await expect(page.getByTestId('settings-wrapped')).toHaveCount(0);
  await page.goto('/admin/settings');
  await expect(page.getByTestId('settings-wrapped')).toBeVisible();
});
