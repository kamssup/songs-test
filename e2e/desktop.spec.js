import { test, expect, PASSWORD } from './fixtures.js';

// The Songs app for Windows (desktop/) is this website in a WebView2 window that sets window.__SONGS_DESKTOP__.
// Google refuses app windows, so the app signs in through the computer's browser: here a second browser context
// plays the browser, and the songs-desktop:// link it ends on is followed by hand (the app does that in main.rs).
const HDR = { 'X-Request': 'GaiaSongs' };

test('the Windows app signs in with Google through the browser and names itself', async ({ page, browser, baseURL }) => {
  await page.addInitScript(() => { window.__SONGS_DESKTOP__ = { version: '1.0.0', os: 'windows' }; });
  // Continue with Google goes to the app sign-in (which the app opens in the browser), not into Google in the window.
  let start = null;
  await page.route('**/api/auth/app/start*', (route) => { start = new URL(route.request().url()); return route.fulfill({ body: 'opened in the browser', contentType: 'text/plain' }); });
  await page.goto('/login');
  await page.getByTestId('google-btn').click();
  await expect.poll(() => start && start.searchParams.get('scheme')).toBe('songs-desktop');
  const challenge = start.searchParams.get('challenge');

  // The browser: already signed in to Songs, it confirms and hands back a one-time code.
  const web = await browser.newContext({ baseURL });
  expect((await web.request.post('/api/auth/login', { data: { email: 'user@example.com', password: PASSWORD }, headers: HDR })).ok()).toBeTruthy();
  let r = await web.request.get(`/api/auth/app/start?challenge=${challenge}&scheme=songs-desktop`, { maxRedirects: 0 });
  expect(r.status()).toBe(302);
  r = await web.request.get('/api/auth/app/done', { maxRedirects: 0 });
  const href = (await r.text()).match(/href="(\/api\/auth\/app\/done\?confirm=[^"]+)"/)[1].replace(/&amp;/g, '&');
  r = await web.request.get(href, { maxRedirects: 0 });
  const back = new URL(r.headers().location);
  expect(back.protocol).toBe('songs-desktop:');
  await web.close();

  // The app follows songs-desktop://auth?code=... to /login?app_code=...: the window is now signed in.
  await page.unroute('**/api/auth/app/start*');
  await page.goto(`/login?app_code=${encodeURIComponent(back.searchParams.get('code'))}`);
  await expect(page).not.toHaveURL(/\/login/, { timeout: 15000 });
  const me = await (await page.request.get('/api/me', { headers: HDR })).json();
  expect(me.user.email).toBe('user@example.com');
  // It shows up as the Windows app in everyone's device list.
  await expect.poll(async () => (await (await page.request.get('/api/devices', { headers: HDR })).json()).map((d) => d.name), { timeout: 15000 })
    .toContain('Songs app on Windows');
});

test('a code that does not work says so on the sign-in page', async ({ page }) => {
  await page.addInitScript(() => { window.__SONGS_DESKTOP__ = { version: '1.0.0', os: 'windows' }; });
  await page.goto('/login?app_code=not-a-real-code');
  await expect(page.getByTestId('auth-error')).toContainText(/expired/i);
  await page.goto('/login?app_error=signin_failed');
  await expect(page.getByTestId('auth-notice')).toContainText(/did not finish/);
});

test('inside an older Windows app, Settings offers the newer one; inside the newest, it says so', async ({ page, freshUser }) => {
  void freshUser;
  const cfg = await (await page.request.get('/api/auth/config', { headers: HDR })).json();
  test.skip(!cfg.windows, 'no Windows app on this server');
  await page.addInitScript(() => { window.__SONGS_DESKTOP__ = { version: window.localStorage.getItem('e2e.appVersion') || '0.9.0', os: 'windows' }; });
  await page.goto('/settings');
  const row = page.getByTestId('settings-windows');
  await expect(row).toContainText('Version 0.9.0');
  await expect(row).toContainText(`Version ${cfg.windows.version} is out`);
  await expect(page.getByTestId('settings-windows-update')).toHaveAttribute('href', cfg.windows.url);
  await expect(page.getByTestId('settings-install')).toHaveCount(0); // already an app: no "Install Songs"

  await page.evaluate((v) => window.localStorage.setItem('e2e.appVersion', v), cfg.windows.version);
  await page.reload();
  await expect(row).toContainText('the newest');
  await expect(page.getByTestId('settings-windows-update')).toHaveCount(0);
});
