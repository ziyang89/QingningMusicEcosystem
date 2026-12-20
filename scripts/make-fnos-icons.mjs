// 生成飞牛 fnOS 应用图标（ICON.PNG 64×64、ICON_256.PNG 256×256 及桌面入口图标）
// 图案 = 青柠音乐 logo：红色圆形徽章 + 白色音符（音符矢量直接读取青柠车机的 ic_launcher_foreground.xml，按原始 512 画布整幅绘制，不套自适应图标的安全区缩放）
// 用法：node orange-music/scripts/make-fnos-icons.mjs
import { createRequire } from 'node:module';
import { existsSync, readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const pkgDir = resolve(here, '..', 'fnos', 'qingningmusic');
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

// 飞牛图标规范（developer.fnnas.com/docs/core-concepts/icon）：
//   正方形画布、PNG、sRGB、单文件 ≤1024KB；视觉主体必须是「圆角矩形」风格（不要直角满铺、不要圆形徽章），
//   圆角/留白/层次参考系统图标（官方示例：224 画布圆角约 46px ≈ 20.5%，主体满铺画布、四角透明）。
// 所以这里把青柠 logo 从「红色圆形徽章」改成和其他飞牛应用一致的圆角方形图标：
//   红色渐变圆角方底（满铺画布，圆角 128/512 = 25%，与官方示例 224 画布圆角约 56px 一致；四角透明）+ 居中的白色音符（按包围盒缩放到画布 66%，留出安全边距）。
const TILE_RX = 128;
const NOTE_BOX = 0.66;

const browser = await puppeteer.launch({ executablePath: CHROME, headless: true, args: ['--no-sandbox', '--force-device-scale-factor=1', '--hide-scrollbars'] });
const page = await browser.newPage();

// 量音符原始包围盒，算出居中缩放
await page.setContent(`<html><body style="margin:0"><svg xmlns="http://www.w3.org/2000/svg" width="512" height="512" viewBox="0 0 512 512"><path id="n" d="${notePath}"/></svg></body></html>`, { waitUntil: 'load' });
const bb = await page.evaluate(() => { const b = document.getElementById('n').getBBox(); return { x: b.x, y: b.y, w: b.width, h: b.height }; });
const k = (512 * NOTE_BOX) / Math.max(bb.w, bb.h);
const tx = 256 - k * (bb.x + bb.w / 2);
const ty = 256 - k * (bb.y + bb.h / 2);
const noteTransform = `translate(${tx.toFixed(2)} ${ty.toFixed(2)}) scale(${k.toFixed(4)})`;

const iconSvg = (size) => `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}" viewBox="0 0 512 512">
  <defs>
    <linearGradient id="bg" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0" stop-color="#FF3B52"/>
      <stop offset="0.42" stop-color="#E2132F"/>
      <stop offset="1" stop-color="#A8071D"/>
    </linearGradient>
    <radialGradient id="hl" cx="0.24" cy="0.06" r="0.95">
      <stop offset="0" stop-color="#FFFFFF" stop-opacity="0.30"/>
      <stop offset="0.42" stop-color="#FFFFFF" stop-opacity="0.07"/>
      <stop offset="1" stop-color="#FFFFFF" stop-opacity="0"/>
    </radialGradient>
    <linearGradient id="sh" x1="0" y1="0" x2="0" y2="1">
      <stop offset="0.55" stop-color="#000000" stop-opacity="0"/>
      <stop offset="1" stop-color="#000000" stop-opacity="0.16"/>
    </linearGradient>
    <clipPath id="tile"><rect x="0" y="0" width="512" height="512" rx="${TILE_RX}"/></clipPath>
  </defs>
  <g clip-path="url(#tile)">
    <rect width="512" height="512" fill="url(#bg)"/>
    <rect width="512" height="512" fill="url(#hl)"/>
    <rect width="512" height="512" fill="url(#sh)"/>
  </g>
  <path fill="#FFFFFF" d="${notePath}" transform="${noteTransform}"/>
</svg>`;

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
