import { test, expect, trackAudio, audioState, playRow, controls } from './fixtures.js';

// 1.7.4 audit, findings 1 and 2: checked on the real audio element, the button and the server, not the engine alone.

const HDR = { 'X-Request': 'GaiaSongs' };
const serverState = async (page) => (await (await page.request.get('/api/player/state', { headers: HDR })).json());
/** Every non-muted audio element (the muted one is the mobile unlock WAV). */
const audible = (page) => page.evaluate(() => (window.__audios || []).filter((e) => e.src && !e.muted)
  .map((e) => ({ src: e.src, paused: e.paused, t: e.currentTime, vol: e.volume })));

test.describe('pause while a downloaded song is still being read', () => {
  test.use({ serviceWorkers: 'allow' });
  test.beforeEach(async ({ context, freshUser }) => {
    await trackAudio(context);
    void freshUser;
    // Hold reads of downloaded songs from the browser cache while window.__hold is set; __release() lets them go.
    await context.addInitScript(() => {
      const orig = Cache.prototype.match;
      window.__held = [];
      window.__release = () => { const h = window.__held; window.__held = []; h.forEach((f) => f()); };
      Cache.prototype.match = function (req, ...rest) {
        const url = typeof req === 'string' ? req : req.url;
        if (!window.__hold || !/\/offline\/track\//.test(url)) return orig.call(this, req, ...rest);
        return new Promise((resolve) => { window.__held.push(() => resolve(orig.call(this, req, ...rest))); });
      };
    });
  });

  async function downloadedAlbum(page) {
    await page.goto('/library?tab=albums');
    const link = page.locator('[data-testid=media-card] a.t, [data-testid=media-row] a.media-row-link').first();   // cards, or rows on phones
    await expect(link).toBeVisible();
    await link.click();
    await page.getByTestId('download-collection').click();
    await expect(page.getByTestId('download-collection')).toContainText('Downloaded', { timeout: 20000 });
    await page.goto('/downloads');
    await expect(page.getByTestId('track-row').first()).toBeVisible();
  }

  test('Play then Pause during the read: nothing plays once the read finishes', async ({ page }, ti) => {
    await downloadedAlbum(page);
    await page.evaluate(() => { window.__hold = true; });
    await page.getByTestId('play-all').click();
    await expect.poll(() => page.evaluate(() => window.__held.length), { timeout: 10000 }).toBeGreaterThan(0);
    const c = await controls(page, ti);
    await c.getByTestId('play-pause').click();
    await expect.poll(async () => (await serverState(page)).is_playing, { timeout: 10000 }).toBe(false);
    await page.evaluate(() => { window.__hold = false; window.__release(); });
    await page.waitForTimeout(1500);
    expect((await audible(page)).filter((a) => !a.paused)).toEqual([]);
    expect(Math.max(0, ...(await audible(page)).map((a) => a.t))).toBeLessThan(0.1);
    await expect(c.getByTestId('play-pause')).toHaveAttribute('aria-label', 'Play');
    expect((await serverState(page)).is_playing).toBe(false);
  });

  test('Play, Pause, Play during the read: it plays once the read finishes', async ({ page }, ti) => {
    await downloadedAlbum(page);
    await page.evaluate(() => { window.__hold = true; });
    await page.getByTestId('play-all').click();
    await expect.poll(() => page.evaluate(() => window.__held.length), { timeout: 10000 }).toBeGreaterThan(0);
    const c = await controls(page, ti);
    await c.getByTestId('play-pause').click();
    await expect.poll(async () => (await serverState(page)).is_playing, { timeout: 10000 }).toBe(false);
    await c.getByTestId('play-pause').click();
    await expect.poll(async () => (await serverState(page)).is_playing, { timeout: 10000 }).toBe(true);
    await page.evaluate(() => { window.__hold = false; window.__release(); });
    await expect.poll(async () => (await audioState(page))?.paused, { timeout: 10000 }).toBe(false);
    await expect(c.getByTestId('play-pause')).toHaveAttribute('aria-label', 'Pause');
  });
});

test.describe('a song queued twice in a row', () => {
  test.beforeEach(async ({ context, freshUser }) => { await trackAudio(context); void freshUser; });

  test('A, A, B: the end of the first A moves both sides to the second A, then B follows', async ({ page }) => {
    await playRow(page, 0);
    const first = await serverState(page);
    const dev = first.active_device_id;
    const a = first.track.id;
    const b = first.queue.map((e) => e.track.id).find((id) => id !== a);
    expect(b).toBeTruthy();

    const reports = [];
    page.on('request', (r) => {
      if (!r.url().endsWith('/api/player/command') || r.method() !== 'POST') return;
      const body = r.postDataJSON();
      if (body?.cmd === 'report' && body.ended) reports.push(body);
    });
    const r = await page.request.post('/api/player/command', { headers: HDR,
      data: { device_id: dev, cmd: 'play', target_device_id: dev, track_ids: [a, a, b], index: 0 } });
    expect(r.ok(), await r.text()).toBeTruthy();
    const st = await serverState(page);
    expect(st.queue.map((e) => e.track.id)).toEqual([a, a, b]);
    const [q1, q2] = st.queue.map((e) => e.qid);
    await expect.poll(async () => (await audioState(page))?.paused, { timeout: 15000 }).toBe(false);

    // Near the end of the first A, then let it finish on its own.
    const jumpToEnd = () => page.evaluate(() => {
      const el = (window.__audios || []).find((e) => e.src && !e.muted && !e.paused);
      el.currentTime = Math.max(0, el.duration - 1.2);
    });
    await expect.poll(() => page.evaluate(() => (window.__audios || []).some((e) => e.src && !e.muted && e.duration > 3)), { timeout: 10000 }).toBe(true);
    await jumpToEnd();
    await expect.poll(() => reports.length, { timeout: 10000 }).toBe(1);
    expect(reports[0]).toMatchObject({ qid: q1, next_qid: q2, queue_index: 1 });
    await expect.poll(async () => (await serverState(page)).queue_index, { timeout: 5000 }).toBe(1);
    await expect.poll(async () => (await audioState(page))?.paused, { timeout: 5000 }).toBe(false);

    // The second A ends: B plays, on both sides.
    await page.waitForTimeout(500);
    await jumpToEnd();
    await expect.poll(() => reports.length, { timeout: 10000 }).toBe(2);
    expect(reports[1]).toMatchObject({ qid: q2, queue_index: 2 });
    await expect.poll(async () => (await serverState(page)).track?.id, { timeout: 5000 }).toBe(b);
    expect((await serverState(page)).queue_index).toBe(2);
    await expect.poll(async () => (await audioState(page))?.src || '', { timeout: 10000 }).toMatch(new RegExp(`/${b}(\\D|$)`));
  });
});

test.describe('a song end that reaches the server late', () => {
  test.beforeEach(async ({ context, freshUser }) => { await trackAudio(context); void freshUser; });

  test('Pause from another device wins over the browser\'s older song-end report', async ({ page }) => {
    await playRow(page, 0);
    const first = await serverState(page);
    expect(first.queue.length).toBeGreaterThan(1);
    const remote = (await (await page.request.post('/api/devices/register', { headers: HDR, data: { name: 'Remote', type: 'phone' } })).json()).device_id;

    // Hold only the browser's song-end report.
    let held = null;
    await page.route('**/api/player/command', async (route) => {
      const body = route.request().postDataJSON();
      if (body?.cmd === 'report' && body.ended && !held) { held = route; return; }
      await route.continue();
    });
    await expect.poll(() => page.evaluate(() => (window.__audios || []).some((e) => e.src && !e.muted && e.duration > 3)), { timeout: 10000 }).toBe(true);
    await page.evaluate(() => {
      const el = (window.__audios || []).find((e) => e.src && !e.muted && !e.paused);
      el.currentTime = Math.max(0, el.duration - 1.2);
    });
    await expect.poll(() => !!held, { timeout: 10000 }).toBe(true);

    // The other device pauses, and the server says so, before the old report arrives.
    const r = await page.request.post('/api/player/command', { headers: HDR, data: { device_id: remote, cmd: 'pause' } });
    expect(r.ok(), await r.text()).toBeTruthy();
    expect((await serverState(page)).is_playing).toBe(false);
    await held.continue();

    await page.waitForTimeout(1600);
    const st = await serverState(page);
    expect(st.is_playing).toBe(false);
    expect(st.queue_index).toBe(first.queue_index);
    await expect.poll(async () => (await audible(page)).filter((a) => !a.paused).length, { timeout: 5000 }).toBe(0);
  });
});
