// 用青柠音乐 / 青柠客户端的封面占位样式（斜向渐变 + 两枚半透明圆 + 细环）渲染测试封面 PNG
// 用法：node orange-music/scripts/make-covers.mjs（依赖工作区根 node_modules 里的 puppeteer-core 与本机 Chrome）
import { createRequire } from 'node:module';
import { mkdirSync, existsSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, '..', '..');
const require = createRequire(join(root, 'noop.js'));
const puppeteer = require('puppeteer-core');

const outDir = resolve(here, '..', 'testdata', 'covers');
mkdirSync(outDir, { recursive: true });

const CHROME = [process.env.CHROME_PATH, 'C:/Program Files/Google/Chrome/Application/chrome.exe', 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe'].find((p) => p && existsSync(p));
if (!CHROME) { console.error('未找到 Chrome / Edge，请设置 CHROME_PATH'); process.exit(1); }

// [文件名, 深色, 中间色, 强调色]
const SETS = [
  ['plum', '#3B2230', '#7C2233', '#FF9AAA'],
  ['amber', '#2B2118', '#5E3F22', '#F0C6A8'],
  ['olive', '#1E2118', '#3F4A2A', '#D7E39A'],
  ['teal', '#1E2A22', '#2F5E4A', '#A9D8C7'],
  ['violet', '#23202E', '#3C3556', '#B9A7FF'],
];
const withAlpha = (hex, a) => {
  const n = parseInt(hex.slice(1), 16);
  return 'rgba(' + ((n >> 16) & 255) + ', ' + ((n >> 8) & 255) + ', ' + (n & 255) + ', ' + a + ')';
};

const browser = await puppeteer.launch({ executablePath: CHROME, headless: true, args: ['--no-sandbox', '--force-device-scale-factor=1', '--hide-scrollbars'] });
const page = await browser.newPage();
await page.setViewport({ width: 640, height: 640, deviceScaleFactor: 1 });
for (const [name, dark, mid, accent] of SETS) {
  const bg = 'radial-gradient(circle at 66% 68%, ' + withAlpha(accent, 0.34) + ' 0 30%, transparent 30.5%),'
    + 'radial-gradient(circle at 26% 28%, ' + withAlpha(accent, 0.20) + ' 0 20%, transparent 20.5%),'
    + 'radial-gradient(circle at 50% 50%, transparent 0 45.4%, rgba(255, 255, 255, 0.10) 45.8% 46.4%, transparent 46.8%),'
    + 'linear-gradient(135deg, ' + mid + ' 0%, ' + dark + ' 62%, ' + dark + ' 100%)';
  await page.setContent('<!doctype html><html><body style="margin:0"><div style="width:640px;height:640px;background:' + bg + '"></div></body></html>');
  await page.screenshot({ path: join(outDir, name + '.png') });
  console.log('cover', name);
}
await browser.close();
