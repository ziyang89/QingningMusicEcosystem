// 青柠音乐 Web 端截图/自检脚本（puppeteer-core，位于工作区根 node_modules）
// 用法：node orange-music/scripts/shoot.mjs [baseUrl]
import { createRequire } from 'node:module';
import { mkdirSync, existsSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, '..', '..');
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
page.setDefaultTimeout(8000);
const errors = [];
page.on('console', (m) => { if (m.type() === 'error') errors.push('console: ' + m.text()); });
page.on('pageerror', (e) => errors.push('pageerror: ' + e.message));
page.on('requestfailed', (r) => errors.push('reqfail: ' + r.url()));

async function shot(name) { await page.screenshot({ path: join(outDir, name + '.png') }); console.log('shot', name); }
async function metrics(tag) {
  const m = await page.evaluate(() => ({
    iw: innerWidth, ih: innerHeight, sw: document.documentElement.scrollWidth,
    cw: (document.querySelector('#content') || {}).clientWidth, csw: (document.querySelector('#content') || {}).scrollWidth,
  }));
  console.log('metrics', tag, JSON.stringify(m));
}
const click = (sel) => page.evaluate((s) => { const el = document.querySelector(s); if (el) el.click(); return !!el; }, sel);
const nav = (view) => click('.nav-item[data-view="' + view + '"]');

// 1) 登录页
await page.setViewport({ width: 1440, height: 900 });
await page.goto(base + '/', { waitUntil: 'networkidle0' });
await settle(page);
await metrics('login-1440');
await shot('01-login-1440');

// 2) 登录 -> 首页
await page.click('#loginUser');
await page.type('#loginUser', 'admin');
await page.click('#loginPass');
await page.type('#loginPass', 'test1234');
await page.click('#loginBtn');
await page.waitForSelector('#recCard', { timeout: 12000 });
await page.mouse.move(4, 4);
await settle(page);
await metrics('home-1440');
await shot('02-home-1440');

// 2b) 推荐轮播：6 秒自动切换 / 圆点手动切换 / 点击幻灯片播放
const rec0 = await page.evaluate(() => document.querySelector('#recCard .rec-slide.is-active').dataset.recPlay);
await sleep(6400);
const rec1 = await page.evaluate(() => document.querySelector('#recCard .rec-slide.is-active').dataset.recPlay);
console.log('rec autoplay:', rec0, '->', rec1);
await shot('02c-home-rec-slide-1440');
await page.evaluate(() => { const d = document.querySelector('#recCard .rec-dot[data-rec-dot="0"]'); if (d) d.click(); });
await sleep(700);
console.log('rec dot:', await page.evaluate(() => document.querySelector('#recCard .rec-slide.is-active').dataset.recPlay));
const recTitle = await page.evaluate(() => document.querySelector('#recCard .rec-slide.is-active .bt-t').textContent);
await page.evaluate(() => { document.querySelector('#recCard .rec-slide.is-active').click(); });
await sleep(1000);
console.log('rec click play:', JSON.stringify({ slide: recTitle, npc: await page.evaluate(() => document.getElementById('npcTitle').textContent) }));
await page.mouse.move(4, 4);
await page.evaluate(() => { document.querySelector('#content').scrollTop = 520; });
await sleep(400);
await shot('02b-home-scroll-1440');
await page.evaluate(() => { document.querySelector('#content').scrollTop = 0; });
await sleep(200);

// 3) 播放「这些那些」（带歌词）并查看右栏
await page.evaluate(() => {
  const rows = [...document.querySelectorAll('#homeTracks tr.trk')];
  const row = rows.find((r) => (r.querySelector('.trk-t') || {}).textContent === '这些那些') || rows[0];
  row.querySelector('.row-play').click();
});
await sleep(1900);
await metrics('playing-1440');
await shot('03-home-playing-1440');
console.log('npc:', await page.evaluate(() => document.getElementById('npcTitle').textContent + ' | ' + document.getElementById('npcCur').textContent + ' / ' + document.getElementById('npcDur').textContent + ' | ring ' + document.getElementById('npcRing').style.strokeDashoffset));
console.log('disc:', await page.evaluate(() => JSON.stringify({ cover: !!document.querySelector('#npArt img, #npArt.cv--gen'), idle: document.getElementById('npArt').classList.contains('is-idle'), playing: document.getElementById('npRingWrap').classList.contains('is-playing'), anim: getComputedStyle(document.querySelector('.disc')).animationPlayState, size: Math.round(document.querySelector('.disc').getBoundingClientRect().width) })));

