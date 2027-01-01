import fs from 'node:fs';
import { test, expect, trackAudio, audioState, playRow, controls, secondDevice, isPhone, axe } from './fixtures.js';

const FAKE = fs.readFileSync(new URL('./fakecast.js', import.meta.url), 'utf8');

test.beforeEach(async ({ context, freshUser }) => {
  await trackAudio(context);
  await context.addInitScript(() => {   // headless browsers leave these out
    window.chrome = window.chrome || {};
    if (!navigator.presentation) Object.defineProperty(navigator, 'presentation', { value: {} });
  });
  await context.route('https://www.gstatic.com/cv/js/sender/**', (r) => r.fulfill({ contentType: 'text/javascript', body: FAKE }));
  void freshUser;
});

const rx = (page) => page.evaluate(() => {
  const r = window.__rx;
  return r && { song: r.cur?.media.metadata.title, state: r.media?.playerState, t: r.el.currentTime, paused: r.el.paused, vol: r.vol, loads: r.loads, statuses: r.statuses,
    queue: r.items.map((i) => i.media.metadata.title), cover: r.cur?.media.metadata.images?.[0]?.url, src: r.cur?.media.contentId };
});
const quiet = async (page) => (await audioState(page))?.paused ?? true;
const openPicker = async (page, ti) => { await (isPhone(ti) ? page.getByTestId('mini-connect') : page.getByTestId('connect-btn').first()).click(); await expect(page.getByTestId('device-picker')).toBeVisible(); };

async function cast(page, ti) {
  await openPicker(page, ti);
  await expect(page.getByTestId('cast-item')).toContainText('Cast to a speaker or TV');
  await page.getByTestId('cast-item').click();
  await expect.poll(async () => (await rx(page))?.state, { timeout: 15000 }).toBe('PLAYING');
  await expect(page.getByTestId('cast-item')).toContainText('Kitchen speaker');
}

test('nothing is loaded from Google until someone asks to cast', async ({ page }, ti) => {
  await playRow(page, 0);
  expect(await page.evaluate(() => !!window.__rx)).toBe(false);
  await openPicker(page, ti);
  await expect(page.getByTestId('cast-item')).toContainText('Cast to a speaker or TV');
  await page.waitForTimeout(500);
  expect(await page.evaluate(() => !!window.__rx)).toBe(false);
  await axe(page, { exclude: ['.tt-row'] });   // the list behind takes its colour from the song's cover
});

test('a song carries on on the speaker, and another device controls it', async ({ page, browser, baseURL, account, external }, ti) => {
  await playRow(page, 0);
  await expect.poll(async () => (await audioState(page)).t).toBeGreaterThan(0.2);   // loaded: a jump before that is dropped
  await page.evaluate(() => { window.__audios.find((a) => !a.paused).currentTime = 8; });
  await expect.poll(async () => (await audioState(page)).t).toBeGreaterThan(8);
  await cast(page, ti);
  let s = await rx(page);
  expect(s.song).toBe('Aurora Drift');
  expect(s.t).toBeGreaterThan(7);
  expect(s.statuses).toEqual([206]);       // no cookie was needed
  expect(await quiet(page)).toBe(true);    // and this browser is silent
  expect(s.vol).toBeCloseTo(0.35);         // the speaker keeps its volume
  await expect(page.getByTestId('cast-banner')).toContainText('Playing on Kitchen speaker');
  await expect.poll(async () => (await rx(page)).queue.length).toBe(2);
  await page.keyboard.press('Escape');

  const ctxB = await secondDevice(browser, baseURL, account, external, ti.project.use.viewport ? { viewport: ti.project.use.viewport, isMobile: ti.project.use.isMobile, hasTouch: ti.project.use.hasTouch, userAgent: ti.project.use.userAgent } : {});
  const b = await ctxB.newPage();
  await b.goto('/');
  const bc = await controls(b, ti);
  await expect(bc.getByText('Aurora Drift').first()).toBeVisible({ timeout: 15000 });
  await bc.getByTestId('play-pause').click();
  await expect.poll(async () => (await rx(page)).state).toBe('PAUSED');
  await bc.getByTestId('play-pause').click();
  await expect.poll(async () => (await rx(page)).state).toBe('PLAYING');
  await bc.getByTestId('next').click();
  await expect.poll(async () => (await rx(page)).song).not.toBe('Aurora Drift');
  const second = (await rx(page)).song;
  await bc.getByTestId('prev').click();
  await expect.poll(async () => (await rx(page)).song).toBe('Aurora Drift');
  await expect.poll(async () => (await rx(page)).state).toBe('PLAYING');
  await expect.poll(async () => (await rx(page)).queue).toEqual(['Aurora Drift', second]);

  // the song ends: the next one starts from the speaker's own queue, and both devices follow
  const { loads } = await rx(page);
  await page.evaluate(() => { const { el } = window.__rx; el.currentTime = el.duration - 1; });
  await expect.poll(async () => (await rx(page)).song, { timeout: 15000 }).toBe(second);
  expect((await rx(page)).loads).toBe(loads);
  await expect(bc.getByText(second).first()).toBeVisible({ timeout: 15000 });
  expect(await quiet(page)).toBe(true);
  expect(await quiet(b)).toBe(true);
  await ctxB.close();
});

test('the speaker\'s own buttons and volume show in Songs', async ({ page }, ti) => {
  await playRow(page, 0);
  await cast(page, ti);
  await expect.poll(() => page.evaluate(() => document.querySelector('[data-testid=device-picker] .dev-vol input').value)).toBe('35');
  await page.waitForTimeout(500);
  await page.evaluate(() => window.__rx.el.pause());      // a tap on the speaker
  await page.keyboard.press('Escape');
  const c = await controls(page, ti);
  await expect(c.getByTestId('play-pause')).toHaveAttribute('aria-label', /Play/);
  await page.evaluate(() => window.__rx.el.play());
  await expect(c.getByTestId('play-pause')).toHaveAttribute('aria-label', /Pause/);
});

test('unplugging the speaker pauses here, and Play goes on here', async ({ page }, ti) => {
  await playRow(page, 0);
  await cast(page, ti);
  await page.evaluate(() => { window.__rx.el.currentTime = 12; });
  await page.waitForTimeout(2200);
  await page.keyboard.press('Escape');
  await page.evaluate(() => window.__rx.unplug());
  await expect(page.getByTestId('cast-banner')).toHaveCount(0);
  await page.waitForTimeout(1000);
  expect(await quiet(page)).toBe(true);                   // it doesn't start out loud by itself
  const c = await controls(page, ti);
  await c.getByTestId('play-pause').click();
  await expect.poll(() => quiet(page)).toBe(false);
  expect((await audioState(page)).t).toBeGreaterThan(11);
});

test('a speaker that cannot reach the server says so and does not skip through the queue', async ({ page }, ti) => {
  await page.addInitScript(() => { window.__castUnreachable = true; });
  await playRow(page, 0);
  await openPicker(page, ti);
  await page.getByTestId('cast-item').click();
  await expect(page.getByText("Kitchen speaker can't open songs from your server.")).toBeVisible({ timeout: 15000 });
  expect((await rx(page)).song).toBe('Aurora Drift');
});
