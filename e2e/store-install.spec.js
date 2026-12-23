import { test, expect, isPhone } from './fixtures.js';

// People install the Android app with the Gaia Store app: the website never hands out the APK.
const STORE_PAGE = 'https://store.gaiasentinel.online/app/com.abinaavk.songs';

test.beforeEach(async ({ freshUser }) => { void freshUser; });

test('Get it on Gaia Store opens the store, never the APK', async ({ page }, ti) => {
  await page.goto('/settings');
  const btn = page.getByTestId('settings-apk-btn');
  await expect(btn).toHaveText(/Get it on Gaia Store/);
  const href = await btn.getAttribute('href');
  expect(href).not.toContain('songs.apk');
  if (isPhone(ti)) {
    // Android Chrome: straight into the Gaia Store app; without it, the store's page (which offers Gaia Store)
    expect(href).toBe(`intent://app/com.abinaavk.songs#Intent;scheme=gaiastore;package=online.gaiasentinel.store;S.browser_fallback_url=${encodeURIComponent(`${STORE_PAGE}?nostore=1`)};end`);
    const pill = page.getByTestId('apk-pill');
    await expect(pill).toHaveText(/Get app/);
    expect(await pill.getAttribute('href')).toBe(href);
  } else {
    expect(href).toBe(STORE_PAGE);
    await expect(btn).toHaveAttribute('target', '_blank');
  }
  await expect(page.locator('a[href*="songs.apk"]')).toHaveCount(0);
});

test('an old APK link opened in the browser goes to the Gaia Store page', async ({ page, baseURL }) => {
  const r = await page.request.get(`${baseURL}/api/app/android/songs.apk`, { headers: { Accept: 'text/html' }, maxRedirects: 0 });
  expect(r.status()).toBe(302);
  expect(r.headers().location).toBe(STORE_PAGE);
});
