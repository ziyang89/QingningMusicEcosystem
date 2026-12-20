/* 小橙音乐 Web 端：原生 JS 单页，零依赖 */
(function () {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const TOKEN_KEY = 'xc_token';
  const ICON = (name, cls) => '<svg class="icon' + (cls ? ' ' + cls : '') + '" aria-hidden="true"><use href="#i-' + name + '"/></svg>';

  /* 8 组封面配色，与青柠客户端 CoverSeed / AlbumArt 占位色板同源： [深色, 中间色, 强调色] */
  const PALETTES = [
    ['#3B2230', '#7C2233', '#FF9AAA'],
    ['#1E2A22', '#2F5E4A', '#A9D8C7'],
    ['#23202E', '#3C3556', '#B9A7FF'],
    ['#2B2118', '#5E3F22', '#F0C6A8'],
    ['#1B2430', '#2C4658', '#8FD3E8'],
    ['#2A1F1C', '#5E332B', '#FFB08A'],
    ['#20222B', '#3A3F52', '#A8B6D8'],
    ['#1E2118', '#3F4A2A', '#D7E39A'],
  ];
  const DEFAULT_AMBIENT = [[124, 34, 51], [84, 44, 78]];

  const state = {
    token: localStorage.getItem(TOKEN_KEY) || '',
    user: null,
    view: 'home',
    viewTracks: [],
    tracks: [],
    page: 1,
    total: 0,
    loading: false,
    queue: [],
    qIndex: -1,
    playing: false,
    favs: new Set(),
    scanning: false,
    searchTracks: [],
    playMode: 'list',
    lyrics: [],
    lyricIndex: -1,
    lyricsCache: new Map(),
    playerOpen: false,
    sheet: '',
    transcodeTried: '',
  };

  const audio = $('audio');

  // ------------------------------------------------------------ helpers
  function esc(s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  }
  function fmtTime(sec) {
    if (!isFinite(sec) || sec < 0) sec = 0;
    sec = Math.floor(sec);
    const m = Math.floor(sec / 60), s = sec % 60;
    return m + ':' + (s < 10 ? '0' : '') + s;
  }
  function fmtLong(ms) {
    const sec = Math.round(ms / 1000);
    if (sec < 60) return Math.max(1, sec) + ' 秒';
    const m = Math.round(ms / 60000);
    if (m < 60) return m + ' 分钟';
    return Math.floor(m / 60) + ' 小时 ' + (m % 60) + ' 分';
  }
  let toastTimer = null;
  function toast(msg) {
    const el = $('toast');
    el.textContent = msg;
    el.classList.remove('hidden');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => el.classList.add('hidden'), 3200);
  }

  async function api(path, opts) {
    opts = opts || {};
    const headers = Object.assign({ 'Content-Type': 'application/json' }, opts.headers || {});
    if (state.token) headers['Authorization'] = 'Bearer ' + state.token;
    const res = await fetch(path, { method: opts.method || 'GET', headers, body: opts.body ? JSON.stringify(opts.body) : undefined });
    let json = null;
    try { json = await res.json(); } catch (e) { /* ignore */ }
    if (!res.ok || !json || json.code !== 0) {
      const msg = (json && json.msg) || ('请求失败，HTTP ' + res.status);
      if (res.status === 401 && state.token) logout(true);
      throw new Error(msg);
    }
    return json.data;
  }

  function coverUrl(t, size) {
    if (!t || !t.coverId) return '';
    return '/api/v1/cover/' + encodeURIComponent(t.coverId) + '?size=' + (size || 96) + (state.token ? '&token=' + encodeURIComponent(state.token) : '');
  }
  function streamUrl(t) {
    return t.streamUri + '?token=' + encodeURIComponent(state.token);
  }
  function transcodeUrl(t) {
    return '/api/v1/transcode/' + encodeURIComponent(t.id) + '?codec=mp3&bitrate=320&token=' + encodeURIComponent(state.token);
  }
  function currentTrack() {
    return state.queue[state.qIndex] || null;
  }
  function isCurrentTrack(id) {
    const cur = state.queue[state.qIndex];
    return !!(cur && cur.id === id);
  }
  function fmtSize(bytes) {
    if (!bytes) return '';
    const mb = bytes / 1048576;
    return mb >= 1024 ? (mb / 1024).toFixed(2) + ' GB' : mb.toFixed(1) + ' MB';
  }

  // ------------------------------------------------------------ procedural covers & ambient light
  function hashStr(s) {
    s = String(s == null ? '' : s);
    let h = 0;
    for (let i = 0; i < s.length; i++) h = ((h << 5) - h + s.charCodeAt(i)) | 0;
    return Math.abs(h);
  }
  function paletteFor(seed) {
    return PALETTES[hashStr(seed) % PALETTES.length];
  }
  function hexToRgb(hex) {
    const n = parseInt(hex.slice(1), 16);
    return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
  }
  function rgba(hex, a) {
    const c = hexToRgb(hex);
    return 'rgba(' + c[0] + ', ' + c[1] + ', ' + c[2] + ', ' + a + ')';
  }
  function seedOf(item) {
    return (item && (item.album || item.name || item.title || item.id)) || '';
  }
  function genVars(p) {
    return '--a:' + p[1] + ';--b:' + p[0] + ';--c1:' + rgba(p[2], 0.34) + ';--c2:' + rgba(p[2], 0.20) + ';';
  }
  function artHtml(item, cls, size, seed) {
    const u = coverUrl(item, size);
    if (u) return '<span class="art ' + cls + '"><img loading="lazy" decoding="async" src="' + esc(u) + '" alt=""></span>';
    const p = paletteFor(seed || seedOf(item));
    return '<span class="art art--gen ' + cls + '" style="' + genVars(p) + '" aria-hidden="true"></span>';
  }
  function applyArt(el, item, size) {
    const u = coverUrl(item, size);
    el.classList.remove('art--gen');
    el.removeAttribute('style');
    if (u) {
      el.innerHTML = '<img loading="lazy" decoding="async" src="' + esc(u) + '" alt="">';
      return;
    }
    const p = paletteFor(seedOf(item) || 'default');
    el.classList.add('art--gen');
    el.setAttribute('style', genVars(p));
    el.innerHTML = '';
  }

  function rgbTriplet(c) { return c[0] + ', ' + c[1] + ', ' + c[2]; }
  function setAmbient(primary, second) {
    const root = document.documentElement;
    root.style.setProperty('--ambient', rgbTriplet(primary));
    root.style.setProperty('--ambient-2', rgbTriplet(second));
  }
  function shiftSecond(c) {
    return [
      Math.round(Math.min(255, c[0] * 0.72 + 26)),
      Math.round(Math.min(255, c[1] * 0.66 + 23)),
      Math.round(Math.min(255, c[2] * 0.86 + 36)),
    ];
  }
  function resetAmbient() { setAmbient(DEFAULT_AMBIENT[0], DEFAULT_AMBIENT[1]); }
  function paletteAmbient(seed) {
    const p = paletteFor(seed);
    const primary = hexToRgb(p[1]);
    setAmbient(primary, shiftSecond(hexToRgb(p[2])));
  }
  /* 从封面取「氛围色」：按饱和度平方加权的主色，饱和度托底、明度压到 0.36（同 CoverSeed.kt） */
  function sampleCover(url) {
    return new Promise((resolve) => {
      const img = new Image();
      img.onload = () => {
        try {
          const n = 28;
          const c = document.createElement('canvas');
          c.width = n; c.height = n;
          const ctx = c.getContext('2d', { willReadFrequently: true });
          ctx.drawImage(img, 0, 0, n, n);
          const d = ctx.getImageData(0, 0, n, n).data;
          let wr = 0, wg = 0, wb = 0, ws = 0;
          for (let y = 0; y < n; y += 2) {
            for (let x = 0; x < n; x += 2) {
              const i = (y * n + x) * 4;
              const r = d[i], g = d[i + 1], b = d[i + 2], a = d[i + 3];
              if (a < 200) continue;
              const mx = Math.max(r, g, b) / 255, mn = Math.min(r, g, b) / 255;
              const v = mx, s = mx === 0 ? 0 : (mx - mn) / mx;
              if (v < 0.10 || v > 0.97) continue;
              const w = (s * s + 0.02) * (1 - Math.abs(v - 0.62));
              if (w <= 0) continue;
              wr += r * w; wg += g * w; wb += b * w; ws += w;
            }
          }
          if (ws <= 0) { resolve(null); return; }
          const r = wr / ws, g = wg / ws, b = wb / ws;
          const mx = Math.max(r, g, b), mn = Math.min(r, g, b), dd = mx - mn;
          const v0 = mx / 255, s0 = mx === 0 ? 0 : dd / mx;
          let h = 0;
          if (dd !== 0) {
            if (mx === r) h = ((g - b) / dd) % 6;
            else if (mx === g) h = (b - r) / dd + 2;
            else h = (r - g) / dd + 4;
            h /= 6;
            if (h < 0) h += 1;
          }
          const s1 = Math.min(0.72, Math.max(0.38, s0 * 1.12));
          const v1 = 0.36;
          const hi = Math.floor(h * 6), f = h * 6 - hi;
          const p1 = v1 * (1 - s1), q1 = v1 * (1 - f * s1), t1 = v1 * (1 - (1 - f) * s1);
          let rr, gg, bb;
          switch (hi % 6) {
            case 0: rr = v1; gg = t1; bb = p1; break;
            case 1: rr = q1; gg = v1; bb = p1; break;
            case 2: rr = p1; gg = v1; bb = t1; break;
            case 3: rr = p1; gg = q1; bb = v1; break;
            case 4: rr = t1; gg = p1; bb = v1; break;
            default: rr = v1; gg = p1; bb = q1;
          }
          resolve([Math.round(rr * 255), Math.round(gg * 255), Math.round(bb * 255)]);
        } catch (e) { resolve(null); }
      };
      img.onerror = () => resolve(null);
      img.src = url;
    });
  }
  function updateAmbientFor(t) {
    if (!t) { resetAmbient(); return; }
    const u = coverUrl(t, 64);
    const fallback = () => paletteAmbient(seedOf(t));
    if (!u) { fallback(); return; }
    sampleCover(u).then((c) => { if (c) setAmbient(c, shiftSecond(c)); else fallback(); });
  }

  // ------------------------------------------------------------ player page (播放页)
  const PLAY_MODES = [
    { id: 'list', icon: 'repeat', label: '列表循环' },
    { id: 'one', icon: 'repeat-one', label: '单曲循环' },
    { id: 'shuffle', icon: 'shuffle', label: '随机播放' },
  ];

  /* LRC 解析：一行多时间戳、同时间戳第二行作译文、行内 \\u2009 分隔译文（QQ 音乐格式） */
  function parseLrc(raw) {
    const out = [];
    const lines = String(raw || '').split(/\r?\n/);
    const tagRe = /\[(\d{1,3}):(\d{1,2}(?:[.:]\d{1,3})?)\]/g;
    for (const ln of lines) {
      const tags = [];
      let m;
      tagRe.lastIndex = 0;
      while ((m = tagRe.exec(ln))) tags.push(m);
      if (!tags.length) continue;
      const text = ln.replace(tagRe, '').trim();
      if (!text) continue;
      for (const tg of tags) {
        const mm = Number(tg[1]);
        const ss = Number(String(tg[2]).replace(':', '.'));
        out.push({ time: mm * 60 + ss, text });
      }
    }
    out.sort((a, b) => a.time - b.time);
    const merged = [];
    for (const e of out) {
      let text = e.text;
      let trans = '';
      const parts = text.split('\u2009');
      if (parts.length > 1) { text = parts[0].trim(); trans = parts.slice(1).join(' ').trim(); }
      const prev = merged[merged.length - 1];
      if (prev && Math.abs(prev.time - e.time) < 0.012 && !prev.trans && !trans) { prev.trans = text; continue; }
      merged.push({ time: e.time, text, trans });
    }
    return merged;
  }

  function renderLyricsEmpty(icon, title, hint) {
    $('plLyrics').innerHTML = '<div class="lyrics-empty"><span class="empty__icon" aria-hidden="true">' + ICON(icon) + '</span>'
      + '<p class="empty__title">' + esc(title) + '</p>' + (hint ? '<p class="empty__hint">' + esc(hint) + '</p>' : '') + '</div>';
  }

  function layoutLyrics() {
    const box = $('plLyrics');
    const inner = box.querySelector('.lyrics');
    if (!inner) return;
    const pad = Math.max(32, Math.round(box.clientHeight / 2 - 44));
    inner.style.paddingTop = pad + 'px';
    inner.style.paddingBottom = pad + 'px';
  }

  function applyLyrics(lines, t) {
    state.lyrics = lines || [];
    state.lyricIndex = -1;
    if (lines === null) {
      renderLyricsEmpty('note', '正在读取歌词…', '');
      return;
    }
    if (!lines.length) {
      if (t) renderLyricsEmpty('note', '这首歌还没有歌词', '把同名 .lrc 文件放到歌曲目录里，重新扫描后即可显示。');
      else renderLyricsEmpty('note', '未在播放', '从列表里选一首歌开始。');
      return;
    }
    $('plLyrics').innerHTML = '<div class="lyrics">' + lines.map((l) =>
      '<p class="lyric"><span class="lyric__text">' + esc(l.text) + '</span>'
      + (l.trans ? '<span class="lyric__trans">' + esc(l.trans) + '</span>' : '') + '</p>'
    ).join('') + '</div>';
    layoutLyrics();
    updateLyricHighlight(true);
  }

  function updateLyricHighlight(force) {
    const lines = state.lyrics;
    const box = $('plLyrics');
    if (!lines || !lines.length) return;
    const t = audio.currentTime || 0;
    let idx = -1;
    for (let i = 0; i < lines.length; i++) {
      if (lines[i].time <= t + 0.15) idx = i; else break;
    }
    if (!force && idx === state.lyricIndex) return;
    state.lyricIndex = idx;
    const nodes = box.querySelectorAll('.lyric');
    nodes.forEach((n, i) => {
      n.classList.toggle('is-active', i === idx);
      n.classList.toggle('is-past', idx >= 0 && i < idx);
    });
    const active = idx >= 0 ? nodes[idx] : null;
    if (active && box.clientHeight > 0) {
      const top = active.offsetTop - box.clientHeight / 2 + active.offsetHeight / 2;
      const smooth = !window.matchMedia('(prefers-reduced-motion: reduce)').matches;
      box.scrollTo({ top: Math.max(0, top), behavior: smooth ? 'smooth' : 'auto' });
    }
  }

  async function loadLyricsFor(t) {
    if (!t) { applyLyrics([], null); return; }
    const id = t.id;
    state.lyrics = [];
    if (state.lyricsCache.has(id)) {
      if (isCurrentTrack(id)) applyLyrics(state.lyricsCache.get(id), t);
      return;
    }
    applyLyrics(null, t);
    try {
      const d = await api('/api/v1/lyrics/' + encodeURIComponent(id));
      const parsed = parseLrc(d && d.content);
      state.lyricsCache.set(id, parsed);
      if (isCurrentTrack(id)) applyLyrics(parsed, t);
    } catch (e) {
      state.lyricsCache.set(id, []);
      if (isCurrentTrack(id)) applyLyrics([], t);
    }
  }

  function paintFav(btn, on, isPlayer) {
    btn.setAttribute('aria-pressed', String(on));
    btn.title = on ? '取消收藏' : '收藏';
    btn.innerHTML = ICON(on ? 'heart-fill' : 'heart');
    if (isPlayer) {
      btn.setAttribute('aria-label', on ? '取消收藏当前歌曲' : '收藏当前歌曲');
      return;
    }
    const label = btn.getAttribute('aria-label') || '';
    btn.setAttribute('aria-label', on ? label.replace(/^收藏 /, '取消收藏 ') : label.replace(/^取消收藏 /, '收藏 '));
  }

  function syncPlayerFav(t) {
    const btn = $('plFavBtn');
    const on = !!(t && state.favs.has(t.id));
    btn.disabled = !t;
    paintFav(btn, on, true);
    if (!t) btn.title = '收藏';
  }

  function applyPlayerTrack(t) {
    const pv = $('playerView');
    if (t) {
      $('plTitle').textContent = t.title;
      $('plSub').innerHTML = '<span>' + esc(t.artist) + '</span>' + (t.album ? '<span>' + esc(t.album) + '</span>' : '');
      applyArt($('plArt'), t, 640);
      const u = coverUrl(t, 640);
      if (u) pv.style.setProperty('--pl-cover', 'url("' + u.replace(/"/g, '%22') + '")');
      else pv.style.removeProperty('--pl-cover');
    } else {
      $('plTitle').textContent = '未在播放';
      $('plSub').innerHTML = '<span>从列表里选一首歌开始</span>';
      applyArt($('plArt'), null, 640);
      pv.style.removeProperty('--pl-cover');
    }
    syncPlayerFav(t);
    $('plInfoBtn').disabled = !t;
    layoutLyrics();
    updateLyricHighlight(true);
  }

  function setPlayMode(id) {
    const m = PLAY_MODES.find((x) => x.id === id) || PLAY_MODES[0];
    state.playMode = m.id;
    const btn = $('plMode');
    if (!btn) return;
    btn.innerHTML = ICON(m.icon);
    btn.setAttribute('aria-label', m.label);
    btn.title = m.label;
  }
  function cyclePlayMode() {
    const i = PLAY_MODES.findIndex((x) => x.id === state.playMode);
    const m = PLAY_MODES[(i + 1) % PLAY_MODES.length];
    setPlayMode(m.id);
    toast('播放模式：' + m.label);
  }

  function renderQueueSheet() {
    $('plSheetTitle').textContent = '播放队列';
    const q = state.queue;
    if (!q.length) {
      $('plSheetBody').innerHTML = '<div class="sheet__empty">队列是空的，从列表里点一首歌开始播放。</div>';
      return;
    }
    $('plSheetBody').innerHTML = '<p class="sheet__meta num">共 ' + q.length + ' 首</p><ol class="q-list">' + q.map((t, i) => {
      const cur = i === state.qIndex;
      const idx = cur ? '<span class="track__eq" aria-hidden="true"><i></i><i></i><i></i></span>' : esc(String(i + 1).padStart(2, '0'));
      return '<li><button type="button" class="q-item' + (cur ? ' is-current' : '') + '" data-q="' + i + '">'
        + '<span class="q-item__idx num">' + idx + '</span>'
        + '<span class="q-item__text"><span class="q-item__title">' + esc(t.title) + '</span><span class="q-item__sub">' + esc(t.artist) + '</span></span>'
        + '<span class="q-item__len num">' + fmtTime((t.durationMs || 0) / 1000) + '</span></button></li>';
    }).join('') + '</ol>';
    const body = $('plSheetBody');
    const curEl = body.querySelector('.q-item.is-current');
    if (curEl && state.sheet === 'queue') {
      const r = curEl.getBoundingClientRect();
      const br = body.getBoundingClientRect();
      if (r.top < br.top + 8 || r.bottom > br.bottom - 8) {
        body.scrollTop += (r.top - br.top) - (body.clientHeight - r.height) / 2;
      }
    }
  }

  function renderInfoSheet() {
    $('plSheetTitle').textContent = '歌曲信息';
    const t = currentTrack();
    if (!t) {
      $('plSheetBody').innerHTML = '<div class="sheet__empty">还没有播放中的歌曲。</div>';
      return;
    }
    const khz = t.sampleRateHz ? (t.sampleRateHz / 1000).toFixed(t.sampleRateHz % 1000 ? 1 : 0) + ' kHz' : '';
    const rows = [
      ['歌手', t.artist],
      ['专辑', t.album],
      ['格式', t.format ? String(t.format).toUpperCase() : ''],
      ['编码', t.codec ? String(t.codec).toUpperCase() : ''],
      ['采样率', khz],
      ['位深', t.bitDepth ? t.bitDepth + ' bit' : ''],
      ['码率', t.bitrateBps ? Math.round(t.bitrateBps / 1000) + ' kbps' : ''],
      ['声道', t.channels ? (t.channels === 1 ? '单声道' : t.channels === 2 ? '立体声' : t.channels + ' 声道') : ''],
      ['文件大小', fmtSize(t.sizeBytes)],
      ['发行年份', t.year ? t.year + ' 年' : ''],
      ['流派', t.genre],
      ['曲目编号', t.trackNo ? String(t.trackNo) : ''],
    ].filter((r) => r[1]);
    $('plSheetBody').innerHTML = '<div class="info">' + rows.map((r) => '<div class="info__row"><span class="info__k">' + esc(r[0]) + '</span><span class="info__v">' + esc(r[1]) + '</span></div>').join('') + '</div>';
  }

  function openSheet(kind) {
    state.sheet = kind;
    if (kind === 'queue') renderQueueSheet(); else renderInfoSheet();
    $('plScrim').hidden = false;
    const sheet = $('plSheet');
    sheet.classList.add('is-open');
    sheet.setAttribute('aria-hidden', 'false');
  }
  function closeSheet() {
    state.sheet = '';
    const sheet = $('plSheet');
    if (sheet) { sheet.classList.remove('is-open'); sheet.setAttribute('aria-hidden', 'true'); }
    const scrim = $('plScrim');
    if (scrim) scrim.hidden = true;
  }
  function openPlayer() {
    const pv = $('playerView');
    if (!pv) return;
    state.playerOpen = true;
    pv.scrollLeft = 0;
    pv.scrollTop = 0;
    pv.classList.add('is-open');
    pv.setAttribute('aria-hidden', 'false');
    document.body.classList.add('player-open');
    layoutLyrics();
    updateLyricHighlight(true);
    $('playerClose').focus({ preventScroll: true });
  }
  function closePlayer() {
    const pv = $('playerView');
    if (!pv || !state.playerOpen) return;
    closeSheet();
    state.playerOpen = false;
    pv.classList.remove('is-open');
    pv.setAttribute('aria-hidden', 'true');
    document.body.classList.remove('player-open');
    $('openPlayer').focus({ preventScroll: true });
  }

  // ------------------------------------------------------------ auth
  function showLogin() {
    $('loginView').classList.remove('hidden');
    $('appView').classList.add('hidden');
    resetAmbient();
    document.title = '登录 - 小橙音乐';
    $('loginUser').focus();
  }
  function showApp() {
    $('loginView').classList.add('hidden');
    $('appView').classList.remove('hidden');
    $('userName').textContent = state.user ? state.user.username + (state.user.isAdmin ? '，管理员' : '') : '';
  }

  async function doLogin(ev) {
    if (ev) ev.preventDefault();
    const username = $('loginUser').value.trim();
    const password = $('loginPass').value;
    $('loginErr').textContent = '';
    if (!username || !password) { $('loginErr').textContent = '请输入用户名和密码'; return; }
    $('loginBtn').disabled = true;
    try {
      const data = await api('/api/v1/auth/login', { method: 'POST', body: { username, password, deviceId: 'web-' + navigator.userAgent.slice(0, 40) } });
      state.token = data.token;
      state.user = data.user;
      localStorage.setItem(TOKEN_KEY, data.token);
      showApp();
      await enterApp();
    } catch (e) {
      $('loginErr').textContent = e.message || '登录失败';
    } finally {
      $('loginBtn').disabled = false;
    }
  }

  function logout(silent) {
    if (!silent && state.token) { api('/api/v1/auth/logout', { method: 'POST' }).catch(() => {}); }
    state.token = '';
    state.user = null;
    localStorage.removeItem(TOKEN_KEY);
    audio.pause();
    audio.removeAttribute('src');
    state.queue = []; state.qIndex = -1; resetDock();
    showLogin();
  }

  async function enterApp() {
    try {
      const me = await api('/api/v1/me');
      state.user = me.user;
      showApp();
    } catch (e) { showLogin(); return; }
    await Promise.all([loadFavs(), refreshStats()]);
    await setView('home');
    refreshScanStatus(false);
  }

  async function loadFavs() {
    try {
      const d = await api('/api/v1/favorites?size=500');
      state.favs = new Set((d.list || []).map((t) => t.id));
    } catch (e) { /* 收藏数失败不阻塞主流程 */ }
  }

  async function refreshStats() {
    try {
      const s = await api('/api/v1/library/stats');
      $('countTracks').textContent = s.tracks;
      $('countAlbums').textContent = s.albums;
      $('countArtists').textContent = s.artists;
      $('countFavorites').textContent = state.favs.size || '';
      const h = await api('/api/v1/health');
      const dirs = (h.musicDirs || []).length;
      $('scanSummary').textContent = '已收录 ' + s.tracks + ' 首歌曲，来自 ' + dirs + ' 个音乐目录。';
    } catch (e) { /* ignore */ }
  }

  // ------------------------------------------------------------ navigation
  function setActiveNav(view) {
    document.querySelectorAll('.rail-link').forEach((b) => {
      if (b.dataset.view === view) b.setAttribute('aria-current', 'page'); else b.removeAttribute('aria-current');
    });
  }

  function setHeader(title, metaSpans) {
    $('viewTitle').textContent = title;
    $('viewMeta').innerHTML = (metaSpans || []).filter(Boolean).map((s) => '<span>' + esc(s) + '</span>').join('');
    document.title = title + ' - 小橙音乐';
  }

  function setPlayAll(visible) {
    $('playAllBtn').hidden = !visible;
  }

  function emptyHtml(icon, title, hint) {
    return '<div class="empty"><span class="empty__icon" aria-hidden="true">' + ICON(icon || 'note') + '</span>'
      + '<p class="empty__title">' + esc(title) + '</p><p class="empty__hint">' + esc(hint || '') + '</p></div>';
  }

  async function setView(view) {
    state.view = view;
    $('searchInput').value = '';
    setActiveNav(view);
    if (view === 'home') await loadHome();
    else if (view === 'tracks') await loadTracks(true);
    else if (view === 'albums') await loadAlbums();
    else if (view === 'artists') await loadArtists();
    else if (view === 'favorites') await loadFavorites();
    else if (view === 'history') await loadHistory();
  }

  // ------------------------------------------------------------ cards
  function albumCard(a) {
    return '<button type="button" class="album" data-album="' + esc(a.id) + '">' + artHtml(a, 'album__art', 320, a.name || a.id)
      + '<span class="album__name">' + esc(a.name) + '</span>'
      + '<span class="album__sub"><span>' + esc(a.artist) + '</span><span>' + a.trackCount + ' 首</span></span></button>';
  }

  function artistCard(a) {
    const p = paletteFor(a.name || a.id);
    const initial = (a.name || '?').trim().charAt(0) || '?';
    return '<button type="button" class="artist-card" data-artist="' + esc(a.id) + '" data-name="' + esc(a.name) + '">'
      + '<span class="artist-avatar" style="--ta:' + p[2] + ';--tb:' + p[0] + ';" aria-hidden="true">' + esc(initial) + '</span>'
      + '<span class="artist-card__text"><span class="artist-card__name">' + esc(a.name) + '</span>'
      + '<span class="artist-card__meta"><span>' + a.trackCount + ' 首</span><span>' + a.albumCount + ' 张专辑</span></span></span>'
      + ICON('chevron', 'artist-card__go') + '</button>';
  }

  // ------------------------------------------------------------ track list rendering
  function trackRow(t, idx, opts) {
    opts = opts || {};
    const playing = state.queue[state.qIndex] && state.queue[state.qIndex].id === t.id;
    const fav = state.favs.has(t.id);
    const sub = [t.artist, t.album].filter(Boolean).map((s) => '<span>' + esc(s) + '</span>').join('');
    const index = opts.plain ? '<span class="track__idx num">' + String(idx + 1).padStart(2, '0') + '</span>' : '';
    const art = opts.plain ? '' : artHtml(t, 'track__art', 96);
    return '<li class="track' + (playing ? ' is-playing' : '') + '" data-id="' + esc(t.id) + '" data-idx="' + idx + '">'
      + index + art
      + '<button type="button" class="track__main" data-play aria-label="播放 ' + esc(t.title) + '，' + esc(t.artist) + '">'
      + '<span class="track__title-row"><span class="track__title">' + esc(t.title) + '</span>'
      + '<span class="track__eq" aria-hidden="true"><i></i><i></i><i></i></span></span>'
      + '<span class="track__sub">' + sub + '</span>'
      + '</button>'
      + '<span class="track__len num">' + fmtTime((t.durationMs || 0) / 1000) + '</span>'
      + '<button type="button" class="iconbtn track__fav" data-fav="' + esc(t.id) + '" aria-pressed="' + fav + '" aria-label="' + (fav ? '取消收藏 ' : '收藏 ') + esc(t.title) + '" title="' + (fav ? '取消收藏' : '收藏') + '">'
      + ICON(fav ? 'heart-fill' : 'heart') + '</button></li>';
  }

  function renderTrackList(tracks, opts) {
    opts = opts || {};
    state.viewTracks = tracks;
    setHeader(opts.title || '', opts.meta || []);
    setPlayAll(tracks.length > 0);
    if (!tracks.length) {
      $('content').innerHTML = '<div class="content__inner">' + emptyHtml(opts.emptyIcon || 'note', opts.emptyTitle || '这里还没有歌曲', opts.emptyHint || '') + '</div>';
    } else {
      $('content').innerHTML = '<div class="content__inner">'
        + '<ol class="tr-list">' + tracks.map((t, i) => trackRow(t, i)).join('') + '</ol>'
        + (opts.more ? '<button type="button" class="btn btn--ghost loadmore" id="loadMoreBtn">加载更多</button>' : '')
        + '</div>';
    }
    const moreBtn = $('loadMoreBtn');
    if (moreBtn) moreBtn.onclick = () => opts.onMore && opts.onMore();
  }

  async function loadTracks(reset) {
    if (state.loading) return;
    state.loading = true;
    try {
      if (reset) { state.tracks = []; state.page = 1; }
      const d = await api('/api/v1/tracks?page=' + state.page + '&size=100&sort=createdAt,desc');
      state.total = d.total;
      state.tracks = state.tracks.concat(d.list);
      const more = state.tracks.length < state.total;
      renderTrackList(state.tracks, {
        title: '全部歌曲',
        meta: ['共 ' + state.total + ' 首', '按最近入库排序'],
        emptyTitle: '曲库还是空的',
        emptyHint: '在左侧点「扫描曲库」把音乐目录收进来。',
        more,
        onMore: async () => { state.page += 1; await loadTracks(false); if (state.tracks.length >= state.total) { const b = $('loadMoreBtn'); if (b) b.remove(); } },
      });
    } catch (e) {
      renderTrackList([], { title: '全部歌曲', meta: [], emptyTitle: '曲库读取失败', emptyHint: e.message });
    } finally { state.loading = false; }
  }

  // ------------------------------------------------------------ home
  async function playAlbumById(id) {
    try {
      const d = await api('/api/v1/albums/' + encodeURIComponent(id));
      playListAt(d.tracks || [], 0);
    } catch (e) { toast(e.message); }
  }

  async function loadHome() {
    setPlayAll(false);
    setHeader('首页', []);
    $('content').innerHTML = '<div class="content__inner"><p class="loading" role="status">正在读取曲库…</p></div>';
    try {
      const [albumsD, recentD, stats] = await Promise.all([
        api('/api/v1/albums?size=24'),
        api('/api/v1/tracks?page=1&size=8&sort=createdAt,desc'),
        api('/api/v1/library/stats'),
      ]);
      const albums = albumsD.list || [];
      const recent = recentD.list || [];
      state.viewTracks = recent;
      setHeader('首页', ['家庭 NAS', '共 ' + stats.tracks + ' 首歌曲', stats.albums + ' 张专辑']);
      if (!albums.length && !recent.length) {
        $('content').innerHTML = '<div class="content__inner">' + emptyHtml('note', '曲库还是空的', '在左侧点「扫描曲库」把音乐目录收进来。') + '</div>';
        return;
      }
      const hero = albums[0] || null;
      const hp = paletteFor(hero ? (hero.name || hero.id) : seedOf(recent[0]));
      const heroArt = hero ? artHtml(hero, 'hero__art', 480, hero.name || hero.id) : artHtml(recent[0], 'hero__art', 480);
      const heroTitle = hero ? hero.name : recent[0].title;
      const heroSub = hero
        ? [hero.artist, hero.trackCount + ' 首', hero.year ? hero.year + ' 年' : '']
        : [recent[0].artist, recent[0].album];
      let html = '<div class="content__inner">'
        + '<div class="home-top">'
        + '<section class="hero" style="--hero-a:' + rgba(hp[1], 0.60) + ';--hero-b:' + hp[0] + ';--hero-c:' + rgba(hp[2], 0.46) + ';">'
        + '<div class="hero__text">'
        + '<p class="hero__eyebrow"><span class="hero__dot" aria-hidden="true"></span>最近入库</p>'
        + '<h2 class="hero__title">' + esc(heroTitle) + '</h2>'
        + '<p class="hero__sub">' + heroSub.filter(Boolean).map((s) => '<span>' + esc(s) + '</span>').join('') + '</p>'
        + '<div class="hero__actions">'
        + '<button type="button" class="btn btn--primary" data-hero-play="' + esc(hero ? hero.id : '') + '">' + ICON('play') + '<span>播放全部</span></button>'
        + (hero ? '<button type="button" class="btn btn--ghost" data-album="' + esc(hero.id) + '"><span>查看专辑</span></button>' : '')
        + '</div></div>'
        + heroArt
        + '</section>'
        + '<div class="home-side">'
        + '<button type="button" class="sidecard" data-goto="favorites"><span class="sidecard__icon" aria-hidden="true">' + ICON('heart') + '</span>'
        + '<span class="sidecard__text"><span class="sidecard__title">我的收藏</span><span class="sidecard__sub">' + state.favs.size + ' 首已收藏</span></span>' + ICON('chevron', 'sidecard__go') + '</button>'
        + '<button type="button" class="sidecard" data-goto="history"><span class="sidecard__icon sidecard__icon--mint" aria-hidden="true">' + ICON('clock') + '</span>'
        + '<span class="sidecard__text"><span class="sidecard__title">最近播放</span><span class="sidecard__sub">接着上次的旋律听</span></span>' + ICON('chevron', 'sidecard__go') + '</button>'
        + '</div></div>';
      if (albums.length) {
        const shown = albums.slice(0, 12);
        html += '<section class="sec"><div class="sec-head"><h2>全部专辑</h2><span class="count num">' + stats.albums + ' 张</span>'
          + (stats.albums > shown.length ? '<button type="button" class="linkbtn" data-goto="albums"><span>查看全部</span>' + ICON('chevron') + '</button>' : '')
          + '</div><div class="album-grid">' + shown.map(albumCard).join('') + '</div></section>';
      }
      if (recent.length) {
        html += '<section class="sec"><div class="sec-head"><h2>最近入库</h2><span class="count num">' + recent.length + ' 首</span></div>'
          + '<ol class="tr-list">' + recent.map((t, i) => trackRow(t, i)).join('') + '</ol></section>';
      }
      html += '</div>';
      state.view = 'home';
      $('content').innerHTML = html;
    } catch (e) {
      $('content').innerHTML = '<div class="content__inner">' + emptyHtml('note', '曲库读取失败', e.message) + '</div>';
    }
  }

  // ------------------------------------------------------------ albums
  async function loadAlbums() {
    setHeader('专辑', []);
    setPlayAll(false);
    try {
      const d = await api('/api/v1/albums?size=300');
      setHeader('专辑', ['共 ' + d.total + ' 张', '按最近入库排序']);
      state.viewTracks = [];
      if (!d.list.length) {
        $('content').innerHTML = '<div class="content__inner">' + emptyHtml('disc', '还没有专辑', '在左侧点「扫描曲库」把音乐目录收进来，专辑会按标签自动归并。') + '</div>';
        return;
      }
      $('content').innerHTML = '<div class="content__inner"><div class="album-grid">' + d.list.map(albumCard).join('') + '</div></div>';
    } catch (e) { toast(e.message); }
  }

  async function openAlbum(id) {
    try {
      const d = await api('/api/v1/albums/' + encodeURIComponent(id));
      const a = d.album;
      const tracks = d.tracks || [];
      state.view = 'album';
      state.viewTracks = tracks;
      setActiveNav('albums');
      setPlayAll(false);
      setHeader('专辑', [a.artist]);
      const totalMs = tracks.reduce((n, t) => n + (t.durationMs || 0), 0);
      const meta = [a.year ? a.year + ' 年' : '', tracks.length + ' 首', totalMs > 0 ? fmtLong(totalMs) : ''];
      const html = '<div class="content__inner">'
        + '<button type="button" class="backpill" id="backBtn">' + ICON('back') + '<span>专辑</span></button>'
        + '<div class="album-detail">'
        + '<div class="album-detail__left">'
        + artHtml(a, 'album-detail__art', 640, a.name || a.id)
        + '<h2 class="album-detail__title">' + esc(a.name) + '</h2>'
        + '<p class="album-detail__artist">' + esc(a.artist) + '</p>'
        + '<p class="album-detail__meta">' + meta.filter(Boolean).map((s) => '<span>' + esc(s) + '</span>').join('') + '</p>'
        + '<div class="album-detail__actions"><button type="button" class="btn btn--primary" id="albumPlayBtn">' + ICON('play') + '<span>播放全部</span></button></div>'
        + '</div>'
        + '<div class="album-detail__right">'
        + '<div class="detail-head"><h3>曲目</h3><span class="num">共 ' + tracks.length + ' 首</span></div>'
        + (tracks.length ? '<ol class="tr-list">' + tracks.map((t, i) => trackRow(t, i, { plain: true })).join('') + '</ol>' : emptyHtml('disc', '这张专辑还没有曲目', ''))
        + '</div></div></div>';
      $('content').innerHTML = html;
      $('backBtn').onclick = () => { setView('albums'); $('content').scrollTop = 0; };
      $('albumPlayBtn').onclick = () => playListAt(tracks, 0);
    } catch (e) { toast(e.message); }
  }

  // ------------------------------------------------------------ artists
  async function loadArtists() {
    setHeader('歌手', []);
    setPlayAll(false);
    try {
      const d = await api('/api/v1/artists');
      setHeader('歌手', ['共 ' + d.length + ' 位', '按曲目数量排序']);
      state.viewTracks = [];
      if (!d.length) {
        $('content').innerHTML = '<div class="content__inner">' + emptyHtml('mic', '还没有歌手', '扫描曲库后，这里会按歌手汇总。') + '</div>';
        return;
      }
      $('content').innerHTML = '<div class="content__inner"><div class="artist-grid">' + d.map(artistCard).join('') + '</div></div>';
    } catch (e) { toast(e.message); }
  }

  async function openArtist(id, name) {
    try {
      const d = await api('/api/v1/artists/' + encodeURIComponent(id) + '/tracks');
      const tracks = d.list || [];
      state.view = 'artist';
      state.viewTracks = tracks;
      setActiveNav('artists');
      setPlayAll(false);
      setHeader('歌手', [name]);
      const p = paletteFor(name || id);
      const initial = (name || '?').trim().charAt(0) || '?';
      const html = '<div class="content__inner">'
        + '<button type="button" class="backpill" id="backBtn">' + ICON('back') + '<span>歌手</span></button>'
        + '<div class="album-detail">'
        + '<div class="album-detail__left">'
        + '<span class="artist-avatar artist-avatar--lg" style="--ta:' + p[2] + ';--tb:' + p[0] + ';" aria-hidden="true">' + esc(initial) + '</span>'
        + '<h2 class="album-detail__title">' + esc(name) + '</h2>'
        + '<p class="album-detail__artist">' + tracks.length + ' 首歌曲</p>'
        + '<div class="album-detail__actions"><button type="button" class="btn btn--primary" id="albumPlayBtn">' + ICON('play') + '<span>播放全部</span></button></div>'
        + '</div>'
        + '<div class="album-detail__right">'
        + '<div class="detail-head"><h3>曲目</h3><span class="num">共 ' + tracks.length + ' 首</span></div>'
        + (tracks.length ? '<ol class="tr-list">' + tracks.map((t, i) => trackRow(t, i)).join('') + '</ol>' : emptyHtml('mic', '这位歌手还没有曲目', ''))
        + '</div></div></div>';
      $('content').innerHTML = html;
      $('backBtn').onclick = () => { setView('artists'); $('content').scrollTop = 0; };
      $('albumPlayBtn').onclick = () => playListAt(tracks, 0);
    } catch (e) { toast(e.message); }
  }

  // ------------------------------------------------------------ favorites & history
  async function loadFavorites() {
    try {
      const d = await api('/api/v1/favorites?size=500');
      state.favs = new Set(d.list.map((t) => t.id));
      $('countFavorites').textContent = d.total || '';
      renderTrackList(d.list, {
        title: '收藏',
        meta: ['共 ' + d.total + ' 首'],
        emptyIcon: 'heart',
        emptyTitle: '还没有收藏',
        emptyHint: '在歌曲列表右侧点爱心，收藏会出现在这里。',
      });
    } catch (e) { toast(e.message); }
  }

  async function loadHistory() {
    try {
      const d = await api('/api/v1/history?limit=100');
      renderTrackList(d.list, {
        title: '最近播放',
        meta: ['最近 ' + d.list.length + ' 首', '按播放时间倒序'],
        emptyIcon: 'clock',
        emptyTitle: '还没有播放记录',
        emptyHint: '播放过的歌曲会记在这里。',
      });
    } catch (e) { toast(e.message); }
  }

  // ------------------------------------------------------------ search
  let searchTimer = null;
  function onSearchInput() {
    const q = $('searchInput').value.trim();
    clearTimeout(searchTimer);
    searchTimer = setTimeout(async () => {
      if (!q) {
        if (state.view === 'search') await setView('home');
        return;
      }
      try {
        const d = await api('/api/v1/search?q=' + encodeURIComponent(q) + '&limit=60');
        state.view = 'search';
        setActiveNav('');
        state.searchTracks = d.tracks;
        state.viewTracks = d.tracks;
        setHeader('搜索', ['「' + q + '」', d.tracks.length + ' 首歌曲', d.albums.length + ' 张专辑', d.artists.length + ' 位歌手']);
        setPlayAll(d.tracks.length > 0);
        let html = '';
        if (!d.tracks.length && !d.albums.length && !d.artists.length) {
          html = emptyHtml('search', '没有找到「' + q + '」', '换一个歌名、歌手或专辑关键词试试。');
        } else {
          if (d.tracks.length) {
            html += '<section class="sec"><div class="sec-head"><h2>歌曲</h2><span class="count num">' + d.tracks.length + ' 首</span></div>'
              + '<ol class="tr-list">' + d.tracks.map((t, i) => trackRow(t, i)).join('') + '</ol></section>';
          }
          if (d.albums.length) {
            html += '<section class="sec"><div class="sec-head"><h2>专辑</h2><span class="count num">' + d.albums.length + ' 张</span></div>'
              + '<div class="album-grid">' + d.albums.map(albumCard).join('') + '</div></section>';
          }
          if (d.artists.length) {
            html += '<section class="sec"><div class="sec-head"><h2>歌手</h2><span class="count num">' + d.artists.length + ' 位</span></div>'
              + '<div class="artist-grid">' + d.artists.map(artistCard).join('') + '</div></section>';
          }
        }
        $('content').innerHTML = '<div class="content__inner">' + html + '</div>';
      } catch (e) { toast(e.message); }
    }, 260);
  }

  // ------------------------------------------------------------ player / dock
  function resetDock() {
    $('pTitle').textContent = '未在播放';
    $('pSub').innerHTML = '<span>从列表里选一首歌开始</span>';
    applyArt($('pCover'), null, 96);
    $('pFmt').innerHTML = '';
    $('plFmt').innerHTML = '';
    setPlayIcon(false);
    setProgress(0);
    $('tCur').textContent = '0:00';
    $('tDur').textContent = '0:00';
    $('plCur').textContent = '0:00';
    $('plDur').textContent = '0:00';
    applyPlayerTrack(null);
    applyLyrics([], null);
    closeSheet();
  }

  function setPlayIcon(playing) {
    const initial = !state.queue.length;
    const icon = ICON(playing ? 'pause' : 'play');
    const label = playing ? '暂停' : '播放';
    ['btnPlay', 'plPlay'].forEach((id) => {
      const b = $(id);
      if (!b) return;
      b.innerHTML = icon;
      b.setAttribute('aria-label', label);
      b.title = label;
      b.disabled = initial;
    });
    ['btnPrev', 'btnNext', 'plPrev', 'plNext', 'plMode', 'plQueue'].forEach((id) => {
      const b = $(id);
      if (b) b.disabled = initial;
    });
  }

  function setProgress(ratio) {
    const pct = Math.max(0, Math.min(100, ratio * 100));
    const val = String(Math.round(pct * 10));
    ['progress', 'plProgress'].forEach((id) => {
      const el = $(id);
      if (!el) return;
      el.style.setProperty('--pct', pct.toFixed(1) + '%');
      el.value = val;
    });
  }

  function playListAt(list, index) {
    if (!list || !list.length) return;
    state.queue = list.slice();
    playIndex(index);
  }

  function playIndex(index) {
    const list = state.queue;
    if (index < 0 || index >= list.length) return;
    state.qIndex = index;
    const t = list[index];
    state.transcodeTried = '';
    audio.src = streamUrl(t);
    audio.play().then(() => { state.playing = true; setPlayIcon(true); }).catch((err) => { toast('播放失败：' + (err.message || err)); });
    $('pTitle').textContent = t.title;
    $('pSub').innerHTML = '<span>' + esc(t.artist) + '</span><span>' + esc(t.album) + '</span>';
    applyArt($('pCover'), t, 96);
    updateAmbientFor(t);
    const fmt = [];
    if (t.format) fmt.push(t.format);
    if (t.bitDepth) fmt.push(t.bitDepth + 'bit');
    if (t.sampleRateHz) fmt.push((t.sampleRateHz / 1000).toFixed(t.sampleRateHz % 1000 ? 1 : 0) + 'kHz');
    if (t.bitrateBps) fmt.push(Math.round(t.bitrateBps / 1000) + 'kbps');
    const fmtHtml = fmt.map((s) => '<span>' + esc(s) + '</span>').join('');
    $('pFmt').innerHTML = fmtHtml;
    $('plFmt').innerHTML = fmtHtml;
    applyPlayerTrack(t);
    loadLyricsFor(t);
    if (state.sheet === 'queue') renderQueueSheet();
    else if (state.sheet === 'info') renderInfoSheet();
    document.title = t.title + '，' + t.artist + ' - 小橙音乐';
    if ('mediaSession' in navigator) {
      try { navigator.mediaSession.metadata = new MediaMetadata({ title: t.title, artist: t.artist, album: t.album }); } catch (e) { /* ignore */ }
    }
    api('/api/v1/history/' + encodeURIComponent(t.id), { method: 'POST' }).catch(() => {});
    refreshPlayingHighlight();
  }

  function refreshPlayingHighlight() {
    const cur = state.queue[state.qIndex];
    document.querySelectorAll('.track').forEach((el) => {
      el.classList.toggle('is-playing', !!(cur && el.dataset.id === cur.id));
    });
  }

  function togglePlay() {
    if (!state.queue.length) return;
    if (audio.paused) audio.play().catch((e) => toast('播放失败：' + (e.message || e)));
    else audio.pause();
  }
  function pickShuffleIndex() {
    if (state.queue.length < 2) return state.qIndex;
    let i;
    do { i = Math.floor(Math.random() * state.queue.length); } while (i === state.qIndex);
    return i;
  }
  function nextTrack(fromEnded) {
    if (!state.queue.length) return;
    if (state.playMode === 'one' && fromEnded) {
      audio.currentTime = 0;
      audio.play().catch((e) => toast('播放失败：' + (e.message || e)));
      return;
    }
    if (state.playMode === 'shuffle') { playIndex(pickShuffleIndex()); return; }
    playIndex(state.qIndex + 1 < state.queue.length ? state.qIndex + 1 : 0);
  }
  function prevTrack() {
    if (!state.queue.length) return;
    if (audio.currentTime > 3) { audio.currentTime = 0; updateLyricHighlight(true); return; }
    if (state.playMode === 'shuffle') { playIndex(pickShuffleIndex()); return; }
    playIndex(state.qIndex - 1 >= 0 ? state.qIndex - 1 : state.queue.length - 1);
  }

  async function toggleFav(id, btn) {
    const on = !state.favs.has(id);
    try {
      await api('/api/v1/favorites/' + encodeURIComponent(id), { method: on ? 'POST' : 'DELETE' });
      if (on) state.favs.add(id); else state.favs.delete(id);
      $('countFavorites').textContent = state.favs.size || '';
      document.querySelectorAll('[data-fav]').forEach((b) => { if (b.dataset.fav === id) paintFav(b, on, false); });
      const cur = currentTrack();
      if (cur && cur.id === id) syncPlayerFav(cur);
      if (state.view === 'favorites' && !on) await loadFavorites();
    } catch (e) { toast(e.message); }
  }

  // ------------------------------------------------------------ events
  function bindEvents() {
    $('loginForm').addEventListener('submit', doLogin);
    $('logoutBtn').addEventListener('click', () => logout(false));

    $('nav').addEventListener('click', (e) => {
      const b = e.target.closest('.rail-link');
      if (b) { setView(b.dataset.view); $('content').scrollTop = 0; }
    });

    $('searchInput').addEventListener('input', onSearchInput);

    $('playAllBtn').addEventListener('click', () => {
      if (state.viewTracks.length) playListAt(state.viewTracks, 0);
    });

    $('content').addEventListener('click', (e) => {
      const fav = e.target.closest('[data-fav]');
      if (fav) { e.stopPropagation(); toggleFav(fav.dataset.fav, fav); return; }
      const heroPlay = e.target.closest('[data-hero-play]');
      if (heroPlay) {
        if (heroPlay.dataset.heroPlay) playAlbumById(heroPlay.dataset.heroPlay);
        else if (state.viewTracks.length) playListAt(state.viewTracks, 0);
        return;
      }
      const go = e.target.closest('[data-goto]');
      if (go) { setView(go.dataset.goto); $('content').scrollTop = 0; return; }
      const album = e.target.closest('[data-album]');
      if (album) { openAlbum(album.dataset.album); $('content').scrollTop = 0; return; }
      const artist = e.target.closest('[data-artist]');
      if (artist) { openArtist(artist.dataset.artist, artist.dataset.name || (artist.querySelector('.artist-card__name') || {}).textContent || ''); $('content').scrollTop = 0; return; }
      const row = e.target.closest('.track');
      if (row) {
        const idx = Number(row.dataset.idx);
        const list = state.view === 'search' ? state.searchTracks : state.viewTracks;
        playListAt(list, idx);
      }
    });

    $('btnPlay').addEventListener('click', togglePlay);
    $('btnNext').addEventListener('click', () => nextTrack(false));
    $('btnPrev').addEventListener('click', prevTrack);

    // 播放页
    $('openPlayer').addEventListener('click', openPlayer);
    $('playerClose').addEventListener('click', closePlayer);
    $('plPlay').addEventListener('click', togglePlay);
    $('plNext').addEventListener('click', () => nextTrack(false));
    $('plPrev').addEventListener('click', prevTrack);
    $('plMode').addEventListener('click', cyclePlayMode);
    $('plQueue').addEventListener('click', () => { if (state.sheet === 'queue') closeSheet(); else openSheet('queue'); });
    $('plInfoBtn').addEventListener('click', () => { if (state.sheet === 'info') closeSheet(); else openSheet('info'); });
    $('plSheetClose').addEventListener('click', closeSheet);
    $('plScrim').addEventListener('click', closeSheet);
    $('plFavBtn').addEventListener('click', () => { const t = currentTrack(); if (t) toggleFav(t.id, null); });
    $('plSheetBody').addEventListener('click', (e) => {
      const qi = e.target.closest('[data-q]');
      if (qi) playIndex(Number(qi.dataset.q));
    });
    $('plProgress').addEventListener('input', () => {
      const v = Number($('plProgress').value) / 1000;
      $('plProgress').style.setProperty('--pct', (v * 100).toFixed(1) + '%');
      if (audio.duration > 0) { audio.currentTime = v * audio.duration; updateLyricHighlight(true); }
    });
    document.addEventListener('keydown', (e) => {
      if (e.key !== 'Escape') return;
      if (state.sheet) { closeSheet(); return; }
      if (state.playerOpen) { closePlayer(); return; }
    });
    window.addEventListener('resize', () => {
      if (!state.playerOpen) return;
      layoutLyrics();
      updateLyricHighlight(true);
    });

    audio.addEventListener('play', () => { state.playing = true; setPlayIcon(true); });
    audio.addEventListener('pause', () => { state.playing = false; setPlayIcon(false); });
    audio.addEventListener('ended', () => nextTrack(true));
    audio.addEventListener('error', () => {
      const t = currentTrack();
      if (!t) return;
      if (state.transcodeTried !== t.id && state.token) {
        state.transcodeTried = t.id;
        audio.src = transcodeUrl(t);
        audio.play().catch((e) => toast('播放失败：' + (e.message || e)));
        toast('浏览器不支持直放该格式，已切换为 MP3 转码');
        return;
      }
      if (audio.src) toast('音频加载失败，请检查文件是否还在目录里');
    });
    audio.addEventListener('loadedmetadata', () => {
      const d = fmtTime(audio.duration);
      $('tDur').textContent = d;
      $('plDur').textContent = d;
    });
    audio.addEventListener('timeupdate', () => {
      const cur = fmtTime(audio.currentTime);
      $('tCur').textContent = cur;
      $('plCur').textContent = cur;
      const ae = document.activeElement;
      if (audio.duration > 0 && ae !== $('progress') && ae !== $('plProgress')) {
        setProgress(audio.currentTime / audio.duration);
      }
      if (state.playerOpen) updateLyricHighlight(false);
    });
    $('progress').addEventListener('input', () => {
      const v = Number($('progress').value) / 1000;
      $('progress').style.setProperty('--pct', (v * 100).toFixed(1) + '%');
      if (audio.duration > 0) audio.currentTime = v * audio.duration;
    });
    $('volume').addEventListener('input', () => {
      const v = Number($('volume').value) / 100;
      audio.volume = v;
      audio.muted = false;
      $('volume').style.setProperty('--vol', (v * 100).toFixed(0) + '%');
      $('btnVol').setAttribute('aria-pressed', 'false');
    });
    $('btnVol').addEventListener('click', () => {
      audio.muted = !audio.muted;
      $('btnVol').setAttribute('aria-pressed', String(audio.muted));
    });

    $('scanBtn').addEventListener('click', startScan);

    if ('mediaSession' in navigator) {
      try {
        navigator.mediaSession.setActionHandler('previoustrack', prevTrack);
        navigator.mediaSession.setActionHandler('nexttrack', () => nextTrack(false));
        navigator.mediaSession.setActionHandler('play', () => audio.play());
        navigator.mediaSession.setActionHandler('pause', () => audio.pause());
      } catch (e) { /* ignore */ }
    }
  }

  // ------------------------------------------------------------ library scan
  async function refreshScanStatus() {
    try {
      const s = await api('/api/v1/library/status');
      if (s.state === 'scanning') {
        state.scanning = true;
        $('scanStatus').textContent = '正在扫描曲库，请稍候…';
        $('scanBtn').disabled = true;
        $('scanBtnText').textContent = '扫描中…';
        setTimeout(() => refreshScanStatus(), 1200);
      } else {
        $('scanBtn').disabled = false;
        $('scanBtnText').textContent = '扫描曲库';
        if (s.state === 'failed') {
          state.scanning = false;
          $('scanStatus').textContent = s.message || '扫描失败';
        } else if (state.scanning && s.state === 'done') {
          state.scanning = false;
          $('scanStatus').textContent = '扫描完成：新增 ' + s.added + ' 首，缺失 ' + s.missing + ' 首。';
          await loadFavs();
          await refreshStats();
          if (state.view === 'home') await loadHome();
          else if (state.view === 'albums') await loadAlbums();
          else if (state.view === 'artists') await loadArtists();
          else if (state.view === 'favorites') await loadFavorites();
          else if (state.view === 'history') await loadHistory();
          else if (state.view === 'tracks') await loadTracks(true);
        } else if (!state.scanning) {
          $('scanStatus').textContent = '';
        }
      }
    } catch (e) { /* ignore */ }
  }

  async function startScan() {
    try {
      const d = await api('/api/v1/library/scan', { method: 'POST' });
      state.scanning = true;
      $('scanStatus').textContent = d.started ? '已开始扫描曲库…' : '扫描正在进行中…';
      refreshScanStatus();
    } catch (e) { toast(e.message); }
  }

  // ------------------------------------------------------------ boot
  async function boot() {
    bindEvents();
    resetDock();
    if (state.token) {
      try {
        const me = await api('/api/v1/me');
        state.user = me.user;
        showApp();
        await enterApp();
        return;
      } catch (e) { /* fall through to login */ }
    }
    showLogin();
  }
  boot();
})();
