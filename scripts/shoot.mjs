// 小橙音乐 Web 端截图/自检脚本（puppeteer-core，位于工作区根 node_modules）
// 用法：node orange-music/scripts/shoot.mjs [baseUrl]
import { createRequire } from 'node:module';
import { mkdirSync, existsSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, '..', '..'); // 工作区根（node_modules 所在）
const require = createRequire(join(root, 'noop.js'));
const puppeteer = require('puppeteer-core');

const base = (process.argv[2] || 'http://127.0.0.1:58300').replace(/\/$/, '');
const outDir = resolve(here, '..', '.hallmark', 'review');
mkdirSync(outDir, { recursive: true });

const CHROME = [process.env.CHROME_PATH, 'C:/Program Files/Google/Chrome/Application/chrome.exe', 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe'].find((p) => p && existsSync(p));

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function settle(page) {
  await page.evaluate(async () => {
    if (document.fonts && document.fonts.ready) await document.fonts.ready;
    const imgs = [...document.images].filter((i) => !i.complete);
    await Promise.race([
      Promise.all(imgs.map((i) => new Promise((res) => { i.onload = res; i.onerror = res; }))),
      new Promise((res) => setTimeout(res, 1800)),
    ]);
  });
  await sleep(350);
}

const browser = await puppeteer.launch({ executablePath: CHROME, headless: true, args: ['--no-sandbox', '--force-device-scale-factor=1', '--hide-scrollbars'] });
const page = await browser.newPage();
page.setDefaultTimeout(6000);
const errors = [];
page.on('console', (m) => { if (m.type() === 'error') errors.push('console: ' + m.text()); });
page.on('pageerror', (e) => errors.push('pageerror: ' + e.message));
page.on('requestfailed', (r) => errors.push('reqfail: ' + r.url()));

async function shot(name) { await page.screenshot({ path: join(outDir, name + '.png') }); console.log('shot', name); }

async function metrics(tag) {
  const m = await page.evaluate(() => ({
    iw: innerWidth, ih: innerHeight, sw: document.documentElement.scrollWidth, sh: document.documentElement.scrollHeight,
    active: document.activeElement ? (document.activeElement.id || document.activeElement.tagName) : '',
  }));
  console.log('metrics', tag, JSON.stringify(m));
}

// 1) login page @1440
await page.setViewport({ width: 1440, height: 900 });
await page.goto(base + '/', { waitUntil: 'networkidle0' });
await settle(page);
await metrics('login-1440');
await shot('01-login-1440');

// 2) login
await page.click('#loginUser');
await page.type('#loginUser', 'admin');
await page.click('#loginPass');
await page.type('#loginPass', 'test1234');
await page.click('#loginBtn');
await page.waitForSelector('.track', { timeout: 10000 });
await settle(page);
await metrics('tracks-1440');
await shot('02-tracks-1440');

// 3) play first track
await page.click('.track__main');
await sleep(1200);
await metrics('playing-1440');
await shot('03-playing-1440');

// 4) albums
await page.evaluate(() => document.querySelector('.rail-link[data-view="albums"]').click());
await page.waitForSelector('.album', { timeout: 8000 });
await settle(page);
await shot('04-albums-1440');

// 5) album detail
await page.evaluate(() => document.querySelector('.album').click());
await page.waitForSelector('.track', { timeout: 8000 });
await settle(page);
await shot('05-album-detail-1440');

// 6) artists
await page.evaluate(() => document.querySelector('.rail-link[data-view="artists"]').click());
await page.waitForSelector('.artist-row', { timeout: 8000 });
await settle(page);
await shot('06-artists-1440');

// 7) favorites (empty state likely)
await page.evaluate(() => document.querySelector('.rail-link[data-view="favorites"]').click());
await sleep(600);
await settle(page);
await shot('07-favorites-1440');

// 8) history
await page.evaluate(() => document.querySelector('.rail-link[data-view="history"]').click());
await sleep(600);
await settle(page);
await shot('08-history-1440');

// 9) search
await page.click('#searchInput');
await page.type('#searchInput', '周杰');
await sleep(900);
await settle(page);
await shot('09-search-1440');

// 10) other viewports (tracks view)
await page.evaluate(() => document.querySelector('.rail-link[data-view="tracks"]').click());
await page.waitForSelector('.track', { timeout: 8000 });
await page.setViewport({ width: 1280, height: 800 });
await sleep(500); await settle(page); await metrics('tracks-1280'); await shot('10-tracks-1280');
await page.setViewport({ width: 1920, height: 1080 });
await sleep(500); await settle(page); await metrics('tracks-1920'); await shot('11-tracks-1920');
await page.setViewport({ width: 390, height: 844, isMobile: true, hasTouch: true });
await sleep(600); await settle(page); await metrics('tracks-390'); await shot('12-tracks-390');
await page.setViewport({ width: 768, height: 1024 });
await sleep(500); await settle(page); await metrics('tracks-768'); await shot('13-tracks-768');

console.log('errors:', errors.length ? errors.join(' | ') : 'none');
await browser.close();
