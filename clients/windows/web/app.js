/* 青柠音乐 Windows · 界面逻辑（Web 端同款设计；所有数据与播放走 Rust 命令层） */
(() => {
'use strict';

const { invoke } = window.__TAURI__.core;
const { listen } = window.__TAURI__.event;
const tauriEmit = window.__TAURI__.event.emit;

const $ = (id) => document.getElementById(id);
const ICON = (name, cls) => '<svg class="icon' + (cls ? ' ' + cls : '') + '" aria-hidden="true"><use href="#i-' + name + '"/></svg>';
const esc = (s) => String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

/* 16 组暖调封面渐变（与 Web 端一致） */
const ARTS = [
  'linear-gradient(140deg,#E8556E,#8A2438 66%,#3E1019)', 'linear-gradient(155deg,#5FA894,#2C5E52 66%,#123028)',
  'linear-gradient(135deg,#E39A6E,#95522F 68%,#46220F)', 'linear-gradient(150deg,#C93A55,#6E1A2B 68%,#320A12)',
  'linear-gradient(140deg,#C9A227,#6E5510 68%,#33270A)', 'linear-gradient(160deg,#7A9A5E,#3E5228 68%,#1D2614)',
  'linear-gradient(135deg,#9C7FC0,#4E3A68 68%,#261A34)', 'linear-gradient(145deg,#4A7A8C,#24404A 68%,#121F24)',
  'linear-gradient(150deg,#FF8A75,#A03E2E 68%,#4A1A12)', 'linear-gradient(140deg,#5E5460,#332C36 68%,#191418)',
  'linear-gradient(135deg,#B04A32,#5E2417 68%,#2A0E08)', 'linear-gradient(155deg,#7B5AA6,#3A2462 68%,#1E1030)',
  'linear-gradient(145deg,#2F7A5E,#16402F 68%,#0A1F17)', 'linear-gradient(135deg,#3A5A9C,#1E2E52 68%,#0E1526)',
  'linear-gradient(150deg,#C9334E,#6E1022 68%,#2E070C)', 'linear-gradient(140deg,#6E5A62,#3A2E34 68%,#1C1618)',
];
const DECOS = ['ring', 'bars', 'dot', 'wave', ''];
const LOSSLESS_FORMATS = ['flac', 'alac', 'wav', 'aiff', 'aif', 'ape', 'wv', 'wavpack', 'dsf', 'dff', 'tta'];

const S = {
  version: '',
  loggedIn: false,
  user: null,
  serverName: '',
  serverVersion: '',
  base: '',
  view: 'home',
  detail: null,
  currentPlaylistId: '',
  tracks: [], albums: [], artists: [], favorites: [], history: [], recommend: [], playlists: [],
  favs: new Set(),
  favSig: '',
  viewTracks: [],
  listLimit: 200,
  gridLimit: 120,
  navSeq: 0,
  search: { q: '', timer: null, seq: 0, result: null },
  player: { track: null, playing: false, loading: false, error: null, pos: 0, dur: 0, volume: 0.8, queueIdx: 0, queueLen: 0, queueVer: -1 },
  prevPlaying: false,
  lastTrackId: undefined,
  lastSig: '',
  queue: [],
  lyric: { trackId: '', lines: [], none: false },
  lyricIdx: -1,
  playMode: 'list',
  mini: false,
  taskbarPlaying: null,
  mediaAt: 0,
  deskLyric: { on: false },
  lastVol: 0.8,
  seekingVol: false,
  playerOpen: false,
  sheet: '',
  seeking: false,
  seekRatio: 0,
  pollBusy: false,
  update: { busy: false, msg: '', ok: true, url: '', version: '', sha256: '', latest: '', phase: 'idle', progress: 0, total: 0, path: '' },
  sel: new Set(),
  cast: { open: false, status: null, devices: [], playing: false, deviceName: '', busy: false, loading: false, msg: '', speakerVol: null, prevVol: null, volTimer: null, volAt: 0, mutedFlag: false },
  castOn: false,          // 流转模式：本机不播放，播放器状态/进度/歌词/音量全部跟随小爱音箱
  castSync: null,         // { token, trackId, posBase, at, playing, durationMs, fails, lastRepPos }
  castQueueManaged: false, // 服务端托管流转队列（1.0.11+）：自动切歌由服务端完成
  castIdx: 0,
  castTimer: null,
  castTickSeq: 0,
  castGen: 0,
  castPushSeq: 0,
  castOpSeq: 0,
  castOpPending: 0,
  castProgressTimer: null,
  castEndedToken: '',
  resumePendingId: '',
  login: { tab: 'password', host: '', err: '', busy: false, qr: { code: '', deadline: 0, gen: 0, timer: null, busy: false } },
};

window.__qn = S; // 调试/自动化用：只读暴露界面状态

const PAGE_ROWS = 200; // 表格每页行数（大曲库下避免一次渲染几千行）
const PAGE_GRID = 120; // 网格卡片每页数量

const covers = new Map();
const coverPending = new Set();

function errMsg(e) { return typeof e === 'string' ? e : (e && (e.message || e.msg)) || String(e); }
const call = (name, args) => invoke(name, args || {});

// ---------------------------------------------------------------- 小工具
function fmtNum(n) { const v = Number(n); return isFinite(v) ? v.toLocaleString('zh-CN') : '0'; }
function fmtTime(sec) { if (!isFinite(sec) || sec < 0) sec = 0; sec = Math.floor(sec); const m = Math.floor(sec / 60), s = sec % 60; return m + ':' + (s < 10 ? '0' : '') + s; }
function fmtClock(sec) { if (!isFinite(sec) || sec < 0) sec = 0; sec = Math.floor(sec); const m = Math.floor(sec / 60), s = sec % 60; return (m < 10 ? '0' : '') + m + ':' + (s < 10 ? '0' : '') + s; }
function fmtLong(ms) { const sec = Math.round((ms || 0) / 1000); if (sec < 60) return Math.max(1, sec) + ' 秒'; const m = Math.round((ms || 0) / 60000); if (m < 60) return m + ' 分钟'; return Math.floor(m / 60) + ' 小时 ' + (m % 60) + ' 分'; }
function fmtSize(bytes) { if (!bytes) return '0 MB'; if (bytes >= 1073741824) return (bytes / 1073741824).toFixed(2) + ' GB'; if (bytes >= 1048576) return (bytes / 1048576).toFixed(1) + ' MB'; return Math.max(1, Math.round(bytes / 1024)) + ' KB'; }
function isLosslessFormat(name) { return LOSSLESS_FORMATS.indexOf(String(name || '').toLowerCase()) >= 0; }
function isLossless(t) { return isLosslessFormat(t && (t.codec || t.format)) || !!(t && t.bitDepth && t.bitDepth > 16); }
function fmtLabel(t) {
  const f = String(t.format || '其他').toUpperCase();
  let extra = '';
  if (isLossless(t)) { const bits = t.bitDepth || 16; const khz = t.sampleRateHz ? Math.round(t.sampleRateHz / 1000) : 0; extra = khz ? bits + '/' + khz : ''; }
  else if (t.bitrateBps) extra = Math.round(t.bitrateBps / 1000) + 'k';
  return { f, extra };
}
function userDisplayName(u) { return (u && (u.displayName || u.username)) || '—'; }

let toastTimer = null;
function toast(msg) {
  if (!msg) return;
  const el = $('toast');
  if (!el) return;
  el.textContent = msg;
  el.classList.remove('hidden');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.add('hidden'), 3000);
}

// ---------------------------------------------------------------- 封面（异步走 Rust，占位用程序化封面）
function hashStr(s) { s = String(s == null ? '' : s); let h = 0; for (let i = 0; i < s.length; i++) h = ((h << 5) - h + s.charCodeAt(i)) | 0; return Math.abs(h); }
function seedOf(item) { return (item && (item.album || item.name || item.title || item.id)) || ''; }
function genCover(seed) {
  const s = String(seed || 'default');
  const initial = (s.trim().charAt(0) || '♪').toUpperCase();
  return { bg: ARTS[hashStr(s) % ARTS.length], deco: DECOS[hashStr(s + '#') % DECOS.length], initial };
}
function ensureCover(uri) {
  if (!uri || covers.has(uri) || coverPending.has(uri)) return;
  coverPending.add(uri);
  call('cover_get', { uri }).then((url) => { covers.set(uri, url || null); onCoverReady(uri); }).catch(() => { covers.set(uri, null); onCoverReady(uri); }).finally(() => coverPending.delete(uri));
}
function onCoverReady(uri) {
  const url = covers.get(uri);
  const sel = '[data-cover-uri="' + String(uri).replace(/\\/g, '\\\\').replace(/"/g, '\\"') + '"]';
  if (url) {
    document.querySelectorAll(sel).forEach((el) => {
      el.classList.remove('cv--gen');
      el.style.background = '';
      el.innerHTML = '<img src="' + url + '" alt="">';
      el.removeAttribute('data-cover-uri');
    });
    const cur = currentTrack();
    if (cur && cur.coverUri === uri) {
      const pv = $('playerView');
      if (pv) pv.style.setProperty('--pl-cover', 'url("' + url + '")');
    }
    syncTaskbarThumb();
  } else {
    document.querySelectorAll(sel).forEach((el) => el.removeAttribute('data-cover-uri'));
  }
}
function coverHtml(item, cls, size, seed) {
  const uri = item && item.coverUri;
  const extra = cls ? ' ' + cls : '';
  if (uri && covers.get(uri)) return '<span class="cv' + extra + '"><img src="' + covers.get(uri) + '" alt=""></span>';
  const g = genCover(seed || seedOf(item));
  if (uri) ensureCover(uri);
  return '<span class="cv cv--gen' + extra + '"' + (uri ? ' data-cover-uri="' + esc(uri) + '"' : '') + ' style="background:' + g.bg + ';">'
    + (g.deco ? '<span class="cv-deco ' + g.deco + '" aria-hidden="true"></span>' : '')
    + '<span class="cv-initial" aria-hidden="true">' + esc(g.initial) + '</span></span>';
}
function applyCover(el, item, seed) {
  if (!el) return;
  const uri = item && item.coverUri;
  if (uri && covers.get(uri)) {
    el.classList.remove('cv--gen');
    el.style.background = '';
    el.innerHTML = '<img src="' + covers.get(uri) + '" alt="">';
    el.removeAttribute('data-cover-uri');
    return;
  }
  const g = genCover(seed || (item ? seedOf(item) : 'default'));
  el.classList.add('cv--gen');
  el.style.background = g.bg;
  el.innerHTML = (g.deco ? '<span class="cv-deco ' + g.deco + '" aria-hidden="true"></span>' : '')
    + '<span class="cv-initial" aria-hidden="true">' + esc(g.initial) + '</span>';
  if (uri) { el.setAttribute('data-cover-uri', uri); ensureCover(uri); } else el.removeAttribute('data-cover-uri');
}

// ---------------------------------------------------------------- 弹窗（Web 端同款样式）
let dlgClose = null;
function qnDialog(o) {
  o = o || {};
  if (dlgClose) dlgClose(false);
  return new Promise((resolve) => {
    const scrim = document.createElement('div');
    scrim.className = 'dlg-scrim';
    scrim.innerHTML = '<div class="dlg' + (o.tone === 'warn' ? ' dlg--warn' : '') + '" role="alertdialog" aria-modal="true" tabindex="-1">'
      + '<div class="dlg__top"><span class="dlg__ico" aria-hidden="true">' + ICON(o.icon || 'info') + '</span><div class="dlg__head">'
      + (o.eyebrow ? '<span class="dlg__eyebrow">' + esc(o.eyebrow) + '</span>' : '') + '<h2 class="dlg__title">' + esc(o.title || '') + '</h2></div></div>'
      + '<div class="dlg__body scroll">' + (o.lead ? '<p class="dlg-lead">' + esc(o.lead) + '</p>' : '') + '</div>'
      + '<div class="dlg__foot"><button type="button" class="btn-ghost" data-dlg="cancel">' + esc(o.cancelText || '取消') + '</button>'
      + '<button type="button" class="btn-primary" data-dlg="ok">' + esc(o.confirmText || '确定') + '</button></div></div>';
    document.body.appendChild(scrim);
    let done = false;
    const close = (val) => {
      if (done) return; done = true;
      scrim.classList.remove('is-open');
      document.removeEventListener('keydown', onKey, true);
      if (dlgClose === close) dlgClose = null;
      setTimeout(() => { if (scrim.parentNode) scrim.parentNode.removeChild(scrim); }, 320);
      resolve(!!val);
    };
    const onKey = (ev) => { if (ev.key === 'Escape') { ev.preventDefault(); ev.stopPropagation(); close(false); } };
    scrim.addEventListener('pointerdown', (ev) => { if (ev.target === scrim) close(false); });
    scrim.querySelector('[data-dlg="cancel"]').onclick = () => close(false);
    scrim.querySelector('[data-dlg="ok"]').onclick = () => close(true);
    document.addEventListener('keydown', onKey, true);
    dlgClose = close;
    requestAnimationFrame(() => { scrim.classList.add('is-open'); scrim.querySelector(o.focus === 'confirm' ? '[data-dlg="ok"]' : '[data-dlg="cancel"]').focus({ preventScroll: true }); });
  });
}

function qnPrompt(o) {
  o = o || {};
  if (dlgClose) dlgClose(null);
  return new Promise((resolve) => {
    const minLen = o.minLen || 1, maxLen = o.maxLen || 60;
    const scrim = document.createElement('div');
    scrim.className = 'dlg-scrim';
    scrim.innerHTML = '<div class="dlg" role="dialog" aria-modal="true" tabindex="-1">'
      + '<div class="dlg__top"><span class="dlg__ico" aria-hidden="true">' + ICON(o.icon || 'note') + '</span><div class="dlg__head">'
      + (o.eyebrow ? '<span class="dlg__eyebrow">' + esc(o.eyebrow) + '</span>' : '') + '<h2 class="dlg__title">' + esc(o.title || '') + '</h2></div></div>'
      + '<div class="dlg__body">' + (o.lead ? '<p class="dlg-lead">' + esc(o.lead) + '</p>' : '')
      + '<div class="dlg-field" id="qnDlgField"><div class="dlg-field__box"><input class="dlg-input" id="qnDlgInput" type="text" autocomplete="off" spellcheck="false" placeholder="' + esc(o.placeholder || '') + '"></div>'
      + '<p class="dlg-hint" id="qnDlgHint" role="status"></p></div></div>'
      + '<div class="dlg__foot"><button type="button" class="btn-ghost" data-dlg="cancel">' + esc(o.cancelText || '取消') + '</button>'
      + '<button type="button" class="btn-primary" data-dlg="ok">' + esc(o.confirmText || '确定') + '</button></div></div>';
    document.body.appendChild(scrim);
    const input = scrim.querySelector('#qnDlgInput');
    const hint = scrim.querySelector('#qnDlgHint');
    const okBtn = scrim.querySelector('[data-dlg="ok"]');
    const refresh = () => {
      const len = Array.from(input.value).length;
      let bad = '';
      if (len === 0) hint.textContent = '请输入 ' + minLen + '–' + maxLen + ' 位';
      else if (len < minLen) bad = '至少 ' + minLen + ' 位，还差 ' + (minLen - len) + ' 位';
      else if (len > maxLen) bad = '最多 ' + maxLen + ' 位，已超出 ' + (len - maxLen) + ' 位';
      else hint.textContent = '长度 ' + len + ' / ' + maxLen + ' 位';
      if (bad) hint.textContent = bad;
      hint.classList.toggle('is-bad', !!bad);
      hint.classList.toggle('is-ok', !bad && len > 0);
      okBtn.disabled = !!bad || len < minLen;
    };
    let done = false;
    const close = (val) => {
      if (done) return; done = true;
      scrim.classList.remove('is-open');
      document.removeEventListener('keydown', onKey, true);
      if (dlgClose === close) dlgClose = null;
      setTimeout(() => { if (scrim.parentNode) scrim.parentNode.removeChild(scrim); }, 320);
      resolve(val === undefined ? null : val);
    };
    const submit = () => { refresh(); if (okBtn.disabled) { input.focus(); return; } close(input.value.trim()); };
    const onKey = (ev) => { if (ev.key === 'Escape') { ev.preventDefault(); ev.stopPropagation(); close(null); } };
    input.addEventListener('input', refresh);
    input.addEventListener('keydown', (ev) => { if (ev.key === 'Enter') { ev.preventDefault(); submit(); } });
    okBtn.onclick = submit;
    scrim.querySelector('[data-dlg="cancel"]').onclick = () => close(null);
    scrim.addEventListener('pointerdown', (ev) => { if (ev.target === scrim) close(null); });
    document.addEventListener('keydown', onKey, true);
    dlgClose = close;
    refresh();
    requestAnimationFrame(() => { scrim.classList.add('is-open'); input.focus({ preventScroll: true }); });
  });
}

// ---------------------------------------------------------------- 登录
function setLoginErr(msg) { S.login.err = msg || ''; $('loginErr').textContent = S.login.err; }
function setQrStatus(text, cls) { const el = $('loginQrStatus'); el.textContent = text; el.className = 'login-qr__status' + (cls ? ' ' + cls : ''); }

function showLogin(err) {
  S.loggedIn = false;
  closePlayer();
  $('appView').classList.add('hidden');
  $('loginView').classList.remove('hidden');
  $('loginHost').value = S.login.host || '';
  setLoginErr(err || '');
  switchLoginTab(S.login.tab || 'password');
  setTimeout(() => { const el = $('loginHost').value ? $('loginUser') : $('loginHost'); if (el) el.focus(); }, 60);
}

function stopQr(revoke) {
  const q = S.login.qr;
  q.gen++;
  if (q.timer) { clearInterval(q.timer); q.timer = null; }
  if (revoke && q.code) call('qr_cancel', { code: q.code }).catch(() => {});
  q.code = '';
  q.deadline = 0;
}

function switchLoginTab(tab) {
  S.login.tab = tab;
  $('tabPwd').classList.toggle('is-on', tab === 'password');
  $('tabQr').classList.toggle('is-on', tab === 'qr');
  $('tabPwd').setAttribute('aria-selected', String(tab === 'password'));
  $('tabQr').setAttribute('aria-selected', String(tab === 'qr'));
  $('loginForm').classList.toggle('hidden', tab !== 'password');
  $('loginQrPane').classList.toggle('hidden', tab !== 'qr');
  if (tab === 'qr') startQr(); else stopQr(false);
}

async function startQr() {
  stopQr(true);
  const q = S.login.qr;
  const gen = ++q.gen;
  const base = $('loginHost').value.trim();
  if (!base) { setLoginErr('请填写服务器地址'); setQrStatus('请先填写服务器地址', 'is-bad'); return; }
  setLoginErr('');
  setQrStatus('正在生成登录二维码…', '');
  $('loginQrCode').innerHTML = '';
  try {
    const r = await call('qr_start', { base });
    if (gen !== q.gen) { call('qr_cancel', { code: r.code }).catch(() => {}); return; }
    q.code = r.code;
    q.deadline = Date.now() + (r.expiresIn || 120) * 1000;
    $('loginQrCode').innerHTML = r.svg || '';
    setQrStatus('等待手机扫码…', '');
    q.timer = setInterval(() => pollQr(gen), 1200);
  } catch (e) {
    if (gen !== q.gen) return;
    setQrStatus('生成二维码失败：' + errMsg(e), 'is-bad');
  }
}

async function pollQr(gen) {
  const q = S.login.qr;
  if (gen !== q.gen || !q.code) return;
  const left = Math.max(0, Math.ceil((q.deadline - Date.now()) / 1000));
  if (left <= 0) { startQr(); return; }
  if (q.busy) return;
  q.busy = true;
  try {
    const r = await call('qr_poll', { code: q.code });
    if (gen !== q.gen) return;
    if (r.status === 'approved') {
      if (q.timer) { clearInterval(q.timer); q.timer = null; }
      q.code = '';
      setQrStatus('登录成功', 'is-ok');
      onLoggedIn(r.login);
    } else if (r.status === 'scanned') {
      setQrStatus('已扫码，请在手机上确认登录…', 'is-warn');
    } else if (r.status === 'denied') {
      if (q.timer) { clearInterval(q.timer); q.timer = null; }
      setQrStatus('手机上拒绝了这次登录，请刷新二维码重试', 'is-bad');
    } else if (r.status === 'expired') {
      if (q.timer) { clearInterval(q.timer); q.timer = null; }
      setQrStatus('二维码已过期，请点击刷新', 'is-bad');
    } else {
      setQrStatus('等待手机扫码…（' + left + ' 秒后失效）', '');
    }
  } catch (e) {
    if (gen !== q.gen) return;
    setQrStatus('轮询失败：' + errMsg(e), 'is-bad');
  } finally { q.busy = false; }
}

async function doLogin(ev) {
  if (ev) ev.preventDefault();
  if (S.login.busy) return;
  const base = $('loginHost').value.trim();
  const username = $('loginUser').value.trim();
  const password = $('loginPass').value;
  if (!base) { setLoginErr('请填写服务器地址'); $('loginHost').focus(); return; }
  if (!username) { setLoginErr('请填写用户名'); $('loginUser').focus(); return; }
  if (!password) { setLoginErr('请填写密码'); $('loginPass').focus(); return; }
  S.login.busy = true;
  setLoginErr('');
  $('loginBtn').disabled = true;
  try {
    const info = await call('login_password', { base, username, password });
    S.login.host = info.base || base;
    onLoggedIn(info);
  } catch (e) { setLoginErr(errMsg(e)); }
  finally { S.login.busy = false; $('loginBtn').disabled = false; }
}

async function doDiscover() {
  const box = $('loginDiscoverList');
  box.innerHTML = '<div class="muted">正在搜索局域网内的青柠音乐服务端…</div>';
  try {
    const list = await call('discover_lan');
    if (!list || !list.length) { box.innerHTML = '<div class="muted">没有发现局域网服务端，请手动填写地址。</div>'; return; }
    box.innerHTML = list.map((e) => '<button type="button" data-host="' + esc(e.url) + '">' + esc(e.label || e.url) + ' · ' + esc(e.url) + '</button>').join('');
  } catch (e) { box.innerHTML = '<div class="muted">发现失败：' + esc(errMsg(e)) + '</div>'; }
}

function onLoggedIn(info) {
  if (S.castOn) castLeaveMode();
  S.loggedIn = true;
  S.user = info.user || null;
  S.serverName = info.serverName || '青柠音乐';
  S.serverVersion = info.version || S.serverVersion || '';
  S.base = info.base || '';
  S.view = 'home'; S.detail = null; S.currentPlaylistId = '';
  S.queue = []; S.lyric = { trackId: '', lines: [], none: false }; S.lyricIdx = -1;
  S.player = { track: null, playing: false, loading: false, error: null, pos: 0, dur: 0, volume: S.player.volume || 0.8, queueIdx: 0, queueLen: 0, queueVer: -1 };
  S.prevPlaying = false; S.lastTrackId = undefined; S.lastSig = ''; S.lastVol = S.player.volume;
  S.cast = { open: false, status: null, devices: [], playing: false, deviceName: '', busy: false, loading: false, msg: '', speakerVol: null, prevVol: null, volTimer: null, volAt: 0, mutedFlag: false };
  S.castSync = null; S.castIdx = 0; S.castEndedToken = ''; S.castOpPending = 0; S.resumePendingId = '';
  S.login.host = S.base || S.login.host;
  try { localStorage.setItem('qn_host', S.login.host); } catch (e) { /* ignore */ }
  stopQr(false);
  $('loginView').classList.add('hidden');
  $('appView').classList.remove('hidden');
  applyUserChip();
  resetPlayerUi();
  S.deskLyric = { on: false };
  updateDeskLyricBtn();
  setActiveNav('home');
  $('content').innerHTML = '<p class="loading" role="status">正在读取曲库…</p>';
  loadLibrary();
  refreshCastStatus(false);
}

function applyUserChip() {
  const u = S.user || {};
  $('userName').textContent = userDisplayName(u);
  $('userAvatar').textContent = (Array.from(userDisplayName(u))[0] || '?').toUpperCase();
}

async function doLogout() {
  const ok = await qnDialog({ eyebrow: '账号', icon: 'logout', tone: 'warn', title: '断开连接？', lead: '断开后需要重新登录，本地缓存的音频文件会保留。', confirmText: '断开连接' });
  if (!ok) return;
  S.login.host = S.base || S.login.host;
  if (S.castOn) { call('cast_stop').catch(() => {}); castLeaveMode(); }
  if (S.deskLyric.on) { S.deskLyric.on = false; call('lyrics_hide').catch(() => {}); updateDeskLyricBtn(); }
  try { await call('logout'); } catch (e) { /* ignore */ }
  S.user = null; S.tracks = []; S.albums = []; S.artists = []; S.favorites = []; S.history = []; S.recommend = []; S.playlists = [];
  S.favs = new Set(); S.viewTracks = []; S.queue = [];
  $('userMenu').classList.add('hidden');
  showLogin('');
}

// ---------------------------------------------------------------- 曲库加载与统计
async function loadLibrary() {
  try {
    const d = await call('library_load');
    S.user = d.user || S.user;
    S.tracks = d.tracks || [];
    S.albums = d.albums || [];
    S.artists = d.artists || [];
    S.favorites = d.favorites || [];
    S.history = d.history || [];
    S.recommend = d.recommend || [];
    S.playlists = d.playlists || [];
    const favSet = new Set(S.favorites.map((t) => t.id));
    S.tracks.forEach((t) => { if (t.isFavorite) favSet.add(t.id); });
    S.favs = favSet;
    applyUserChip();
    renderStats();
    renderRailAlbums();
    $('syncText').textContent = '已收录 ' + fmtNum(S.tracks.length) + ' 首歌曲';
    renderView();
    pollState();
    restoreCastIfAny();
  } catch (e) {
    $('content').innerHTML = '<section class="view">' + emptyHtml('warn', '曲库读取失败', errMsg(e)) + '</section>';
    toast('曲库读取失败：' + errMsg(e));
  }
}

function renderStats() {
  $('countTracks').textContent = S.tracks.length ? fmtNum(S.tracks.length) : '';
  $('countAlbums').textContent = S.albums.length ? fmtNum(S.albums.length) : '';
  $('countArtists').textContent = S.artists.length ? fmtNum(S.artists.length) : '';
  $('countFavorites').textContent = S.favs.size ? fmtNum(S.favs.size) : '';
  $('countPlaylists').textContent = S.playlists.length ? fmtNum(S.playlists.length) : '';
}

function renderRailAlbums() {
  const box = $('railAlbums');
  const seen = new Set(); const list = [];
  for (const t of S.history) {
    if (!t.albumId || !t.album || seen.has(t.albumId)) continue;
    seen.add(t.albumId);
    list.push({ id: t.albumId, name: t.album, artist: t.artist || '', coverUri: t.coverUri || null });
    if (list.length >= 5) break;
  }
  if (!list.length) { for (const a of S.albums) { if (list.length >= 5) break; list.push(a); } }
  if (!list.length) { box.innerHTML = '<p class="rail-empty">曲库有专辑后会列在这里。</p>'; return; }
  box.innerHTML = list.map((a) => '<button type="button" class="pl-row" data-album="' + esc(a.id) + '" title="' + esc(a.name) + '">'
    + coverHtml(a, 'pl-av', 96, a.name || a.id) + '<span class="n">' + esc(a.name) + '</span></button>').join('');
}

// ---------------------------------------------------------------- 视图
function emptyHtml(icon, title, hint) {
  return '<div class="empty"><span class="empty-ico" aria-hidden="true">' + ICON(icon) + '</span><h3>' + esc(title) + '</h3>' + (hint ? '<p>' + esc(hint) + '</p>' : '') + '</div>';
}

function setActiveNav(view) {
  document.querySelectorAll('#nav .nav-item').forEach((b) => b.classList.toggle('active', b.dataset.view === view));
}

function setView(view) {
  S.view = view;
  S.detail = null;
  S.currentPlaylistId = '';
  S.listLimit = PAGE_ROWS;
  S.gridLimit = PAGE_GRID;
  S.navSeq++;
  S.sel.clear(); updateSelUi();
  setActiveNav(view);
  renderView();
  $('content').scrollTop = 0;
}

function trackRowHtml(t, idx, opts) {
  opts = opts || {};
  const cur = currentTrack();
  const playing = !!(cur && cur.id === t.id);
  const fav = S.favs.has(t.id);
  const fl = fmtLabel(t);
  const selected = S.sel.has(t.id);
  return '<tr class="trk' + (playing ? ' playing' : '') + (selected ? ' is-sel' : '') + '" data-id="' + esc(t.id) + '" data-idx="' + idx + '">'
    + '<td><div class="row-lead"><button type="button" class="row-check" data-check="' + esc(t.id) + '" aria-label="选择" aria-pressed="' + selected + '" title="选择">' + ICON('check') + '</button>'
    + '<button type="button" class="row-play" data-play aria-label="播放 ' + esc(t.title) + '">'
    + '<span class="n num">' + String(idx + 1).padStart(2, '0') + '</span>'
    + '<span class="bars" aria-hidden="true"><i></i><i></i><i></i></span>'
    + '<span class="ico" aria-hidden="true">' + ICON('play') + '</span></button></div></td>'
    + '<td><div class="col-main">' + (opts.plain ? '' : coverHtml(t, '', 96))
    + '<div class="col-text"><div class="trk-t">' + esc(t.title) + '</div><div class="trk-a">' + esc(t.artist || '未知艺术家') + '</div></div></div></td>'
    + '<td class="col-album">' + esc(t.album || '—') + '</td>'
    + '<td><span class="col-fmt' + (isLossless(t) ? ' lossless' : '') + '">' + esc(fl.f) + (fl.extra ? ' <span class="fmt-x">' + esc(fl.extra) + '</span>' : '') + '</span></td>'
    + '<td class="col-dur num">' + fmtTime((t.durationMs || 0) / 1000) + '</td>'
    + '<td><div class="row-acts">'
    + (opts.inPlaylist
      ? '<button type="button" class="icon-btn row-plrm" data-pl-remove="' + esc(t.id) + '" title="移出歌单" aria-label="移出歌单">' + ICON('close') + '</button>'
      : '<button type="button" class="icon-btn row-pladd" data-pl-add="' + esc(t.id) + '" data-title="' + esc(t.title) + '" title="添加到歌单" aria-label="添加到歌单">' + ICON('plus') + '</button>')
    + '<button type="button" class="icon-btn row-fav' + (fav ? ' liked' : '') + '" data-fav="' + esc(t.id) + '" aria-pressed="' + fav + '" title="' + (fav ? '取消收藏' : '收藏') + '">' + ICON(fav ? 'heart-fill' : 'heart') + '</button></div></td></tr>';
}
function tblHeadHtml() { return '<thead><tr><th class="c"><button type="button" class="row-check row-check--all" data-selall aria-label="全选当前列表" title="全选当前列表">' + ICON('check') + '</button></th><th>标题</th><th>专辑</th><th>格式</th><th>时长</th><th><span class="sr-only">操作</span></th></tr></thead>'; }
// ---------------------------------------------------------------- 多选
function selTracks() { return trackList().filter((t) => S.sel.has(t.id)); }
function updateSelUi() {
  const n = S.sel.size;
  const bar = $('selBar'), cnt = $('selCount');
  if (bar) bar.classList.toggle('hidden', n === 0);
  if (cnt) cnt.textContent = '已选 ' + n + ' 首';
  document.querySelectorAll('tr.trk').forEach((tr) => {
    const on = S.sel.has(tr.dataset.id);
    tr.classList.toggle('is-sel', on);
    const cb = tr.querySelector('[data-check]'); if (cb) cb.setAttribute('aria-pressed', String(on));
  });
}
function toggleSel(id) { if (!id) return; if (S.sel.has(id)) S.sel.delete(id); else S.sel.add(id); updateSelUi(); }
function clearSel() { if (!S.sel.size) return; S.sel.clear(); updateSelUi(); }
function tblHtml(tracks, opts) { return '<table class="tbl">' + tblHeadHtml() + '<tbody>' + tracks.map((t, i) => trackRowHtml(t, i, opts)).join('') + '</tbody></table>'; }
function playAllBtnHtml() { return '<div class="sec-actions"><button type="button" class="btn-primary" data-playall>' + ICON('play') + '<span>播放全部</span></button></div>'; }
function albumCard(a) {
  return '<button type="button" class="al" data-album="' + esc(a.id) + '"><span class="al-wrap">' + coverHtml(a, '', 320, a.name || a.id) + '<span class="al-play" aria-hidden="true">' + ICON('play') + '</span></span>'
    + '<span class="al-t">' + esc(a.name) + '</span><span class="al-a">' + esc(a.artist || '未知艺术家') + (a.trackCount ? ' · ' + a.trackCount + ' 首' : '') + '</span></button>';
}
function artistCard(a) {
  const av = a.avatarUri ? { coverUri: a.avatarUri, name: a.name } : null;
  return '<button type="button" class="ar" data-artist="' + esc(a.id) + '" data-name="' + esc(a.name) + '">' + coverHtml(av, '', 240, a.name || a.id)
    + '<span class="ar-t">' + esc(a.name) + '</span><span class="ar-a">' + (a.trackCount || 0) + ' 首' + (a.albumCount ? ' · ' + a.albumCount + ' 张专辑' : '') + '</span></button>';
}
function playlistCard(p) {
  return '<button type="button" class="al" data-playlist="' + esc(p.id) + '"><span class="al-wrap">'
    + (p.coverUri ? coverHtml({ coverUri: p.coverUri }, '', 320) : coverHtml({}, '', 320, p.name || '歌单')) + '<span class="al-play" aria-hidden="true">' + ICON('play') + '</span></span>'
    + '<span class="al-t">' + esc(p.name || '未命名歌单') + '</span><span class="al-a">' + (p.trackCount || 0) + ' 首' + (p.description ? ' · ' + esc(p.description) : '') + '</span></button>';
}

function renderHome() {
  const tracks = S.tracks, albums = S.albums, recent = S.history;
  if (!tracks.length && !albums.length) { $('content').innerHTML = '<section class="view">' + emptyHtml('inbox', '曲库还是空的', '先在服务端扫描音乐目录，把音乐收进来。') + '</section>'; return; }
  const recAll = (S.recommend && S.recommend.length) ? S.recommend : tracks;
  const recList = recAll.slice(0, 8);

  // 第一行：为你推荐（长） + 漫游播放（短） + 全部歌曲（短）
  const rowA = [];
  if (recList.length) {
    const lines = recList.slice(0, 3).map((t, i) => '<li><span class="bt-a-idx num">' + (i + 1) + '</span><span class="bt-a-name">' + esc(t.title || '未知曲目') + '</span><span class="bt-a-by">' + esc(t.artist || '未知艺术家') + '</span></li>').join('');
    const fan = recList.slice(0, 4).map((t) => '<span class="fan-card">' + coverHtml(t, '', 240) + '</span>').join('');
    rowA.push('<button type="button" class="bt bt-a" data-rec-play="1"><span class="bt-art" aria-hidden="true"></span>'
      + '<span class="bt-a-copy"><span class="bt-k">为你推荐<span class="bt-k-n num">' + fmtNum(recAll.length) + ' 首</span></span>'
      + '<ul class="bt-a-list">' + lines + '</ul>'
      + '<span class="bt-btn">立即播放</span></span>'
      + '<span class="bt-a-fan bt-fan" aria-hidden="true">' + fan + '</span>'
      + '<span class="bt-play" aria-hidden="true">' + ICON('play') + '</span></button>');
  } else if (albums.length) {
    const fan = albums.slice(0, 4).map((a) => '<span class="fan-card">' + coverHtml(a, '', 240, a.name || a.id) + '</span>').join('');
    rowA.push('<button type="button" class="bt bt-a" data-goto="albums"><span class="bt-art" aria-hidden="true"></span>'
      + '<span class="bt-a-copy"><span class="bt-k">最近入库专辑</span>'
      + '<span class="bt-a-head">' + esc(albums[0].name || '专辑全览') + '</span>'
      + '<span class="bt-a-sub">' + esc(albums[0].artist || '未知艺术家') + ' · ' + (albums[0].trackCount || 0) + ' 首</span>'
      + '<span class="bt-btn">查看专辑</span></span>'
      + '<span class="bt-a-fan bt-fan" aria-hidden="true">' + fan + '</span>'
      + '<span class="bt-play" aria-hidden="true">' + ICON('chevron') + '</span></button>');
  }
  // 漫游播放（短）：右侧点缀三张随机曲目封面
  const roamCovers = [];
  if (tracks.length) {
    const step = Math.max(1, Math.floor(tracks.length / 3));
    for (let k = 0; k < 3 && k * step < tracks.length; k++) {
      const t = tracks[(k * step + (S.navSeq || 0)) % tracks.length];
      if (t) roamCovers.push(coverHtml(t, '', 240));
    }
  }
  rowA.push('<button type="button" class="bt bt-c" data-roam="1"><span class="bt-art" aria-hidden="true"></span><span class="bt-badge" aria-hidden="true">' + ICON('shuffle') + '</span>'
    + (roamCovers.length ? '<span class="stack bt-c-stack" aria-hidden="true">' + roamCovers.map((c) => '<span class="mini">' + c + '</span>').join('') + '</span>' : '')
    + '<span class="bt-t">漫游播放</span><span class="bt-s">随机播放整库 · ' + fmtNum(tracks.length) + ' 首</span><span class="bt-play" aria-hidden="true">' + ICON('play') + '</span></button>');
  // 全部歌曲（短）
  const totalDur = tracks.reduce((n, t) => n + (t.durationMs || 0), 0);
  rowA.push('<button type="button" class="bt bt-f" data-goto="tracks"><span class="bt-art" aria-hidden="true"></span>'
    + '<span class="bt-num bt-num--sm num" aria-hidden="true">' + fmtNum(tracks.length) + '<small>首</small></span><span class="bt-t">全部歌曲</span>'
    + '<span class="bt-s">' + (totalDur ? '总时长 ' + esc(fmtLong(totalDur)) : '按标题排序') + '</span><span class="bt-play" aria-hidden="true">' + ICON('chevron') + '</span></button>');

  // 第二行：继续聆听（短） + 我的歌单（长） + 艺术家（长）
  const rowB = [];
  const cont = recent[0] || tracks[0] || null;
  if (cont) {
    const isHist = !!recent[0];
    rowB.push('<button type="button" class="bt bt-d" ' + (isHist ? 'data-continue="1"' : 'data-goto="tracks"') + '><span class="bt-art" aria-hidden="true"></span>'
      + '<span class="bt-d-cover" aria-hidden="true">' + coverHtml(cont, '', 200) + '</span>'
      + '<span class="bt-d-copy"><span class="bt-k">' + (isHist ? '继续聆听' : '整库播放') + '</span>'
      + '<span class="bt-d-t">' + esc(cont.title || '未知曲目') + '</span>'
      + '<span class="bt-d-s">' + esc(cont.artist || '未知艺术家') + '</span></span>'
      + '<span class="bt-play" aria-hidden="true">' + ICON('play') + '</span></button>');
  }
  const pls = S.playlists.slice(0, 4);
  const plFan = pls.map((p) => '<span class="fan-card">' + (p.coverUri ? coverHtml({ coverUri: p.coverUri }, '', 200) : coverHtml({}, '', 200, p.name || '歌单')) + '</span>').join('');
  rowB.push('<button type="button" class="bt bt-g" data-goto="playlists"><span class="bt-art" aria-hidden="true"></span>'
    + '<span class="bt-long-copy"><span class="bt-k">我的歌单</span>'
    + '<span class="bt-t">' + (S.playlists.length ? '共 ' + fmtNum(S.playlists.length) + ' 个歌单' : '还没有歌单') + '</span>'
    + '<span class="bt-s">' + (S.playlists.length ? esc(S.playlists.slice(0, 3).map((p) => p.name || '未命名歌单').join(' · ')) : '新建歌单，把喜欢的歌收进来') + '</span></span>'
    + (plFan ? '<span class="bt-fan bt-fan--sm" aria-hidden="true">' + plFan + '</span>' : '<span class="bt-empty-deco" aria-hidden="true">' + ICON('plus') + '</span>')
    + '<span class="bt-play" aria-hidden="true">' + ICON('chevron') + '</span></button>');
  const ars = S.artists.slice(0, 4);
  const arFan = ars.map((a) => '<span class="fan-card fan-card--round">' + (a.avatarUri ? coverHtml({ coverUri: a.avatarUri, name: a.name }, '', 200) : coverHtml({}, '', 200, a.name || a.id)) + '</span>').join('');
  rowB.push('<button type="button" class="bt bt-h" data-goto="artists"><span class="bt-art" aria-hidden="true"></span>'
    + '<span class="bt-long-copy"><span class="bt-k">艺术家</span>'
    + '<span class="bt-t">' + (S.artists.length ? fmtNum(S.artists.length) + ' 位艺术家' : '还没有艺术家') + '</span>'
    + '<span class="bt-s">' + (S.artists.length ? esc(S.artists.slice(0, 3).map((a) => a.name || '未知艺术家').join(' · ')) : '曲库有音乐后会自动汇总') + '</span></span>'
    + (arFan ? '<span class="bt-fan bt-fan--sm" aria-hidden="true">' + arFan + '</span>' : '<span class="bt-empty-deco" aria-hidden="true">' + ICON('user') + '</span>')
    + '<span class="bt-play" aria-hidden="true">' + ICON('chevron') + '</span></button>');

  const list = tracks.slice(0, 10);
  S.viewTracks = list;
  const title = '全部歌曲';
  const sub = '共 ' + fmtNum(tracks.length) + ' 首';
  $('content').innerHTML = '<section class="view" id="view-home">'
    + '<div class="bento"><div class="bento-row bento-row--a">' + rowA.join('') + '</div><div class="bento-row bento-row--b">' + rowB.join('') + '</div></div>'
    + '<div class="sec-h"><h2 id="homeListTitle">' + esc(title) + '</h2><span class="s" id="homeListSub">' + esc(sub) + '</span>'
    + '<button type="button" class="more" data-goto="tracks"><span>全部</span>' + ICON('chevron') + '</button></div>'
    + '<table class="tbl">' + tblHeadHtml() + '<tbody id="homeTracks">'
    + (list.length ? list.map((t, i) => trackRowHtml(t, i)).join('') : '<tr><td colspan="6"><p class="home-empty">这个筛选下还没有歌曲。</p></td></tr>')
    + '</tbody></table></section>';
}

function moreBtnHtml(shown, total, unit) {
  if (total <= shown) return '';
  return '<div class="more-wrap"><button type="button" class="btn-ghost" data-more><span>显示更多（还有 ' + fmtNum(total - shown) + ' ' + unit + '）</span></button></div>';
}

function renderList(view, title, list, emptyIcon, emptyTitle, emptyHint) {
  S.viewTracks = list;
  const totalDur = list.reduce((n, t) => n + (t.durationMs || 0), 0);
  const sub = '共 ' + fmtNum(list.length) + ' 首' + (totalDur ? ' · ' + fmtLong(totalDur) : '');
  const shown = list.slice(0, S.listLimit);
  $('content').innerHTML = '<section class="view" id="view-' + view + '">'
    + '<div class="sec-h"><h2>' + esc(title) + '</h2><span class="s">' + esc(sub) + '</span>' + (list.length ? playAllBtnHtml() : '') + '</div>'
    + (list.length ? tblHtml(shown) + moreBtnHtml(shown.length, list.length, '首') : emptyHtml(emptyIcon, emptyTitle, emptyHint)) + '</section>';
}

function renderAlbums() {
  if (!S.albums.length) { $('content').innerHTML = '<section class="view">' + emptyHtml('disc', '还没有专辑', '曲库有音乐后，专辑会按标签自动归并。') + '</section>'; return; }
  const shown = S.albums.slice(0, S.gridLimit);
  $('content').innerHTML = '<section class="view" id="view-albums"><div class="sec-h"><h2>全部专辑</h2><span class="s">' + fmtNum(S.albums.length) + ' 张 · 按名称排序</span></div>'
    + '<div class="album-grid">' + shown.map(albumCard).join('') + '</div>' + moreBtnHtml(shown.length, S.albums.length, '张') + '</section>';
}

function renderArtists() {
  if (!S.artists.length) { $('content').innerHTML = '<section class="view">' + emptyHtml('user', '还没有艺术家', '曲库有音乐后，这里会按艺术家汇总。') + '</section>'; return; }
  const shown = S.artists.slice(0, S.gridLimit);
  $('content').innerHTML = '<section class="view" id="view-artists"><div class="sec-h"><h2>全部艺术家</h2><span class="s">' + fmtNum(S.artists.length) + ' 位 · 按曲目数量排序</span></div>'
    + '<div class="artist-grid">' + shown.map(artistCard).join('') + '</div>' + moreBtnHtml(shown.length, S.artists.length, '位') + '</section>';
}

function renderPlaylists() {
  const shown = S.playlists.slice(0, S.gridLimit);
  $('content').innerHTML = '<section class="view" id="view-playlists"><div class="sec-h"><h2>我的歌单</h2><span class="s">共 ' + fmtNum(S.playlists.length) + ' 个</span>'
    + '<div class="sec-actions"><button type="button" class="btn-primary" data-pl-new>' + ICON('plus') + '<span>新建歌单</span></button></div></div>'
    + (S.playlists.length ? '<div class="album-grid">' + shown.map(playlistCard).join('') + '</div>' + moreBtnHtml(shown.length, S.playlists.length, '个') : emptyHtml('note', '还没有歌单', '点右上角「新建歌单」，再把喜欢的歌加进来。')) + '</section>';
}

function renderDetail() {
  const d = S.detail;
  if (!d) { setView('home'); return; }
  if (d.type === 'album') {
    const a = d.album, tracks = d.tracks || [];
    S.viewTracks = tracks;
    const totalMs = tracks.reduce((n, t) => n + (t.durationMs || 0), 0);
    const meta = [a.year ? a.year + ' 年' : '', tracks.length + ' 首', totalMs > 0 ? fmtLong(totalMs) : ''].filter(Boolean).map((s) => '<span>' + esc(s) + '</span>').join('');
    $('content').innerHTML = '<section class="view" id="view-album">'
      + '<button type="button" class="backpill" data-back="albums">' + ICON('back') + '<span>专辑</span></button>'
      + '<div class="detail">' + coverHtml(a, 'detail__cover', 640, a.name || a.id)
      + '<div class="detail__info"><p class="detail__eyebrow">专辑</p><h1 class="detail__title">' + esc(a.name) + '</h1>'
      + '<p class="detail__sub">' + esc(a.artist || '未知艺术家') + '</p><p class="detail__meta">' + meta + '</p>'
      + '<div class="detail__actions"><button type="button" class="btn-primary" data-playall>' + ICON('play') + '<span>播放全部</span></button></div></div></div>'
      + '<div class="tbl-wrap"><div class="sec-h"><h2>曲目</h2><span class="s">共 ' + tracks.length + ' 首</span></div>'
      + (tracks.length ? tblHtml(tracks.slice(0, S.listLimit), { plain: true }) + moreBtnHtml(Math.min(tracks.length, S.listLimit), tracks.length, '首') : emptyHtml('disc', '这张专辑还没有曲目', '')) + '</div></section>';
  } else if (d.type === 'artist') {
    const tracks = d.tracks || [];
    S.viewTracks = tracks;
    const albums = {}; tracks.forEach((t) => { if (t.album) albums[t.album] = 1; });
    const totalMs = tracks.reduce((n, t) => n + (t.durationMs || 0), 0);
    const meta = [tracks.length + ' 首歌曲', Object.keys(albums).length ? Object.keys(albums).length + ' 张专辑' : '', totalMs > 0 ? fmtLong(totalMs) : ''].filter(Boolean).map((s) => '<span>' + esc(s) + '</span>').join('');
    $('content').innerHTML = '<section class="view" id="view-artist">'
      + '<button type="button" class="backpill" data-back="artists">' + ICON('back') + '<span>艺术家</span></button>'
      + '<div class="detail">' + coverHtml(d.avatarUri ? { coverUri: d.avatarUri, name: d.name } : null, 'detail__cover detail__cover--round', 480, d.name || d.id)
      + '<div class="detail__info"><p class="detail__eyebrow">艺术家</p><h1 class="detail__title">' + esc(d.name || '未知艺术家') + '</h1>'
      + '<p class="detail__meta">' + meta + '</p>'
      + '<div class="detail__actions"><button type="button" class="btn-primary" data-playall>' + ICON('play') + '<span>播放全部</span></button></div></div></div>'
      + '<div class="tbl-wrap"><div class="sec-h"><h2>曲目</h2><span class="s">共 ' + tracks.length + ' 首</span></div>'
      + (tracks.length ? tblHtml(tracks.slice(0, S.listLimit)) + moreBtnHtml(Math.min(tracks.length, S.listLimit), tracks.length, '首') : emptyHtml('user', '这位艺术家还没有曲目', '')) + '</div></section>';
  } else if (d.type === 'playlist') {
    const p = d.data, tracks = p.tracks || [];
    S.viewTracks = tracks;
    const totalMs = tracks.reduce((n, t) => n + (t.durationMs || 0), 0);
    const meta = [tracks.length + ' 首', totalMs > 0 ? fmtLong(totalMs) : ''].filter(Boolean).map((x) => '<span>' + esc(x) + '</span>').join('');
    $('content').innerHTML = '<section class="view" id="view-playlist">'
      + '<button type="button" class="backpill" data-back="playlists">' + ICON('back') + '<span>歌单</span></button>'
      + '<div class="detail">' + (p.coverUri ? coverHtml({ coverUri: p.coverUri }, 'detail__cover', 640) : coverHtml({}, 'detail__cover', 640, p.name || '歌单'))
      + '<div class="detail__info"><p class="detail__eyebrow">歌单</p><h1 class="detail__title">' + esc(p.name || '未命名歌单') + '</h1>'
      + '<p class="detail__sub">' + esc(p.description || '还没有简介') + '</p><p class="detail__meta">' + meta + '</p>'
      + '<div class="detail__actions"><button type="button" class="btn-primary" data-playall>' + ICON('play') + '<span>播放全部</span></button>'
      + '<button type="button" class="btn-ghost" data-pl-del>' + ICON('trash') + '<span>删除歌单</span></button></div></div></div>'
      + '<div class="tbl-wrap"><div class="sec-h"><h2>曲目</h2><span class="s">共 ' + tracks.length + ' 首 · 点右侧 × 可移出歌单</span></div>'
      + (tracks.length ? tblHtml(tracks.slice(0, S.listLimit), { plain: true, inPlaylist: true }) + moreBtnHtml(Math.min(tracks.length, S.listLimit), tracks.length, '首') : emptyHtml('note', '歌单还是空的', '在歌曲列表右侧点「＋」把歌曲加进来。')) + '</div></section>';
  }
}

function renderSearch() {
  const r = S.search.result;
  if (!r) { $('content').innerHTML = '<p class="loading" role="status">正在搜索…</p>'; return; }
  const q = S.search.q;
  const tracks = r.tracks || [], albums = r.albums || [], artists = r.artists || [];
  S.viewTracks = tracks;
  let html = '';
  if (!tracks.length && !albums.length && !artists.length) html = emptyHtml('search', '没有找到「' + q + '」', '换一个歌名、艺术家或专辑关键词试试。');
  else {
    if (tracks.length) { const tShown = tracks.slice(0, S.listLimit); html += '<section class="search-sec" aria-label="歌曲"><div class="sec-h"><h2>歌曲</h2><span class="s">' + tracks.length + ' 首</span>' + playAllBtnHtml() + '</div>' + tblHtml(tShown) + moreBtnHtml(tShown.length, tracks.length, '首') + '</section>'; }
    if (albums.length) { const aShown = albums.slice(0, S.gridLimit); html += '<section class="search-sec" aria-label="专辑"><div class="sec-h"><h2>专辑</h2><span class="s">' + albums.length + ' 张</span></div><div class="album-grid">' + aShown.map(albumCard).join('') + '</div>' + moreBtnHtml(aShown.length, albums.length, '张') + '</section>'; }
    if (artists.length) { const rShown = artists.slice(0, S.gridLimit); html += '<section class="search-sec" aria-label="艺术家"><div class="sec-h"><h2>艺术家</h2><span class="s">' + artists.length + ' 位</span></div><div class="artist-grid">' + rShown.map(artistCard).join('') + '</div>' + moreBtnHtml(rShown.length, artists.length, '位') + '</section>'; }
  }
  $('content').innerHTML = '<section class="view" id="view-search">'
    + '<div class="sec-h"><h2>搜索「' + esc(q) + '」</h2><span class="s">' + tracks.length + ' 首歌曲 · ' + albums.length + ' 张专辑 · ' + artists.length + ' 位艺术家</span></div>' + html + '</section>';
}

function renderSettings() {
  const u = S.user || {};
  const kv = (k, v) => '<div class="set-row"><span class="set-k">' + esc(k) + '</span><span class="set-v">' + esc(v) + '</span></div>';
  const role = u.isAdmin ? '管理员' : '普通用户';
  const upd = S.update;
  $('content').innerHTML = '<section class="view" id="view-settings">'
    + '<div class="set-head"><h1>设置</h1><p>账号、应用更新与关于</p></div><div class="set">'
    + '<section class="set-card"><div class="set-h"><h2>账号</h2><span class="s">当前登录状态与账号安全</span></div><div class="set-list">'
    + kv('服务端', S.base || '未连接') + kv('服务端版本', S.serverVersion || '—')
    + kv('当前账号', userDisplayName(u) + '（@' + (u.username || '—') + ' · ' + role + '）')
    + kv('收藏', fmtNum(S.favs.size) + ' 首')
    + '<div class="set-actions"><button type="button" class="btn-ghost" id="setPwChange">' + ICON('shield') + '<span>修改密码</span></button>'
    + '<button type="button" class="btn-ghost" id="setLogout">' + ICON('logout') + '<span>断开连接</span></button></div>'
    + '</div></section>'
    + '<section class="set-card"><div class="set-h"><h2>应用更新</h2><span class="s">从服务端或 GitHub Release 获取最新版本并自动安装</span></div><div class="set-list">'
    + kv('当前版本', S.version || '—')
    + (upd.msg ? kv('状态', upd.msg) : '')
    + (upd.phase === 'downloading' ? '<div class="set-row set-row--col"><div class="set-prog"><div class="set-prog__bar" id="setUpdateProgBar" style="width:' + (upd.total ? Math.min(100, Math.round(upd.progress / upd.total * 100)) : 0) + '%"></div></div><span class="set-prog__t" id="setUpdateProg">' + (upd.total ? Math.round(upd.progress / upd.total * 100) + '% · ' + fmtSize(upd.progress) + ' / ' + fmtSize(upd.total) : '正在连接下载服务器…') + '</span></div>' : '')
    + '<div class="set-actions"><button type="button" class="btn-ghost" id="setUpdateCheck"' + (upd.busy || upd.phase === 'downloading' || upd.phase === 'installing' ? ' disabled' : '') + '>' + ICON('update') + '<span>' + (upd.busy ? '正在检查…' : '检查更新') + '</span></button>'
    + (upd.url && upd.phase !== 'installing' ? '<button type="button" class="btn-primary" id="setUpdateInstall"' + (upd.phase === 'downloading' ? ' disabled' : '') + '>' + ICON('download') + '<span>' + (upd.phase === 'downloading' ? '正在下载更新…' : (upd.phase === 'downloaded' ? '正在安装…' : '下载并安装 v' + esc(upd.version || ''))) + '</span></button>' : '')
    + (upd.url ? '<button type="button" class="btn-ghost" id="setUpdateOpen">' + ICON('link') + '<span>打开下载页</span></button>' : '') + '</div>'
    + '</div></section>'
    + '<section class="set-card"><div class="set-h"><h2>启动与桌面</h2><span class="s">开机自动启动与后台运行</span></div><div class="set-list">'
    + '<div class="set-row"><div class="k"><b>开机自动启动</b><span>登录 Windows 后自动在右下角托盘运行青柠音乐（可随时用托盘菜单退出）</span></div><div class="v"><button type="button" class="sw" id="setAutostart" role="switch" aria-checked="false" aria-label="开机自动启动" title="开机自动启动"></button></div></div>'
    + '<div class="set-row"><div class="k"><b>关闭按钮行为</b><span>点击右上角关闭或 Alt+F4 时隐藏到托盘继续播放；真正退出请用托盘菜单「退出青柠音乐」</span></div></div>'
    + '</div></section>'
    + '<section class="set-card"><div class="set-h"><h2>关于</h2></div><div class="set-list">'
    + kv('客户端', '青柠音乐 Windows ' + (S.version || ''))
    + kv('技术', 'Rust 核心 + Tauri 2（WebView2）')
    + kv('协议', 'CC BY-SA 4.0 · ziyang89（青柠音乐）')
    + '</div></section></div></section>';
  const pw = $('setPwChange'); if (pw) pw.onclick = qnChangePassword;
  const lo = $('setLogout'); if (lo) lo.onclick = doLogout;
  const uc = $('setUpdateCheck'); if (uc) uc.onclick = checkUpdate;
  const ui = $('setUpdateInstall'); if (ui) ui.onclick = installUpdate;
  const uo = $('setUpdateOpen'); if (uo) uo.onclick = () => { if (S.update.url) call('open_url', { url: S.update.url }).catch((e) => toast(errMsg(e))); };
  const asw = $('setAutostart');
  if (asw) {
    call('autostart_get').then((on) => { if (S.view === 'settings') asw.setAttribute('aria-checked', String(!!on)); }).catch(() => {});
    asw.onclick = async () => {
      const next = asw.getAttribute('aria-checked') !== 'true';
      try {
        await call('autostart_set', { enabled: next });
        asw.setAttribute('aria-checked', String(next));
        toast(next ? '已开启开机自动启动' : '已关闭开机自动启动');
      } catch (e) { toast('设置开机自启失败：' + errMsg(e)); }
    };
  }
}

function renderView() {
  switch (S.view) {
    case 'home': renderHome(); break;
    case 'tracks': renderList('tracks', '全部歌曲', S.tracks, 'note', '曲库还是空的', '先在服务端扫描音乐目录。'); break;
    case 'favorites': renderList('favorites', '我的收藏', S.favorites, 'heart', '还没有收藏', '在歌曲列表右侧点爱心，收藏会出现在这里。'); break;
    case 'history': renderList('history', '最近播放', S.history, 'clock', '还没有播放记录', '播放过的歌曲会记在这里。'); break;
    case 'albums': renderAlbums(); break;
    case 'artists': renderArtists(); break;
    case 'playlists': renderPlaylists(); break;
    case 'search': renderSearch(); break;
    case 'album': case 'artist': case 'playlist': renderDetail(); break;
    case 'settings': renderSettings(); break;
    default: renderHome();
  }
}

// ---------------------------------------------------------------- 搜索
function onSearchInput() {
  clearTimeout(S.search.timer);
  const q = $('searchInput').value.trim();
  if (!q) { if (S.view === 'search') setView('home'); return; }
  S.search.timer = setTimeout(() => doSearch(q), 100);
}
// 整库已加载到前端，搜索直接在本地过滤（服务端 /api/v1/search 大库要 2s 以上）
function localSearch(q) {
  const kw = q.toLowerCase();
  const hit = (v) => String(v || '').toLowerCase().indexOf(kw) >= 0;
  const tracks = S.tracks.filter((t) => hit(t.title) || hit(t.artist) || hit(t.album)).slice(0, 200);
  const albums = S.albums.filter((a) => hit(a.name) || hit(a.artist)).slice(0, 60);
  const artists = S.artists.filter((a) => hit(a.name)).slice(0, 60);
  return { tracks, albums, artists };
}
function doSearch(q) {
  S.search.seq++;
  S.search.q = q;
  if (S.view !== 'search') { S.view = 'search'; S.detail = null; S.navSeq++; setActiveNav(''); }
  S.search.result = localSearch(q);
  renderSearch();
  $('content').scrollTop = 0;
}

// ---------------------------------------------------------------- 收藏 / 歌单
async function toggleFav(id) {
  try {
    const on = await call('favorite_toggle', { trackId: id });
    if (on) S.favs.add(id); else S.favs.delete(id);
    const t = S.tracks.find((x) => x.id === id) || S.favorites.find((x) => x.id === id);
    if (t) t.isFavorite = on;
    if (on) { if (t && !S.favorites.some((x) => x.id === id)) S.favorites.unshift(t); }
    else S.favorites = S.favorites.filter((x) => x.id !== id);
    renderStats();
    refreshFavButtons();
    if (S.view === 'favorites' || S.view === 'home') { const top = $('content').scrollTop; renderView(); $('content').scrollTop = top; }
    toast(on ? '已收藏' : '已取消收藏');
  } catch (e) { toast(errMsg(e)); }
}
function refreshFavButtons() {
  document.querySelectorAll('[data-fav]').forEach((btn) => {
    const on = S.favs.has(btn.dataset.fav);
    btn.classList.toggle('liked', on);
    btn.setAttribute('aria-pressed', String(on));
    btn.title = on ? '取消收藏' : '收藏';
    btn.innerHTML = ICON(on ? 'heart-fill' : 'heart');
  });
  const cur = currentTrack();
  const on = !!(cur && S.favs.has(cur.id));
  paintFav($('npcFav'), on && !!cur);
  paintFav($('plFavBtn'), on && !!cur);
}
function paintFav(btn, on) {
  if (!btn) return;
  btn.setAttribute('aria-pressed', String(!!on));
  btn.innerHTML = ICON(on ? 'heart-fill' : 'heart');
}

async function createPlaylistFlow() {
  const name = await qnPrompt({ eyebrow: '歌单', icon: 'note', title: '新建歌单', lead: '给歌单起个名字，之后可以随时把喜欢的歌加进来。', placeholder: '歌单名称（最多 60 个字符）', minLen: 1, maxLen: 60, confirmText: '创建歌单' });
  if (name === null) return;
  try {
    const d = await call('playlist_create', { name, desc: '' });
    S.playlists = await call('playlists_list');
    toast('已创建歌单「' + d.name + '」');
    renderStats();
    openPlaylist(d.id);
  } catch (e) { toast(errMsg(e)); }
}

async function openPlaylistPicker(trackId, title) {
  const ids = Array.isArray(trackId) ? trackId.slice() : [trackId];
  if (!ids.length) return;
  const multi = ids.length > 1;
  let list = [];
  try { list = await call('playlists_list'); } catch (e) { toast(errMsg(e)); return; }
  const scrim = document.createElement('div');
  scrim.className = 'dlg-scrim';
  scrim.innerHTML = '<div class="dlg" role="dialog" aria-modal="true" tabindex="-1">'
    + '<div class="dlg__top"><span class="dlg__ico" aria-hidden="true">' + ICON('note') + '</span><div class="dlg__head"><span class="dlg__eyebrow">添加到歌单</span><h2 class="dlg__title">' + esc(multi ? ('已选 ' + ids.length + ' 首') : (title || '选择歌单')) + '</h2></div></div>'
    + '<div class="dlg__body scroll"><div class="pl-pick">'
    + (list.length ? list.map((p) => '<button type="button" class="pl-pick__item" data-pick="' + esc(p.id) + '"><span class="pl-pick__name">' + esc(p.name) + '</span><span class="pl-pick__sub">' + (p.trackCount || 0) + ' 首</span></button>').join('')
      : '<p class="dlg-lead">还没有歌单，点下面「新建歌单」创建一个。</p>')
    + '</div></div><div class="dlg__foot"><button type="button" class="btn-ghost" data-dlg="cancel">取消</button><button type="button" class="btn-primary" data-dlg="new">新建歌单</button></div></div>';
  document.body.appendChild(scrim);
  requestAnimationFrame(() => scrim.classList.add('is-open'));
  let closed = false;
  const onKey = (e) => { if (e.key === 'Escape') { e.preventDefault(); close(); } };
  const close = () => { if (closed) return; closed = true; scrim.classList.remove('is-open'); document.removeEventListener('keydown', onKey, true); setTimeout(() => scrim.remove(), 320); };
  document.addEventListener('keydown', onKey, true);
  scrim.addEventListener('click', async (e) => {
    if (e.target === scrim || e.target.closest('[data-dlg="cancel"]')) { close(); return; }
    if (e.target.closest('[data-dlg="new"]')) {
      close();
      const name = await qnPrompt({ eyebrow: '歌单', icon: 'note', title: '新建歌单并添加', lead: '新歌单创建后会自动把这首歌加进去。', placeholder: '歌单名称（最多 60 个字符）', minLen: 1, maxLen: 60, confirmText: '创建并添加' });
      if (name === null) return;
      try {
        const d = await call('playlist_create', { name, desc: '' });
        for (const id of ids) await call('playlist_add', { playlistId: d.id, trackId: id });
        S.playlists = await call('playlists_list');
        toast(multi ? ('已添加 ' + ids.length + ' 首到歌单「' + d.name + '」') : ('已添加到歌单「' + d.name + '」'));
        clearSel();
        if (S.view === 'playlists') renderView();
      } catch (err) { toast(errMsg(err)); }
      return;
    }
    const pick = e.target.closest('[data-pick]');
    if (pick) {
      const pname = (pick.querySelector('.pl-pick__name') || {}).textContent || '';
      try {
        for (const id of ids) await call('playlist_add', { playlistId: pick.dataset.pick, trackId: id });
        toast(multi ? ('已添加 ' + ids.length + ' 首到歌单「' + pname + '」') : ('已添加到歌单「' + pname + '」'));
        S.playlists = await call('playlists_list');
        clearSel();
        close();
      } catch (err) { toast(errMsg(err)); }
    }
  });
}

async function removeFromPlaylist(plId, trackId) {
  if (!plId) return;
  try {
    await call('playlist_remove_track', { playlistId: plId, trackId });
    toast('已移出歌单');
    openPlaylist(plId);
  } catch (e) { toast(errMsg(e)); }
}

async function deletePlaylistFlow(plId) {
  if (!plId) return;
  const ok = await qnDialog({ eyebrow: '歌单', icon: 'warn', tone: 'warn', title: '删除这个歌单？', lead: '歌单删除后无法恢复；曲库里的歌曲不受影响。', confirmText: '删除歌单' });
  if (!ok) return;
  try {
    await call('playlist_delete', { id: plId });
    S.playlists = await call('playlists_list');
    toast('已删除歌单');
    renderStats();
    setView('playlists');
  } catch (e) { toast(errMsg(e)); }
}

function qnChangePassword() {
  return new Promise((resolve) => {
    const scrim = document.createElement('div');
    scrim.className = 'dlg-scrim';
    scrim.innerHTML = '<div class="dlg" role="dialog" aria-modal="true" tabindex="-1">'
      + '<div class="dlg__top"><span class="dlg__ico" aria-hidden="true">' + ICON('shield') + '</span><div class="dlg__head"><span class="dlg__eyebrow">账号安全</span><h2 class="dlg__title">修改登录密码</h2></div></div>'
      + '<div class="dlg__body"><p class="dlg-lead">修改后，这台设备保持登录，其他设备的登录会立即失效。</p>'
      + '<div class="dlg-field"><div class="dlg-field__box"><input class="dlg-input" id="pwOld" type="password" autocomplete="current-password" placeholder="当前密码"></div></div>'
      + '<div class="dlg-field"><div class="dlg-field__box"><input class="dlg-input" id="pwNew" type="password" autocomplete="new-password" placeholder="新密码（6–64 位）"></div></div>'
      + '<p class="dlg-hint" id="pwHint" role="status">新密码至少 6 位，最多 64 位</p></div>'
      + '<div class="dlg__foot"><button type="button" class="btn-ghost" data-dlg="cancel">取消</button><button type="button" class="btn-primary" data-dlg="ok" disabled>保存新密码</button></div></div>';
    document.body.appendChild(scrim);
    requestAnimationFrame(() => scrim.classList.add('is-open'));
    const oldI = scrim.querySelector('#pwOld'), newI = scrim.querySelector('#pwNew'), hint = scrim.querySelector('#pwHint'), okBtn = scrim.querySelector('[data-dlg="ok"]');
    let done = false, busy = false;
    const close = (val) => { if (done) return; done = true; scrim.classList.remove('is-open'); document.removeEventListener('keydown', onKey, true); setTimeout(() => scrim.remove(), 320); resolve(val); };
    const validate = () => {
      const n = newI.value.length;
      const set = (t, bad, ok) => { hint.textContent = t; hint.classList.toggle('is-bad', bad); hint.classList.toggle('is-ok', ok); okBtn.disabled = !ok; };
      if (!oldI.value) return set('请输入当前密码', false, false);
      if (n > 0 && n < 6) return set('新密码至少 6 位，还差 ' + (6 - n) + ' 位', true, false);
      if (n > 64) return set('新密码最多 64 位', true, false);
      if (n >= 6 && oldI.value === newI.value) return set('新密码不能与当前密码相同', true, false);
      if (n >= 6) return set('长度符合要求', false, true);
      set('新密码至少 6 位，最多 64 位', false, false);
    };
    const submit = async () => {
      if (busy || okBtn.disabled) return;
      busy = true; okBtn.disabled = true;
      try {
        const revoked = await call('change_password', { oldPassword: oldI.value, newPassword: newI.value });
        toast('密码已修改' + (revoked ? '，其他 ' + revoked + ' 个设备已退出登录' : ''));
        close(true);
      } catch (e) { busy = false; hint.textContent = errMsg(e); hint.classList.add('is-bad'); okBtn.disabled = newI.value.length < 6; }
    };
    const onKey = (e) => { if (e.key === 'Escape') { e.preventDefault(); close(false); } };
    scrim.addEventListener('click', (e) => { if (e.target === scrim) close(false); });
    scrim.querySelector('[data-dlg="cancel"]').onclick = () => close(false);
    okBtn.onclick = submit;
    oldI.addEventListener('input', validate); newI.addEventListener('input', validate);
    [oldI, newI].forEach((el) => el.addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); submit(); } }));
    document.addEventListener('keydown', onKey, true);
    requestAnimationFrame(() => oldI.focus());
  });
}

