import { describe, it, expect } from 'vitest';
import { detectPlatform, installMode, installSteps } from './install';

const UA = {
  androidChrome: 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36',
  iphone: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1',
  ipadDesktop: 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Safari/605.1.15',
  winChrome: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36',
  winFirefox: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:133.0) Gecko/20100101 Firefox/133.0',
};

describe('install as app', () => {
  it('spots the platform', () => {
    expect(detectPlatform(UA.androidChrome)).toMatchObject({ android: true, chrome: true, ios: false });
    expect(detectPlatform(UA.iphone)).toMatchObject({ ios: true, safari: true });
    expect(detectPlatform(UA.ipadDesktop, 5).ios).toBe(true);     // iPad asking for the desktop site
    expect(detectPlatform(UA.ipadDesktop, 0).ios).toBe(false);    // a real Mac
  });
  it('offers one tap when the browser allows it, steps otherwise, nothing once installed', () => {
    const st = { canPrompt: false, installed: false };
    expect(installMode({ ...st, canPrompt: true }, detectPlatform(UA.winChrome))).toBe('prompt');
    expect(installMode(st, detectPlatform(UA.iphone))).toBe('steps');
    expect(installMode({ ...st, installed: true }, detectPlatform(UA.iphone))).toBe('installed');
    expect(installMode(st, detectPlatform(UA.winFirefox))).toBe('none');
  });
  it('gives Share > Add to Home Screen steps on iPhone', () => {
    expect(installSteps(detectPlatform(UA.iphone)).join(' ')).toMatch(/Add to Home Screen/);
    expect(installSteps(detectPlatform(UA.androidChrome)).join(' ')).toMatch(/Install app/);
  });
});
