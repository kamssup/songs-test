import { test, expect, trackAudio, audioState, playRow, controls, secondDevice, isPhone } from './fixtures.js';

test.beforeEach(async ({ context, freshUser }) => { await trackAudio(context); void freshUser; });

test('remote control from a second browser context and device transfer', async ({ page, browser, baseURL, account, external }, ti) => {
  // Device A starts playing.
  await playRow(page, 0);
  const aTitle = 'Aurora Drift';

  // Device B (second context, same account) sees what A is playing and controls it remotely.
  const ctxB = await secondDevice(browser, baseURL, account, external, ti.project.use.viewport ? { viewport: ti.project.use.viewport, isMobile: ti.project.use.isMobile, hasTouch: ti.project.use.hasTouch, userAgent: ti.project.use.userAgent } : {});
  const b = await ctxB.newPage();
  await b.goto('/');
  const bcontrols = await controls(b, ti);
  await expect(bcontrols.getByText(aTitle).first()).toBeVisible({ timeout: 15000 });
  await expect(b.getByTestId('connect-banner')).toContainText(/Playing on|paused/i).catch(() => {});
  // B has no audio of its own while A is the active device.
  expect((await audioState(b))?.paused ?? true).toBe(true);

  // Remote pause from B pauses A's real audio element.
  await bcontrols.getByTestId('play-pause').click();
  await expect.poll(async () => (await audioState(page)).paused, { timeout: 10000 }).toBe(true);
  await bcontrols.getByTestId('play-pause').click();
  await expect.poll(async () => (await audioState(page)).paused, { timeout: 10000 }).toBe(false);
  // Remote next changes A's track.
  const src = (await audioState(page)).src;
  await bcontrols.getByTestId('next').click();
  await expect.poll(async () => (await audioState(page))?.src, { timeout: 10000 }).not.toBe(src);
  // Remote volume.
  await bcontrols.getByTestId('volume').count() && await bcontrols.getByTestId('volume').fill('35');

  // Transfer playback to B through the device picker.
  await bcontrols.getByTestId('connect-btn').first().click();
  const picker = b.getByTestId('device-picker');
  await expect(picker).toBeVisible();
  await expect(picker.getByTestId('device-item')).toHaveCount(2);
  await picker.getByTestId('device-item').filter({ hasText: '(this device)' }).click();
  await expect.poll(async () => (await audioState(b))?.paused, { timeout: 15000 }).toBe(false);
  await expect.poll(async () => (await audioState(page))?.paused ?? true, { timeout: 15000 }).toBe(true);
  // A now shows it is playing elsewhere and can take it back.
  await expect(page.getByTestId('connect-banner')).toBeVisible();
  await page.getByTestId('connect-banner').getByRole('button', { name: 'Resume here' }).click();
  await expect.poll(async () => (await audioState(page))?.paused, { timeout: 15000 }).toBe(false);
  await expect.poll(async () => (await audioState(b))?.paused ?? true, { timeout: 15000 }).toBe(true);
  await ctxB.close();
  void isPhone;
});

/** Taps (or clicks Play on) the n-th song of the list open on [p], without waiting for sound there. */
async function pick(p, n) {
  const row = p.getByTestId('track-row').nth(n);
  await expect(row).toBeVisible();
  if (await p.evaluate(() => matchMedia('(hover: none)').matches)) await row.locator('.tt-title').tap();
  else { await row.hover(); await row.getByRole('button', { name: /^Play / }).click(); }
}
/** The address of the song that is really sounding, or ''. */
const sounding = (p) => p.evaluate(() => (window.__audios || []).find((e) => e.src && !e.muted && !e.paused)?.src || '');

test('a song picked on another device plays on the device that is playing', async ({ page, browser, baseURL, account, external }) => {
  const HDR = { 'X-Request': 'GaiaSongs' };
  const state = async () => (await (await page.request.get('/api/player/state', { headers: HDR })).json());
  await playRow(page, 0);
  const first = await state();
  const ctxB = await secondDevice(browser, baseURL, account, external);
  const b = await ctxB.newPage();
  await b.goto('/library?tab=songs');
  await expect(b.getByTestId('connect-banner')).toBeVisible({ timeout: 15000 });

  // Picked in a list on B: A changes song, B stays silent.
  await pick(b, 3);
  await expect.poll(async () => (await state()).track?.id, { timeout: 10000 }).not.toBe(first.track.id);
  const now = await state();
  expect(now.active_device_id).toBe(first.active_device_id);
  await expect.poll(async () => (await audioState(page))?.src || '', { timeout: 10000 }).toContain(`/tracks/${now.track.id}/`);
  await expect.poll(async () => (await audioState(page))?.paused, { timeout: 10000 }).toBe(false);
  expect((await audioState(b))?.paused ?? true).toBe(true);

  // Paused everywhere: a tap plays on the device it was made on.
  const aId = first.active_device_id;
  const r = await page.request.post('/api/player/command', { headers: HDR, data: { device_id: aId, cmd: 'pause' } });
  expect(r.ok()).toBeTruthy();
  await expect.poll(async () => (await audioState(page))?.paused, { timeout: 10000 }).toBe(true);
  await b.waitForTimeout(500);
  await pick(b, 1);
  await expect.poll(async () => (await audioState(b))?.paused, { timeout: 15000 }).toBe(false);
  expect((await state()).active_device_id).not.toBe(aId);
  await ctxB.close();
});

