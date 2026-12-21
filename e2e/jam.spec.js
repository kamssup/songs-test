import { test, expect, trackAudio, audioState, playRow, controls, isPhone, PASSWORD } from './fixtures.js';

test.beforeEach(async ({ context, freshUser }) => { await trackAudio(context); void freshUser; });

// Pictures of the new screens for checking the design by eye (CI prints them in its log).
const shot = (page, testInfo, name) => page.screenshot({ path: `test-results/shots/${testInfo.project.name}-${name}.png` });
const trackOf = (src) => (String(src || '').match(/\/api\/tracks\/(\d+)\//) || [])[1];

async function openJamSheet(page, testInfo) {
  const c = await controls(page, testInfo);
  await c.getByTestId('jam-button').click();
  await expect(page.getByTestId('jam-sheet')).toBeVisible();
}

test('back and forward 10 seconds, and the waveform seek bar', async ({ page }, testInfo) => {
  await playRow(page, 0);
  const c = await controls(page, testInfo);
  await c.getByTestId('seek').fill('5000');
  await expect.poll(async () => (await audioState(page)).t, { timeout: 8000 }).toBeGreaterThan(4);
  const t0 = (await audioState(page)).t;
  await c.getByTestId('fwd10').click();
  await expect.poll(async () => (await audioState(page)).t, { timeout: 8000 }).toBeGreaterThan(t0 + 8);
  const t1 = (await audioState(page)).t;
  await c.getByTestId('back10').click();
  await expect.poll(async () => (await audioState(page)).t, { timeout: 8000 }).toBeLessThan(t1 - 7);
  // the full-screen player shows the song's loudness as bars (the server worked them out with ffmpeg)
  if (!isPhone(testInfo)) await page.getByRole('button', { name: 'Full screen' }).click();
  const np = page.getByTestId('now-playing');
  await expect(np.getByTestId('waveform')).toBeVisible({ timeout: 15000 });
  expect(await np.locator('[data-testid="waveform"] i').count()).toBe(80);
  await expect(np.getByTestId('fwd10')).toBeVisible();
  await page.waitForTimeout(500);
  await shot(page, testInfo, 'now-playing-waveform');
});

test('Jam: a friend joins from the invite link and hears the same song', async ({ page, browser, baseURL, external }, testInfo) => {
  await playRow(page, 0);
  await openJamSheet(page, testInfo);
  await page.getByTestId('jam-start').click();
  const codeBox = page.getByTestId('jam-code');
  await expect(codeBox).toBeVisible();
  const code = (await codeBox.locator('span').allTextContents()).join('');
  expect(code).toMatch(/^[A-Z2-9]{6}$/);
  await expect(page.getByTestId('jam-members').locator('li')).toHaveCount(1);
  await shot(page, testInfo, 'jam-started');
  await page.keyboard.press('Escape');
  await expect(page.getByTestId('jam-sheet')).toBeHidden();
  await expect(page.locator('[data-testid=jam-pill]:visible').first()).toBeVisible();

  // a friend, in their own browser and account, opens the invite link
  const friendCtx = await browser.newContext({ baseURL, ...testInfo.project.use });
  await friendCtx.route((url) => !/^(https?|ws):\/\/(127\.0\.0\.1|localhost)(:\d+)?(\/|$)/.test(url.href) && !/^(data|blob|about):/.test(url.href),
    (route) => { external.push(route.request().url()); return route.abort('blockedbyclient'); });
  await trackAudio(friendCtx);
  const email = `jam${Date.now()}@example.com`;
  const r = await friendCtx.request.post(`${baseURL}/api/auth/register`, { data: { email, password: PASSWORD, display_name: 'Friend' }, headers: { 'X-Request': 'GaiaSongs' } });
  expect(r.ok(), await r.text()).toBeTruthy();
  const friend = await friendCtx.newPage();
  await friend.goto(`/jam/${code}`);
  await expect(friend.getByTestId('jam-invite')).toContainText(code);
  await shot(friend, testInfo, 'jam-invite-link');
  await friend.getByTestId('jam-invite-join').click();
  await expect(friend.getByTestId('jam-sheet')).toBeVisible();
  await expect(friend.getByTestId('jam-members').locator('li')).toHaveCount(2);
  await shot(friend, testInfo, 'jam-guest');
  await expect(page.getByText('Friend joined the Jam')).toBeVisible();

  // the friend's browser plays the host's song
  const hostTrack = trackOf((await audioState(page)).src);
  await expect.poll(async () => trackOf((await audioState(friend))?.src), { timeout: 15000 }).toBe(hostTrack);
  await expect.poll(async () => (await audioState(friend))?.paused, { timeout: 15000 }).toBe(false);
  await friend.keyboard.press('Escape');
  await expect(friend.getByTestId('jam-sheet')).toBeHidden();

  // only the host skips; the friend follows
  const fc = await controls(friend, testInfo);
  await expect(fc.getByTestId('next')).toBeDisabled();
  const hc = await controls(page, testInfo);
  await hc.getByTestId('next').click();
  await expect.poll(async () => trackOf((await audioState(page))?.src), { timeout: 15000 }).not.toBe(hostTrack);
  const next = trackOf((await audioState(page)).src);
  await expect.poll(async () => trackOf((await audioState(friend))?.src), { timeout: 15000 }).toBe(next);

  // the host lets everyone control playback; the friend's buttons wake up
  await openJamSheet(page, testInfo);
  await page.getByTestId('jam-control').check();
  await expect(fc.getByTestId('next')).toBeEnabled({ timeout: 10000 });

  // the friend leaves and keeps listening on their own
  await openJamSheet(friend, testInfo);
  await friend.getByTestId('jam-leave').click();
  await expect(friend.getByTestId('jam-start')).toBeVisible();
  await expect(page.getByTestId('jam-members').locator('li')).toHaveCount(1);
  await friendCtx.close();
});

test('recent searches are remembered, removed and cleared', async ({ page }) => {
  await page.goto('/search?q=Song');
  await page.waitForTimeout(2500);
  await page.goto('/search?q=zzz-nothing');
  await page.waitForTimeout(2500);
  await page.goto('/search');
  const recent = page.getByTestId('recent-searches');
  await expect(recent).toBeVisible();
  await expect(recent.locator('li')).toHaveCount(2);
  await expect(recent.locator('li').first()).toContainText('zzz-nothing');
  await shot(page, test.info(), 'recent-searches');
  await recent.getByRole('button', { name: 'Remove zzz-nothing from recent searches' }).click();
  await expect(recent.locator('li')).toHaveCount(1);
  await recent.getByRole('button', { name: /Song/ }).first().click();
  await expect(page).toHaveURL(/q=Song/);
  await page.goto('/search');
  await page.getByTestId('recent-clear').click();
  await page.getByTestId('confirm-ok').click();
  await expect(page.getByTestId('recent-searches')).toHaveCount(0);
});
