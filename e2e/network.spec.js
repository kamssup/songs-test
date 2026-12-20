import { test, expect, trackAudio, audioState, playRow } from './fixtures.js';

// Slow and patchy connections, the way songs.abinaavk.com is used on mobile data.
// Chrome's network throttling needs Chromium's DevTools protocol, which both projects use.

test.beforeEach(async ({ context, freshUser }) => { await trackAudio(context); void freshUser; });

async function throttle(page, { kbps, latency }) {
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Network.enable');
  const bytes = (kbps * 1000) / 8;
  await cdp.send('Network.emulateNetworkConditions', { offline: false, latency, downloadThroughput: bytes, uploadThroughput: bytes / 2 });
  return cdp;
}

/** Position samples while the song plays, to catch it jumping back or starting over. */
async function samples(page, ms, every = 400) {
  const out = [];
  for (let waited = 0; waited < ms; waited += every) {
    const s = await audioState(page);
    if (s) out.push({ t: s.t, src: s.src });
    await page.waitForTimeout(every);
  }
  return out;
}

const jumpsBack = (list) => list.filter((s, i) => i > 0 && s.src === list[i - 1].src && s.t < list[i - 1].t - 0.75);

test('on a slow connection the song starts and never jumps back', async ({ page }) => {
  test.setTimeout(90_000);
  await page.goto('/');
  await throttle(page, { kbps: 400, latency: 300 });
  await playRow(page, 0);
  const list = await samples(page, 10_000);
  expect(jumpsBack(list), 'position went backwards').toEqual([]);
  expect(list.at(-1).t - list[0].t).toBeGreaterThan(4);
});

test('after the connection drops for a few seconds the song carries on, not from the start', async ({ page, context }) => {
  test.setTimeout(90_000);
  await page.goto('/');
  const cdp = await throttle(page, { kbps: 300, latency: 200 });
  await playRow(page, 0);
  await expect.poll(async () => (await audioState(page)).t, { timeout: 15_000 }).toBeGreaterThan(3);
  const before = (await audioState(page)).t;
  await context.setOffline(true);
  await page.waitForTimeout(3000);
  await context.setOffline(false);
  await cdp.send('Network.emulateNetworkConditions', { offline: false, latency: 200, downloadThroughput: 37_500, uploadThroughput: 18_750 });
  const list = await samples(page, 8000);
  // It never went back to the beginning, and it is playing again past where it was.
  expect(list.filter((s) => s.t < before - 1.5), 'went back towards the start').toEqual([]);
  await expect.poll(async () => (await audioState(page)).t, { timeout: 20_000 }).toBeGreaterThan(before + 2);
});

test.describe('with the service worker on', () => {
  // the other tests keep it off so each test starts clean
  test.use({ serviceWorkers: 'allow' });

  test('opening the site with no connection shows the saved home at once, with no loading placeholders', async ({ page, context }) => {
    test.setTimeout(60_000);
    await page.goto('/');
    await expect(page.getByTestId('greeting')).toBeVisible();
    // the service worker and the saved copies need a moment to be stored
    await page.evaluate(() => navigator.serviceWorker && navigator.serviceWorker.ready);
    await page.waitForTimeout(1500);
    await page.reload();
    await expect(page.getByTestId('greeting')).toBeVisible();
    await page.waitForTimeout(1000);
    await context.setOffline(true);
    await page.reload();
    await expect(page.getByTestId('greeting')).toBeVisible({ timeout: 5000 });
    expect(await page.locator('.sk-rows, .skeleton').count(), 'loading placeholders').toBe(0);
    await context.setOffline(false);
  });
});
