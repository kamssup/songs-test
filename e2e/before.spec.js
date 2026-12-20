// Start time on the code before 1.6, for comparison.
import { test, expect, trackAudio, audioState, isPhone } from './fixtures.js';

test.beforeEach(async ({ context, freshUser }) => { await trackAudio(context); void freshUser; });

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
  });
}