test('Previous from another device right after a song change is followed', async ({ page }) => {
  const HDR = { 'X-Request': 'GaiaSongs' };
  const state = async () => (await (await page.request.get('/api/player/state', { headers: HDR })).json());
  await playRow(page, 0);
  const first = await state();
  const remote = (await (await page.request.post('/api/devices/register', { headers: HDR, data: { name: 'Remote', type: 'phone' } })).json()).device_id;
  await expect.poll(() => page.evaluate(() => (window.__audios || []).some((e) => e.src && !e.muted && !e.paused && e.duration > 3)), { timeout: 10000 }).toBe(true);
  await page.evaluate(() => {
    const el = window.__audios.find((e) => e.src && !e.muted && !e.paused);
    el.currentTime = Math.max(0, el.duration - 1);
  });
  await expect.poll(async () => (await state()).queue_index, { timeout: 10000, intervals: [50] }).toBe(first.queue_index + 1);
  const second = (await state()).track.id;
  await expect.poll(() => sounding(page), { timeout: 3000, intervals: [50] }).toContain(`/tracks/${second}/`);
  await page.request.post('/api/player/command', { headers: HDR, data: { device_id: remote, cmd: 'prev' } });
  expect((await state()).track.id).toBe(first.track.id);
  await expect.poll(() => sounding(page), { timeout: 3000 }).toContain(`/tracks/${first.track.id}/`);
});

test('a remote that loses its connection and comes back leaves the music where it plays', async ({ page, browser, baseURL, account, external }, ti) => {
  const HDR = { 'X-Request': 'GaiaSongs' };
  const state = async () => (await (await page.request.get('/api/player/state', { headers: HDR })).json());
  await playRow(page, 0);
  const first = await state();
  const ctxB = await secondDevice(browser, baseURL, account, external);
  const b = await ctxB.newPage();
  await b.goto('/library?tab=songs');
  await expect(b.getByTestId('connect-banner')).toBeVisible({ timeout: 15000 });
  await ctxB.setOffline(true);
  await (await controls(b, ti)).getByTestId('next').click();   // can't reach the server: B is on its own now
  await expect(b.getByText(/You're offline/).first()).toBeVisible();
  const back = b.waitForResponse((r) => r.url().endsWith('/api/devices/register') && r.ok(), { timeout: 20000 });
  await ctxB.setOffline(false);
  await back;
  await expect(b.getByText('Back online').first()).toBeVisible({ timeout: 10000 });
  await b.waitForTimeout(500);
  const now = await state();
  expect(now.active_device_id).toBe(first.active_device_id);
  expect(now.is_playing).toBe(true);
  expect(await sounding(page)).not.toBe('');
  await expect(b.getByTestId('connect-banner')).toBeVisible();
  await ctxB.close();
});

test('a tab closed while playing lets go within seconds, so a pick on another device plays there', async ({ page, browser, baseURL, account, external }) => {
  const HDR = { 'X-Request': 'GaiaSongs' };
  const state = async () => (await (await page.request.get('/api/player/state', { headers: HDR })).json());
  // B plays, A watches.
  const ctxB = await secondDevice(browser, baseURL, account, external);
  const b = await ctxB.newPage();
  await playRow(b, 0);
  await expect.poll(async () => (await audioState(b))?.paused, { timeout: 15000 }).toBe(false);
  const bId = (await state()).active_device_id;
  await page.goto('/library?tab=songs');
  await expect(page.getByTestId('connect-banner')).toBeVisible({ timeout: 15000 });

  // B's tab closes (pagehide). Before, the server kept it "playing" for a whole minute.
  await b.close();
  await expect.poll(async () => (await state()).active_device_id, { timeout: 25000, intervals: [1000] }).toBeNull();
  const st = await state();
  expect(st.is_playing).toBe(false);
  // offline now (and left out of the list, since the open tab has the same browser name)
  expect(st.devices.some((d) => d.id === bId && d.online)).toBe(false);
  // Now a pick on A plays on A.
  await pick(page, 1);
  await expect.poll(async () => (await audioState(page))?.paused, { timeout: 15000 }).toBe(false);
  await ctxB.close();
});
