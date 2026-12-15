// Generates PWA icons (192, 512, maskable 512) as PNG files with no external dependencies (node:zlib only).
// Draws the Songs radio logo (same shape as the in-app Logo) with simple supersampled rasterisation.
import { deflateSync } from 'node:zlib';
import { mkdirSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const out = join(dirname(fileURLToPath(import.meta.url)), '..', 'frontend', 'public', 'icons');
mkdirSync(out, { recursive: true });

const crcTable = new Uint32Array(256).map((_, n) => { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; return c >>> 0; });
const crc = (buf) => { let c = 0xffffffff; for (const b of buf) c = crcTable[(c ^ b) & 255] ^ (c >>> 8); return (c ^ 0xffffffff) >>> 0; };
function chunk(type, data) {
  const t = Buffer.from(type), len = Buffer.alloc(4), c = Buffer.alloc(4);
  len.writeUInt32BE(data.length); c.writeUInt32BE(crc(Buffer.concat([t, data])));
  return Buffer.concat([len, t, data, c]);
}
function png(w, h, rgba) {
  const raw = Buffer.alloc((w * 4 + 1) * h);
  for (let y = 0; y < h; y++) { raw[y * (w * 4 + 1)] = 0; rgba.copy(raw, y * (w * 4 + 1) + 1, y * w * 4, (y + 1) * w * 4); }
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = 6;
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', deflateSync(raw, { level: 9 })), chunk('IEND', Buffer.alloc(0))]);
}

// Geometry in the same 48x48 space as the in-app Logo (frontend/src/components/Icon.jsx):
// a little radio with a rounded body, a mustard dial, three grille lines and an antenna.
const STROKE = 2.6; // same line weight as the in-app Logo
const segs = [[28, 22, 39, 22], [28, 27, 39, 27], [28, 32, 35, 32], [14, 12, 28, 3]];
function segDist(x, y, [ax, ay, bx, by]) {
  const dx = bx - ax, dy = by - ay, t = Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / (dx * dx + dy * dy)));
  return Math.hypot(x - (ax + t * dx), y - (ay + t * dy));
}
function roundRectDist(x, y) { // signed distance to the radio body (3,12)-(45,42), corner radius 8
  const cx = 24, cy = 27, hw = 21 - 8, hh = 15 - 8;
  const qx = Math.abs(x - cx) - hw, qy = Math.abs(y - cy) - hh;
  return Math.hypot(Math.max(qx, 0), Math.max(qy, 0)) + Math.min(Math.max(qx, qy), 0) - 8;
}
function glyph(x, y) { // returns 'ink', 'dial' or null
  const h = STROKE / 2;
  const dc = Math.hypot(x - 16, y - 27) - 7;
  if (Math.abs(dc) <= h) return 'ink';
  if (dc < 0) return 'dial';
  if (Math.abs(roundRectDist(x, y)) <= h) return 'ink';
  if (segs.some((s) => segDist(x, y, s) <= h)) return 'ink';
  return null;
}
function render(size, { maskable }) {
  const buf = Buffer.alloc(size * size * 4);
  const SS = 4;
  const scale = maskable ? 0.62 : 0.84; // glyph occupies this fraction of the canvas
  const bg = [28, 21, 17], ink = [243, 231, 211], dial = [233, 180, 76]; // the dark-theme header: cream radio on dark brown
  const radius = maskable ? 0 : size * 0.23;
  for (let py = 0; py < size; py++) for (let px = 0; px < size; px++) {
    let r = 0, g = 0, b = 0, a = 0;
    for (let sy = 0; sy < SS; sy++) for (let sx = 0; sx < SS; sx++) {
      const X = px + (sx + 0.5) / SS, Y = py + (sy + 0.5) / SS;
      if (radius) { // rounded-square mask for the non-maskable icon
        const cx = Math.min(Math.max(X, radius), size - radius), cy = Math.min(Math.max(Y, radius), size - radius);
        if (Math.hypot(X - cx, Y - cy) > radius) continue;
      }
      // map to the 48-unit design space, centred on the radio (24, 22.5)
      const gx = ((X / size - 0.5) / scale) * 48 + 24, gy = ((Y / size - 0.5) / scale) * 48 + 22.5;
      const k = glyph(gx, gy);
      const col = k === 'ink' ? ink : k === 'dial' ? dial : bg;
      r += col[0]; g += col[1]; b += col[2]; a += 255;
    }
    const n = SS * SS, i = (py * size + px) * 4, cov = a / 255;
    buf[i] = cov ? Math.round(r / cov) : 0; buf[i + 1] = cov ? Math.round(g / cov) : 0; buf[i + 2] = cov ? Math.round(b / cov) : 0; buf[i + 3] = Math.round(a / n);
  }
  return png(size, size, buf);
}
const targets = [['icon-192.png', 192, false], ['icon-512.png', 512, false], ['maskable-512.png', 512, true]];
for (const [name, size, maskable] of targets) writeFileSync(join(out, name), render(size, { maskable }));
console.log('icons written to', out);