// ---------------------------------------------------------------- 打开详情
async function openAlbum(id) {
  try {
    const d = await call('album_detail', { id });
    S.detail = { type: 'album', album: d.album, tracks: d.tracks || [] };
    S.view = 'album'; S.currentPlaylistId = ''; setActiveNav('albums');
    renderDetail(); $('content').scrollTop = 0;
  } catch (e) { toast(errMsg(e)); }
}
async function openArtist(id, name) {
  try {
    const tracks = await call('artist_tracks', { id });
    const a = S.artists.find((x) => x.id === id);
    S.detail = { type: 'artist', id, name: name || (a && a.name) || '未知艺术家', avatarUri: a && a.avatarUri, tracks: tracks || [] };
    S.view = 'artist'; S.currentPlaylistId = ''; setActiveNav('artists');
    renderDetail(); $('content').scrollTop = 0;
  } catch (e) { toast(errMsg(e)); }
}
async function openPlaylist(id) {
  try {
    const d = await call('playlist_detail', { id });
    S.detail = { type: 'playlist', data: d };
    S.view = 'playlist'; S.currentPlaylistId = id; setActiveNav('playlists');
    renderDetail(); $('content').scrollTop = 0;
  } catch (e) { toast(errMsg(e)); }
}

// ---------------------------------------------------------------- 播放控制（Rust 核心）
function currentTrack() {
  if (S.castOn) return S.queue[S.castIdx] || S.player.track || null;
  return S.queue[S.player.queueIdx] || S.player.track || null;
}
function trackList() { return S.viewTracks || []; }

