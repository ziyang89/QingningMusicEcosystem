/* 小橙音乐 Web 端：原生 JS 单页，零依赖 */
(function () {
  'use strict';

  document.documentElement.classList.add('js');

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
    homeTracks: [],
    homeAlbums: [],
    homeArtists: [],
    homeChips: [],
    homeChip: 'all',
    recentTracks: [],
    recSlides: [],
    recIndex: 0,
    recPaused: false,
    roamBusy: false,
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
    const sh = $('npcShuffle');
    const rp = $('npcRepeat');
    if (sh) sh.setAttribute('aria-pressed', String(m.id === 'shuffle'));
    if (rp) {
      rp.setAttribute('aria-pressed', String(m.id === 'one'));
      rp.innerHTML = ICON(m.id === 'one' ? 'repeat-one' : 'repeat');
      rp.title = m.id === 'one' ? '单曲循环' : '列表循环';
      rp.setAttribute('aria-label', rp.title);
    }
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
    const av = $('userAvatar');
    if (av) av.textContent = state.user && state.user.username ? state.user.username.trim().charAt(0).toUpperCase() : '?';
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
    await loadRailAlbums();
    await setView('home');
    refreshScanStatus(false);
  }

  async function loadRailAlbums() {
    const box = $('railAlbums');
    if (!box) return;
    try {
      const d = await api('/api/v1/albums?size=5');
      const list = (d.list || []).slice(0, 4);
      if (!list.length) { box.innerHTML = '<p class="rail-pl-empty">扫描曲库后，这里会列出专辑。</p>'; return; }
      box.innerHTML = list.map((a) => '<button type="button" class="rail-pl" data-album="' + esc(a.id) + '">' + artHtml(a, 'rail-pl__art', 96, a.name || a.id) + '<span class="rail-pl__name">' + esc(a.name) + '</span></button>').join('');
    } catch (e) { /* ignore */ }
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
    const sh = $('stageHead');
    if (sh) sh.hidden = false;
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
    stopRecTimer();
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

  // ------------------------------------------------------------ home (dashboard)
  function isLossless(t) {
    const c = String(t.codec || t.format || '').toLowerCase();
    return ['flac', 'alac', 'wav', 'aiff', 'ape', 'wv', 'dsf', 'dff'].indexOf(c) >= 0 || (t.bitDepth && t.bitDepth > 16);
  }

  function renderRecent() {
    const el = $('recentList');
    if (!el) return;
    const list = state.recentTracks || [];
    if (!list.length) { el.innerHTML = '<li class="rplay-empty">播放过的歌曲会出现在这里。</li>'; return; }
    el.innerHTML = list.slice(0, 4).map((t, i) =>
      '<li><button type="button" class="rplay" data-recent="' + i + '">' + artHtml(t, 'rplay__art', 96)
      + '<span class="rplay__text"><span class="rplay__title">' + esc(t.title) + '</span><span class="rplay__sub">' + esc(t.artist) + '</span></span></button></li>'
    ).join('');
  }

  function pushRecent(t) {
    const list = (state.recentTracks || []).filter((x) => x.id !== t.id);
    list.unshift(t);
    state.recentTracks = list.slice(0, 4);
    renderRecent();
  }

  function shuffleCopy(arr) {
    const a = (arr || []).slice();
    for (let i = a.length - 1; i > 0; i--) {
      const j = Math.floor(Math.random() * (i + 1));
      const tmp = a[i]; a[i] = a[j]; a[j] = tmp;
    }
    return a;
  }

  /* 推荐歌曲：收藏优先，其次无损，其余补齐；每组内打散后取前 6 首 */
  function pickRecSlides(tracks) {
    const arr = tracks || [];
    if (!arr.length) return [];
    const favs = arr.filter((t) => state.favs.has(t.id));
    const lossless = arr.filter((t) => !state.favs.has(t.id) && isLossless(t));
    const rest = arr.filter((t) => !state.favs.has(t.id) && !isLossless(t));
    return shuffleCopy(favs).concat(shuffleCopy(lossless), shuffleCopy(rest)).slice(0, 6);
  }

  const REC_INTERVAL = 6000;
  let recTimer = null;
  function prefersReducedMotion() {
    return !!(window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches);
  }
  function stopRecTimer() {
    if (recTimer) { clearInterval(recTimer); recTimer = null; }
  }
  function startRecTimer() {
    stopRecTimer();
    if (state.view !== 'home' || state.recPaused || document.hidden || prefersReducedMotion()) return;
    if (!$('recCard') || state.recSlides.length < 2) return;
    recTimer = setInterval(() => advanceRec(1), REC_INTERVAL);
  }
  function showRecSlide(idx) {
    const n = state.recSlides.length;
    if (!n) return;
    idx = ((idx % n) + n) % n;
    state.recIndex = idx;
    const card = $('recCard');
    if (!card) return;
    card.querySelectorAll('.rec-slide').forEach((el, i) => el.classList.toggle('is-active', i === idx));
    card.querySelectorAll('.rec-dot').forEach((el, i) => {
      el.classList.toggle('is-active', i === idx);
      if (i === idx) el.setAttribute('aria-current', 'true'); else el.removeAttribute('aria-current');
    });
  }
  function advanceRec(step) {
    if (state.view !== 'home' || !$('recCard')) { stopRecTimer(); return; }
    showRecSlide(state.recIndex + step);
    startRecTimer();
  }

  async function fetchRoamPool() {
    const size = 500;
    const first = await api('/api/v1/tracks?page=1&size=' + size + '&sort=createdAt,desc');
    const total = first.total || 0;
    const list = (first.list || []).slice();
    const pages = Math.ceil(total / size);
    if (pages > 1) {
      const rest = await Promise.all(Array.from({ length: pages - 1 }, (_, i) =>
        api('/api/v1/tracks?page=' + (i + 2) + '&size=' + size + '&sort=createdAt,desc').catch(() => ({ list: [] }))));
      rest.forEach((r) => { (r.list || []).forEach((t) => list.push(t)); });
    }
    return list;
  }

  /* 漫游播放：把整库打乱成播放队列并切到随机模式，下一首从整库随机挑 */
  async function roamPlay() {
    if (state.roamBusy) return;
    state.roamBusy = true;
    try {
      const pool = await fetchRoamPool();
      if (!pool.length) { toast('曲库还是空的'); return; }
      const queue = shuffleCopy(pool);
      const cur = currentTrack();
      if (cur && queue.length > 1 && queue[0].id === cur.id) { const tmp = queue[0]; queue[0] = queue[1]; queue[1] = tmp; }
      setPlayMode('shuffle');
      playListAt(queue, 0);
      toast('漫游播放：整库随机 ' + queue.length + ' 首');
    } catch (e) { toast(e.message); } finally { state.roamBusy = false; }
  }

  function bentoHtml(albums, tracks, artists, recent, stats) {
    const cards = [];
    const recSlides = pickRecSlides(tracks);
    state.recSlides = recSlides;
    state.recIndex = 0;
    state.recPaused = false;
    if (recSlides.length) {
      const slides = recSlides.map((t, i) => {
        const p = paletteFor(seedOf(t));
        return '<button type="button" class="rec-slide' + (i === 0 ? ' is-active' : '') + '" data-rec-play="' + i + '" aria-label="推荐歌曲 ' + (i + 1) + '：' + esc(t.title) + (t.artist ? ' - ' + esc(t.artist) : '') + '，点击播放" style="--ba:' + rgba(p[2], 0.5) + ';--bb:' + p[1] + ';--bc:' + p[0] + ';">'
          + '<span class="bcard__media" aria-hidden="true">' + artHtml(t, 'bcard__img', 640) + '</span>'
          + '<span class="bcard__body"><span class="bcard__eyebrow">为你推荐</span>'
          + '<span class="bcard__title">' + esc(t.title) + '</span>'
          + '<span class="bcard__sub">' + (t.artist ? '<span>' + esc(t.artist) + '</span>' : '') + (t.album ? '<span>' + esc(t.album) + '</span>' : '') + '</span>'
          + '<span class="bcard__pill">' + ICON('play') + '立即播放</span></span></button>';
      }).join('');
      const dots = recSlides.map((t, i) => '<button type="button" class="rec-dot' + (i === 0 ? ' is-active' : '') + '" data-rec-dot="' + i + '"' + (i === 0 ? ' aria-current="true"' : '') + ' aria-label="切换到第 ' + (i + 1) + ' 首：' + esc(t.title) + '"></button>').join('');
      cards.push('<div class="bcard bcard--big bcard--hero bcard--rec" id="recCard" role="group" aria-roledescription="轮播" aria-label="推荐歌曲">'
        + slides + '<div class="rec-dots" role="group" aria-label="切换推荐歌曲">' + dots + '</div></div>');
    } else if (albums[0]) {
      const hero = albums[0];
      const p = paletteFor(hero.name || hero.id);
      cards.push('<button type="button" class="bcard bcard--big bcard--hero" data-hero-play="' + esc(hero.id) + '" style="--ba:' + rgba(p[2], 0.5) + ';--bb:' + p[1] + ';--bc:' + p[0] + ';">'
        + '<span class="bcard__media" aria-hidden="true">' + artHtml(hero, 'bcard__img', 640, hero.name || hero.id) + '</span>'
        + '<span class="bcard__body"><span class="bcard__eyebrow">最近入库专辑</span>'
        + '<span class="bcard__title">' + esc(hero.name) + '</span>'
        + '<span class="bcard__sub"><span>' + esc(hero.artist) + '</span><span>' + hero.trackCount + ' 首</span></span>'
        + '<span class="bcard__pill">' + ICON('play') + '立即收听</span></span></button>');
    }
    cards.push('<button type="button" class="bcard bcard--fav" data-goto="favorites" style="--ba:' + rgba('#FF9AAA', 0.42) + ';--bb:#8E1F36;--bc:#4A0A18;">'
      + '<span class="bcard__deco" aria-hidden="true">' + ICON('heart') + '</span>'
      + '<span class="bcard__num"><span id="bentoFavCount">' + state.favs.size + '</span><small>首</small></span>'
      + '<span class="bcard__label">我的收藏</span>'
      + '<span class="bcard__small-sub">收藏的歌曲都在这里</span></button>');
    cards.push('<button type="button" class="bcard bcard--roam" data-roam="1" style="--ba:' + rgba('#FFB1B9', 0.46) + ';--bb:#6A2444;--bc:#2B1826;">'
      + '<span class="bcard__deco" aria-hidden="true">' + ICON('shuffle') + '</span>'
      + '<span class="bcard__roam-badge" aria-hidden="true">' + ICON('shuffle') + '</span>'
      + '<span class="bcard__label">漫游播放</span>'
      + '<span class="bcard__small-sub"><span>随机播放整库</span><span>' + stats.tracks + ' 首</span></span></button>');
    const cont = recent[0] || null;
    if (cont) {
      const p = paletteFor(seedOf(cont));
      cards.push('<button type="button" class="bcard bcard--big bcard--continue" data-continue="1" style="--ba:' + rgba(p[2], 0.46) + ';--bb:' + p[1] + ';--bc:' + p[0] + ';">'
        + '<span class="bcard__media" aria-hidden="true">' + artHtml(cont, 'bcard__img', 480) + '</span>'
        + '<span class="bcard__body"><span class="bcard__eyebrow">继续聆听</span>'
        + '<span class="bcard__title">' + esc(cont.title) + '</span>'
        + '<span class="bcard__sub"><span>' + esc(cont.artist) + '</span><span>' + esc(cont.album) + '</span></span>'
        + '<span class="bcard__pill">' + ICON('play') + '接着听</span></span></button>');
    } else {
      const p = paletteFor('all-songs');
      cards.push('<button type="button" class="bcard bcard--big bcard--continue" data-home-play="all" style="--ba:' + rgba(p[2], 0.46) + ';--bb:' + p[1] + ';--bc:' + p[0] + ';">'
        + (tracks[0] ? '<span class="bcard__media" aria-hidden="true">' + artHtml(tracks[0], 'bcard__img', 480) + '</span>' : '')
        + '<span class="bcard__body"><span class="bcard__eyebrow">整库播放</span><span class="bcard__title">全部歌曲</span>'
        + '<span class="bcard__sub"><span>' + stats.tracks + ' 首歌曲</span><span>从最近入库开始</span></span>'
        + '<span class="bcard__pill">' + ICON('play') + '播放全部</span></span></button>');
    }
    const collage = albums.slice(0, 3);
    cards.push('<button type="button" class="bcard bcard--big bcard--albums" data-goto="albums" style="--ba:' + rgba('#B9A7FF', 0.40) + ';--bb:#3C3556;--bc:#23202E;">'
      + '<span class="bcard__collage" aria-hidden="true">' + collage.map((a) => artHtml(a, 'collage__art', 320, a.name || a.id)).join('') + '</span>'
      + '<span class="bcard__body"><span class="bcard__eyebrow">专辑</span><span class="bcard__title">专辑全览</span>'
      + '<span class="bcard__sub"><span>' + stats.albums + ' 张专辑</span><span>' + stats.artists + ' 位歌手</span></span>'
      + '<span class="bcard__pill">' + ICON('disc') + '浏览专辑</span></span></button>');
    const latest = tracks[0] || null;
    const p6 = latest ? paletteFor(seedOf(latest)) : paletteFor('tracks');
    cards.push('<button type="button" class="bcard bcard--tracks" data-goto="tracks" style="--ba:' + rgba(p6[2], 0.46) + ';--bb:' + p6[1] + ';--bc:' + p6[0] + ';">'
      + (latest ? '<span class="bcard__media bcard__media--sm" aria-hidden="true">' + artHtml(latest, 'bcard__img', 320) + '</span>' : '<span class="bcard__deco" aria-hidden="true">' + ICON('note') + '</span>')
      + '<span class="bcard__num">' + stats.tracks + '<small>首</small></span>'
      + '<span class="bcard__label">全部歌曲</span>'
      + '<span class="bcard__small-sub">按最近入库排序</span></button>');
    return '<div class="bento">' + cards.join('') + '</div>';
  }

  function homeFilteredTracks() {
    const all = state.homeTracks || [];
    const c = state.homeChip || 'all';
    if (c === 'lossless') return all.filter(isLossless);
    if (c === 'fav') return all.filter((t) => state.favs.has(t.id));
    if (c.indexOf('genre:') === 0) { const g = c.slice(6); return all.filter((t) => (t.genre || '').trim() === g); }
    return all;
  }

  function renderHomeList() {
    const listEl = $('homeTrackList');
    if (!listEl) return;
    const chip = (state.homeChips || []).find((c) => c.id === state.homeChip) || { id: 'all', label: '全部' };
    const all = homeFilteredTracks();
    const total = all.length;
    const tracks = state.homeChip === 'all' ? all.slice(0, 6) : all.slice(0, 40);
    state.viewTracks = tracks;
    const titles = { all: '最近入库', lossless: '无损音质', fav: '我的收藏' };
    $('homeListTitle').textContent = titles[state.homeChip] || chip.label;
    $('homeListCount').textContent = '共 ' + total + ' 首';
    listEl.innerHTML = tracks.length ? tracks.map((t, i) => trackRow(t, i)).join('') : '<li class="home-list__empty">这个筛选下还没有歌曲。</li>';
  }

  async function loadHome() {
    stopRecTimer();
    $('stageHead').hidden = true;
    setPlayAll(false);
    document.title = '首页 - 小橙音乐';
    $('content').innerHTML = '<div class="content__inner"><p class="loading" role="status">正在读取曲库…</p></div>';
    try {
      const [albumsD, tracksD, stats, artistsD, historyD] = await Promise.all([
        api('/api/v1/albums?size=24'),
        api('/api/v1/tracks?page=1&size=100&sort=createdAt,desc'),
        api('/api/v1/library/stats'),
        api('/api/v1/artists').catch(() => []),
        api('/api/v1/history?limit=5').catch(() => ({ list: [] })),
      ]);
      const albums = albumsD.list || [];
      const tracks = tracksD.list || [];
      const artists = Array.isArray(artistsD) ? artistsD : (artistsD.list || []);
      state.homeTracks = tracks;
      state.homeAlbums = albums;
      state.homeArtists = artists;
      state.recentTracks = historyD.list || [];
      renderRecent();
      if (!albums.length && !tracks.length) {
        $('content').innerHTML = '<div class="content__inner">' + emptyHtml('note', '曲库还是空的', '点左侧「我的专辑」旁的扫描按钮，把音乐目录收进来。') + '</div>';
        return;
      }
      const genreCount = {};
      tracks.forEach((t) => {
        const g = (t.genre || '').trim();
        if (g && g !== '未知' && g !== 'Unknown') genreCount[g] = (genreCount[g] || 0) + 1;
      });
      const genres = Object.keys(genreCount).sort((a, b) => genreCount[b] - genreCount[a]).slice(0, 4);
      state.homeChips = [{ id: 'all', label: '全部' }, { id: 'lossless', label: '无损音质' }, { id: 'fav', label: '我的收藏' }].concat(genres.map((g) => ({ id: 'genre:' + g, label: g })));
      if (!state.homeChips.some((c) => c.id === state.homeChip)) state.homeChip = 'all';
      const chipsHtml = '<div class="chips" role="tablist" aria-label="歌曲筛选">' + state.homeChips.map((c) =>
        '<button type="button" class="chip" role="tab" aria-selected="' + (c.id === state.homeChip) + '" data-chip="' + esc(c.id) + '">' + esc(c.label) + '</button>'
      ).join('') + '</div>';
      state.view = 'home';
      $('content').innerHTML = '<div class="content__inner home">' + chipsHtml
        + bentoHtml(albums, tracks, artists, state.recentTracks, stats)
        + '<section class="sec home-list" aria-label="歌曲">'
        + '<div class="sec-head"><h2 id="homeListTitle">最近入库</h2><span class="count num" id="homeListCount"></span><button type="button" class="linkbtn" data-goto="tracks"><span>查看全部</span>' + ICON('chevron') + '</button></div>'
        + '<ol class="tr-list" id="homeTrackList"></ol></section></div>';
      renderHomeList();
      $('content').scrollTop = 0;
      startRecTimer();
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
  function runSearchNow() {
    clearTimeout(searchTimer);
    const q = $('searchInput').value.trim();
    if (!q) { if (state.view === 'search') setView('home'); return; }
    doSearch(q);
  }
  function onSearchInput() {
    clearTimeout(searchTimer);
    searchTimer = setTimeout(runSearchNow, 260);
  }
  async function doSearch(q) {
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
      $('content').scrollTop = 0;
    } catch (e) { toast(e.message); }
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
    $('npcTitle').textContent = '未在播放';
    $('npcArtist').textContent = '从列表里选一首歌开始';
    applyArt($('npcArt'), null, 192);
    $('npcCur').textContent = '0:00';
    $('npcDur').textContent = '0:00';
    applyPlayerTrack(null);
    applyLyrics([], null);
    closeSheet();
  }

  function setPlayIcon(playing) {
    const initial = !state.queue.length;
    const icon = ICON(playing ? 'pause' : 'play');
    const label = playing ? '暂停' : '播放';
    ['btnPlay', 'plPlay', 'npcPlay'].forEach((id) => {
      const b = $(id);
      if (!b) return;
      b.innerHTML = icon;
      b.setAttribute('aria-label', label);
      b.title = label;
      b.disabled = initial;
    });
    ['btnPrev', 'btnNext', 'plPrev', 'plNext', 'plMode', 'plQueue', 'npcPrev', 'npcNext', 'npcShuffle', 'npcRepeat'].forEach((id) => {
      const b = $(id);
      if (b) b.disabled = initial;
    });
    const npc = $('npc');
    if (npc) npc.classList.toggle('is-playing', playing && !initial);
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
    const ring = $('npcRing');
    if (ring) {
      const clamped = Math.max(0, Math.min(1, ratio));
      ring.style.strokeDashoffset = ((2 * Math.PI * 60) * (1 - clamped)).toFixed(1);
    }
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
    $('npcTitle').textContent = t.title;
    $('npcArtist').textContent = t.artist || t.album || '';
    applyArt($('npcArt'), t, 192);
    $('npcCur').textContent = '0:00';
    pushRecent(t);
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
      const bf = $('bentoFavCount');
      if (bf) bf.textContent = state.favs.size;
      if (state.view === 'favorites' && !on) { await loadFavorites(); return; }
      if (state.view === 'home' && state.homeChip === 'fav') renderHomeList();
    } catch (e) { toast(e.message); }
  }

  // ------------------------------------------------------------ events
  function bindEvents() {
    $('loginForm').addEventListener('submit', doLogin);
    $('logoutBtn').addEventListener('click', () => logout(false));

    $('nav').addEventListener('click', (e) => {
      const b = e.target.closest('.rail-link[data-view]');
      if (b) { setView(b.dataset.view); $('content').scrollTop = 0; }
    });
    $('navSearch').addEventListener('click', () => { $('searchInput').focus(); $('searchInput').select(); });
    $('topPlayerBtn').addEventListener('click', openPlayer);
    $('searchGo').addEventListener('click', runSearchNow);
    $('searchInput').addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); runSearchNow(); } });

    // 右侧「正在播放」与「最近播放」
    $('npcOpen').addEventListener('click', openPlayer);
    $('npcPlay').addEventListener('click', togglePlay);
    $('npcPrev').addEventListener('click', prevTrack);
    $('npcNext').addEventListener('click', () => nextTrack(false));
    $('npcShuffle').addEventListener('click', () => {
      if (state.playMode === 'shuffle') { setPlayMode('list'); toast('播放模式：列表循环'); }
      else { setPlayMode('shuffle'); toast('播放模式：随机播放'); }
    });
    $('npcRepeat').addEventListener('click', () => {
      if (state.playMode === 'one') { setPlayMode('list'); toast('播放模式：列表循环'); }
      else { setPlayMode('one'); toast('播放模式：单曲循环'); }
    });
    $('recentList').addEventListener('click', (e) => {
      const b = e.target.closest('[data-recent]');
      if (b) playListAt(state.recentTracks, Number(b.dataset.recent));
    });
    $('recentMore').addEventListener('click', () => { setView('history'); $('content').scrollTop = 0; });
    $('railAlbums').addEventListener('click', (e) => {
      const b = e.target.closest('[data-album]');
      if (b) { openAlbum(b.dataset.album); $('content').scrollTop = 0; }
    });

    $('searchInput').addEventListener('input', onSearchInput);

    $('playAllBtn').addEventListener('click', () => {
      if (state.viewTracks.length) playListAt(state.viewTracks, 0);
    });

    $('content').addEventListener('click', (e) => {
      const fav = e.target.closest('[data-fav]');
      if (fav) { e.stopPropagation(); toggleFav(fav.dataset.fav, fav); return; }
      const recDot = e.target.closest('[data-rec-dot]');
      if (recDot) { showRecSlide(Number(recDot.dataset.recDot)); startRecTimer(); return; }
      const recPlay = e.target.closest('[data-rec-play]');
      if (recPlay) {
        const i = Number(recPlay.dataset.recPlay);
        if (state.recSlides[i]) playListAt(state.recSlides, i);
        return;
      }
      const roam = e.target.closest('[data-roam]');
      if (roam) { roamPlay(); return; }
      const heroPlay = e.target.closest('[data-hero-play]');
      if (heroPlay) {
        if (heroPlay.dataset.heroPlay) playAlbumById(heroPlay.dataset.heroPlay);
        else if (state.viewTracks.length) playListAt(state.viewTracks, 0);
        return;
      }
      const chip = e.target.closest('[data-chip]');
      if (chip) {
        state.homeChip = chip.dataset.chip;
        document.querySelectorAll('.chip').forEach((c) => c.setAttribute('aria-selected', String(c.dataset.chip === state.homeChip)));
        renderHomeList();
        return;
      }
      const cont = e.target.closest('[data-continue]');
      if (cont) { if (state.recentTracks.length) playListAt(state.recentTracks, 0); return; }
      const homePlay = e.target.closest('[data-home-play]');
      if (homePlay) { if (state.homeTracks.length) playListAt(state.homeTracks, 0); return; }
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

    // 推荐轮播：鼠标悬停 / 键盘焦点在卡片内时暂停，移开恢复
    $('content').addEventListener('mouseover', (e) => {
      if (e.target.closest && e.target.closest('#recCard')) { state.recPaused = true; stopRecTimer(); }
    });
    $('content').addEventListener('mouseout', (e) => {
      const card = e.target.closest && e.target.closest('#recCard');
      if (card && !card.contains(e.relatedTarget)) { state.recPaused = false; startRecTimer(); }
    });
    $('content').addEventListener('focusin', (e) => {
      if (e.target.closest && e.target.closest('#recCard') && e.target.matches(':focus-visible')) { state.recPaused = true; stopRecTimer(); }
    });
    $('content').addEventListener('focusout', (e) => {
      const card = e.target.closest && e.target.closest('#recCard');
      if (card && !card.contains(e.relatedTarget)) { state.recPaused = false; startRecTimer(); }
    });
    document.addEventListener('visibilitychange', () => {
      if (document.hidden) stopRecTimer(); else startRecTimer();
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
      $('npcDur').textContent = d;
    });
    audio.addEventListener('timeupdate', () => {
      const cur = fmtTime(audio.currentTime);
      $('tCur').textContent = cur;
      $('plCur').textContent = cur;
      $('npcCur').textContent = cur;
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
        $('scanBtn').classList.add('is-spinning');
        setTimeout(() => refreshScanStatus(), 1200);
      } else {
        $('scanBtn').disabled = false;
        $('scanBtn').classList.remove('is-spinning');
        if (s.state === 'failed') {
          state.scanning = false;
          $('scanStatus').textContent = s.message || '扫描失败';
        } else if (state.scanning && s.state === 'done') {
          state.scanning = false;
          $('scanStatus').textContent = '扫描完成：新增 ' + s.added + ' 首，缺失 ' + s.missing + ' 首。';
          await loadFavs();
          await refreshStats();
          await loadRailAlbums();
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