// 3b) 播放页
await click('#npcOpen');
await sleep(1900);
await metrics('player-1440');
await shot('15-player-1440');
console.log('player:', await page.evaluate(() => JSON.stringify({
  eyebrow: !!document.querySelector('.player__eyebrow'),
  topBtn: !!document.getElementById('topPlayerBtn'),
  deckLeft: Math.round(document.querySelector('.player__deck').getBoundingClientRect().left),
  sideLeft: Math.round(document.querySelector('.player__side').getBoundingClientRect().left),
  vinyl: Math.round(document.querySelector('.vinyl-stage').getBoundingClientRect().width),
  labelCover: !!document.querySelector('#plArt img, #plArt.cv--gen'),
  spinning: document.getElementById('playerView').classList.contains('is-spinning'),
  vinylAnim: getComputedStyle(document.getElementById('plVinyl')).animationPlayState,
  arm: document.getElementById('plTonearm').style.transform,
  fmt: document.getElementById('plFmt').textContent,
  pills: [...document.querySelectorAll('.player__pills > *')].map((e) => e.id || e.className).join(','),
  cast: !!document.getElementById('plCast'),
  lyricAlign: getComputedStyle(document.querySelector('.lyric') || document.querySelector('.lyrics-empty') || document.body).textAlign,
})));

// 摆臂随进度摆动 + 切歌回到原点
await page.evaluate(() => { const a = document.getElementById('audio'); if (a && a.duration) a.currentTime = a.duration * 0.7; });
await sleep(800);
const armMid = await page.evaluate(() => document.getElementById('plTonearm').style.transform);
await click('#plQueue');
await sleep(700);
await shot('16-player-queue-1440');
await page.evaluate(() => { const q = document.querySelector('.q-item[data-q="3"]'); if (q) q.click(); });
await sleep(160);
const armAfter = await page.evaluate(() => document.getElementById('plTonearm').style.transform);
console.log('tonearm:', JSON.stringify({ armMid, armAfter }));
await sleep(700);
await page.keyboard.press('Escape');
await sleep(1200);
await shot('18-player-nolyrics-1440');
await click('#plInfoBtn');
await sleep(700);
await shot('17-player-info-1440');
await page.keyboard.press('Escape');
await sleep(500);
await page.keyboard.press('Escape');
await sleep(700);
console.log('player closed:', await page.evaluate(() => !document.getElementById('playerView').classList.contains('is-open')));

// 3c) 漫游播放
const beforeRoam = await page.evaluate(() => document.getElementById('npcTitle').textContent);
await page.evaluate(() => { document.getElementById('content').scrollTop = 0; });
await click('[data-roam]');
await sleep(2300);
const roam = await page.evaluate(() => ({
  title: document.getElementById('npcTitle').textContent,
  mode: document.getElementById('plMode').getAttribute('aria-label'),
  extra: [...document.querySelectorAll('.np-extra .icon-btn')].map((b) => b.id).join(','),
  toast: document.getElementById('toast').textContent,
}));
console.log('roam:', JSON.stringify({ beforeRoam, ...roam }));
await metrics('roam-1440');
await shot('03b-home-roam-1440');

// 3d) 右栏音量滑杆 / 小爱流转占位
await page.evaluate(() => { const el = document.getElementById('npVol'); el.value = '42'; el.dispatchEvent(new Event('input', { bubbles: true })); });
await sleep(300);
console.log('volume:', await page.evaluate(() => JSON.stringify({
  audio: Math.round(document.getElementById('audio').volume * 100),
  np: document.getElementById('npVolVal').textContent,
  pl: document.getElementById('volume').value,
  prefs: localStorage.getItem('qn_prefs'),
})));
await page.evaluate(() => { document.getElementById('npcCast').click(); });
await sleep(300);
const castToast1 = await page.evaluate(() => document.getElementById('toast').textContent);
await page.evaluate(() => { document.getElementById('plCast').click(); });
await sleep(300);
const castToast2 = await page.evaluate(() => document.getElementById('toast').textContent);
console.log('cast:', JSON.stringify({ npcCast: castToast1, plCast: castToast2 }));
await shot('03c-home-volume-1440');
await page.evaluate(() => { const el = document.getElementById('npVol'); el.value = '100'; el.dispatchEvent(new Event('input', { bubbles: true })); });
await sleep(200);

// 4) 专辑 + 专辑详情
await nav('albums');
await page.waitForSelector('.al', { timeout: 8000 });
await settle(page);
await shot('04-albums-1440');
await click('.al');
await page.waitForSelector('.detail', { timeout: 8000 });
await settle(page);
await shot('05-album-detail-1440');

// 5) 艺术家 + 详情
await nav('artists');
await page.waitForSelector('.ar', { timeout: 8000 });
await settle(page);
await shot('06-artists-1440');
await click('.ar');
await page.waitForSelector('.detail', { timeout: 8000 });
await settle(page);
await shot('06b-artist-detail-1440');

// 6) 收藏（空态）/ 最近播放
await nav('favorites');
await sleep(800);
await settle(page);
await shot('07-favorites-1440');
await nav('history');
await sleep(800);
await settle(page);
await shot('08-history-1440');

// 7) 搜索
await page.click('#searchInput');
await page.type('#searchInput', '周杰');
await sleep(900);
await settle(page);
await shot('09-search-1440');