function playListAt(list, index) {
  if (!list || !list.length) return;
  S.queue = list.slice();
  S.player.queueIdx = index;
  if (S.castOn) { S.castIdx = index; castPlayIndex(index); return; } // 流转模式：点歌/播放全部都推给音箱
  call('play_list', { tracks: list, start: index }).catch((e) => toast(errMsg(e)));
  resetTonearm();
  setProgress(0);
  pollState();
}
function shuffleAll(list) {
  if (!list || !list.length) return;
  if (S.castOn) {
    const arr = list.slice();
    for (let i = arr.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); const x = arr[i]; arr[i] = arr[j]; arr[j] = x; }
    S.queue = arr; S.player.queueIdx = 0; S.castIdx = 0;
    castPlayIndex(0);
    return;
  }
  S.queue = list.slice();
  call('play_shuffled', { tracks: list }).catch((e) => toast(errMsg(e)));
  resetTonearm();
  setProgress(0);
  pollState();
}
function playRow(idx) {
  const list = trackList();
  if (idx < 0 || idx >= list.length) return;
  const cur = currentTrack();
  if (cur && cur.id === list[idx].id) { togglePlay(); return; }
  playListAt(list, idx);
}
function togglePlay() {
  if (S.castOn) { castTogglePlay(); return; } // 流转模式：播放/暂停发给小爱音箱
  call('player_toggle').catch((e) => toast(errMsg(e)));
}
function nextTrack() {
  if (S.castOn) { castGoNext(); return; } // 流转模式：下一首推给音箱
  if (S.playMode === 'shuffle' && S.queue.length > 1) {
    let idx = Math.floor(Math.random() * S.queue.length);
    if (idx === S.player.queueIdx) idx = (idx + 1) % S.queue.length;
    call('player_jump', { idx }).catch(() => {});
  } else if (S.queue.length > 1) {
    // 列表循环：末首的下一首回到第一首
    const idx = (S.player.queueIdx + 1) % S.queue.length;
    call('player_jump', { idx }).catch(() => {});
  } else call('player_next').catch(() => {});
}
function prevTrack() {
  if (S.castOn) { // 流转模式：播放超过 3 秒 = 从头重放当前曲；否则上一首
    const cs = S.castSync;
    if (!cs || !cs.token || castPosMs() > 3000) castPlayIndex(S.castIdx);
    else castGoPrev();
    return;
  }
  call('player_prev').catch(() => {});
}
function setVolumePct(v) {
  v = Math.max(0, Math.min(100, Math.round(Number(v) || 0)));
  if (S.castOn) { castSetVolume(v); return; } // 流转模式：滑杆控制小爱音箱音量，本机音量偏好不变
  S.player.volume = v / 100;
  if (v > 0) S.lastVol = v / 100;
  call('player_volume', { volume: v / 100 }).catch(() => {});
  syncVolumeUi(v);
}
function syncVolumeUi(v) {
  const base = v != null ? Number(v) : (S.castOn && S.cast.speakerVol != null ? S.cast.speakerVol : S.player.volume * 100);
  const pct = Math.max(0, Math.min(100, Math.round(base)));
  [['volume', pct], ['npVol', pct]].forEach(([id, val]) => { const el = $(id); if (el) { el.value = String(val); el.style.setProperty('--pct', val + '%'); } });
  const nv = $('npVolVal'); if (nv) nv.textContent = String(pct);
  const muted = S.castOn ? castMutedNow() : pct === 0;
  [['btnVol', muted], ['plMute', muted]].forEach(([id, m]) => { const b = $(id); if (b) { b.innerHTML = ICON(m ? 'volume-x' : 'volume'); b.title = m ? '取消静音' : '静音'; b.setAttribute('aria-label', b.title); } });
}
function toggleMute() {
  if (S.castOn) { castToggleMute(); return; }
  if (S.player.volume > 0) { S.lastVol = S.player.volume; setVolumePct(0); }
  else setVolumePct(Math.round((S.lastVol || 0.8) * 100));
}
function cyclePlayMode() {
  // 列表循环 → 单曲循环 → 随机播放 → 列表循环
  const order = ['list', 'one', 'shuffle'];
  S.playMode = order[(order.indexOf(S.playMode) + 1) % order.length];
  const m = S.playMode === 'one' ? { icon: 'repeat-one', label: '单曲循环' }
    : S.playMode === 'shuffle' ? { icon: 'shuffle', label: '随机播放' }
    : { icon: 'repeat', label: '列表循环' };
  const b = $('plMode'); if (b) { b.innerHTML = ICON(m.icon); b.title = '播放模式：' + m.label; b.setAttribute('aria-label', b.title); b.classList.toggle('is-active', S.playMode !== 'list'); }
  const r = $('npcRepeat'); if (r) { r.innerHTML = ICON(m.icon); r.title = '播放模式：' + m.label + '（点击切换）'; r.setAttribute('aria-label', r.title); r.setAttribute('aria-pressed', String(S.playMode !== 'list')); }
  if (S.castOn) syncCastQueueMetaWin();
  toast('播放模式：' + m.label);
}

