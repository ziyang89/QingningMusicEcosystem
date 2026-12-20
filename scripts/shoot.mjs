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
page.setDefaultTimeout(7000);
const errors = [];
page.on('console', (m) => { if (m.type() === 'error') errors.push('console: ' + m.text()); });
page.on('pageerror', (e) => errors.push('pageerror: ' + e.message));
page.on('requestfailed', (r) => errors.push('reqfail: ' + r.url()));

async function shot(name) { await page.screenshot({ path: join(outDir, name + '.png') }); console.log('shot', name); }

async function metrics(tag) {
  const m = await page.evaluate(() => ({
    iw: innerWidth, ih: innerHeight, sw: document.documentElement.scrollWidth, sh: document.documentElement.scrollHeight,
    cw: (document.querySelector('#content') || {}).clientWidth, csw: (document.querySelector('#content') || {}).scrollWidth,
    active: document.activeElement ? (document.activeElement.id || document.activeElement.tagName) : '',
  }));
  console.log('metrics', tag, JSON.stringify(m));
}

const click = (sel) => page.evaluate((s) => { const el = document.querySelector(s); if (el) el.click(); return !!el; }, sel);

// 1) login page @1440
await page.setViewport({ width: 1440, height: 900 });
await page.goto(base + '/', { waitUntil: 'networkidle0' });
await settle(page);
await metrics('login-1440');
await shot('01-login-1440');

// 2) login -> home
await page.click('#loginUser');
await page.type('#loginUser', 'admin');
await page.click('#loginPass');
await page.type('#loginPass', 'test1234');
await page.click('#loginBtn');
await page.waitForSelector('.bcard', { timeout: 12000 });
await settle(page);
await page.mouse.move(4, 4);
await metrics('home-1440');
await shot('02-home-1440');

// 2b) 推荐歌曲轮播：6 秒后应自动切到下一首，圆点手动切换，点击幻灯片播放该曲
const rec0 = await page.evaluate(() => document.querySelector('#recCard .rec-slide.is-active').dataset.recPlay);
await sleep(6400);
const rec1 = await page.evaluate(() => document.querySelector('#recCard .rec-slide.is-active').dataset.recPlay);
console.log('rec autoplay:', rec0, '->', rec1);
await shot('02c-home-rec-slide-1440');
await page.evaluate(() => { const d = document.querySelector('#recCard .rec-dot[data-rec-dot="0"]'); if (d) d.click(); });
await sleep(700);
console.log('rec dot:', await page.evaluate(() => document.querySelector('#recCard .rec-slide.is-active').dataset.recPlay));
const recTitle = await page.evaluate(() => document.querySelector('#recCard .rec-slide.is-active .bcard__title').textContent);
await page.evaluate(() => { document.querySelector('#recCard .rec-slide.is-active').click(); });
await sleep(1000);
console.log('rec click play:', JSON.stringify({ slide: recTitle, npc: await page.evaluate(() => document.getElementById('npcTitle').textContent) }));
await page.mouse.move(4, 4);

await page.evaluate(() => { document.querySelector('#content').scrollTop = 520; });
await sleep(400);
await shot('02b-home-scroll-1440');
await page.evaluate(() => { document.querySelector('#content').scrollTop = 0; });
await sleep(200);

// 3) play「这些那些」(has .lrc lyrics) from the recent list on home
await page.evaluate(() => {
  const rows = [...document.querySelectorAll('#homeTrackList .track')];
  const row = rows.find((r) => (r.querySelector('.track__title') || {}).textContent === '这些那些') || rows[0];
  row.querySelector('.track__main').click();
});
await sleep(1800);
await metrics('playing-1440');
await shot('03-home-playing-1440');
console.log('npc:', await page.evaluate(() => document.getElementById('npcTitle').textContent + ' | ' + document.getElementById('npcCur').textContent + ' / ' + document.getElementById('npcDur').textContent + ' | ring ' + document.getElementById('npcRing').style.strokeDashoffset));

// 3b) open the player page (播放页) from the now-playing disc: lyrics + big cover + transport
await page.evaluate(() => document.getElementById('npcOpen').click());
await sleep(1900);
await metrics('player-1440');
await shot('15-player-1440');

// queue sheet
await page.evaluate(() => document.getElementById('plQueue').click());
await sleep(700);
await shot('16-player-queue-1440');

