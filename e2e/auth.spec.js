import { test, expect, PASSWORD, axe } from './fixtures.js';

// Google sign-in is on in the e2e server, so email and password sit one tap away.
async function useEmail(page) {
  // The page asks the server which sign-in methods are on, so wait until it shows either the form or the switch.
  const b = page.getByRole('button', { name: /instead/ }).first();
  await expect(page.getByLabel('Email').or(b).first()).toBeVisible();
  if (await b.isVisible()) await b.click();
}

test.describe('authentication', () => {
  test('unauthenticated visit redirects to login; a11y', async ({ page }) => {
    await page.goto('/library');
    await expect(page).toHaveURL(/\/login/);
    await expect(page.getByRole('heading', { name: /Welcome back/ })).toBeVisible();
    await axe(page);
  });

  test('on a slow connection the pages wait for the sign-in methods instead of guessing', async ({ page }) => {
    let go;
    const held = new Promise((r) => { go = r; });
    await page.route('**/api/auth/config', async (route) => { await held; await route.continue(); });
    await page.goto('/register');
    await expect(page.getByTestId('auth-loading')).toBeVisible();
    await expect(page.getByText(/Registration is closed/)).toHaveCount(0);
    await page.goto('/login');
    await expect(page.getByTestId('auth-loading')).toBeVisible();
    await expect(page.getByLabel('Email')).toHaveCount(0);
    go();
    await expect(page.getByTestId('google-btn')).toBeVisible();
    await page.getByTestId('use-email').click();
    await expect(page.getByLabel('Email')).toBeVisible();
  });

  test('email login with wrong then right password', async ({ page }) => {
    await page.goto('/login');
    await useEmail(page);
    await page.getByLabel('Email').fill('user@example.com');
    await page.getByLabel('Password').fill('wrong-password-x');
    await page.getByRole('button', { name: 'Log in' }).click();
    await expect(page.getByTestId('auth-error')).toBeVisible();
    await page.getByLabel('Password').fill(PASSWORD);
    await page.getByRole('button', { name: 'Log in' }).click();
    await expect(page).toHaveURL(/\/$/);
    await expect(page.getByTestId('account-menu')).toBeVisible();
    await page.reload();
    await expect(page.getByTestId('account-menu')).toBeVisible();   // session persists
  });

  test('register a new account, log out, log back in', async ({ page, account }) => {
    await page.goto('/register');
    await useEmail(page);
    await page.getByLabel('Display name').fill(account.name);
    await page.getByLabel('Email').fill(account.email);
    await page.getByLabel('Password').fill(account.password);
    await page.getByRole('button', { name: 'Sign up' }).click();
    await expect(page.getByTestId('account-menu')).toBeVisible();
    await page.getByTestId('account-menu').click();
    await page.getByRole('menuitem', { name: 'Log out' }).click();
    await expect(page).toHaveURL(/\/login/);
    await useEmail(page);
    await page.getByLabel('Email').fill(account.email);
    await page.getByLabel('Password').fill(account.password);
    await page.getByRole('button', { name: 'Log in' }).click();
    await expect(page.getByTestId('account-menu')).toBeVisible();
  });

  test('mocked Google login creates an account and signs in', async ({ page, context }) => {
    // The Google consent screen is stubbed: the real /start call is made (server stores state+nonce), then the
    // browser is sent straight back to our callback as if the user had approved.
    await context.route('**/api/auth/google/start*', async (route) => {
      const upstream = await route.fetch({ maxRedirects: 0 });
      const loc = new URL(upstream.headers().location);
      expect(loc.origin).toBe('https://accounts.google.com');
      const cb = `${loc.searchParams.get('redirect_uri')}?code=fake-code&state=${encodeURIComponent(loc.searchParams.get('state'))}`;
      await route.fulfill({ status: 302, headers: { location: cb } });
    });
    await page.goto('/login');
    await expect(page.getByTestId('google-btn')).toBeVisible();
    await page.getByTestId('google-btn').click();
    await expect(page.getByTestId('account-menu')).toBeVisible();
    await page.getByTestId('account-menu').click();
    await page.getByRole('menuitem', { name: 'Account' }).click();
    await expect(page.getByText('gina@example.com').first()).toBeVisible();
  });
});