function resetTonearm() { const arm = $('plTonearm'); if (!arm) return; arm.classList.add('is-reset'); arm.style.transform = 'rotate(0deg)'; setTimeout(() => arm.classList.remove('is-reset'), 800); }

function setPlayIcon(playing) {
  const initial = !currentTrack();
  const icon = ICON(playing ? 'pause' : 'play');
  const label = playing ? '暂停' : '播放';
  ['npcPlay', 'plPlay', 'miniPlay'].forEach((id) => { const b = $(id); if (!b) return; b.innerHTML = icon; b.setAttribute('aria-label', label); b.title = label; b.disabled = initial; });
  ['npcPrev', 'npcNext', 'npcRepeat', 'plPrev', 'plNext', 'plMode', 'plQueue', 'npcFav', 'plFavBtn', 'plInfoBtn', 'miniPrev', 'miniNext'].forEach((id) => { const b = $(id); if (b) b.disabled = initial; });
  const npc = $('npc'); if (npc) npc.classList.toggle('is-playing', playing && !initial);
  $('playerView').classList.toggle('is-spinning', playing && !initial);
  // 任务栏缩略图工具栏的播放/暂停按钮图标跟随状态
  if (S.taskbarPlaying !== !!playing) {
    S.taskbarPlaying = !!playing;
    call('taskbar_set_playing', { playing: !!playing }).catch(() => {});
  }
  if (S.deskLyric.on) pushLyricsState();
}
function setProgress(ratio) {
  const pct = Math.max(0, Math.min(100, ratio * 100));
  const el = $('plProgress');
  if (el) { el.style.setProperty('--pct', pct.toFixed(1) + '%'); el.value = String(Math.round(pct * 10)); }
  const arm = $('plTonearm');
  if (arm && !arm.classList.contains('is-reset')) arm.style.transform = 'rotate(' + (Math.max(0, Math.min(1, ratio)) * 19).toFixed(2) + 'deg)';
}

function resetPlayerUi() {
  $('npcTitle').textContent = '未在播放';
  $('npcArtist').textContent = '从列表里选一首歌开始';
  $('npcCur').textContent = '00:00'; $('npcDur').textContent = '00:00';
  $('plFmt').innerHTML = '';
  $('plTitle').textContent = '未在播放';
  $('plSub').innerHTML = '<span>从列表里选一首歌开始</span>';
  const npArt = $('npArt');
  npArt.classList.add('is-idle'); npArt.classList.remove('cv--gen'); npArt.style.background = ''; npArt.removeAttribute('data-cover-uri'); npArt.innerHTML = ICON('note');
  $('playerView').style.removeProperty('--pl-cover');
  setPlayIcon(false); setProgress(0);
  $('plCur').textContent = '0:00'; $('plDur').textContent = '0:00';
  updateQualityBadge(null);
  applyLyrics([], null);
  closeSheet();
  renderMiniBar();
  syncTaskbarThumb();
  syncMediaMeta(true);
}

// ---------------------------------------------------------------- 状态轮询
async function pollState() {
  if (!S.loggedIn || S.pollBusy) return;
  S.pollBusy = true;
  try { const st = await call('player_state'); applyState(st); } catch (e) { /* ignore */ } finally { S.pollBusy = false; }
}

function applyState(st) {
  if (!st) return;
  const p = S.player;
  const favList = st.favIds || [];
  const favSig = favList.length + ':' + favList.slice(0, 40).join(',');
  if (favSig !== S.favSig) { S.favSig = favSig; S.favs = new Set(favList); refreshFavButtons(); }
  // 流转模式：本机不播放，曲目/进度/播放状态由小爱音箱 live 轮询驱动，这里不再套用本机状态
  if (S.castOn) return;
  // 刚取消流转、本机正在接回当前曲：忽略接回前的旧状态，等新曲装载
  if (S.resumePendingId) {
    if (!st.track || st.track.id !== S.resumePendingId) return;
    S.resumePendingId = '';
  }
  const prevQueueVer = p.queueVer;
  p.track = st.track || null;
  p.playing = !!st.playing;
  p.loading = !!st.loading;
  p.error = st.error || null;
  p.pos = st.pos || 0;
  p.dur = st.dur || 0;
  if (typeof st.volume === 'number') p.volume = st.volume;
  p.queueIdx = st.queueIdx || 0;
  p.queueLen = st.queueLen || 0;
  p.queueVer = st.queueVer || 0;

  if (p.queueVer !== prevQueueVer) {
    call('queue_get').then((q) => {
      S.queue = q || [];
      if (S.sheet === 'queue') renderQueueSheet();
    }).catch(() => {});
  }

  const tid = p.track ? p.track.id : null;
  if (tid !== S.lastTrackId) { S.lastTrackId = tid; onTrackChanged(p.track); }

  // 自然播完 → 按播放模式续播：单曲循环重播当前曲；列表循环/随机由 nextTrack 处理（末首回到第一首）
  if (S.prevPlaying && !p.playing && !p.loading && !p.error && p.track && p.dur > 0 && p.pos >= p.dur - 250) {
    if (S.playMode === 'one') call('player_jump', { idx: p.queueIdx }).catch(() => {});
    else if (p.queueIdx < p.queueLen - 1) nextTrack();
    else if (p.queueLen > 1) call('player_jump', { idx: 0 }).catch(() => {});
  }
  S.prevPlaying = p.playing;

  const sig = [tid, p.playing, p.loading, p.error || '', p.queueIdx, p.queueLen, p.track && S.favs.has(tid) ? 1 : 0].join('|');
  if (sig !== S.lastSig) { S.lastSig = sig; renderNowBar(); }
  updateProgress();
}

