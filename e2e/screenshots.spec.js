// Generates README screenshots from the seeded (generated, placeholder) library:  npm run screenshots
import { test } from './fixtures.js';

test.skip(!process.env.SHOTS, 'set SHOTS=1 (npm run screenshots)');
const out = (n) => `screenshots/${n}.png`;
const theme = (page, t) => page.request.put('/api/settings', { data: { theme: t }, headers: { 'X-Request': 'GaiaSongs' } });

test('screenshots', async ({ page, loginAs }, ti) => {
  const phone = ti.project.name === 'phone';
  const sfx = phone ? '-phone' : '';
  await loginAs('admin@example.com');
  await theme(page, 'light');
  await page.goto('/');
  await page.waitForTimeout(1500);
  await page.screenshot({ path: out('home' + sfx) });
  await page.goto('/downloads');
  await page.waitForTimeout(800);
  await page.screenshot({ path: out('downloads-empty' + sfx) });
  await page.goto('/');
  await theme(page, 'dark');
  await page.reload();
  await page.waitForTimeout(1500);
  await page.screenshot({ path: out('home-dark' + sfx) });
  await theme(page, 'light');
  await page.reload();
  await page.waitForTimeout(800);
  // play an album: the floating player and the On air panel fill in
  await page.goto('/library?tab=albums');
  await page.locator('[data-testid=media-card] a.t, [data-testid=media-row] a.media-row-link').first().click();
  await page.waitForTimeout(800);
  await page.getByTestId('play-all').click();
  await page.waitForTimeout(1500);
  if (phone) {
    await page.getByRole('button', { name: /Open now playing/ }).first().click();
    await page.waitForTimeout(800);
    await page.screenshot({ path: out('now-playing-phone') });
    await page.keyboard.press('Escape');
    await page.screenshot({ path: out('album-phone') });
    await page.keyboard.press('Escape');
    return;
  }
  await page.screenshot({ path: out('player') });
  await page.getByTestId('download-collection').click();
  await page.waitForTimeout(2500);
  await page.goto('/downloads');
  await page.waitForTimeout(1000);
  await page.screenshot({ path: out('downloads') });
  await page.getByTestId('connect-btn').first().click();
  await page.waitForTimeout(600);
  await page.screenshot({ path: out('devices') });
  await page.keyboard.press('Escape');
  await page.goto('/admin');
  await page.waitForTimeout(1200);
  await page.screenshot({ path: out('admin') });
  await theme(page, 'dark');
  await page.goto('/');
  await page.waitForTimeout(1200);
  await page.screenshot({ path: out('home-dark') });
  await theme(page, 'light');
});
