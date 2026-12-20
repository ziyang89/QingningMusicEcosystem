// 生成飞牛 fnOS 应用图标（ICON.PNG 64×64、ICON_256.PNG 256×256 及桌面入口图标）
// 用法：node orange-music/scripts/make-fnos-icons.mjs
import { createRequire } from 'node:module';
import { existsSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const pkgDir = resolve(here, '..', 'fnos', 'xiaochengmusic');
const root = resolve(here, '..', '..');
const require = createRequire(join(root, 'noop.js'));
const puppeteer = require('puppeteer-core');

const CHROME = [process.env.CHROME_PATH, 'C:/Program Files/Google/Chrome/Application/chrome.exe', 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe'].find((p) => p && existsSync(p));
if (!CHROME) { console.error('找不到 Chrome/Edge'); process.exit(1); }

const iconSvg = (size) => `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}" viewBox="0 0 256 256">
  <defs>
    <linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#2E2127"/><stop offset="1" stop-color="#140E12"/></linearGradient>
    <radialGradient id="hl" cx="0.28" cy="0.2" r="0.75"><stop offset="0" stop-color="#FF7B90" stop-opacity="0.30"/><stop offset="0.6" stop-color="#FF4D6A" stop-opacity="0"/></radialGradient>
  </defs>
  <rect width="256" height="256" rx="56" fill="url(#g)"/>
  <rect width="256" height="256" rx="56" fill="url(#hl)"/>
  <rect x="3" y="3" width="250" height="250" rx="53" fill="none" stroke="#3E2E34" stroke-width="6"/>
  <g fill="none" stroke="#FF4D6A" stroke-width="15" stroke-linecap="round">
    <circle cx="128" cy="128" r="66"/>
    <circle cx="128" cy="128" r="20"/>
    <path d="M128 47v15M128 194v15M47 128h15M194 128h15"/>
  </g>
  <circle cx="128" cy="128" r="7" fill="#FFF7F8"/>
</svg>`;

const browser = await puppeteer.launch({ executablePath: CHROME, headless: true, args: ['--no-sandbox', '--force-device-scale-factor=1', '--hide-scrollbars'] });
const page = await browser.newPage();

async function render(size, out) {
  await page.setViewport({ width: size, height: size, deviceScaleFactor: 1 });
  await page.setContent(`<html><body style="margin:0;background:transparent">${iconSvg(size)}</body></html>`, { waitUntil: 'load' });
  const buf = await page.screenshot({ omitBackground: true, clip: { x: 0, y: 0, width: size, height: size }, type: 'png' });
  const { writeFileSync, mkdirSync } = await import('node:fs');
  mkdirSync(dirname(out), { recursive: true });
  writeFileSync(out, buf);
  console.log('icon', size, '->', out);
}

await render(64, join(pkgDir, 'ICON.PNG'));
await render(256, join(pkgDir, 'ICON_256.PNG'));
await render(64, join(pkgDir, 'app', 'ui', 'images', 'icon_64.png'));
await render(256, join(pkgDir, 'app', 'ui', 'images', 'icon_256.png'));
await browser.close();