function onTrackChanged(t) {
  S.lyric = { trackId: t ? t.id : '', lines: [], none: false };
  S.lyricIdx = -1;
  if (!t) { resetPlayerUi(); return; }
  $('npcTitle').textContent = t.title || '未知曲目';
  $('npcArtist').textContent = t.artist || '未知艺术家';
  $('plTitle').textContent = t.title || '未知曲目';
  $('plSub').innerHTML = (t.artist ? '<span>' + esc(t.artist) + '</span>' : '') + (t.album ? '<span>' + esc(t.album) + '</span>' : '');
  $('plFmt').innerHTML = t.format ? '<span>' + esc(String(t.format).toUpperCase()) + '</span>' : '';
  const npArt = $('npArt');
  npArt.classList.remove('is-idle');
  applyCover(npArt, t, 240);
  applyCover($('plArt'), t, 640);
  if (t.coverUri && covers.get(t.coverUri)) $('playerView').style.setProperty('--pl-cover', 'url("' + covers.get(t.coverUri) + '")');
  else $('playerView').style.removeProperty('--pl-cover');
  if (!t.coverUri) ensureCoverOnline(t);
  document.title = (t.title || '青柠音乐') + (t.artist ? '，' + t.artist : '') + ' - 青柠音乐';
  const hist = S.history.filter((x) => x.id !== t.id);
  hist.unshift(t); S.history = hist.slice(0, 100);
  renderRailAlbums();
  document.querySelectorAll('tr.trk').forEach((el) => el.classList.toggle('playing', el.dataset.id === t.id));
  loadLyricsFor(t);
  renderNowBar();
  setProgress(0);
  resetTonearm();
  if (S.sheet === 'queue') renderQueueSheet(); else if (S.sheet === 'info') renderInfoSheet();
  updateLyricHighlight(true);
  renderMiniBar();
  syncTaskbarThumb();
  syncMediaMeta(true);
}

/* 播放缺封面曲目时请服务端在线补全（封面统一由服务端请求，客户端不直连外部接口） */
const enrichPending = new Set();
async function ensureCoverOnline(t) {
  if (!t || t.coverUri || enrichPending.has(t.id)) return;
  enrichPending.add(t.id);
  try {
    const d = await call('enrich_track', { trackId: t.id });
    const uri = d && d.coverUri;
    if (uri) {
      t.coverUri = uri;
      (S.queue || []).forEach((q) => { if (q.id === t.id) q.coverUri = uri; });
      (S.history || []).forEach((q) => { if (q.id === t.id) q.coverUri = uri; });
      const cur = currentTrack();
      if (cur && cur.id === t.id) {
        applyCover($('npArt'), cur, 240);
        applyCover($('plArt'), cur, 640);
      }
    }
  } catch (e) { /* 在线补全失败不影响播放 */ }
  finally { enrichPending.delete(t.id); }
}

// ---------------------------------------------------------------- 系统媒体控制（SMTC）
function syncMediaMeta(force) {
  const now = Date.now();
  if (!force && now - (S.mediaAt || 0) < 1500) return;
  S.mediaAt = now;
  const t = currentTrack();
  if (!t) {
    call('media_set_meta', { title: '', artist: '', album: '', playing: false, durationMs: 0, positionMs: 0 }).catch(() => {});
    return;
  }
  const playing = S.castOn ? !!(S.castSync && S.castSync.playing) : !!S.player.playing;
  const dur = S.castOn ? castTrackDurMs() : (S.player.dur || t.durationMs || 0);
  const pos = S.castOn ? castPosMs() : (S.player.pos || 0);
  call('media_set_meta', {
    title: t.title || '', artist: t.artist || '', album: t.album || '',
    playing, durationMs: Math.round(dur || 0), positionMs: Math.round(pos || 0),
  }).catch(() => {});
}

// ---------------------------------------------------------------- 任务栏悬停缩略图（封面 / logo）
let thumbSeq = 0;
let thumbKey = null;
let thumbTimer = null;
let logoImgPromise = null;
function loadLogoImage() {
  if (!logoImgPromise) {
    logoImgPromise = new Promise((resolve) => {
      const img = new Image();
      img.onload = () => resolve(img);
      img.onerror = () => resolve(null);
      img.src = 'icon-256.png';
    });
  }
  return logoImgPromise;
}
function syncTaskbarThumb() {
  const t = currentTrack();
  const hasCover = !!(t && t.coverUri && covers.get(t.coverUri));
  const key = t ? (t.id + '|' + (hasCover ? '1' : '0')) : '';
  if (key === thumbKey) return;
  thumbKey = key;
  clearTimeout(thumbTimer);
  const seq = ++thumbSeq;
  thumbTimer = setTimeout(() => drawTaskbarThumb(t, seq, key), 50);
}
function sendThumbCanvas(c, key, seq) {
  if (seq !== thumbSeq) return;
  try {
    const d = c.getContext('2d').getImageData(0, 0, 256, 256).data;
    let bin = '';
    const CH = 0x8000;
    for (let i = 0; i < d.length; i += CH) bin += String.fromCharCode.apply(null, d.subarray(i, i + CH));
    call('taskbar_set_thumb', { data: btoa(bin) }).then(() => { S.thumbSent = key; S.thumbAt = Date.now(); }).catch(() => {});
  } catch (e) {
    call('taskbar_set_thumb', { data: null }).catch(() => {});
  }
}
function drawTaskbarThumb(t, seq, key) {
  try {
    const SIZE = 256;
    const url = t && t.coverUri ? covers.get(t.coverUri) : null;
    if (url) {
      const img = new Image();
      img.onload = () => {
        if (seq !== thumbSeq) return;
        const c = document.createElement('canvas');
        c.width = SIZE; c.height = SIZE;
        const ctx = c.getContext('2d');
        if (!ctx) return;
        const s = Math.min(img.naturalWidth || SIZE, img.naturalHeight || SIZE);
        const sx = ((img.naturalWidth || SIZE) - s) / 2;
        const sy = ((img.naturalHeight || SIZE) - s) / 2;
        ctx.drawImage(img, sx, sy, s, s, 0, 0, SIZE, SIZE);
        sendThumbCanvas(c, key, seq);
      };
      img.onerror = () => { if (seq === thumbSeq) call('taskbar_set_thumb', { data: null }).catch(() => {}); };
      img.src = url;
      return;
    }
    // 未播放 / 无封面：用 256px 高清图标绘制 logo（避免低位图放大发糊）
    loadLogoImage().then((img) => {
      if (seq !== thumbSeq) return;
      if (!img) { call('taskbar_set_thumb', { data: null }).catch(() => {}); return; }
      const c = document.createElement('canvas');
      c.width = SIZE; c.height = SIZE;
      const ctx = c.getContext('2d');
      if (!ctx) return;
      // 图标本身是圆角方形，缩略图要求铺满整个方形：先铺一层同色红底，再放大 1.25 倍裁掉圆角透明区
      ctx.fillStyle = '#E42A46';
      ctx.fillRect(0, 0, SIZE, SIZE);
      const S = Math.round(SIZE * 1.25);
      ctx.drawImage(img, (SIZE - S) / 2, (SIZE - S) / 2, S, S);
      sendThumbCanvas(c, key, seq);
    });
  } catch (e) { /* ignore */ }
}

// ---------------------------------------------------------------- 精简模式（迷你播放条）
function renderMiniBar() {
  const bar = $('miniBar');
  if (!bar) return;
  const t = currentTrack();
  const mt = $('miniTitle'), ma = $('miniArtist'), art = $('miniArt');
  if (!mt || !ma || !art) return;
  if (t) {
    mt.textContent = t.title || '未知曲目';
    ma.textContent = t.artist || '未知艺术家';
    art.classList.remove('is-idle');
    art.style.background = '';
    // 封面必须画在 .cv 容器里（.minibar__art 尺寸固定，直接塞 <img> 会按原图尺寸溢出裁切）
    let cv = art.querySelector('.cv');
    if (!cv) {
      art.innerHTML = '';
      cv = document.createElement('span');
      cv.className = 'cv';
      art.appendChild(cv);
    }
    applyCover(cv, t, 240);
  } else {
    mt.textContent = '未在播放';
    ma.textContent = '从列表里选一首歌开始';
    art.classList.add('is-idle');
    art.style.removeProperty('background');
    art.classList.remove('cv--gen');
    art.removeAttribute('data-cover-uri');
    art.innerHTML = ICON('note');
  }
  setPlayIcon(S.castOn ? !!(S.castSync && S.castSync.playing) : !!S.player.playing);
}
async function setMini(on) {
  on = !!on;
  if (S.mini === on) return;
  S.mini = on;
  if (on) {
    document.body.classList.add('mini-mode');
    renderMiniBar();
  }
  try {
    await call('win_set_mini', { on });
  } catch (e) {
    toast(errMsg(e));
  }
  if (!on) document.body.classList.remove('mini-mode');
  if (on) renderMiniBar(); else pollState();
}

function updateQualityBadge(t) {
  const el = $('npcQuality');
  if (!el) return;
  if (!t) { el.textContent = '—'; el.classList.add('is-none'); return; }
  const fl = fmtLabel(t);
  el.textContent = fl.f || '—';
  el.title = '当前音质：' + fl.f + (fl.extra ? ' ' + fl.extra : '');
  el.classList.remove('is-none');
}

function renderNowBar() {
  const p = S.player;
  setPlayIcon(S.castOn ? !!(S.castSync && S.castSync.playing) : p.playing);
  const cur = currentTrack();
  const favOn = !!(cur && S.favs.has(cur.id));
  paintFav($('npcFav'), favOn);
  paintFav($('plFavBtn'), favOn);
  updateQualityBadge(cur);
  updateCastUi();
  syncVolumeUi();
  renderMiniBar();
  syncMediaMeta();
  if (p.error) { toast('播放失败：' + p.error); S.player.error = null; }
}

function updateProgress() {
  if (S.castOn) return; // 流转模式下进度由 castPaintProgress 按音箱位置驱动
  const p = S.player;
  const dur = p.dur || 0;
  let pos = p.pos || 0;
  if (S.seeking && dur > 0) pos = Math.round(S.seekRatio * dur);
  if (!p.track) pos = 0;
  const ratio = dur > 0 ? Math.min(1, Math.max(0, pos / dur)) : 0;
  if (!S.seeking) {
    setProgress(ratio);
    const pct = (ratio * 100).toFixed(1) + '%';
    [$('plProgress'), $('pbProgress')].forEach((el) => { if (!el) return; el.value = String(Math.round(ratio * 1000)); el.style.setProperty('--pct', pct); });
  }
  $('npcCur').textContent = fmtClock(pos / 1000);
  $('npcDur').textContent = fmtClock(dur / 1000);
  $('plCur').textContent = fmtTime(pos / 1000);
  $('plDur').textContent = fmtTime(dur / 1000);
  if (S.lyric.lines.length && (S.playerOpen || S.deskLyric.on)) updateLyricHighlight(false, pos / 1000);
}

// ---------------------------------------------------------------- 流转到小爱音箱
// 流转模式（S.castOn）：本机暂停不出声，播放器 UI（曲目 / 进度 / 歌词 / 播放状态 / 音量）跟随小爱音箱；
// 播放暂停、上一首下一首、音量、点歌全部发给音箱；再点流转按钮 = 停止音箱并把本机从当前进度接回来。
function updateCastUi() {
  const on = !!S.castOn;
  const name = S.cast.deviceName || '小爱音箱';
  // 管理员在网页端账号管理关闭了本账号的流转权限：隐藏流转入口（服务端 /cast/status 的 castAllowed；旧服务端缺省允许）
  const st0 = S.cast.status;
  const allowed = !(st0 && st0.castAllowed === false);
  const lock = (S.cast.status && S.cast.status.castLock) || null;
  const locked = !on && !!(lock && lock.busy && !lock.mine);
  const b = $('npcCast');
  if (b) {
    b.hidden = !allowed;
    b.classList.toggle('is-casting', on);
    b.setAttribute('aria-pressed', String(on));
    b.title = on ? ('正在通过' + name + '播放（点击管理）') : locked ? ('小爱音箱正由「' + (lock.name || '其他用户') + '」推送') : '流转到小爱音箱';
    b.setAttribute('aria-label', b.title);
  }
  const p = $('plCastBtn');
  if (p) {
    p.hidden = !allowed;
    p.classList.toggle('is-casting', on);
    p.setAttribute('aria-pressed', String(on));
    p.disabled = !!S.cast.busy;
    p.title = S.cast.busy ? '正在处理…' : (on ? ('正在通过' + name + '播放（点击取消推送，切回本机）') : '流转到小爱音箱');
    p.setAttribute('aria-label', p.title);
  }
}

/** 位置读数连续多久不前进就判为「冻结 = 已暂停」（有的型号按键 / 语音暂停后仍回报播放中）。
 *  按时间而不是轮询次数计：不受轮询间隔变化影响，也不会因为型号回报位置的粒度较粗而误判。 */
const CAST_FROZEN_MS = 4000;
/** 新建一条流转同步状态：可冻结歌曲时钟（posBase 已播位置 + srvAt 服务端时间戳锚点），起播确认前 anchored=false 时钟不走 */
function castNewSync(token, trackId, dur, playing) {
  return {
    token: token || '', trackId: trackId || '', posBase: 0, at: Date.now(), srvAt: 0, anchored: false,
    playing: playing !== false, dur: Number(dur) || 0, fails: 0, lastRepPos: 0, lastRepAt: 0, posMoved: false, frozen: false,
  };
}
function castTrackDurMs() {
  const cs = S.castSync || {};
  const lc = S.cast.lastCast || (S.cast.status && S.cast.status.lastCast) || {};
  const t = currentTrack();
  return Number(cs.dur) || Number(lc.durationMs) || Number(t && t.durationMs) || 0;
}
function castPosMs() {
  const cs = S.castSync;
  if (!cs) return 0;
  let p = Number(cs.posBase) || 0;
  // 只做界面平滑显示：时钟在走（已确认播放且未冻结）才按本机流逝时间推进；判定播完一律用服务端时间
  if (cs.playing && cs.anchored && cs.srvAt > 0) p += Math.max(0, Date.now() - (cs.at || Date.now()));
  const dur = castTrackDurMs();
  if (dur > 0) p = Math.min(p, dur);
  return Math.max(0, p);
}
function castPaintProgress() {
  if (!S.castOn || !S.castSync) return;
  const dur = castTrackDurMs();
  const pos = castPosMs();
  const ratio = dur > 0 ? Math.min(1, Math.max(0, pos / dur)) : 0;
  if (!S.seeking) {
    setProgress(ratio);
    const pct = (ratio * 100).toFixed(1) + '%';
    [$('plProgress'), $('pbProgress')].forEach((el) => { if (!el) return; el.value = String(Math.round(ratio * 1000)); el.style.setProperty('--pct', pct); });
  }
  $('npcCur').textContent = fmtClock(pos / 1000);
  $('npcDur').textContent = fmtClock(dur / 1000);
  $('plCur').textContent = fmtTime(pos / 1000);
  $('plDur').textContent = fmtTime(dur / 1000);
  if (S.lyric.lines.length && (S.playerOpen || S.deskLyric.on)) updateLyricHighlight(false, pos / 1000);
  syncMediaMeta();
}
function castSetPlayingUi(playing) {
  if (S.castSync) S.castSync.playing = !!playing;
  setPlayIcon(!!playing);
  updateCastUi();
}
function castFloor() {
  const f = Number(S.cast.status && S.cast.status.volumeFloor);
  return isFinite(f) && f >= 0 ? f : 0;
}
function castMutedNow() {
  if (!S.castOn) return false;
  if (S.cast.mutedFlag) return true;
  return S.cast.speakerVol != null && S.cast.speakerVol <= castFloor();
}
function castToggleMute() {
  if (!castMutedNow()) {
    // 记住静音前的音量（至少高于该型号下限一档，否则解除静音也还是最低档）
    S.cast.prevVol = Math.max(S.cast.speakerVol || 0, castFloor() + 1);
    castSetVolume(0);
  } else {
    castSetVolume(S.cast.prevVol || Math.round((S.lastVol || 0.8) * 100));
  }
}
function castSetVolume(raw, immediate) {
  const v = Math.max(0, Math.min(100, Math.round(Number(raw) || 0)));
  S.cast.speakerVol = v;
  if (v > 0) { S.cast.prevVol = v; S.cast.mutedFlag = false; }
  else S.cast.mutedFlag = true;
  S.cast.volAt = Date.now();
  if (S.cast.status && S.cast.status.status) S.cast.status.status.volume = v;
  syncVolumeUi(v);
  const send = async () => {
    S.cast.volTimer = null;
    try {
      const d = await call('cast_volume', { volume: v });
      // 部分型号设 0 会落到硬件下限（如 5），静音时保持显示 0，由 mutedFlag 记录静音意图
      if (S.castOn && S.cast.speakerVol === v && d && typeof d.volume === 'number' && !(S.cast.mutedFlag && v === 0)) {
        S.cast.speakerVol = d.volume;
        if (S.cast.status && S.cast.status.status) S.cast.status.status.volume = d.volume;
        syncVolumeUi(d.volume);
      }
    } catch (e) { toast('调节小爱音箱音量失败：' + errMsg(e)); }
  };
  clearTimeout(S.cast.volTimer);
  if (immediate) send(); else S.cast.volTimer = setTimeout(send, 140);
}
function castStopTimers() {
  clearTimeout(S.castTimer); S.castTimer = null;
  clearInterval(S.castProgressTimer); S.castProgressTimer = null;
  clearTimeout(S.cast.volTimer); S.cast.volTimer = null;
  S.castTickSeq++;
}
function castEnterMode() {
  S.castOn = true;
  S.cast.playing = true;
  S.castGen++;
  S.castEndedToken = '';
  const st = S.cast.status && S.cast.status.status;
  S.cast.speakerVol = st && typeof st.volume === 'number' && st.volume >= 0 ? st.volume : null;
  S.cast.prevVol = null;
  S.cast.mutedFlag = false;
  syncVolumeUi();
  updateCastUi();
  clearInterval(S.castProgressTimer);
  S.castProgressTimer = setInterval(() => { if (S.castOn) castPaintProgress(); }, 250);
}
function castLeaveMode() {
  const wasOn = S.castOn;
  S.castOn = false;
  S.castQueueManaged = false;
  S.castSync = null;
  S.cast.playing = false;
  S.castGen++;
  S.castEndedToken = '';
  S.castOpPending = 0;
  castStopTimers();
  S.cast.speakerVol = null;
  S.cast.mutedFlag = false;
  if (wasOn) syncVolumeUi();
  updateCastUi();
  if (S.cast.open) renderCastPop();
}
/** 一次推流成功返回后，建立该曲的同步基线（token 防止把上一次推流的探测结果套到新曲上） */
function castAdoptPush(d, trackId, seq) {
  const lc = (d && d.lastCast) || {};
  if (d && d.deviceName) S.cast.deviceName = d.deviceName;
  if (lc && lc.token) S.cast.lastCast = lc;
  if (d && Object.prototype.hasOwnProperty.call(d, 'queue')) { S.castQueueManaged = !!(d.queue && d.queue.active); S.cast.queue = d.queue; }
  if (d && d.status) S.cast.status = Object.assign({}, S.cast.status || {}, { status: d.status });
  const t = currentTrack();
  const dur = Number(lc.durationMs) || Number(t && t.durationMs) || 0;
  S.castSync = castNewSync(lc.token, lc.trackId || trackId, dur, true);
  S.castSync.pushSeq = seq;
  if (d && d.status && typeof d.status.volume === 'number' && d.status.volume >= 0 && S.cast.speakerVol == null) {
    S.cast.speakerVol = d.status.volume;
    syncVolumeUi();
  }
}
/** 状态轮询：约每 1 秒问一次 /api/v1/cast/live，把音箱的真实状态、进度套回播放器 */
function castStartSync(delayMs) {
  if (!S.castOn) return;
  clearTimeout(S.castTimer);
  const tickId = ++S.castTickSeq;
  const gen = S.castGen;
  const alive = () => S.castOn && gen === S.castGen && tickId === S.castTickSeq;
  const schedule = (ms) => { if (!alive()) return; clearTimeout(S.castTimer); S.castTimer = setTimeout(tick, ms); };
  const tick = async () => {
    if (!alive()) return;
    const cs = S.castSync;
    if (!cs || !cs.token) { schedule(300); return; }
    const token = cs.token;
    let d;
    try { d = await call('cast_live'); }
    catch (e) {
      if (!alive()) return;
      // 管理员关闭了本账号的流转权限（403 未开启小爱流转）：立即退出流转接回本机，不再重试
      if (errMsg(e).indexOf('小爱流转') >= 0) {
        if (S.cast.status) S.cast.status.castAllowed = false;
        castFallbackToLocal('当前账号未开启小爱流转，已切回本机播放', null);
        return;
      }
      const c2 = S.castSync;
      if (!c2 || c2.token !== token) { schedule(400); return; }
      c2.fails = (c2.fails || 0) + 1;
      if (c2.fails >= 4) {
        // 无法确认音箱是否仍在播放时，禁止自动切回本机：本机保持静音，避免双重出声
        c2.playing = false;
        c2.anchored = true;
        c2.at = Date.now();
        c2.lastRepPos = 0; c2.lastRepAt = 0; c2.frozen = false;
        S.cast.msg = '暂时无法确认小爱音箱状态，本机保持静音以避免双播；网络恢复后请重试取消';
        castSetPlayingUi(false);
        renderCastPop();
        schedule(2000);
        return;
      }
      schedule(1500); return;
    }
    if (!alive()) return;
    const cur = S.castSync;
    if (!cur || cur.token !== token) { schedule(400); return; }
    if (!d || !d.lastCast) {
      // 服务端已没有本次流转会话（管理员强制结束 / 服务重启）：退出流转，本机接着放
      castFallbackToLocal('小爱推送已被结束，已切回本机播放', null);
      return;
    }
    const lc = d.lastCast;
    if (d && Object.prototype.hasOwnProperty.call(d, 'queue')) {
      S.castQueueManaged = !!(d.queue && d.queue.active);
      if (S.cast) S.cast.queue = d.queue;
    }
    if (lc.token && lc.token !== token) {
      castAdoptServerTrackWin(d, lc);
      schedule(500);
      return;
    }
    cur.fails = 0;
    if (S.cast) {
      if (d.status) S.cast.status = Object.assign({}, S.cast.status || {}, { status: d.status });
      S.cast.lastCast = lc;
      if (S.cast.status) S.cast.status.lastCast = lc;
    }
    const keep = castApplyLive(d.status || {}, lc, d.serverNow);
    if (!alive() || !keep) return;
    schedule((S.castSync && S.castSync.playing) ? 900 : 1800);
  };
  S.castTimer = setTimeout(tick, delayMs == null ? 700 : delayMs);
}
/** 把一次实时探测结果套到同步状态与播放器 UI；返回 false 表示已触发自动续播/退出流转，当前轮询应让位
 *  判定核心：可冻结的歌曲时钟（同 Web 端）。
 *  - 时钟只在「确认音箱在播我们推的流」时走；暂停 / 小爱语音打断 / 按键暂停 / 位置冻结 / 尚未起播时时钟停住；
 *  - 推进用服务端时间戳 serverNow 的差值，不受设备时钟偏差影响；
 *  - 只有时钟走到曲尾（或停止时已在曲尾附近）才算自然播完；中途停下只当暂停，绝不切歌。 */