// 7b) 设置页（入口：左栏底部「设置」/ 用户菜单）
await nav('settings');
await page.waitForSelector('#view-settings', { timeout: 8000 });
await settle(page);
await metrics('settings-1440');
await shot('21-settings-1440');
console.log('settings:', await page.evaluate(() => JSON.stringify({
  cards: [...document.querySelectorAll('.set-card .set-h h2')].map((h) => h.textContent),
  rows: document.querySelectorAll('.set-row').length,
  dirs: [...document.querySelectorAll('.set-dir')].map((d) => d.textContent),
  bitrate: (document.querySelector('.seg-b[aria-pressed="true"]') || {}).textContent,
  sw: document.getElementById('setAutoTranscode').getAttribute('aria-checked'),
  active: (document.querySelector('.nav-item[aria-current="page"]') || {}).id,
})));
console.log('accounts:', await page.evaluate(() => JSON.stringify({
  adminUi: !!document.getElementById('acctList'),
  items: document.querySelectorAll('.acct-item').length,
  addBtn: !!document.getElementById('newUserAdd'),
  nick: (document.getElementById('setNickname') || {}).value,
  topName: document.getElementById('userName').textContent,
  holes: document.querySelectorAll('.disc-hole, .vinyl-spindle').length,
})));
await page.evaluate(() => {
  document.querySelector('.seg-b[data-bitrate="256"]').click();
  document.getElementById('setAutoTranscode').click();
  const v = document.getElementById('setVol'); v.value = '68'; v.dispatchEvent(new Event('input', { bubbles: true }));
});
await sleep(300);
console.log('settings changed:', await page.evaluate(() => JSON.stringify({
  prefs: localStorage.getItem('qn_prefs'),
  npVal: document.getElementById('npVolVal').textContent,
  npRange: document.getElementById('npVol').value,
  audio: document.getElementById('audio').muted ? -1 : Math.round(document.getElementById('audio').volume * 100),
  pressed: (document.querySelector('.seg-b[aria-pressed="true"]') || {}).textContent,
  sw: document.getElementById('setAutoTranscode').getAttribute('aria-checked'),
})));
await page.evaluate(() => {
  document.querySelector('.seg-b[data-bitrate="320"]').click();
  document.getElementById('setAutoTranscode').click();
  const v = document.getElementById('setVol'); v.value = '100'; v.dispatchEvent(new Event('input', { bubbles: true }));
  document.getElementById('setCast').click();
});
await sleep(300);
console.log('settings reset + cast:', await page.evaluate(() => JSON.stringify({ toast: document.getElementById('toast').textContent, prefs: localStorage.getItem('qn_prefs') })));
await page.evaluate(() => { document.querySelector('#content').scrollTop = 430; });
await sleep(250);
await shot('21b-settings-scroll-1440');
await page.evaluate(() => { document.querySelector('#content').scrollTop = 0; });
// 用户菜单入口
await page.evaluate(() => { document.getElementById('userBtn').click(); });
await sleep(250);
await shot('21e-usermenu-1440');
await page.evaluate(() => { document.getElementById('userBtn').click(); });

// 8) 首页多视口
await page.evaluate(() => { document.querySelector('#searchInput').value = ''; });
await nav('home');
await page.waitForSelector('#recCard', { timeout: 8000 });
await settle(page);
await page.setViewport({ width: 1280, height: 800 });
await sleep(500); await settle(page); await metrics('home-1280'); await shot('10-home-1280');
await page.setViewport({ width: 1920, height: 1080 });
await sleep(500); await settle(page); await metrics('home-1920'); await shot('11-home-1920');
await page.setViewport({ width: 768, height: 1024 });
await sleep(500); await settle(page); await metrics('home-768'); await shot('13-home-768');
await page.setViewport({ width: 390, height: 844, isMobile: true, hasTouch: true });
await sleep(700); await settle(page); await metrics('home-390'); await shot('12-home-390');

// 9) 手机：全部歌曲 + 播放页
await nav('tracks');
await page.waitForSelector('tr.trk', { timeout: 8000 });
await sleep(500); await settle(page); await metrics('tracks-390'); await shot('14-tracks-390');
await nav('home');
await page.waitForSelector('#recCard', { timeout: 8000 });
await sleep(700); await settle(page); await shot('20-home-390');
await nav('settings');
await page.waitForSelector('#view-settings', { timeout: 8000 });
await sleep(500); await settle(page); await metrics('settings-390'); await shot('21c-settings-390');
await nav('tracks');
await page.waitForSelector('tr.trk', { timeout: 8000 });
await sleep(500);
await page.evaluate(() => { const m = document.querySelector('tr.trk .row-play'); if (m) m.click(); });
await sleep(1200);
await click('#npcOpen');
await sleep(1100);
await metrics('player-390');
await shot('19-player-390');
await page.keyboard.press('Escape');
await sleep(400);

console.log('errors:', errors.length ? errors.join(' | ') : 'none');
await browser.close();
