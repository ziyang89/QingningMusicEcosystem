// 生成飞牛 fnOS 应用图标（ICON.PNG 64×64、ICON_256.PNG 256×256 及桌面入口图标）
// 图案 = 青柠音乐 logo：红色圆形徽章 + 白色音符（音符矢量直接读取青柠车机的 ic_launcher_foreground.xml）
// 用法：node orange-music/scripts/make-fnos-icons.mjs
import { createRequire } from 'node:module';
import { existsSync, readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const pkgDir = resolve(here, '..', 'fnos', 'xiaochengmusic');
const root = resolve(here, '..', '..');
const require = createRequire(join(root, 'noop.js'));
const puppeteer = require('puppeteer-core');

const CHROME = [process.env.CHROME_PATH, 'C:/Program Files/Google/Chrome/Application/chrome.exe', 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe'].find((p) => p && existsSync(p));
if (!CHROME) { console.error('找不到 Chrome/Edge'); process.exit(1); }

const VECTOR = resolve(root, 'car-app', 'app', 'src', 'main', 'res', 'drawable', 'ic_launcher_foreground.xml');
const xml = readFileSync(VECTOR, 'utf8');
const m = xml.match(/android:pathData="([^"]+)"/);
if (!m) { console.error('读不到青柠 logo 矢量路径：' + VECTOR); process.exit(1); }
const notePath = m[1];

const iconSvg = (size) => `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}" viewBox="0 0 512 512">
  <defs>
    <radialGradient id="g" cx="0.34" cy="0.82" r="0.9">
      <stop offset="0" stop-color="#FF4458"/>
      <stop offset="0.55" stop-color="#E8122F"/>
      <stop offset="1" stop-color="#D10F2B"/>
    </radialGradient>
  </defs>
  <circle cx="256" cy="256" r="256" fill="url(#g)"/>
  <g transform="translate(85.33 85.33) scale(0.6667)"><path fill="#FFFFFF" d="${notePath}"/></g>
</svg>`;

const browser = await puppeteer.launch({ executablePath: CHROME, headless: true, args: ['--no-sandbox', '--force-device-scale-factor=1', '--hide-scrollbars'] });
const page = await browser.newPage();

async function render(size, out) {
  await page.setViewport({ width: size, height: size, deviceScaleFactor: 1 });
  await page.setContent(`<html><body style="margin:0;background:transparent">${iconSvg(size)}</body></html>`, { waitUntil: 'load' });
  const buf = await page.screenshot({ omitBackground: true, clip: { x: 0, y: 0, width: size, height: size }, type: 'png' });
  mkdirSync(dirname(out), { recursive: true });
  writeFileSync(out, buf);
  console.log('icon', size, '->', out);
}

await render(64, join(pkgDir, 'ICON.PNG'));
await render(256, join(pkgDir, 'ICON_256.PNG'));
await render(64, join(pkgDir, 'app', 'ui', 'images', 'icon_64.png'));
await render(256, join(pkgDir, 'app', 'ui', 'images', 'icon_256.png'));
await browser.close();