function castApplyLive(stt, lc, serverNow) {
  const cs = S.castSync;
  if (!cs || !S.castOn) return false;
  if (S.castOpPending > 0) return true;
  const now = Date.now();
  const T = Number(serverNow) || Date.now();
  const elapsed = cs.srvAt > 0 && T >= cs.srvAt ? (T - cs.srvAt) : 0;
  cs.srvAt = T;
  const playState = Number(stt.status);
  if (typeof stt.volume === 'number' && stt.volume >= 0 && !S.cast.volTimer && !S.cast.mutedFlag && now - (S.cast.volAt || 0) > 1200 && S.cast.speakerVol !== stt.volume) {
    S.cast.speakerVol = stt.volume;
    syncVolumeUi();
  }
  const spkDur = Number(stt.durationMs) || 0;
  if (spkDur > 5000 && spkDur < 10800000) cs.dur = spkDur;
  const dur = castTrackDurMs();
  const reportedPos = Number(stt.positionMs) > 0 ? Number(stt.positionMs) : 0;
  const ours = !!(stt.playing && stt.isOurs);
  if (!stt.playing || stt.isOurs) cs.otherCnt = 0;
  // 恢复播放指令受理后的短暂宽限期（4.5s）：云端状态滞后/重推未起播占位不得把已恢复的状态打回暂停
  const resumeGrace = !!(cs.resumeGraceUntil && now < cs.resumeGraceUntil);
  const clamp = (v) => (dur > 0 ? Math.min(Math.max(0, v), dur) : Math.max(0, v));
  let reanchor = false;
  const posUsable = reportedPos > 0 && (dur <= 0 || reportedPos <= dur + 5000);
  const curPos = posUsable ? reportedPos : 0;
  const prevRepPos = cs.lastRepPos;
  if (ours && posUsable) {
    if (reportedPos !== cs.lastRepPos) {
      cs.frozen = false;
      cs.lastRepPos = reportedPos;
      cs.lastRepAt = now;
    } else if (cs.lastRepPos > 0 && !cs.frozen && cs.lastRepAt > 0 && now - cs.lastRepAt >= CAST_FROZEN_MS) {
      cs.frozen = true;
    }
  }
  const frozen = !!(cs.frozen && ours) && !resumeGrace;
  if (resumeGrace) cs.frozen = false;
  if (cs.playing && cs.anchored && !frozen) cs.posBase += elapsed;
  if (ours && !frozen) {
    if (!cs.anchored) {
      cs.anchored = true; cs.playing = true;
      cs.posBase = curPos;
      cs.lastRepPos = curPos; cs.lastRepAt = curPos > 0 ? now : 0;
    } else if (!cs.playing) {
      cs.playing = true; cs.frozen = false;
      cs.lastRepPos = curPos; cs.lastRepAt = curPos > 0 ? now : 0;
      if (curPos > 0) cs.posBase = clamp(curPos);
    } else if (posUsable && reportedPos !== prevRepPos) {
      if (Math.abs(reportedPos - cs.posBase) > 1500) reanchor = true;
      cs.posBase = reportedPos;
    }
    // 墙上时钟最多领先实测位置 1.5s：防止位置卡住但 4s 冻结阈值未到期间多走越界误切歌
    if (posUsable && curPos > 0) cs.posBase = Math.min(cs.posBase, curPos + 1500);
    cs.at = now;
    if (dur > 0 && cs.posBase >= dur + 1500) return castDoEnded(lc);
  } else if (frozen) {
    if (curPos > 0) cs.posBase = curPos;
    if (dur > 0 && cs.posBase >= dur + 1500) return castDoEnded(lc);
    cs.playing = false; cs.anchored = true; cs.at = now;
  } else if (playState === 2) {
    if (resumeGrace) {
      cs.playing = true; cs.anchored = true; cs.at = now;
    } else {
      cs.playing = false; cs.anchored = true; cs.at = now;
      if (curPos > 0) cs.posBase = clamp(curPos);
      cs.lastRepPos = 0; cs.lastRepAt = 0; cs.frozen = false;
    }
  } else if (stt.playing && !stt.isOurs) {
    // 连续 3 次探测到音箱在播其它内容才判被占用，避免单次云端探测抖动误停音箱/误切本机
    cs.otherCnt = (cs.otherCnt || 0) + 1;
    if (cs.otherCnt >= 3) {
      cs.otherCnt = 0;
      S.cast.msg = '音箱正在播放其它内容，正在安全切回本机…';
      cancelCastToLocal().catch(() => {});
      return false;
    }
    cs.at = now;
  } else {
    if (resumeGrace && cs.playing) {
      // 刚恢复时的「未起播」占位（status=0 / playing=false）：保持乐观播放态，不当作暂停
      cs.at = now;
    } else if (!cs.anchored) {
      cs.at = now;
    } else if (cs.playing) {
      const ended = dur > 0 && (cs.posBase >= dur - 1500 || (reportedPos > 0 && reportedPos >= dur - 1500));
      if (ended) return castDoEnded(lc);
      cs.playing = false; cs.at = now;
      cs.lastRepPos = 0; cs.lastRepAt = 0; cs.frozen = false;
    } else {
      cs.at = now;
      cs.lastRepPos = 0; cs.lastRepAt = 0; cs.frozen = false;
    }
  }
  castSetPlayingUi(!!cs.playing);
  castPaintProgress();
  return true;
}
function pickShuffleIdx() {
  if (S.queue.length < 2) return S.castIdx;
  let i;
  do { i = Math.floor(Math.random() * S.queue.length); } while (i === S.castIdx);
  return i;
}
/** 这一首自然放完：按播放模式自动续播下一首（规则与本地一致，列表模式播完回到第一首） */
function castQueueModeWin() {
  return S.playMode === 'one' || S.playMode === 'shuffle' ? S.playMode : 'list';
}
function castQueueArgsWin(index, playNow) {
  const ids = (S.queue || []).map((t) => (t && t.id) || '').filter(Boolean).slice(0, 10000);
  const idx = index == null ? Math.max(0, S.castIdx) : index;
  const cur = S.queue[idx] || currentTrack();
  return { trackIds: ids, index: idx, currentTrackId: cur ? cur.id : '', mode: castQueueModeWin(), playNow: playNow !== false };
}
async function callCastQueueWin(index, playNow) {
  return call('cast_queue', castQueueArgsWin(index, playNow));
}
let castQueueMetaTimerWin = null;
function syncCastQueueMetaWin() {
  if (!S.castOn || !S.castQueueManaged || !S.queue.length) return;
  clearTimeout(castQueueMetaTimerWin);
  castQueueMetaTimerWin = setTimeout(() => {
    if (!S.castOn || !S.castQueueManaged) return;
    call('cast_queue', castQueueArgsWin(null, false)).catch(() => {});
  }, 250);
}
function castAdoptServerTrackWin(d, lc) {
  const q = S.queue || [];
  const qInfo = d && d.queue;
  let idx = -1;
  if (qInfo && Number.isInteger(qInfo.index) && q[qInfo.index] && q[qInfo.index].id === lc.trackId) idx = qInfo.index;
  if (idx < 0) idx = q.findIndex((x) => x && x.id === lc.trackId);
  S.castEndedToken = '';
  if (S.cast) {
    if (d && d.status) S.cast.status = Object.assign({}, S.cast.status || {}, { status: d.status });
    S.cast.lastCast = lc;
    if (S.cast.status) S.cast.status.lastCast = lc;
  }
  const t = idx >= 0 ? q[idx] : { id: lc.trackId, title: lc.title || '未知曲目', artist: lc.artist || '', album: '', format: lc.format || '', durationMs: lc.durationMs || 0 };
  if (idx >= 0) { S.castIdx = idx; S.player.queueIdx = idx; }
  S.lastTrackId = t.id;
  resetTonearm();
  onTrackChanged(t);
  renderNowBar();
  const dur = Number(lc.durationMs) || Number(t.durationMs) || 0;
  S.castSync = castNewSync(lc.token, lc.trackId, dur, true);
  castSetPlayingUi(true);
  castPaintProgress();
}
function castDoEnded(lc) {
  if (!S.castOn) return false;
  const token = (lc && lc.token) || '';
  if (S.castQueueManaged) {
    if (token && S.castEndedToken === token) return true;
    S.castEndedToken = token;
    if (S.castSync) S.castSync.playing = false;
    castSetPlayingUi(false);
    castPaintProgress();
    return true;
  }
  if (token && S.castEndedToken === token) return true;
  S.castEndedToken = token;
  const q = S.queue;
  if (!q.length) { castSetPlayingUi(false); return false; }
  if (S.playMode === 'one') { castPlayIndex(S.castIdx); return false; } // 单曲循环：重推当前曲
  if (q.length <= 1) { castRoam(); return false; }
  if (S.playMode === 'shuffle') { castPlayIndex(pickShuffleIdx()); return false; }
  castPlayIndex(S.castIdx + 1 < q.length ? S.castIdx + 1 : 0);
  return false;
}
/** 队列只有一首时切到整库随机接着放（与本地 nextTrack 的漫游逻辑一致） */
function castRoam() {
  if (!S.tracks.length) return;
  const arr = S.tracks.slice();
  for (let i = arr.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); const x = arr[i]; arr[i] = arr[j]; arr[j] = x; }
  S.queue = arr; S.player.queueIdx = 0; S.castIdx = 0;
  castPlayIndex(0);
}
function castGoNext() {
  if (!S.queue.length) return;
  if (S.queue.length <= 1) { castRoam(); return; }
  if (S.playMode === 'shuffle') { castPlayIndex(pickShuffleIdx()); return; }
  castPlayIndex(S.castIdx + 1 < S.queue.length ? S.castIdx + 1 : 0);
}
function castGoPrev() {
  if (!S.queue.length) return;
  if (S.playMode === 'shuffle' && S.queue.length > 1) { castPlayIndex(pickShuffleIdx()); return; }
  castPlayIndex(S.castIdx - 1 >= 0 ? S.castIdx - 1 : S.queue.length - 1);
}
/** 流转模式下切换曲目：本机保持静音不动，只把新曲推给音箱并更新播放器 UI */
async function castPlayIndex(index) {
  const list = S.queue;
  if (index < 0 || index >= list.length) return;
  const t = list[index];
  S.castIdx = index;
  S.player.queueIdx = index;
  S.lastTrackId = t.id;
  resetTonearm();
  onTrackChanged(t);
  const seq = ++S.castPushSeq;
  const gen = S.castGen;
  S.castEndedToken = '';
  S.castSync = castNewSync('', t.id, t.durationMs, true);
  S.castSync.pushSeq = seq;
  castSetPlayingUi(true);
  castPaintProgress();
  try {
    const d = await callCastQueueWin(index, true);
    if (!S.castOn || gen !== S.castGen || seq !== S.castPushSeq) return;
    castAdoptPush(d, t.id, seq);
    castSetPlayingUi(true);
    castPaintProgress();
    castStartSync();
    if (d && d.transcode) toast('已转为 ' + String(d.format).toUpperCase() + ' 并推送到小爱音箱');
  } catch (e) {
    if (!S.castOn || gen !== S.castGen || seq !== S.castPushSeq) return;
    toast('推送到小爱失败：' + errMsg(e));
    if (S.castSync) { S.castSync.playing = false; S.castSync.token = ''; }
    castSetPlayingUi(false);
    castPaintProgress();
  }
}
/** 幂等设置流转播放/暂停：目标状态与当前一致时不重复给音箱发指令（避免把已恢复的播放切停） */
async function castSetPlaying(target) {
  if (!S.castOn) return;
  const cs = S.castSync;
  if (!cs) return;
  target = !!target;
  if (S.castOpPending > 0) return; // 上一次控制尚未完成：忽略连点，避免竞态把 toggle 打乱
  if (!cs.token) {
    if (target) castPlayIndex(S.castIdx); // 上次推送没成功：要播放就重推当前曲
    else { cs.playing = false; cs.resumeGraceUntil = 0; castSetPlayingUi(false); castPaintProgress(); }
    return;
  }
  if (!!cs.playing === target) {
    castSetPlayingUi(target);
    castPaintProgress();
    return;
  }
  const wasPlaying = !!cs.playing;
  const seq = (S.castOpSeq = (S.castOpSeq || 0) + 1);
  S.castOpPending++;
  if (wasPlaying) cs.posBase = castPosMs();
  cs.playing = target;
  cs.anchored = true; cs.srvAt = 0; cs.at = Date.now();
  cs.lastRepPos = 0; cs.posMoved = false; cs.lastRepAt = 0; cs.frozen = false;
  cs.otherCnt = 0;
  cs.resumeGraceUntil = target ? (Date.now() + 4500) : 0;
  castSetPlayingUi(target);
  castPaintProgress();
  try {
    const d = await call(target ? 'cast_resume' : 'cast_pause');
    if (S.castOn && S.castSync === cs && seq === S.castOpSeq) {
      const stt = (d && d.status) || {};
      if (S.cast.status) S.cast.status.status = stt;
      // 指令已被云端受理即视为生效（部分型号探测有延迟/不回位置），真实状态由随后的轮询校准
      cs.playing = target;
      cs.anchored = true; cs.srvAt = 0; cs.at = Date.now();
      const respPos = Number(stt.positionMs) > 0 ? Number(stt.positionMs) : 0;
      if (respPos > 0) cs.posBase = respPos;
      cs.lastRepPos = 0; cs.posMoved = false; cs.lastRepAt = 0; cs.frozen = false;
      cs.resumeGraceUntil = target ? (Date.now() + 4500) : 0;
      castSetPlayingUi(cs.playing);
      castPaintProgress();
    }
  } catch (e) {
    if (S.castOn && S.castSync === cs && seq === S.castOpSeq) {
      cs.playing = wasPlaying;
      cs.srvAt = 0; cs.at = Date.now();
      cs.resumeGraceUntil = 0;
      castSetPlayingUi(wasPlaying);
      toast('控制小爱音箱失败：' + errMsg(e));
    }
  } finally {
    S.castOpPending = Math.max(0, S.castOpPending - 1);
    if (S.castOn && S.castSync === cs && seq === S.castOpSeq) castStartSync(900);
  }
}
/** 流转模式下的播放/暂停按钮：切换当前状态 */
function castTogglePlay() {
  if (!S.castOn) return;
  const cs = S.castSync;
  if (!cs) return;
  return castSetPlaying(!cs.playing);
}
/** 本机从指定进度装载并播放当前曲（取消推送 / 音箱被占用 / 推送失败时用） */
function localResumeTrack(t, idx, posMs) {
  S.queue = S.queue.slice();
  S.player.queueIdx = idx;
  S.player.track = t;
  S.player.playing = true;
  S.lastTrackId = t.id;
  S.lastSig = '';
  S.resumePendingId = t.id;
  call('play_list_from', { tracks: S.queue, start: idx, posMs: Math.round(posMs || 0) })
    .then(() => pollState())
    .catch((e) => { S.resumePendingId = ''; toast('切回本机播放失败：' + errMsg(e)); });
  onTrackChanged(t);
  renderNowBar();
  const dur = Number(t.durationMs) || 0;
  const ratio = dur > 0 ? Math.min(1, Math.max(0, (posMs || 0) / dur)) : 0;
  setProgress(ratio);
  $('npcCur').textContent = fmtClock((posMs || 0) / 1000);
  $('plCur').textContent = fmtTime((posMs || 0) / 1000);
}
/** 退出流转并把本机播放接回来（取消推送 / 音箱被占用 / 连接失败共用） */
function castFallbackToLocal(message, posOverrideMs) {
  if (!S.castOn) return;
  const t = currentTrack();
  const idx = S.castIdx;
  const pos = typeof posOverrideMs === 'number' ? posOverrideMs : castPosMs();
  if (t) S.resumePendingId = t.id;
  castLeaveMode();
  closeCastPop();
  if (message) toast(message);
  if (t) localResumeTrack(t, idx, pos);
}
/** 再点一下流转按钮 / 停止流转：停止小爱播放并清掉流转会话，本机从当前进度继续播放 */
async function cancelCastToLocal() {
  if (!S.castOn) return;
  const t = currentTrack();
  const idx = S.castIdx;
  const pos = castPosMs();
  const queue = S.queue.slice();
  if (t) S.resumePendingId = t.id;
  // 只有服务端确认音箱已停止后才退出流转并接回本机；失败时保留流转状态但本机保持静音
  try {
    const d = await call('cast_stop');
    S.cast.playing = false;
    S.cast.lastCast = null;
    if (d && d.status && S.cast.status) S.cast.status.status = d.status;
  } catch (e) {
    if (S.castSync) { S.castSync.playing = false; S.castSync.at = Date.now(); }
    S.cast.msg = '暂时无法确认音箱已停止，本机保持静音；请重试取消';
    castSetPlayingUi(false);
    renderCastPop();
    updateCastUi();
    toast(S.cast.msg);
    return;
  }
  castLeaveMode();
  closeCastPop();
  updateCastUi();
  if (t) {
    S.queue = queue;
    localResumeTrack(t, idx, pos);
    toast('已取消推送，本机从 ' + fmtClock(pos / 1000) + ' 继续播放');
  } else {
    castSetPlayingUi(false);
  }
}
/** 应用启动 / 重新登录后，如果服务端显示音箱仍归本账号占用，则接管回流转模式 */
async function restoreCastIfAny() {
  if (!S.loggedIn || S.castOn || S.cast.busy) return;
  try {
    const c = await call('cast_status');
    if (!c) return;
    if (!S.castOn) {
      S.cast.status = c;
      if (c.deviceName) S.cast.deviceName = c.deviceName;
      S.cast.playing = !!(c.castLock && c.castLock.mine && c.lastCast);
      updateCastUi();
    }
    if (c.castAllowed === false) return; // 账号未开启流转权限：不接管、不探测
    const lock = c.castLock;
    const lc = c.lastCast;
    if (!lock || !lock.mine || !lc || !lc.trackId) return;
    const live = await call('cast_live');
    if (!live || !live.lastCast) return;
    const stt = live.status || {};
    const ours = !!(stt.playing && stt.isOurs);
    const pausedOurs = Number(stt.status) === 2;
    const dur = (Number(stt.durationMs) > 5000 ? Number(stt.durationMs) : 0) || Number(lc.durationMs) || 0;
    const now = Date.now();
    const reportedPos = Number(stt.positionMs) > 0 ? Number(stt.positionMs) : 0;
    // 服务端时间基准估算已播位置（startedAt 与 serverNow 同为服务端时钟），只有还在播我们的流或刚播完才接管
    const estPos = reportedPos > 0 ? reportedPos : (() => {
      const started = Number(lc.startedAt) || 0;
      const anchor = Number(live.serverNow) || Date.now();
      if (!started) return 0;
      return Math.max(0, Math.min(dur || 1e12, anchor - started));
    })();
    const nearEnd = dur > 0 && estPos >= dur - 8000;
    if (!(ours || pausedOurs || nearEnd)) return;
    const qInfo = live.queue && live.queue.active && Array.isArray(live.queue.trackIds) && live.queue.trackIds.length ? live.queue : null;
    const findT = (id, fb) => S.tracks.find((x) => x.id === id) || S.favorites.find((x) => x.id === id) || S.history.find((x) => x.id === id) || (fb && fb.id === id ? fb : null) || { id, title: id === lc.trackId ? (lc.title || '未知曲目') : id, artist: id === lc.trackId ? (lc.artist || '') : '', album: '', format: '', durationMs: id === lc.trackId ? dur : 0 };
    if (qInfo) {
      S.queue = qInfo.trackIds.map((id) => findT(id, id === lc.trackId ? lc : null));
      S.castQueueManaged = true;
    } else {
      S.queue = [findT(lc.trackId, lc)];
      S.castQueueManaged = false;
    }
    let restoreIdx = qInfo && S.queue[qInfo.index] && S.queue[qInfo.index].id === lc.trackId ? qInfo.index : S.queue.findIndex((x) => x && x.id === lc.trackId);
    if (restoreIdx < 0) restoreIdx = 0;
    const t = S.queue[restoreIdx];
    S.castIdx = restoreIdx; S.player.queueIdx = restoreIdx; S.lastTrackId = t.id;
    castEnterMode();
    if (qInfo) S.castQueueManaged = true;
    S.cast.status = Object.assign({}, S.cast.status || {}, { status: stt, lastCast: live.lastCast });
    const playing = ours;
    S.castSync = castNewSync(lc.token || '', t.id, dur, playing);
    S.castSync.anchored = true;
    S.castSync.srvAt = Number(live.serverNow) || 0;
    S.castSync.at = now;
    S.castSync.posBase = Math.min(Math.max(0, estPos), dur > 0 ? dur : 1e12);
    S.castSync.lastRepPos = reportedPos;
    S.castSync.lastRepAt = reportedPos > 0 ? now : 0;
    onTrackChanged(t);
    castSetPlayingUi(playing);
    castPaintProgress();
    castStartSync(500);
  } catch (e) { /* 忽略：流转状态不影响正常听歌 */ }
}

