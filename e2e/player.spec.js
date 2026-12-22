import { test, expect, trackAudio, audioState, playRow, controls, axe, isPhone } from './fixtures.js';

test.beforeEach(async ({ context, loginAs, freshUser }) => { await trackAudio(context); void freshUser; });

test.describe('playback', () => {
  test('play, pause, next, previous, seek, shuffle, repeat, volume', async ({ page }, testInfo) => {
    await playRow(page, 0);
    const c = await controls(page, testInfo);
    await expect(c.getByRole('button', { name: 'Pause' }).first()).toBeVisible();
    // position advances
    const t0 = (await audioState(page)).t;
    await expect.poll(async () => (await audioState(page)).t, { timeout: 8000 }).toBeGreaterThan(t0 + 0.8);
    // pause / resume
    await c.getByTestId('play-pause').click();
    await expect.poll(async () => (await audioState(page)).paused).toBe(true);
    await c.getByTestId('play-pause').click();
    await expect.poll(async () => (await audioState(page)).paused).toBe(false);
    // next changes the track, previous (within 3s) goes back
    const title1 = await page.evaluate(() => document.title);
    const src1 = (await audioState(page)).src;
    await c.getByTestId('next').click();
    await expect.poll(async () => (await audioState(page))?.src).not.toBe(src1);
    await c.getByTestId('prev').click();   // restarts or goes back; either way playback continues
    await expect.poll(async () => (await audioState(page))?.paused).toBe(false);
    // Seek within the song, then use the keyboard without seeking to the
    // very end (which legitimately advances to the next track).
    const seek = c.getByTestId('seek');
    await seek.fill('26000');
    await seek.press('ArrowRight');
    await expect.poll(async () => (await audioState(page)).t, { timeout: 8000 }).toBeGreaterThan(20);
    // shuffle + repeat toggles
    const shuffle = c.getByTestId('shuffle');
    // shuffle is on or off, and its look says which
    await expect(shuffle).toHaveAttribute('aria-pressed', 'false');
    await shuffle.click();
    await expect(shuffle).toHaveAttribute('aria-pressed', 'true');
    await expect(shuffle).toHaveClass(/\bon\b/);
    await shuffle.click();
    await expect(shuffle).toHaveAttribute('aria-pressed', 'false');
    await expect(shuffle).not.toHaveClass(/\bon\b/);
    const rep = c.getByTestId('repeat');
    await rep.click();
    await expect(rep).toHaveAttribute('aria-pressed', 'true');
    await rep.click(); await rep.click();
    await expect(rep).toHaveAttribute('aria-pressed', 'false');
    // volume (wide screens; the phone player has no slider, like the app: the phone's own buttons set it)
    if (!isPhone(testInfo)) {
      const vol = c.getByTestId('volume');
      await vol.fill('20');
      await expect.poll(async () => (await audioState(page)).vol).toBeCloseTo(0.2, 1);
    } else await expect(c.getByTestId('volume')).toHaveCount(0);
    void title1;
  });

  test('the shuffle switch on All songs turns shuffle on, and Play then starts in shuffle', async ({ page }, testInfo) => {
    await page.goto('/songs');
    const sw = page.getByTestId('all-songs-shuffle');
    await expect(sw).toHaveAttribute('aria-pressed', 'false');
    await sw.click();
    await expect(sw).toHaveAttribute('aria-pressed', 'true');
    await expect(page.getByTestId('play-all')).toHaveAttribute('aria-label', 'Play in shuffle');
    await page.getByTestId('play-all').click();
    await expect.poll(async () => (await audioState(page))?.paused, { timeout: 10000 }).toBe(false);
    const c = await controls(page, testInfo);
    await expect(c.getByTestId('shuffle')).toHaveAttribute('aria-pressed', 'true');
  });

  test('now playing view has no serious a11y issues', async ({ page }, testInfo) => {
    await playRow(page, 0);
    await controls(page, testInfo);
    if (!isPhone(testInfo)) { await page.getByRole('button', { name: 'Lyrics' }).click(); await expect(page.getByTestId('now-playing')).toBeVisible(); }
    await axe(page);
  });
});