// jump to another track from the queue (Lemon Tree, mp3, no lyric) then close sheet
await page.evaluate(() => { const q = document.querySelector('.q-item[data-q="3"]'); if (q) q.click(); });
await sleep(700);
await page.keyboard.press('Escape');
await sleep(1200);
await metrics('player-nolyrics-1440');
await shot('18-player-nolyrics-1440');

// info sheet
await page.evaluate(() => document.getElementById('plInfoBtn').click());
await sleep(700);
await shot('17-player-info-1440');
await page.keyboard.press('Escape');
await sleep(500);
await page.keyboard.press('Escape');
await sleep(600);
console.log('player closed:', await page.evaluate(() => !document.getElementById('playerView').classList.contains('is-open')));

// 3c) 漫游播放卡：点击后切到随机模式并随机开播整库里的一首
const beforeRoam = await page.evaluate(() => document.getElementById('npcTitle').textContent);
await page.evaluate(() => { document.getElementById('content').scrollTop = 0; });
await page.evaluate(() => { const r = document.querySelector('[data-roam]'); if (r) r.click(); });
await sleep(2300);
const roam = await page.evaluate(() => ({
  title: document.getElementById('npcTitle').textContent,
  shuffle: document.getElementById('npcShuffle').getAttribute('aria-pressed'),
  mode: document.getElementById('plMode').getAttribute('aria-label'),
  toast: document.getElementById('toast').textContent,
}));
console.log('roam:', JSON.stringify({ beforeRoam, ...roam }));
await metrics('roam-1440'); await shot('03b-home-roam-1440');

// 4) albums
await click('.rail-link[data-view="albums"]');
await page.waitForSelector('.album', { timeout: 8000 });
await settle(page);
await shot('04-albums-1440');

// 5) album detail
await click('.album');
await page.waitForSelector('.album-detail', { timeout: 8000 });
await settle(page);
await shot('05-album-detail-1440');

// 6) artists + artist detail
await click('.rail-link[data-view="artists"]');
await page.waitForSelector('.artist-card', { timeout: 8000 });
await settle(page);
await shot('06-artists-1440');
await click('.artist-card');
await page.waitForSelector('.album-detail', { timeout: 8000 });
await settle(page);
await shot('06b-artist-detail-1440');

// 7) favorites (empty state likely)
await click('.rail-link[data-view="favorites"]');
await sleep(700);
await settle(page);
await shot('07-favorites-1440');

// 8) history
await click('.rail-link[data-view="history"]');
await sleep(700);
await settle(page);
await shot('08-history-1440');

// 9) search
await page.click('#searchInput');
await page.type('#searchInput', '周杰');
await sleep(900);
await settle(page);
await shot('09-search-1440');

// 10) home across viewports
await page.evaluate(() => { document.querySelector('#searchInput').value = ''; });
await click('.rail-link[data-view="home"]');
await page.waitForSelector('.bcard', { timeout: 8000 });
await settle(page);
await page.setViewport({ width: 1280, height: 800 });
await sleep(500); await settle(page); await metrics('home-1280'); await shot('10-home-1280');
await page.setViewport({ width: 1920, height: 1080 });
await sleep(500); await settle(page); await metrics('home-1920'); await shot('11-home-1920');
await page.setViewport({ width: 768, height: 1024 });
await sleep(500); await settle(page); await metrics('home-768'); await shot('13-home-768');
await page.setViewport({ width: 390, height: 844, isMobile: true, hasTouch: true });
await sleep(600); await settle(page); await metrics('home-390'); await shot('12-home-390');

// 11) tracks list on phone
await click('.rail-link[data-view="tracks"]');
await page.waitForSelector('.track', { timeout: 8000 });
await sleep(500); await settle(page); await metrics('tracks-390'); await shot('14-tracks-390');

// 12) home on phone (top area + full) and player page on phone
await page.setViewport({ width: 390, height: 844, isMobile: true, hasTouch: true });
await click('.rail-link[data-view="home"]');
await page.waitForSelector('.bcard', { timeout: 8000 });
await sleep(700); await settle(page); await metrics('home-390'); await shot('20-home-390');
await click('.rail-link[data-view="tracks"]');
await page.waitForSelector('.track', { timeout: 8000 });
await sleep(500);
await page.evaluate(() => { const m = document.querySelector('.track__main'); if (m) m.click(); });
await sleep(1200);
await page.evaluate(() => document.getElementById('topPlayerBtn').click());
await sleep(1100);
await metrics('player-390');
await shot('19-player-390');
await page.keyboard.press('Escape');
await sleep(400);

console.log('errors:', errors.length ? errors.join(' | ') : 'none');
await browser.close();