// 播放页快捷开关：不弹音箱选择，按已选音箱直接开/关（关闭时切回本机继续播放）
function castAccountAllowed() {
  return !(S.cast.status && S.cast.status.castAllowed === false);
}
async function toggleCastQuick() {
  if (S.cast.busy) return;
  if (!castAccountAllowed()) { toast('当前账号未开启小爱流转，请联系管理员'); return; }
  if (S.castOn) { await doCastStop(); return; }
  if (!currentTrack()) { toast('先在列表里选一首歌'); return; }
  await doCastPlay();
}

function renderCastPop() {
  const pop = $('castPop');
  if (!pop) return;
  pop.classList.toggle('hidden', !S.cast.open);
  if (!S.cast.open) return;
  const c = S.cast.status;
  let body = '';
  if (S.cast.loading && !c) {
    body = '<p class="cast-note">正在读取小爱音箱状态…</p>';
  } else if (!c) {
    body = '<p class="cast-note">读取状态失败，请稍后重试。</p>';
  } else if (!c.configured || !c.loggedIn) {
    body = '<p class="cast-note">服务端还没有绑定小爱音箱账号，或登录已失效。请管理员先登录青柠音乐 Web 管理后台 → 设置 → 小爱音箱，完成米家账号绑定与设备选择。</p>';
  } else {
    body += '<div class="cast-acct">小爱账号：' + esc(c.account || '已绑定') + '</div>';
    const devs = S.cast.devices || [];
    const curId = c.deviceId || '';
    if (devs.length) {
      body += '<div class="cast-dev">' + devs.map((d) => '<button type="button" data-cast-dev="' + esc(d.deviceId) + '"' + (d.deviceId === curId ? ' class="is-on"' : '') + '>'
        + '<span>' + esc(d.name || d.alias || '小爱音箱') + (d.hardware ? ' · ' + esc(d.hardware) : '') + '</span>'
        + '<small>' + (d.presence === 'online' ? '在线' : '离线') + '</small></button>').join('') + '</div>';
    } else if (c.deviceName) {
      body += '<div class="cast-acct">当前设备：' + esc(c.deviceName) + (c.deviceModel ? '（' + esc(c.deviceModel) + '）' : '') + '</div>';
    } else {
      body += '<p class="cast-warn">服务端还没有选择目标音箱，请管理员先在 Web 管理后台选择。</p>';
    }
    const lock = c.castLock || {};
    const blocked = lock.busy && !lock.mine;
    if (blocked) body += '<p class="cast-warn">小爱音箱正由「' + esc(lock.name || '其他用户') + '」占用，结束后才能再推。</p>';
    const t = currentTrack();
    const canPlay = !blocked && !!c.deviceId && !!t && !S.cast.busy;
    if (S.castOn) {
      body += '<div class="cast-act"><button type="button" class="btn-ghost" id="castStopBtn"' + (S.cast.busy ? ' disabled' : '') + '><span>停止流转并切回本机</span></button></div>';
    } else {
      body += '<div class="cast-act"><button type="button" class="btn-primary" id="castPlayBtn"' + (canPlay ? '' : ' disabled') + '><span>' + (t ? '流转当前歌曲到小爱音箱' : '先在列表里选一首歌') + '</span></button></div>';
    }
    if (S.castOn && S.cast.deviceName) {
      const playing = !!(S.castSync && S.castSync.playing);
      const silent = S.cast.msg.indexOf('保持静音') >= 0;
      body += '<p class="cast-msg">' + (silent ? '当前本机保持静音：' + esc(S.cast.msg) : (playing ? '正在「' : '已暂停在「') + esc(S.cast.deviceName) + (playing ? '」上播放。' : '」。')) + '</p>';
    }
    if (S.cast.msg) body += '<p class="cast-msg">' + esc(S.cast.msg) + '</p>';
  }
  pop.innerHTML = '<div class="cast-h"><b>流转到小爱音箱</b><button type="button" class="icon-btn" id="castCloseBtn" aria-label="关闭">' + ICON('close') + '</button></div>' + body;
  // 弹层内按钮点击后弹层会重绘，必须阻止冒泡，否则 document 的“点击外部关闭”会把刚点中的（已脱离 DOM 的）按钮误判为外部
  const stop = (fn) => (e) => { e.stopPropagation(); fn(); };
  const close = $('castCloseBtn'); if (close) close.onclick = stop(closeCastPop);
  const play = $('castPlayBtn'); if (play) play.onclick = stop(doCastPlay);
  const stopBtn = $('castStopBtn'); if (stopBtn) stopBtn.onclick = stop(doCastStop);
  pop.querySelectorAll('[data-cast-dev]').forEach((btn) => { btn.onclick = stop(() => selectCastDevice(btn.dataset.castDev)); });
}

async function refreshCastStatus(loadDevices) {
  S.cast.loading = true; renderCastPop();
  try {
    const st = await call('cast_status');
    if (st) {
      if (S.castOn && S.cast.status) {
        // 流转中由 live 轮询维护播放状态，这里只合并占用锁与设备信息
        S.cast.status = Object.assign({}, S.cast.status, { castLock: st.castLock, deviceName: st.deviceName || S.cast.status.deviceName, deviceId: st.deviceId || S.cast.status.deviceId, volumeFloor: st.volumeFloor, castAllowed: st.castAllowed });
      } else {
        S.cast.status = st;
        S.cast.playing = !!(st.castLock && st.castLock.mine && st.lastCast);
      }
      if (st.castAllowed === false) {
        // 管理员关闭了本账号的流转权限：收起弹层；若在流转中则退出并接回本机（服务端已自动停掉音箱）
        S.cast.msg = '当前账号未开启小爱流转，请联系管理员';
        if (S.cast.open) closeCastPop();
        if (S.castOn) castFallbackToLocal('当前账号未开启小爱流转，已切回本机播放', null);
      }
    }
    if (st && st.loggedIn && loadDevices) {
      try { const d = await call('cast_devices'); S.cast.devices = (d && d.devices) || []; } catch (e) { S.cast.devices = []; }
    }
    if (st && st.deviceName) S.cast.deviceName = st.deviceName;
  } catch (e) {
    S.cast.msg = '读取状态失败：' + errMsg(e);
  }
  S.cast.loading = false; renderCastPop(); updateCastUi();
}

function toggleCastPop() {
  if (S.cast.open) { closeCastPop(); return; }
  if (!castAccountAllowed()) { toast('当前账号未开启小爱流转，请联系管理员'); return; }
  S.cast.open = true; S.cast.msg = '';
  renderCastPop();
  refreshCastStatus(true);
}
function closeCastPop() { S.cast.open = false; renderCastPop(); }

async function selectCastDevice(deviceId) {
  if (!deviceId || S.cast.busy) return;
  const wasCast = S.castOn;
  const idx = S.castIdx;
  const cur = currentTrack();
  S.cast.busy = true; S.cast.msg = wasCast ? '正在切换到新音箱…' : ''; renderCastPop(); updateCastUi();
  try {
    if (wasCast) {
      // 流转中切换音箱：先停掉旧音箱并清掉服务端流转会话（释放占用），否则旧音箱会一直响、新音箱也推不过去
      castStopTimers();
      S.castGen++;
      S.castEndedToken = '';
      S.cast.playing = false;
      S.castSync = castNewSync('', cur ? cur.id : '', cur ? cur.durationMs : 0, false);
      S.castSync.anchored = true;
      try { await call('cast_stop'); } catch (e) {
        S.cast.msg = '无法确认原音箱已停止，本机保持静音；请重试切换音箱';
        if (S.castSync) S.castSync.playing = false;
        castSetPlayingUi(false);
        castStartSync(2000);
        S.cast.busy = false; renderCastPop(); updateCastUi();
        return;
      }
      S.cast.lastCast = null;
      if (S.cast.status) S.cast.status.lastCast = null;
    }
    await call('cast_select_device', { deviceId });
    S.cast.deviceName = '';
    if (wasCast) {
      await refreshCastStatus(true);
      S.cast.busy = false; S.cast.msg = '';
      if (!S.castOn) { renderCastPop(); updateCastUi(); return; }
      if (cur) await castPlayIndex(idx);
      S.cast.busy = false; renderCastPop(); updateCastUi();
      return;
    }
    await refreshCastStatus(true);
  } catch (e) { S.cast.msg = '切换音箱失败：' + errMsg(e); }
  S.cast.busy = false; renderCastPop(); updateCastUi();
}

/** 进入流转模式并把当前曲推送到小爱音箱（本机随即暂停，后续控制都发给音箱） */
async function doCastPlay() {
  if (S.cast.busy) return;
  const t = currentTrack();
  if (!t) { toast('还没有播放中的歌曲，先从曲库点一首歌'); return; }
  const c = S.cast.status || {};
  if (c.configured === false || c.loggedIn === false) { toast('请先到 Web 管理后台「设置 → 小爱音箱」绑定小米账号并选择音箱'); return; }
  if (!S.castOn) {
    const idx = S.queue.findIndex((x) => x.id === t.id);
    S.castIdx = idx >= 0 ? idx : (S.player.queueIdx || 0);
  }
  const wasCast = S.castOn;
  S.cast.busy = true; S.cast.msg = '正在推送到小爱音箱…'; renderCastPop(); updateCastUi();
  if (!wasCast) {
    castEnterMode();
    S.castSync = castNewSync('', t.id, t.durationMs, true);
    castSetPlayingUi(true);
    castPaintProgress();
  }
  const seq = ++S.castPushSeq;
  const gen = S.castGen;
  try {
    const r = await callCastQueueWin(S.castIdx, true);
    if (!S.castOn || gen !== S.castGen || seq !== S.castPushSeq) return;
    S.cast.deviceName = (r && r.deviceName) || S.cast.deviceName || '';
    S.cast.msg = '';
    castAdoptPush(r, t.id, seq);
    castSetPlayingUi(true);
    castPaintProgress();
    castStartSync();
    toast('已流转到 ' + (S.cast.deviceName || '小爱音箱') + (r && r.transcode ? '（已转为 ' + String(r.format).toUpperCase() + '）' : ''));
  } catch (e) {
    if (gen !== S.castGen) return;
    S.cast.msg = '流转失败：' + errMsg(e);
    toast('流转失败：' + errMsg(e));
    if (!wasCast) {
      castLeaveMode();
      pollState();
      renderNowBar();
    } else {
      if (S.castSync) { S.castSync.playing = false; S.castSync.token = ''; }
      castSetPlayingUi(false);
    }
  }
  S.cast.busy = false; renderCastPop(); updateCastUi();
}

async function doCastStop() {
  if (S.cast.busy) return;
  S.cast.busy = true; S.cast.msg = ''; renderCastPop(); updateCastUi();
  await cancelCastToLocal();
  S.cast.busy = false; renderCastPop(); updateCastUi();
}

// ---------------------------------------------------------------- 桌面歌词（独立透明置顶窗口）
function updateDeskLyricBtn() {
  const b = $('npcLyrics');
  if (!b) return;
  const on = !!S.deskLyric.on;
  b.setAttribute('aria-pressed', String(on));
  b.title = on ? '关闭桌面歌词' : '桌面歌词';
  b.setAttribute('aria-label', b.title);
}
async function toggleDeskLyrics() {
  const on = !S.deskLyric.on;
  try {
    if (on) await call('lyrics_show'); else await call('lyrics_hide');
  } catch (e) {
    toast('桌面歌词切换失败：' + errMsg(e));
    return;
  }
  S.deskLyric.on = on;
  updateDeskLyricBtn();
  if (on) {
    tauriEmit('lyrics_reset', 1).catch(() => {});
    pushLyricsState(); setTimeout(pushLyricsState, 250); setTimeout(pushLyricsState, 900);
  }
}
function pushLyricsState() {
  if (!S.deskLyric.on) return;
  try {
    const lines = S.lyric.lines || [];
    const idx = S.lyricIdx;
    const cur = idx >= 0 ? lines[idx] : null;
    const pos = S.castOn ? castPosMs() : (S.player.pos || 0);
    const t = currentTrack();
    tauriEmit('lyrics_state', {
      hasTrack: !!t,
      title: t ? (t.title || '') : '',
      text: cur ? cur.text : (lines.length ? lines[0].text : ''),
      startMs: cur ? Math.round(cur.time * 1000) : 0,
      posMs: Math.round(pos),
      playing: S.castOn ? !!(S.castSync && S.castSync.playing) : !!S.player.playing,
      hasLyric: lines.length > 0,
      loading: S.lyric.lines === null,
    }).catch(() => {});
  } catch (e) { /* ignore */ }
}

// ---------------------------------------------------------------- 歌词
function parseLines(raw) {
  return (raw || []).map((l) => Array.isArray(l) ? { time: (Number(l[0]) || 0) / 1000, text: String(l[1] || ''), trans: '' } : { time: (Number(l.time) || 0) / 1000, text: String(l.text || ''), trans: String(l.trans || '') });
}
function renderLyricsEmpty(icon, title, hint) {
  $('plLyrics').innerHTML = '<div class="lyrics-empty"><span class="empty-ico" aria-hidden="true">' + ICON(icon) + '</span><h3>' + esc(title) + '</h3>' + (hint ? '<p>' + esc(hint) + '</p>' : '') + '</div>';
}
function layoutLyrics() {
  const box = $('plLyrics'); if (!box) return;
  const inner = box.querySelector('.lyrics'); if (!inner) return;
  const pad = Math.max(32, Math.round(box.clientHeight / 2 - 44));
  inner.style.paddingTop = pad + 'px'; inner.style.paddingBottom = pad + 'px';
}
function applyLyrics(lines, t) {
  S.lyric.lines = lines || [];
  S.lyricIdx = -1;
  if (lines === null) { renderLyricsEmpty('note', '正在读取歌词…', ''); pushLyricsState(); return; }
  if (!lines.length) {
    if (t) renderLyricsEmpty('note', '这首歌还没有歌词', '把同名 .lrc 放到歌曲目录里，或等待服务端补全歌词。');
    else renderLyricsEmpty('note', '未在播放', '从列表里选一首歌开始。');
    pushLyricsState();
    return;
  }
  $('plLyrics').innerHTML = '<div class="lyrics">' + lines.map((l) => '<p class="lyric"><span class="lyric__text">' + esc(l.text) + '</span>' + (l.trans ? '<span class="lyric__trans">' + esc(l.trans) + '</span>' : '') + '</p>').join('') + '</div>';
  layoutLyrics();
  updateLyricHighlight(true);
  pushLyricsState();
}
function updateLyricHighlight(force, posSec) {
  const lines = S.lyric.lines;
  const box = $('plLyrics');
  if (!lines || !lines.length || !box) return;
  const t = posSec != null ? posSec : (S.castOn ? castPosMs() / 1000 : (S.player.pos || 0) / 1000);
  let idx = -1;
  for (let i = 0; i < lines.length; i++) { if (lines[i].time <= t + 0.15) idx = i; else break; }
  const changed = idx !== S.lyricIdx;
  if (!force && !changed) return;
  S.lyricIdx = idx;
  if (changed && S.deskLyric.on) pushLyricsState();
  const nodes = box.querySelectorAll('.lyric');
  nodes.forEach((n, i) => { n.classList.toggle('is-active', i === idx); n.classList.toggle('is-past', idx >= 0 && i < idx); });
  const active = idx >= 0 ? nodes[idx] : null;
  if (active && box.clientHeight > 0) {
    const top = active.offsetTop - box.clientHeight / 2 + active.offsetHeight / 2;
    box.scrollTo({ top: Math.max(0, top), behavior: 'smooth' });
  }
}
async function loadLyricsFor(t) {
  if (!t) { applyLyrics([], null); return; }
  const id = t.id;
  applyLyrics(null, t);
  try {
    const r = await call('lyric_get', { trackId: id });
    if (S.lyric.trackId !== id) return;
    S.lyric.none = !!r.none;
    applyLyrics(parseLines(r.lines), t);
  } catch (e) {
    if (S.lyric.trackId !== id) return;
    S.lyric.none = true;
    applyLyrics([], t);
  }
}

// ---------------------------------------------------------------- 播放页 / 面板
function openPlayer() {
  const pv = $('playerView');
  S.playerOpen = true;
  pv.scrollLeft = 0; pv.scrollTop = 0;
  pv.classList.add('is-open'); pv.setAttribute('aria-hidden', 'false');
  document.body.classList.add('player-open');
  layoutLyrics(); updateLyricHighlight(true);
  if (!S.cast.busy) refreshCastStatus(false);
}
function closePlayer() {
  const pv = $('playerView');
  if (!pv || !S.playerOpen) return;
  closeSheet();
  S.playerOpen = false;
  pv.scrollLeft = 0; pv.scrollTop = 0;
  pv.classList.remove('is-open'); pv.setAttribute('aria-hidden', 'true');
  document.body.classList.remove('player-open');
}
function openSheet(kind) {
  S.sheet = kind;
  if (kind === 'queue') renderQueueSheet(); else if (kind === 'info') renderInfoSheet();
  $('plScrim').hidden = false;
  const sheet = $('plSheet'); sheet.classList.add('is-open'); sheet.setAttribute('aria-hidden', 'false');
}
function closeSheet() {
  S.sheet = '';
  const sheet = $('plSheet'); if (sheet) { sheet.classList.remove('is-open'); sheet.setAttribute('aria-hidden', 'true'); }
  const scrim = $('plScrim'); if (scrim) scrim.hidden = true;
}
function renderQueueSheet() {
  $('plSheetTitle').textContent = '播放队列';
  const q = S.queue;
  const body = $('plSheetBody');
  if (!q.length) { body.innerHTML = '<div class="sheet__empty">队列是空的，从列表里点一首歌开始播放。</div>'; return; }
  const cur = S.castOn ? S.castIdx : S.player.queueIdx;
  const list = q.slice(0, 800);
  body.innerHTML = '<p class="sheet__meta num">共 ' + q.length + ' 首' + (q.length > 800 ? '（仅显示前 800 首）' : '') + '</p>'
    + '<div class="q-list" role="list">' + list.map((t, i) => {
      const isCur = i === cur;
      const idx = isCur ? '<span class="bars" aria-hidden="true"><i></i><i></i><i></i></span>' : esc(String(i + 1).padStart(2, '0'));
      return '<button type="button" class="q-item' + (isCur ? ' is-current' : '') + '" data-q="' + i + '" role="listitem" draggable="true" title="拖动可调整播放顺序">'
        + '<span class="q-item__idx num">' + idx + '</span>'
        + '<span class="q-item__text"><span class="q-item__title">' + esc(t.title) + '</span><span class="q-item__sub">' + esc(t.artist || '未知艺术家') + '</span></span>'
        + '<span class="q-item__len num">' + fmtTime((t.durationMs || 0) / 1000) + '</span></button>';
    }).join('') + '</div>';
  requestAnimationFrame(() => { const el = body.querySelector('.q-item.is-current'); if (el) el.scrollIntoView({ block: 'center' }); });
}
function reorderQueue(from, to) {
  if (!(from >= 0) || !(to >= 0) || from === to || from >= S.queue.length || to >= S.queue.length) return;
  const q = S.queue.slice();
  const moved = q.splice(from, 1)[0];
  q.splice(to, 0, moved);
  S.queue = q;
  const adjust = (idx) => {
    if (idx === from) return to;
    if (from < idx && to >= idx) return idx - 1;
    if (from > idx && to <= idx) return idx + 1;
    return idx;
  };
  S.player.queueIdx = adjust(S.player.queueIdx);
  if (S.castOn) S.castIdx = adjust(S.castIdx);
  call('queue_reorder', { from, to }).then(() => pollState()).catch((e) => toast('调整队列失败：' + errMsg(e)));
  renderQueueSheet();
}
function renderInfoSheet() {
  $('plSheetTitle').textContent = '歌曲信息';
  const t = currentTrack();
  if (!t) { $('plSheetBody').innerHTML = '<div class="sheet__empty">还没有播放中的歌曲。</div>'; return; }
  const khz = t.sampleRateHz ? (t.sampleRateHz / 1000).toFixed(t.sampleRateHz % 1000 ? 1 : 0) + ' kHz' : '';
  const rows = [
    ['歌手', t.artist], ['专辑', t.album], ['格式', t.format ? String(t.format).toUpperCase() : ''], ['编码', t.codec ? String(t.codec).toUpperCase() : ''],
    ['采样率', khz], ['位深', t.bitDepth ? t.bitDepth + ' bit' : ''], ['码率', t.bitrateBps ? Math.round(t.bitrateBps / 1000) + ' kbps' : ''],
    ['声道', t.channels ? (t.channels === 1 ? '单声道' : t.channels === 2 ? '立体声' : t.channels + ' 声道') : ''],
    ['文件大小', t.sizeBytes ? fmtSize(t.sizeBytes) : ''], ['发行年份', t.year ? t.year + ' 年' : ''], ['流派', t.genre], ['曲目编号', t.trackNo ? String(t.trackNo) : ''],
  ].filter((r) => r[1]);
  $('plSheetBody').innerHTML = '<div class="info">' + rows.map((r) => '<div class="info__row"><span class="info__k">' + esc(r[0]) + '</span><span class="info__v">' + esc(r[1]) + '</span></div>').join('') + '</div>';
}

// ---------------------------------------------------------------- 更新检查
async function checkUpdate() {
  if (S.update.busy) return;
  S.update = { busy: true, ok: true, msg: '正在检查更新…', url: '', version: '', sha256: '', latest: '', phase: 'idle', progress: 0, total: 0, path: '' };
  if (S.view === 'settings') renderSettings();
  try {
    const r = await call('check_update');
    if (r.available) {
      S.update = { busy: false, ok: true, msg: '发现新版本 ' + (r.version || ''), url: r.url || '', version: r.version || '', sha256: r.sha256 || '', latest: r.latest || r.version || '', phase: 'idle', progress: 0, total: 0, path: '' };
      toast('发现新版本 ' + (r.version || ''));
    } else {
      S.update = { busy: false, ok: true, msg: '已是最新版本' + (r.current ? '（' + r.current + '）' : ''), url: '', version: '', sha256: '', latest: r.latest || '', phase: 'idle', progress: 0, total: 0, path: '' };
      toast('已是最新版本');
    }
  } catch (e) {
    S.update = { busy: false, ok: false, msg: '检查失败：' + errMsg(e), url: '', version: '', sha256: '', latest: '', phase: 'idle', progress: 0, total: 0, path: '' };
    toast('检查更新失败：' + errMsg(e));
  }
  if (S.view === 'settings') renderSettings();
}
async function installUpdate() {
  const u = S.update;
  if (!u.url || u.phase === 'downloading' || u.phase === 'installing') return;
  if (u.phase === 'downloaded' && u.path) { await launchUpdateInstaller(u.path); return; }
  u.phase = 'downloading'; u.progress = 0; u.total = 0; u.msg = '正在下载更新…';
  if (S.view === 'settings') renderSettings();
  try {
    const path = await call('update_download', { url: u.url, version: u.version || '', sha256: u.sha256 || '' });
    u.phase = 'downloaded'; u.path = path; u.msg = '更新包已下载并校验通过';
    if (S.view === 'settings') renderSettings();
    await launchUpdateInstaller(path);
  } catch (e) {
    u.phase = 'idle'; u.msg = '下载更新失败：' + errMsg(e);
    if (S.view === 'settings') renderSettings();
    toast(u.msg);
  }
}
async function launchUpdateInstaller(path) {
  const u = S.update;
  u.phase = 'installing'; u.msg = '正在启动安装程序，应用即将重启完成更新…';
  if (S.view === 'settings') renderSettings();
  try { await call('update_install', { path }); }
  catch (e) { u.phase = 'downloaded'; u.msg = '启动安装程序失败：' + errMsg(e); if (S.view === 'settings') renderSettings(); toast(u.msg); }
}

// ---------------------------------------------------------------- 事件绑定
function bindEvents() {
  $('loginForm').addEventListener('submit', doLogin);
  $('tabPwd').onclick = () => switchLoginTab('password');
  $('tabQr').onclick = () => switchLoginTab('qr');
  $('loginQrRefresh').onclick = () => startQr();
  $('loginDiscover').onclick = doDiscover;
  $('loginDiscoverList').addEventListener('click', (e) => { const b = e.target.closest('[data-host]'); if (b) { $('loginHost').value = b.dataset.host; setLoginErr(''); } });

  document.querySelectorAll('#nav .nav-item').forEach((b) => { b.onclick = () => setView(b.dataset.view); });
  $('railAlbumsMore').onclick = () => setView('albums');

  $('userBtn').onclick = (e) => { e.stopPropagation(); $('userMenu').classList.toggle('hidden'); $('userBtn').setAttribute('aria-expanded', String(!$('userMenu').classList.contains('hidden'))); };
  document.addEventListener('click', (e) => { if (!e.target.closest('.user-wrap')) $('userMenu').classList.add('hidden'); if (S.cast.open && !e.target.closest('.cast-wrap')) closeCastPop(); });
  $('userMenu').addEventListener('click', (e) => {
    const m = e.target.closest('[data-menu]'); if (!m) return;
    $('userMenu').classList.add('hidden');
    if (m.dataset.menu === 'settings') setView('settings');
    else if (m.dataset.menu === 'logout') doLogout();
  });

  $('searchInput').addEventListener('input', onSearchInput);
  document.addEventListener('keydown', (e) => {
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') { e.preventDefault(); $('searchInput').focus(); $('searchInput').select(); }
    if (e.key === 'Escape') {
      if (S.sheet) closeSheet();
      else if (S.cast.open) closeCastPop();
      else if (S.playerOpen) closePlayer();
      else if (!$('userMenu').classList.contains('hidden')) $('userMenu').classList.add('hidden');
    }
  });

  const openers = [$('pbOpen')].filter(Boolean);
  openers.forEach((el) => { el.onclick = openPlayer; });
  $('playerClose').onclick = closePlayer;
  $('plScrim').onclick = closeSheet;
  $('plSheetClose').onclick = closeSheet;
  $('npcPrev').onclick = prevTrack; $('plPrev').onclick = prevTrack;
  $('npcNext').onclick = nextTrack; $('plNext').onclick = nextTrack;
  $('npcPlay').onclick = togglePlay; $('plPlay').onclick = togglePlay;
  $('npcRepeat').onclick = cyclePlayMode; $('plMode').onclick = cyclePlayMode;
  $('npcFav').onclick = () => { const t = currentTrack(); if (t) toggleFav(t.id); };
  $('plFavBtn').onclick = () => { const t = currentTrack(); if (t) toggleFav(t.id); };
  $('npcQueue').onclick = () => openSheet('queue');
  const lyrBtn = $('npcLyrics'); if (lyrBtn) lyrBtn.onclick = toggleDeskLyrics;
  const castBtn = $('npcCast'); if (castBtn) castBtn.onclick = (e) => { e.stopPropagation(); toggleCastPop(); };
  const plCast = $('plCastBtn'); if (plCast) plCast.onclick = (e) => { e.stopPropagation(); toggleCastQuick(); };
  $('plQueue').onclick = () => openSheet('queue');
  $('plInfoBtn').onclick = () => openSheet('info');
  $('btnVol').onclick = toggleMute; $('plMute').onclick = toggleMute;
  ['volume', 'npVol'].forEach((id) => {
    const el = $(id); if (!el) return;
    el.addEventListener('input', () => setVolumePct(el.value));
    el.addEventListener('change', () => { if (S.castOn) castSetVolume(el.value, true); });
  });

  const prog = $('plProgress');
  const pbProg = $('pbProgress');
  [prog, pbProg].forEach((el) => {
    if (!el) return;
    el.addEventListener('input', () => {
      if (S.castOn) { S.seeking = false; castPaintProgress(); return; } // 流转模式暂不支持拖动进度
      S.seeking = true; S.seekRatio = Number(el.value) / 1000; el.style.setProperty('--pct', (S.seekRatio * 100).toFixed(1) + '%'); updateProgress();
    });
  });
  const commitSeek = async () => {
    if (!S.seeking) return;
    const ratio = S.seekRatio;
    S.seeking = false;
    if (S.castOn) { toast('小爱音箱播放时暂不支持拖动进度'); castPaintProgress(); return; }
    const dur = S.player.dur || 0;
    if (!dur) return;
    try { await call('player_seek', { ms: Math.round(ratio * dur) }); }
    catch (e) { toast(errMsg(e) || '当前音频格式不支持拖动进度'); }
    pollState();
  };
  [prog, pbProg].forEach((el) => {
    if (!el) return;
    el.addEventListener('change', commitSeek);
    el.addEventListener('pointerup', commitSeek);
  });

  // 无边框窗口控制
  document.querySelectorAll('[data-win]').forEach((btn) => {
    btn.addEventListener('click', (e) => {
      e.stopPropagation();
      const act = btn.dataset.win;
      if (act === 'mini') { setMini(true); return; }
      call(act === 'min' ? 'win_minimize' : act === 'max' ? 'win_toggle_maximize' : 'win_close').catch(() => {});
    });
  });
  // 精简模式迷你条
  const miniPlay = $('miniPlay'); if (miniPlay) miniPlay.onclick = (e) => { e.stopPropagation(); togglePlay(); };
  const miniPrev = $('miniPrev'); if (miniPrev) miniPrev.onclick = (e) => { e.stopPropagation(); prevTrack(); };
  const miniNext = $('miniNext'); if (miniNext) miniNext.onclick = (e) => { e.stopPropagation(); nextTrack(); };
  const miniRestore = $('miniRestore'); if (miniRestore) miniRestore.onclick = (e) => { e.stopPropagation(); setMini(false); };
  // 单次按住拖动由 data-tauri-drag-region 内置处理；start_dragging 会吃掉 dblclick，这里自行判定双击 → 最大化/还原
  let lastDragDown = 0;
  [document.querySelector('.top'), document.querySelector('.rail .logo'), document.querySelector('.login__hero'), document.querySelector('.player__top'), document.querySelector('.minibar')].filter(Boolean).forEach((zone) => {
    zone.addEventListener('mousedown', (e) => {
      if (e.button !== 0) return;
      if (e.target.closest('button, input, a, select, textarea, label, [role="menu"]')) return;
      const now = Date.now();
      if (now - lastDragDown < 380) {
        lastDragDown = 0;
        e.stopPropagation();
        e.preventDefault();
        if (S.mini) setMini(false); else call('win_toggle_maximize').catch(() => {});
        return;
      }
      lastDragDown = now;
    });
  });

  // 队列拖拽排序
  const qBody = $('plSheetBody');
  if (qBody) {
    let dragFrom = null;
    qBody.addEventListener('dragstart', (e) => {
      const it = e.target.closest('.q-item'); if (!it) return;
      dragFrom = Number(it.dataset.q);
      it.classList.add('is-drag');
      try { e.dataTransfer.effectAllowed = 'move'; e.dataTransfer.setData('text/plain', String(dragFrom)); } catch (err) { /* ignore */ }
    });
    qBody.addEventListener('dragover', (e) => {
      const it = e.target.closest('.q-item'); if (!it || dragFrom == null) return;
      e.preventDefault();
      try { e.dataTransfer.dropEffect = 'move'; } catch (err) { /* ignore */ }
      qBody.querySelectorAll('.q-item.is-over').forEach((x) => x.classList.remove('is-over'));
      if (Number(it.dataset.q) !== dragFrom) it.classList.add('is-over');
    });
    qBody.addEventListener('drop', (e) => {
      const it = e.target.closest('.q-item'); if (!it || dragFrom == null) return;
      e.preventDefault();
      const to = Number(it.dataset.q);
      const from = dragFrom; dragFrom = null;
      reorderQueue(from, to);
    });
    qBody.addEventListener('dragend', () => {
      dragFrom = null;
      qBody.querySelectorAll('.q-item.is-drag, .q-item.is-over').forEach((x) => x.classList.remove('is-drag', 'is-over'));
    });
  }

  document.addEventListener('click', (e) => {
    const t = e.target;
    const hit = (sel) => t.closest(sel);
    let el;
    if ((el = hit('[data-back]'))) { setView(el.dataset.back); return; }
    if ((el = hit('[data-more]'))) { const st = $('content').scrollTop; S.listLimit += PAGE_ROWS; S.gridLimit += PAGE_GRID; renderView(); $('content').scrollTop = st; return; }
    if ((el = hit('[data-goto]'))) { setView(el.dataset.goto); return; }
    if ((el = hit('[data-roam]'))) { shuffleAll(S.tracks); return; }
    if ((el = hit('[data-continue]'))) { if (S.history.length) playListAt(S.history.slice(), 0); return; }
    if ((el = hit('[data-rec-play]'))) { const l = (S.recommend && S.recommend.length) ? S.recommend.slice() : S.tracks.slice(); if (l.length) playListAt(l, 0); return; }
    if ((el = hit('[data-recent]'))) { const i = Number(el.dataset.recent); if (S.history[i]) playListAt(S.history.slice(), i); return; }
    if ((el = hit('[data-playall]'))) { playListAt(trackList(), 0); return; }
    if ((el = hit('[data-play]'))) { const tr = el.closest('tr.trk'); if (tr) playRow(Number(tr.dataset.idx)); return; }
    if ((el = hit('[data-fav]'))) { e.stopPropagation(); toggleFav(el.dataset.fav); return; }
    if ((el = hit('[data-check]'))) { e.stopPropagation(); toggleSel(el.dataset.check); return; }
    if ((el = hit('[data-selall]'))) {
      const list = trackList();
      const all = list.length > 0 && list.every((t) => S.sel.has(t.id));
      if (all) list.forEach((t) => S.sel.delete(t.id)); else list.forEach((t) => S.sel.add(t.id));
      updateSelUi(); return;
    }
    if ((el = hit('[data-sel-play]'))) { const list = selTracks(); if (list.length) { playListAt(list, 0); clearSel(); } return; }
    if ((el = hit('[data-sel-add]'))) { const list = selTracks(); if (list.length) openPlaylistPicker(list.map((t) => t.id), ''); return; }
    if ((el = hit('[data-sel-clear]'))) { clearSel(); return; }
    if ((el = hit('[data-pl-add]'))) { e.stopPropagation(); openPlaylistPicker(el.dataset.plAdd, el.dataset.title || ''); return; }
    if ((el = hit('[data-pl-remove]'))) { e.stopPropagation(); removeFromPlaylist(S.currentPlaylistId, el.dataset.plRemove); return; }
    if ((el = hit('[data-pl-new]'))) { createPlaylistFlow(); return; }
    if ((el = hit('[data-pl-del]'))) { deletePlaylistFlow(S.currentPlaylistId); return; }
    if ((el = hit('[data-album]'))) { openAlbum(el.dataset.album); return; }
    if ((el = hit('[data-artist]'))) { openArtist(el.dataset.artist, el.dataset.name || ''); return; }
    if ((el = hit('[data-playlist]'))) { openPlaylist(el.dataset.playlist); return; }
    if ((el = hit('[data-q]'))) { const i = Number(el.dataset.q); if (S.castOn) { if (i >= 0 && i < S.queue.length) castPlayIndex(i); return; } if (i >= 0 && i < S.queue.length) call('player_jump', { idx: i }).catch(() => {}); return; }
    if ((el = hit('tr.trk')) && !t.closest('button')) { playRow(Number(el.dataset.idx)); return; }
  });
}

// ---------------------------------------------------------------- 启动
async function boot() {
  bindEvents();
  resetPlayerUi();
  syncVolumeUi(0.8);
  try { await listen('toast', (ev) => toast(ev.payload)); } catch (e) { /* ignore */ }
  try { await listen('player', () => { pollState(); }); } catch (e) { /* ignore */ }
  try {
    await listen('tray_action', (ev) => {
      const act = ev && ev.payload;
      if (act === 'toggle') togglePlay();
      else if (act === 'prev') prevTrack();
      else if (act === 'next') nextTrack();
      else if (act === 'lyrics') toggleDeskLyrics();
      else if (act === 'show') { if (S.mini) setMini(false); pollState(); }
    });
  } catch (e) { /* ignore */ }
  try {
    await listen('media_key', (ev) => {
      const act = ev && ev.payload;
      if (act === 'toggle') togglePlay();
      else if (act === 'play') { if (S.castOn) castSetPlaying(true); else if (!S.player.playing) togglePlay(); }
      else if (act === 'pause') { if (S.castOn) castSetPlaying(false); else if (S.player.playing) togglePlay(); }
      else if (act === 'next') nextTrack();
      else if (act === 'prev') prevTrack();
      else if (act === 'stop') { const playing = S.castOn ? !!(S.castSync && S.castSync.playing) : !!S.player.playing; if (playing) togglePlay(); }
    });
  } catch (e) { /* ignore */ }
  try {
    await listen('update_progress', (ev) => {
      const p = ev && ev.payload; if (!p) return;
      const u = S.update;
      if (u.phase !== 'downloading') return;
      u.progress = p.done || 0; u.total = p.total || 0;
      const bar = $('setUpdateProgBar'), txt = $('setUpdateProg');
      if (bar && u.total) bar.style.width = Math.min(100, Math.round(u.progress / u.total * 100)) + '%';
      if (txt) txt.textContent = u.total ? (Math.round(u.progress / u.total * 100) + '% · ' + fmtSize(u.progress) + ' / ' + fmtSize(u.total)) : ('已下载 ' + fmtSize(u.progress));
    });
  } catch (e) { /* ignore */ }
  try {
    await listen('lyrics_cmd', async (ev) => {
      const cmd = ev && ev.payload;
      if (cmd === 'prev') prevTrack();
      else if (cmd === 'next') nextTrack();
      else if (cmd === 'toggle') togglePlay();
      else if (cmd === 'ready') pushLyricsState();
      else if (cmd === 'rewind' || cmd === 'forward') {
        if (S.castOn) { toast('流转到小爱音箱时暂不支持快进快退'); return; }
        const dur = S.player.dur || 0;
        if (!dur) return;
        const target = Math.max(0, Math.min(dur, (S.player.pos || 0) + (cmd === 'forward' ? 5000 : -5000)));
        try { await call('player_seek', { ms: target }); pollState(); pushLyricsState(); } catch (e) { toast(errMsg(e)); }
      } else if (cmd === 'close') {
        if (S.deskLyric.on) { S.deskLyric.on = false; call('lyrics_hide').catch(() => {}); updateDeskLyricBtn(); }
      } else if (cmd === 'locked') {
        toast('桌面歌词已锁定，鼠标可穿透操作；再次点击底栏「词」按钮可关闭');
      }
    });
  } catch (e) { /* ignore */ }
  let b;
  try { b = await call('app_boot'); } catch (e) { b = { version: '', loggedIn: false, error: errMsg(e) }; }
  S.version = '';
  try { S.version = await call('app_version'); } catch (e) { /* ignore */ }

  S.login.host = b.host || (() => { try { return localStorage.getItem('qn_host') || ''; } catch (e) { return ''; } })();
  if (b.loggedIn) onLoggedIn(b); else showLogin(b.error || '');
  setInterval(pollState, 250);
  setInterval(() => { if (S.loggedIn) syncMediaMeta(); }, 2000);
  // 播放页打开时低频同步小爱音箱流转状态，避免图标与实际状态不一致
  setInterval(() => { if (S.loggedIn && S.playerOpen && !S.cast.busy && !S.cast.open) refreshCastStatus(false); }, 15000);
  // 桌面歌词打开时定期推送最新歌词/进度
  setInterval(() => { if (S.deskLyric.on) pushLyricsState(); }, 500);
}

boot();
})();
