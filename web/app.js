/* 青柠音乐 Web 端：原生 JS 单页，零依赖（设计系统：暖黑 + 珊瑚玫红，对齐「黑胶库」界面规范 v1.0） */
(function () {
  'use strict';

  document.documentElement.classList.add('js');

  const $ = (id) => document.getElementById(id);
  const TOKEN_KEY = 'qn_token';
  const ICON = (name, cls) => '<svg class="icon' + (cls ? ' ' + cls : '') + '" aria-hidden="true"><use href="#i-' + name + '"/></svg>';

  /* 16 组暖调封面渐变（与界面规范 §06 封面语言一致） */
  const ARTS = [
    'linear-gradient(140deg,#E8556E,#8A2438 66%,#3E1019)',
    'linear-gradient(155deg,#5FA894,#2C5E52 66%,#123028)',
    'linear-gradient(135deg,#E39A6E,#95522F 68%,#46220F)',
    'linear-gradient(150deg,#C93A55,#6E1A2B 68%,#320A12)',
    'linear-gradient(140deg,#C9A227,#6E5510 68%,#33270A)',
    'linear-gradient(160deg,#7A9A5E,#3E5228 68%,#1D2614)',
    'linear-gradient(135deg,#9C7FC0,#4E3A68 68%,#261A34)',
    'linear-gradient(145deg,#4A7A8C,#24404A 68%,#121F24)',
    'linear-gradient(150deg,#FF8A75,#A03E2E 68%,#4A1A12)',
    'linear-gradient(140deg,#5E5460,#332C36 68%,#191418)',
    'linear-gradient(135deg,#B04A32,#5E2417 68%,#2A0E08)',
    'linear-gradient(155deg,#7B5AA6,#3A2462 68%,#1E1030)',
    'linear-gradient(145deg,#2F7A5E,#16402F 68%,#0A1F17)',
    'linear-gradient(135deg,#3A5A9C,#1E2E52 68%,#0E1526)',
    'linear-gradient(150deg,#C9334E,#6E1022 68%,#2E070C)',
    'linear-gradient(140deg,#6E5A62,#3A2E34 68%,#1C1618)',
  ];
  const DECOS = ['ring', 'bars', 'dot', 'wave', ''];
  const LOSSLESS_FORMATS = ['flac', 'alac', 'wav', 'aiff', 'aif', 'ape', 'wv', 'wavpack', 'dsf', 'dff', 'tta'];

  const PREFS_KEY = 'qn_prefs';
  const DEFAULT_PREFS = { volume: 100, autoTranscode: true, bitrate: 320 };
  const BITRATES = [128, 192, 256, 320];
  function loadPrefs() {
    try {
      const raw = JSON.parse(localStorage.getItem(PREFS_KEY) || '{}');
      const p = Object.assign({}, DEFAULT_PREFS, raw && typeof raw === 'object' ? raw : {});
      p.volume = Math.round(Number(p.volume));
      if (!isFinite(p.volume)) p.volume = 100;
      p.volume = Math.max(0, Math.min(100, p.volume));
      p.autoTranscode = p.autoTranscode !== false;
      p.bitrate = BITRATES.indexOf(Number(p.bitrate)) >= 0 ? Number(p.bitrate) : 320;
      return p;
    } catch (e) { return Object.assign({}, DEFAULT_PREFS); }
  }
  function savePrefs() {
    try { localStorage.setItem(PREFS_KEY, JSON.stringify(state.prefs)); } catch (e) { /* 无痕模式等写入失败不影响使用 */ }
  }

  const state = {
    token: localStorage.getItem(TOKEN_KEY) || '',
    user: null,
    view: 'home',
    navSeq: 0,
    viewTracks: [],
    viewCache: {},
    tracks: [],
    albums: [],
    albumsPage: 1,
    page: 1,
    total: 0,
    loading: false,
    queue: [],
    qIndex: -1,
    playing: false,
    pendingSeek: 0,
    lastPosSave: 0,
    currentArtistId: '',
    currentPlaylistId: '',
    currentPlaylist: null,
    plOrdering: false,
    searchPoll: 0,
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
    homeChips: [],
    homeChip: 'all',
    recentTracks: [],
    recSlides: [],
    recIndex: 0,
    recPaused: false,
    roamBusy: false,
    enrichTimer: null,
    enrichWatching: false,
    cast: null,
    castTimer: null,
    castOn: false,            // 流转模式：本机静音，播放器状态/进度/歌词/音量都与小爱音箱同步
    castSync: null,           // { token, trackId, posBase, at, playing, durationMs, fails, ended }
    castQueueManaged: false,   // 服务端托管流转队列（1.0.11+）：自动切歌由服务端完成，本端只同步队列与跟随显示
    castGen: 0,               // 进入/退出流转模式的代次（异步回调据此丢弃过期结果）
    castTickSeq: 0,           // 状态轮询链代次（重开轮询时旧链自动退出）
    castPushSeq: 0,           // 推流请求代次（连续点下一首时只认最后一次）
    castProgressTimer: null,
    castVolTimer: null,
    castVolAt: 0,
    castOpSeq: 0,             // 暂停/继续指令代次（连点时只认最后一次）
    castOpPending: 0,         // 在途的暂停/继续指令数：期间轮询不覆盖乐观状态
    castEndedToken: '',
    castPopOpen: false,
    castLock: null,           // 服务端音箱占用锁 { busy, mine, name, sinceMs, canForce }
    castLockPoll: null,       // 占用状态轮询定时器（所有登录用户都有，用来锁定/解锁别人的推送按钮）
    castPresenceSeq: 0,
    speakerVol: null,         // 流转模式下正在显示/控制的音箱音量（本机音量偏好 prefs.volume 保持不变）
    castPrevVol: null,
    localLoadedId: '',        // 本机 audio 元素当前装载的曲目 id
    armTimer: null,
    stats: null,
    prefs: loadPrefs(),
    health: null,
  };

  const audio = $('audio');

  // ------------------------------------------------------------ helpers
  function esc(s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  }
  function fmtNum(n) {
    const v = Number(n);
    if (!isFinite(v)) return '0';
    return v.toLocaleString('zh-CN');
  }
  function fmtTime(sec) {
    if (!isFinite(sec) || sec < 0) sec = 0;
    sec = Math.floor(sec);
    const m = Math.floor(sec / 60), s = sec % 60;
    return m + ':' + (s < 10 ? '0' : '') + s;
  }
  function fmtClock(sec) {
    if (!isFinite(sec) || sec < 0) sec = 0;
    sec = Math.floor(sec);
    const m = Math.floor(sec / 60), s = sec % 60;
    return (m < 10 ? '0' : '') + m + ':' + (s < 10 ? '0' : '') + s;
  }
  function fmtLong(ms) {
    const sec = Math.round(ms / 1000);
    if (sec < 60) return Math.max(1, sec) + ' 秒';
    const m = Math.round(ms / 60000);
    if (m < 60) return m + ' 分钟';
    return Math.floor(m / 60) + ' 小时 ' + (m % 60) + ' 分';
  }
  function fmtSize(bytes) {
    if (!bytes) return '0 MB';
    if (bytes >= 1073741824) return (bytes / 1073741824).toFixed(2) + ' GB';
    if (bytes >= 1048576) return (bytes / 1048576).toFixed(1) + ' MB';
    return Math.max(1, Math.round(bytes / 1024)) + ' KB';
  }
  function isToday(epochSec) {
    if (!epochSec) return false;
    const d = new Date(epochSec * 1000);
    const now = new Date();
    return d.getFullYear() === now.getFullYear() && d.getMonth() === now.getMonth() && d.getDate() === now.getDate();
  }
  function isLosslessFormat(name) { return LOSSLESS_FORMATS.indexOf(String(name || '').toLowerCase()) >= 0; }
  function isLossless(t) {
    return isLosslessFormat(t && (t.codec || t.format)) || !!(t && t.bitDepth && t.bitDepth > 16);
  }
  let toastTimer = null;
  function toast(msg) {
    const el = $('toast');
    if (!el) return;
    el.textContent = msg;
    el.classList.remove('hidden');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => el.classList.add('hidden'), 3200);
  }

  // ------------------------------------------------------------ 网页内确认弹窗（替代浏览器原生 confirm）
  // 返回 Promise<boolean>：确认 = true；取消 / Esc / 点遮罩 = false。同一时刻只保留一个，后开的会把先开的按取消关掉。
  let qnDlgClose = null;
  function qnDialog(o) {
    o = o || {};
    if (qnDlgClose) qnDlgClose(false);
    return new Promise((resolve) => {
      const prevFocus = document.activeElement;
      const scrim = document.createElement('div');
      scrim.className = 'dlg-scrim';
      scrim.innerHTML =
        '<div class="dlg' + (o.tone === 'warn' ? ' dlg--warn' : '') + '" role="alertdialog" aria-modal="true" aria-labelledby="qnDlgTitle" tabindex="-1">'
        + '<div class="dlg__top">'
        + '<span class="dlg__ico" aria-hidden="true">' + ICON(o.icon || 'info') + '</span>'
        + '<div class="dlg__head">'
        + (o.eyebrow ? '<span class="dlg__eyebrow">' + esc(o.eyebrow) + '</span>' : '')
        + '<h2 class="dlg__title" id="qnDlgTitle">' + esc(o.title || '') + '</h2>'
        + '</div></div>'
        + '<div class="dlg__body scroll">' + (o.lead ? '<p class="dlg-lead">' + esc(o.lead) + '</p>' : '') + (o.html || '') + '</div>'
        + '<div class="dlg__foot">'
        + '<button type="button" class="btn-ghost" data-dlg="cancel">' + esc(o.cancelText || '取消') + '</button>'
        + '<button type="button" class="btn-primary" data-dlg="ok">' + esc(o.confirmText || '确定') + '</button>'
        + '</div></div>';
      document.body.appendChild(scrim);
      const box = scrim.firstElementChild;
      const okBtn = box.querySelector('[data-dlg="ok"]');
      const cancelBtn = box.querySelector('[data-dlg="cancel"]');
      let done = false;
      const close = (val) => {
        if (done) return;
        done = true;
        scrim.classList.remove('is-open');
        document.removeEventListener('keydown', onKey, true);
        if (qnDlgClose === close) qnDlgClose = null;
        let removed = false;
        const rm = () => { if (removed) return; removed = true; if (scrim.parentNode) scrim.parentNode.removeChild(scrim); };
        scrim.addEventListener('transitionend', (ev) => { if (ev.target === scrim && ev.propertyName === 'opacity') rm(); });
        setTimeout(rm, 320);
        try { if (prevFocus && prevFocus.isConnected && prevFocus.focus) prevFocus.focus({ preventScroll: true }); } catch (e) { /* ignore */ }
        resolve(!!val);
      };
      const onKey = (ev) => {
        if (ev.key === 'Escape') { ev.preventDefault(); ev.stopPropagation(); close(false); return; }
        if (ev.key === 'Tab') {
          const list = [cancelBtn, okBtn];
          const i = list.indexOf(document.activeElement);
          ev.preventDefault();
          const next = ev.shiftKey ? (i <= 0 ? list.length - 1 : i - 1) : (i < 0 || i >= list.length - 1 ? 0 : i + 1);
          list[next].focus();
        }
      };
      scrim.addEventListener('pointerdown', (ev) => { if (ev.target === scrim) { ev.preventDefault(); close(false); } });
      cancelBtn.addEventListener('click', () => close(false));
      okBtn.addEventListener('click', () => close(true));
      document.addEventListener('keydown', onKey, true);
      qnDlgClose = close;
      requestAnimationFrame(() => {
        scrim.classList.add('is-open');
        (o.focus === 'confirm' ? okBtn : cancelBtn).focus({ preventScroll: true });
      });
    });
  }

  // ------------------------------------------------------------ 网页内输入弹窗（替代 window.prompt，如重置密码）
  // 返回 Promise<string|null>：确认为输入内容；取消 / Esc / 点遮罩 = null。带显示/隐藏切换与长度校验（按字符计，与服务端一致）
  function qnPrompt(o) {
    o = o || {};
    if (qnDlgClose) qnDlgClose(false);
    return new Promise((resolve) => {
      const prevFocus = document.activeElement;
      const minLen = o.minLen || 1;
      const maxLen = o.maxLen || 128;
      const unit = o.unit || '位';
      // secret === false：普通文本输入（歌单名称等），不显示密码眼睛按钮
      const secret = o.secret !== false;
      const scrim = document.createElement('div');
      scrim.className = 'dlg-scrim';
      scrim.innerHTML =
        '<div class="dlg" role="dialog" aria-modal="true" aria-labelledby="qnDlgTitle" tabindex="-1">'
        + '<div class="dlg__top">'
        + '<span class="dlg__ico" aria-hidden="true">' + ICON(o.icon || 'shield') + '</span>'
        + '<div class="dlg__head">'
        + (o.eyebrow ? '<span class="dlg__eyebrow">' + esc(o.eyebrow) + '</span>' : '')
        + '<h2 class="dlg__title" id="qnDlgTitle">' + esc(o.title || '') + '</h2>'
        + '</div></div>'
        + '<div class="dlg__body">'
        + (o.lead ? '<p class="dlg-lead">' + esc(o.lead) + '</p>' : '')
        + '<div class="dlg-field" id="qnDlgField"><div class="dlg-field__box">'
        + '<input class="dlg-input" id="qnDlgInput" type="' + (secret ? 'password' : 'text') + '" autocomplete="' + (secret ? 'new-password' : 'off') + '" autocapitalize="off" spellcheck="false" placeholder="' + esc(o.placeholder || '') + '" aria-describedby="qnDlgHint">'
        + (secret ? '<button type="button" class="dlg-eye" id="qnDlgEye" aria-label="显示密码" aria-pressed="false" title="显示密码">' + ICON('eye') + '</button>' : '')
        + '</div><p class="dlg-hint" id="qnDlgHint" role="status"></p></div>'
        + '</div>'
        + '<div class="dlg__foot">'
        + '<button type="button" class="btn-ghost" data-dlg="cancel">' + esc(o.cancelText || '取消') + '</button>'
        + '<button type="button" class="btn-primary" data-dlg="ok">' + esc(o.confirmText || '保存') + '</button>'
        + '</div></div>';
      document.body.appendChild(scrim);
      const box = scrim.firstElementChild;
      const input = box.querySelector('#qnDlgInput');
      const eyeBtn = box.querySelector('#qnDlgEye');
      const field = box.querySelector('#qnDlgField');
      const hint = box.querySelector('#qnDlgHint');
      const okBtn = box.querySelector('[data-dlg="ok"]');
      const cancelBtn = box.querySelector('[data-dlg="cancel"]');
      if (o.initial) input.value = String(o.initial);
      let done = false;
      const refresh = () => {
        const len = Array.from(input.value).length;
        let bad = '';
        let ok = false;
        if (len === 0) hint.textContent = '请输入 ' + minLen + '–' + maxLen + ' ' + unit + (o.hint ? '：' + o.hint : '');
        else if (len < minLen) bad = '至少 ' + minLen + ' ' + unit + '，还差 ' + (minLen - len) + ' ' + unit;
        else if (len > maxLen) bad = '最多 ' + maxLen + ' ' + unit + '，已超出 ' + (len - maxLen) + ' ' + unit;
        else { ok = true; hint.textContent = '长度 ' + len + ' / ' + maxLen + ' ' + unit; }
        if (bad) hint.textContent = bad;
        field.classList.toggle('is-bad', !!bad);
        hint.classList.toggle('is-bad', !!bad);
        hint.classList.toggle('is-ok', ok);
        okBtn.disabled = !ok;
      };
      const close = (val) => {
        if (done) return;
        done = true;
        scrim.classList.remove('is-open');
        document.removeEventListener('keydown', onKey, true);
        if (qnDlgClose === closeFn) qnDlgClose = null;
        let removed = false;
        const rm = () => { if (removed) return; removed = true; if (scrim.parentNode) scrim.parentNode.removeChild(scrim); };
        scrim.addEventListener('transitionend', (ev) => { if (ev.target === scrim && ev.propertyName === 'opacity') rm(); });
        setTimeout(rm, 320);
        try { if (prevFocus && prevFocus.isConnected && prevFocus.focus) prevFocus.focus({ preventScroll: true }); } catch (e) { /* ignore */ }
        resolve(val === undefined ? null : val);
      };
      const closeFn = () => close(null);
      const submit = () => {
        refresh();
        if (okBtn.disabled) { input.focus(); return; }
        close(input.value);
      };
      const onKey = (ev) => {
        if (ev.key === 'Escape') { ev.preventDefault(); ev.stopPropagation(); close(null); return; }
        if (ev.key === 'Tab') {
          const list = [input, eyeBtn, cancelBtn, okBtn].filter((el) => el && !el.disabled);
          const i = list.indexOf(document.activeElement);
          ev.preventDefault();
          const next = ev.shiftKey ? (i <= 0 ? list.length - 1 : i - 1) : (i < 0 || i >= list.length - 1 ? 0 : i + 1);
          if (list[next]) list[next].focus();
        }
      };
      input.addEventListener('input', refresh);
      input.addEventListener('keydown', (ev) => { if (ev.key === 'Enter') { ev.preventDefault(); submit(); } });
      okBtn.addEventListener('click', submit);
      cancelBtn.addEventListener('click', () => close(null));
      if (eyeBtn) eyeBtn.addEventListener('click', () => {
        const show = input.type === 'password';
        input.type = show ? 'text' : 'password';
        eyeBtn.setAttribute('aria-pressed', String(show));
        eyeBtn.setAttribute('aria-label', show ? '隐藏密码' : '显示密码');
        eyeBtn.title = show ? '隐藏密码' : '显示密码';
        eyeBtn.innerHTML = ICON(show ? 'eye-off' : 'eye');
        input.focus();
      });
      scrim.addEventListener('pointerdown', (ev) => { if (ev.target === scrim) { ev.preventDefault(); close(null); } });
      document.addEventListener('keydown', onKey, true);
      qnDlgClose = closeFn;
      refresh();
      requestAnimationFrame(() => {
        scrim.classList.add('is-open');
        input.focus({ preventScroll: true });
        if (o.initial) { try { input.setSelectionRange(input.value.length, input.value.length); } catch (e) { /* ignore */ } }
      });
    });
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
    return '/api/v1/transcode/' + encodeURIComponent(t.id) + '?codec=mp3&bitrate=' + (state.prefs.bitrate || 320) + '&token=' + encodeURIComponent(state.token);
  }
  function currentTrack() { return state.queue[state.qIndex] || null; }
  function isCurrentTrack(id) { const cur = state.queue[state.qIndex]; return !!(cur && cur.id === id); }

  // ------------------------------------------------------------ 程序化封面（色相 + 装饰 + 首字）
  function hashStr(s) {
    s = String(s == null ? '' : s);
    let h = 0;
    for (let i = 0; i < s.length; i++) h = ((h << 5) - h + s.charCodeAt(i)) | 0;
    return Math.abs(h);
  }
  function seedOf(item) {
    return (item && (item.album || item.name || item.title || item.id)) || '';
  }
  function genCover(seed) {
    const s = String(seed || 'default');
    const initial = (s.trim().charAt(0) || '♪').toUpperCase();
    return {
      bg: ARTS[hashStr(s) % ARTS.length],
      deco: DECOS[hashStr(s + '#') % DECOS.length],
      initial,
    };
  }
  /* 返回完整 <span class="cv ...">：有封面用 <img>，没有就用程序化封面 */
  function coverHtml(item, cls, size, seed) {
    const u = coverUrl(item, size);
    const extra = cls ? ' ' + cls : '';
    if (u) return '<span class="cv' + extra + '"><img loading="lazy" decoding="async" src="' + esc(u) + '" alt=""></span>';
    const g = genCover(seed || seedOf(item));
    return '<span class="cv cv--gen' + extra + '" style="background:' + g.bg + ';">'
      + (g.deco ? '<span class="cv-deco ' + g.deco + '" aria-hidden="true"></span>' : '')
      + '<span class="cv-initial" aria-hidden="true">' + esc(g.initial) + '</span></span>';
  }
  function applyCover(el, item, size) {
    if (!el) return;
    const u = item ? coverUrl(item, size) : '';
    el.classList.toggle('cv--gen', !u);
    if (u) {
      el.style.background = '';
      el.innerHTML = '<img loading="lazy" decoding="async" src="' + esc(u) + '" alt="">';
      return;
    }
    const g = genCover(item ? seedOf(item) : 'default');
    el.style.background = g.bg;
    el.innerHTML = (g.deco ? '<span class="cv-deco ' + g.deco + '" aria-hidden="true"></span>' : '')
      + '<span class="cv-initial" aria-hidden="true">' + esc(g.initial) + '</span>';
  }

  // ------------------------------------------------------------ 播放模式 / 歌词解析
  const PLAY_MODES = [
    { id: 'list', icon: 'repeat', label: '列表循环' },
    { id: 'one', icon: 'repeat-one', label: '单曲循环' },
    { id: 'shuffle', icon: 'shuffle', label: '随机播放' },
  ];

  /* LRC 解析：一行多时间戳、同时间戳第二行作译文、行内 \u2009 分隔译文（常见 LRC 译文格式） */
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
    $('plLyrics').innerHTML = '<div class="lyrics-empty"><span class="empty-ico" aria-hidden="true">' + ICON(icon) + '</span>'
      + '<h3>' + esc(title) + '</h3>' + (hint ? '<p>' + esc(hint) + '</p>' : '') + '</div>';
  }

  function layoutLyrics() {
    const box = $('plLyrics');
    if (!box) return;
    const inner = box.querySelector('.lyrics');
    if (!inner) return;
    const pad = Math.max(32, Math.round(box.clientHeight / 2 - 44));
    inner.style.paddingTop = pad + 'px';
    inner.style.paddingBottom = pad + 'px';
  }

  function applyLyrics(lines, t) {
    state.lyrics = lines || [];
    state.lyricIndex = -1;
    if (lines === null) { renderLyricsEmpty('note', '正在读取歌词…', ''); return; }
    if (!lines.length) {
      if (t) renderLyricsEmpty('note', '这首歌还没有歌词', '已自动联网搜索未找到；把同名 .lrc 放到歌曲目录里，或在「设置 → 歌词与封面」里重试在线补全。');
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
    if (!lines || !lines.length || !box) return;
    const t = (state.castOn && state.castSync) ? (castPosMs() / 1000) : (audio.currentTime || 0);
    let idx = -1;
    for (let i = 0; i < lines.length; i++) { if (lines[i].time <= t + 0.15) idx = i; else break; }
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

  /* 播放时按需补封面：曲目没有封面时请求服务端在线匹配一次，成功后刷新唱片封面 */
  async function ensureCoverOnline(t) {
    if (!t || t.coverId) return;
    try {
      const d = await api('/api/v1/tracks/' + encodeURIComponent(t.id) + '/enrich', { method: 'POST' });
      if (d && d.coverId) {
        t.coverId = d.coverId;
        t.coverUri = d.coverUri || ('/api/v1/cover/' + d.coverId + '?size=480');
        state.queue.forEach((q) => { if (q.id === t.id) { q.coverId = t.coverId; q.coverUri = t.coverUri; } });
        if (isCurrentTrack(t.id)) applyPlayerTrack(currentTrack());
      }
    } catch (e) { /* 在线补全失败不影响播放 */ }
  }

  // ------------------------------------------------------------ 在线补全（歌词 / 封面）
  function enrichStatusText(e) {
    if (!e) return '未知';
    if (e.state === 'running') {
      if (!e.total) return '正在检查需要补全的曲目…';
      const pct = Math.min(100, Math.round(((e.done || 0) / e.total) * 100));
      return '正在补全 ' + fmtNum(e.done || 0) + ' / ' + fmtNum(e.total) + '（' + pct + '%）· 封面 ' + fmtNum(e.covers || 0) + ' · 歌词 ' + fmtNum(e.lyrics || 0) + ' · 头像 ' + fmtNum(e.avatars || 0) + (e.current ? ' · ' + e.current : '');
    }
    if (e.state === 'failed') return '上次补全失败：' + (e.message || '未知原因');
    if (e.state === 'cancelled') return e.message || '已取消在线补全';
    if (e.state === 'done') return e.message || ('上次补全：封面 ' + fmtNum(e.covers || 0) + '，歌词 ' + fmtNum(e.lyrics || 0) + '，头像 ' + fmtNum(e.avatars || 0));
    return '还没有进行在线补全';
  }
  function paintSetEnrich(e) {
    if (!e) return;
    const el = $('setEnrichState');
    if (el) el.textContent = enrichStatusText(e);
    const busy = e.state === 'running';
    const run = $('setEnrichRun');
    if (run) { run.hidden = busy; run.disabled = e.enabled === false; }
    const stop = $('setEnrichStop');
    if (stop) stop.hidden = !busy;
    const sw = $('setOnlineMeta');
    if (sw) sw.setAttribute('aria-checked', String(!!e.enabled));
    const bar = $('setEnrichBar');
    const fill = $('setEnrichFill');
    if (bar && fill) {
      bar.hidden = !busy;
      if (busy && e.total > 0) {
        bar.classList.remove('is-indeterminate');
        fill.style.transform = 'scaleX(' + Math.max(0.02, Math.min(1, (e.done || 0) / e.total)).toFixed(3) + ')';
      } else {
        bar.classList.toggle('is-indeterminate', busy);
        fill.style.transform = busy ? '' : 'scaleX(0)';
      }
    }
  }
  async function refreshEnrichStatus() {
    try {
      const e = await api('/api/v1/library/enrich/status');
      paintSetEnrich(e);
      return e;
    } catch (err) { return null; }
  }
  /* 盯住在线补全任务：运行中每 1.4 秒刷新进度；结束时刷新当前视图并提示 */
  function watchEnrich() {
    clearTimeout(state.enrichTimer);
    state.enrichWatching = false;
    const tick = async () => {
      const e = await refreshEnrichStatus();
      if (!e) return;
      if (e.state === 'running') {
        state.enrichWatching = true;
        state.enrichTimer = setTimeout(tick, 1400);
        return;
      }
      const was = state.enrichWatching;
      state.enrichWatching = false;
      if (was && e.state === 'cancelled') {
        toast('已取消在线补全');
      }
      if (was && e.state === 'done' && (e.covers || e.lyrics || e.avatars)) {
        toast(e.message || ('在线补全完成：封面 ' + e.covers + ' 张，歌词 ' + e.lyrics + ' 首'));
        refreshStats();
        if (!state.playerOpen) {
          if (state.view === 'home') loadHome();
          else if (state.view === 'tracks') loadTracks(true);
          else if (state.view === 'albums') loadAlbums();
          else if (state.view === 'artists') loadArtists();
          else if (state.view === 'favorites') loadFavorites();
        }
        const cur = currentTrack();
        if (cur && !cur.coverId) {
          const d = await api('/api/v1/tracks/' + encodeURIComponent(cur.id)).catch(() => null);
          if (d && d.coverId) {
            cur.coverId = d.coverId; cur.coverUri = d.coverUri;
            state.queue.forEach((q) => { if (q.id === cur.id) { q.coverId = cur.coverId; q.coverUri = cur.coverUri; } });
            if (isCurrentTrack(cur.id)) applyPlayerTrack(currentTrack());
          }
        }
      }
    };
    tick();
  }
  async function startEnrich() {
    try {
      const d = await api('/api/v1/library/enrich/start', { method: 'POST' });
      toast(d.started ? '已开始在线补全歌词与封面…' : (d.enabled === false ? '请先开启「自动获取」' : '在线补全正在进行中…'));
      watchEnrich();
    } catch (e) { toast(e.message); }
  }
  async function cancelEnrich() {
    try {
      await api('/api/v1/library/enrich/cancel', { method: 'POST' });
      toast('正在停止在线补全…');
      watchEnrich();
    } catch (e) { toast(e.message); }
  }

  /* 把用户选的图片居中裁成正方形并缩到 size×size，返回 JPEG data URL（头像上传用） */
  function resizeAvatar(file, size) {
    return new Promise((resolve, reject) => {
      const url = URL.createObjectURL(file);
      const img = new Image();
      img.onload = () => {
        try {
          const c = document.createElement('canvas');
          c.width = size; c.height = size;
          const x = c.getContext('2d');
          const s = Math.min(img.naturalWidth || size, img.naturalHeight || size);
          const sx = ((img.naturalWidth || size) - s) / 2;
          const sy = ((img.naturalHeight || size) - s) / 2;
          x.drawImage(img, sx, sy, s, s, 0, 0, size, size);
          URL.revokeObjectURL(url);
          resolve(c.toDataURL('image/jpeg', 0.86));
        } catch (err) { URL.revokeObjectURL(url); reject(err); }
      };
      img.onerror = () => { URL.revokeObjectURL(url); reject(new Error('无法读取这张图片')); };
      img.src = url;
    });
  }

  // ------------------------------------------------------------ 播放页
  function syncPlayerFav(t) {
    const on = !!(t && state.favs.has(t.id));
    [['plFavBtn', false], ['npcFav', true]].forEach(([id]) => {
      const btn = $(id);
      if (!btn) return;
      btn.disabled = !t;
      btn.setAttribute('aria-pressed', String(on));
      btn.title = on ? '取消收藏' : '收藏';
      btn.setAttribute('aria-label', on ? '取消收藏当前歌曲' : '收藏当前歌曲');
      btn.innerHTML = ICON(on ? 'heart-fill' : 'heart');
    });
  }

  function applyPlayerTrack(t) {
    const pv = $('playerView');
    if (t) {
      $('plTitle').textContent = t.title;
      $('plSub').innerHTML = (t.artist ? '<span>' + esc(t.artist) + '</span>' : '') + (t.album ? '<span>' + esc(t.album) + '</span>' : '');
      applyCover($('plArt'), t, 640);
      const u = coverUrl(t, 640);
      if (u) pv.style.setProperty('--pl-cover', 'url("' + u.replace(/"/g, '%22') + '")');
      else pv.style.removeProperty('--pl-cover');
    } else {
      $('plTitle').textContent = '未在播放';
      $('plSub').innerHTML = '<span>从列表里选一首歌开始</span>';
      applyCover($('plArt'), null, 640);
      pv.style.removeProperty('--pl-cover');
    }
    syncPlayerFav(t);
    // 右栏圆盘：有曲目时显示封面（无封面用程序化封面），未播放时显示占位图标
    const npArt = $('npArt');
    if (npArt) {
      if (t) {
        npArt.classList.remove('is-idle');
        applyCover(npArt, t, 240);
      } else {
        npArt.classList.remove('cv--gen');
        npArt.classList.add('is-idle');
        npArt.style.background = '';
        npArt.innerHTML = ICON('note');
      }
    }
    syncDiscSpin();
    $('plInfoBtn').disabled = !t;
    layoutLyrics();
    updateLyricHighlight(true);
  }

  function syncDiscSpin() {
    const on = !!state.playing && !!currentTrack();
    const w = $('npRingWrap');
    if (w) w.classList.toggle('is-playing', on);
    const pv = $('playerView');
    if (pv) pv.classList.toggle('is-spinning', on);
  }

  function setPlayMode(id) {
    const m = PLAY_MODES.find((x) => x.id === id) || PLAY_MODES[0];
    state.playMode = m.id;
    const btn = $('plMode');
    if (btn) {
      btn.innerHTML = ICON(m.icon);
      btn.setAttribute('aria-label', m.label);
      btn.title = m.label;
      btn.classList.toggle('is-active', m.id !== 'list');
    }
    // 右栏正在播放卡的播放模式按钮与播放页同步三态：列表循环 → 单曲循环 → 随机播放（漫游播放会自动切到随机并在这里显示）
    const rp = $('npcRepeat');
    if (rp) {
      rp.setAttribute('aria-pressed', String(m.id !== 'list'));
      rp.innerHTML = ICON(m.icon);
      rp.title = '播放模式：' + m.label + '（点击切换）';
      rp.setAttribute('aria-label', rp.title);
    }
    if (state.user && state.queue && state.queue.length) savePlaybackState();
    if (state.castOn) syncCastQueueMeta();
  }
  function cyclePlayMode() {
    const i = PLAY_MODES.findIndex((x) => x.id === state.playMode);
    const m = PLAY_MODES[(i + 1) % PLAY_MODES.length];
    setPlayMode(m.id);
    toast('播放模式：' + m.label);
  }

  // 队列抽屉：队列可能有几千首（漫游整库），只渲染可视窗口 + 上下缓冲，固定行高 60px 虚拟滚动
  const Q_ROW_H = 60;
  function qItemBtnHtml(t, i) {
    const cur = i === state.qIndex;
    const idx = cur ? '<span class="bars" aria-hidden="true"><i></i><i></i><i></i></span>' : esc(String(i + 1).padStart(2, '0'));
    return '<button type="button" class="q-item' + (cur ? ' is-current' : '') + '" data-q="' + i + '" style="top:' + (i * Q_ROW_H) + 'px">'
      + '<span class="q-item__idx num">' + idx + '</span>'
      + '<span class="q-item__text"><span class="q-item__title">' + esc(t.title) + '</span><span class="q-item__sub">' + esc(t.artist) + '</span></span>'
      + '<span class="q-item__len num">' + fmtTime((t.durationMs || 0) / 1000) + '</span></button>';
  }
  function renderQueueWindow(force) {
    const q = state.queue;
    const list = $('qVList');
    const body = $('plSheetBody');
    if (!list || !body) return;
    const br = body.getBoundingClientRect();
    const lr = list.getBoundingClientRect();
    const hidden = br.top - lr.top; // 列表顶部被卷到可视区上方的像素（负值表示列表顶还在可视区下方）
    const viewH = br.height || 600;
    const first = Math.max(0, Math.floor(Math.max(0, hidden) / Q_ROW_H) - 4);
    const count = Math.ceil(viewH / Q_ROW_H) + 10;
    const last = Math.min(q.length, first + count);
    const key = first + ':' + last;
    if (!force && list.dataset.win === key) return;
    list.dataset.win = key;
    let html = '';
    for (let i = first; i < last; i++) html += qItemBtnHtml(q[i], i);
    list.innerHTML = html;
  }
  function renderQueueSheet() {
    $('plSheetTitle').textContent = '播放队列';
    const q = state.queue;
    const body = $('plSheetBody');
    if (!q.length) {
      body.innerHTML = '<div class="sheet__empty">队列是空的，从列表里点一首歌开始播放。</div>';
      return;
    }
    body.innerHTML = '<p class="sheet__meta num">共 ' + q.length + ' 首</p>'
      + '<div class="q-vlist" id="qVList" role="list" style="height:' + (q.length * Q_ROW_H) + 'px"></div>';
    // 先把当前曲滚到可视区中间附近，再渲染窗口
    const vh = body.clientHeight || 600;
    body.scrollTop = Math.max(0, Math.ceil(state.qIndex * Q_ROW_H - (vh - Q_ROW_H) / 2));
    renderQueueWindow(true);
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
    if (kind === 'queue') renderQueueSheet();
    else if (kind === 'info') renderInfoSheet();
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

  // ------------------------------------------------------------ 小爱音箱流转（小米账号 + Mina UBus，服务端实现见 server/src/xiaomi.rs）
  // 流转模式 state.castOn：本机 audio 暂停不出声，播放器 UI（曲目/进度/歌词/播放状态/音量）改为跟小爱音箱同步；
  // 上一首/下一首/暂停/续播/音量/点歌全部发给音箱，这一首放完按播放模式自动续播下一首；
  // 再点一下流转按钮（取消推送）= 停止音箱并把本机播放从当前进度接回来。
  function castFlagKey() { return 'qn_cast_' + pbUid(); }
  function castFlagSave(token, trackId) {
    if (!pbUid()) return;
    try { localStorage.setItem(castFlagKey(), JSON.stringify({ token: token || '', trackId: trackId || '' })); } catch (e) { /* ignore */ }
  }
  function castFlagClear() {
    if (!pbUid()) return;
    try { localStorage.removeItem(castFlagKey()); } catch (e) { /* ignore */ }
  }
  function castFlagRead() {
    if (!pbUid()) return null;
    try { return JSON.parse(localStorage.getItem(castFlagKey()) || 'null'); } catch (e) { return null; }
  }
  /** 当前账号是否被允许使用小爱流转（管理员在「设置 → 账号管理」按账号开关；缺省 true 兼容旧服务端） */
  function castAllowed() {
    return !(state.cast && state.cast.castAllowed === false);
  }
  /** 小爱音箱是否正被别的用户占用（本机未处于流转模式时才锁按钮） */
  function castLockedByOther() {
    const l = state.castLock;
    return !!(l && l.busy && !l.mine);
  }
  function castLockWho() { return (state.castLock && state.castLock.name) || '其他用户'; }
  function paintCastButtons() {
    const on = !!state.castOn;
    const allowed = castAllowed();
    const locked = !on && castLockedByOther();
    document.querySelectorAll('#npcCast, #plCast').forEach((b) => {
      // 未开启流转权限的账号不显示流转入口（管理员重新开启后下次状态轮询恢复）
      b.hidden = !allowed;
      b.classList.toggle('is-on', on);
      b.classList.toggle('is-locked', locked);
      b.setAttribute('aria-pressed', String(on));
      b.setAttribute('aria-disabled', locked ? 'true' : 'false');
      b.title = on ? '正在通过小爱音箱播放（再点一下取消推送，切回本机）'
        : locked ? ('小爱音箱正由「' + castLockWho() + '」推送，结束后才能再推')
        : '推送到小爱音箱';
      b.setAttribute('aria-label', b.title);
    });
    paintCastTag();
  }
  function paintCastTag() {
    const c = state.cast || {};
    const cs = state.castSync || {};
    const text = state.castOn ? ((cs.playing ? '小爱播放中' : '小爱已暂停') + (c.deviceName ? ' · ' + c.deviceName : '')) : '';
    ['npcCastTag', 'plCastTag'].forEach((id) => {
      const el = $(id);
      if (!el) return;
      el.hidden = !state.castOn;
      const tx = $(id + 'Text');
      if (tx) tx.textContent = text; else el.textContent = text;
    });
  }
  function applyCastLockFrom(c) {
    if (c && c.castAllowed === false) {
      // 管理员刚关闭了这个账号的流转权限：收起气泡；正在流转则退出并接回本机（服务端已自动停掉音箱）
      if (state.castPopOpen) closeCastPop();
      if (state.castOn) castFallbackToLocal('当前账号未开启小爱流转，已切回本机播放', null, { autoplay: true });
    }
    const cur = (c && c.castLock) || null;
    state.castLock = cur;
    // 气泡正开着时被别人抢先占用 → 关掉气泡并提示
    if (state.castPopOpen && cur && cur.busy && !cur.mine) {
      closeCastPop();
      toast('小爱音箱正由「' + (cur.name || '其他用户') + '」推送，等对方结束后再推');
    }
    paintCastButtons();
  }
  async function refreshCastUi() {
    try {
      const c = await api('/api/v1/cast/status');
      state.cast = c;
      applyCastLockFrom(c);
    } catch (e) { /* 忽略：流转状态不影响正常听歌 */ }
  }
  /** 占用状态轮询（所有登录用户）：只合并占用锁与设备信息；流转中不用本地快照覆盖 live 轮询维护的 status/lastCast */
  async function refreshCastPresence() {
    try {
      const c = await api('/api/v1/cast/status');
      if (state.castOn && state.cast) {
        state.cast.castLock = c.castLock;
        state.cast.deviceName = c.deviceName;
        state.cast.deviceModel = c.deviceModel;
        state.cast.volumeFloor = c.volumeFloor;
        state.cast.castAllowed = c.castAllowed; // 权限被管理员关闭时据此退出流转
      } else {
        state.cast = c;
      }
      applyCastLockFrom(c);
    } catch (e) { /* 忽略：下次再试 */ }
  }
  function startCastPresencePoll(delay) {
    clearTimeout(state.castLockPoll);
    state.castLockPoll = null;
    const seq = (state.castPresenceSeq = (state.castPresenceSeq || 0) + 1);
    if (!state.token || !state.user) return;
    const tick = async () => {
      if (seq !== state.castPresenceSeq || !state.token || !state.user) return;
      await refreshCastPresence();
      if (seq !== state.castPresenceSeq || !state.token || !state.user) return;
      state.castLockPoll = setTimeout(tick, document.hidden ? 8000 : 3000);
    };
    state.castLockPoll = setTimeout(tick, delay == null ? 3000 : delay);
  }
  function stopCastPresencePoll() {
    state.castPresenceSeq = (state.castPresenceSeq || 0) + 1;
    clearTimeout(state.castLockPoll);
    state.castLockPoll = null;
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
    const cs = state.castSync || {};
    const lc = (state.cast && state.cast.lastCast) || {};
    const t = currentTrack();
    return Number(cs.dur) || Number(lc.durationMs) || Number(t && t.durationMs) || 0;
  }
  function castPosMs() {
    const cs = state.castSync;
    if (!cs) return 0;
    let p = Number(cs.posBase) || 0;
    // 只做界面平滑显示：时钟在走（已确认播放且未冻结）才按本机流逝时间推进；判定播完一律用服务端时间
    if (cs.playing && cs.anchored && cs.srvAt > 0) p += Math.max(0, Date.now() - (cs.at || Date.now()));
    const dur = castTrackDurMs();
    if (dur > 0) p = Math.min(p, dur);
    return Math.max(0, p);
  }
  function castPaintProgress() {
    if (!state.castOn || !state.castSync) return;
    const dur = castTrackDurMs();
    const pos = castPosMs();
    $('plCur').textContent = fmtTime(pos / 1000);
    $('npcCur').textContent = fmtClock(pos / 1000);
    if (dur > 0) {
      $('plDur').textContent = fmtTime(dur / 1000);
      $('npcDur').textContent = fmtClock(dur / 1000);
      const el = $('plProgress');
      if (el && document.activeElement !== el) setProgress(pos / dur);
    }
    if (state.playerOpen) updateLyricHighlight(false);
    if ('mediaSession' in navigator && typeof navigator.mediaSession.setPositionState === 'function' && dur > 0) {
      const now = Date.now();
      if (!state.lastPosUi || now - state.lastPosUi > 1000) {
        state.lastPosUi = now;
        try { navigator.mediaSession.setPositionState({ duration: dur / 1000, playbackRate: 1, position: Math.min(pos / 1000, dur / 1000) }); } catch (e) { /* ignore */ }
      }
    }
  }
  function castSetPlayingUi(playing) {
    state.playing = !!playing;
    setPlayIcon(!!playing);
    syncDiscSpin();
    paintCastTag();
    if ('mediaSession' in navigator) {
      try { navigator.mediaSession.playbackState = playing ? 'playing' : 'paused'; } catch (e) { /* ignore */ }
    }
  }
  function castSetVolume(raw, immediate) {
    const v = Math.max(0, Math.min(100, Math.round(Number(raw) || 0)));
    state.speakerVol = v;
    state.castVolAt = Date.now();
    if (state.cast) { state.cast.status = state.cast.status || {}; state.cast.status.volume = v; }
    syncVolumeUi();
    syncMute();
    const send = async () => {
      state.castVolTimer = null;
      try {
        const d = await api('/api/v1/cast/volume', { method: 'POST', body: { volume: v } });
        if (state.castOn && state.speakerVol === v && d && typeof d.volume === 'number') {
          state.speakerVol = d.volume;
          if (state.cast && state.cast.status) state.cast.status.volume = d.volume;
          syncVolumeUi();
          syncMute();
        }
      } catch (e) { toast('调节小爱音箱音量失败：' + e.message); }
    };
    clearTimeout(state.castVolTimer);
    if (immediate) send(); else state.castVolTimer = setTimeout(send, 140);
  }
  /** 当前型号把音量设到 0 时实际会落到的最低音量（服务端按型号给出，未知型号默认 12）；≤ 该值即视为已静音 */
  function castFloor() {
    const f = Number(state.cast && state.cast.volumeFloor);
    return isFinite(f) && f >= 0 ? f : 0;
  }
  function castMutedNow() {
    return !!(state.castOn && state.speakerVol != null && state.speakerVol <= castFloor());
  }
  function castToggleMute() {
    if (!castMutedNow()) {
      // 记住静音前的音量（至少高于该型号下限一档，否则解除静音也还是最低档）
      state.castPrevVol = Math.max(state.speakerVol || 0, castFloor() + 1);
      castSetVolume(0);
    } else {
      castSetVolume(state.castPrevVol || state.prefs.volume || 50);
    }
  }
  function castStopTimers() {
    clearTimeout(state.castTimer); state.castTimer = null;
    clearInterval(state.castProgressTimer); state.castProgressTimer = null;
    clearTimeout(state.castVolTimer); state.castVolTimer = null;
    state.castTickSeq = (state.castTickSeq || 0) + 1;
  }
  /** 流转期间本机不出声，后台标签页会被浏览器节流（隐藏几分钟后定时器降到每分钟一次 → 播完很久才切歌）。
   *  用一段几乎听不见（低频 + 音量 0.01）的循环音频让页面保持「正在播放音频」，浏览器就不会深度节流流转轮询；
   *  自动播放被拒时忽略，最坏情况退回普通节流。离开流转即停。 */
  const CAST_KEEPALIVE_SRC = 'data:audio/wav;base64,UklGRgwEAABXQVZFZm10IBAAAAABAAEAQB8AAEAfAAABAAgAZGF0YegDAACAgYKDhIWGh4iJiYqLjIyNjo6Oj4+PkJCQkJCQkI+Pj46Ojo2MjIuKiYmIh4aFhIOCgYB/fn18e3p5eHd3dnV0dHNycnJxcXFwcHBwcHBwcXFxcnJyc3R0dXZ3d3h5ent8fX5/gIGCg4SFhoeIiYmKi4yMjY6Ojo+Pj5CQkJCQkJCPj4+Ojo6NjIyLiomJiIeGhYSDgoGAf359fHt6eXh3d3Z1dHRzcnJycXFxcHBwcHBwcHFxcXJycnN0dHV2d3d4eXp7fH1+f4CBgoOEhYaHiImJiouMjI2Ojo6Pj4+QkJCQkJCQj4+Pjo6OjYyMi4qJiYiHhoWEg4KBgH9+fXx7enl4d3d2dXR0c3JycnFxcXBwcHBwcHBxcXFycnJzdHR1dnd3eHl6e3x9fn+AgYKDhIWGh4iJiYqLjIyNjo6Oj4+PkJCQkJCQkI+Pj46Ojo2MjIuKiYmIh4aFhIOCgYB/fn18e3p5eHd3dnV0dHNycnJxcXFwcHBwcHBwcXFxcnJyc3R0dXZ3d3h5ent8fX5/gIGCg4SFhoeIiYmKi4yMjY6Ojo+Pj5CQkJCQkJCPj4+Ojo6NjIyLiomJiIeGhYSDgoGAf359fHt6eXh3d3Z1dHRzcnJycXFxcHBwcHBwcHFxcXJycnN0dHV2d3d4eXp7fH1+f4CBgoOEhYaHiImJiouMjI2Ojo6Pj4+QkJCQkJCQj4+Pjo6OjYyMi4qJiYiHhoWEg4KBgH9+fXx7enl4d3d2dXR0c3JycnFxcXBwcHBwcHBxcXFycnJzdHR1dnd3eHl6e3x9fn+AgYKDhIWGh4iJiYqLjIyNjo6Oj4+PkJCQkJCQkI+Pj46Ojo2MjIuKiYmIh4aFhIOCgYB/fn18e3p5eHd3dnV0dHNycnJxcXFwcHBwcHBwcXFxcnJyc3R0dXZ3d3h5ent8fX5/gIGCg4SFhoeIiYmKi4yMjY6Ojo+Pj5CQkJCQkJCPj4+Ojo6NjIyLiomJiIeGhYSDgoGAf359fHt6eXh3d3Z1dHRzcnJycXFxcHBwcHBwcHFxcXJycnN0dHV2d3d4eXp7fH1+f4CBgoOEhYaHiImJiouMjI2Ojo6Pj4+QkJCQkJCQj4+Pjo6OjYyMi4qJiYiHhoWEg4KBgH9+fXx7enl4d3d2dXR0c3JycnFxcXBwcHBwcHBxcXFycnJzdHR1dnd3eHl6e3x9fn+AgYKDhIWGh4iJiYqLjIyNjo6Oj4+PkJCQkJCQkI+Pj46Ojo2MjIuKiYmIh4aFhIOCgYB/fn18e3p5eHd3dnV0dHNycnJxcXFwcHBwcHBwcXFxcnJyc3R0dXZ3d3h5ent8fX5/';
  let castKeepAliveEl = null;
  function castKeepAliveOn() {
    try {
      if (!castKeepAliveEl) {
        castKeepAliveEl = new Audio(CAST_KEEPALIVE_SRC);
        castKeepAliveEl.loop = true;
        castKeepAliveEl.volume = 0.01;
        castKeepAliveEl.setAttribute('aria-hidden', 'true');
      }
      const p = castKeepAliveEl.play();
      if (p && p.catch) p.catch(() => {});
    } catch (e) { /* ignore */ }
  }
  function castKeepAliveOff() {
    try { if (castKeepAliveEl) { castKeepAliveEl.pause(); castKeepAliveEl.currentTime = 0; } } catch (e) { /* ignore */ }
  }
  function castEnterMode() {
    castKeepAliveOn();
    state.castOn = true;
    state.castGen = (state.castGen || 0) + 1;
    state.castEndedToken = '';
    const st = state.cast && state.cast.status;
    state.speakerVol = st && typeof st.volume === 'number' && st.volume >= 0 ? st.volume : null;
    state.castPrevVol = null;
    syncVolumeUi();
    syncMute();
    paintCastButtons();
    clearInterval(state.castProgressTimer);
    state.castProgressTimer = setInterval(() => { if (state.castOn) castPaintProgress(); }, 250);
  }
  function castLeaveMode() {
    castKeepAliveOff();
    state.castOn = false;
    state.castQueueManaged = false;
    state.castSync = null;
    state.castGen = (state.castGen || 0) + 1;
    state.castEndedToken = '';
    state.castOpPending = 0;
    castStopTimers();
    state.speakerVol = null;
    castFlagClear();
    syncVolumeUi();
    syncMute();
    paintCastButtons();
  }
  /** 一次推流成功返回后，建立该曲的同步基线（token 防止把上一次推流的探测结果套到新曲上） */
  function castAdoptPush(d, trackId, seq) {
    const lc = (d && d.lastCast) || {};
    state.cast = state.cast || {};
    if (d && d.status) state.cast.status = d.status;
    if (d && d.deviceName) state.cast.deviceName = d.deviceName;
    if (lc.token) state.cast.lastCast = lc;
    if (d && Object.prototype.hasOwnProperty.call(d, 'queue')) { state.castQueueManaged = !!(d.queue && d.queue.active); state.cast.queue = d.queue; }
    const t = currentTrack();
    const dur = Number(lc.durationMs) || Number(t && t.durationMs) || 0;
    state.castSync = castNewSync(lc.token, lc.trackId || trackId, dur, true);
    state.castSync.pushSeq = seq;
    if (d && d.status && typeof d.status.volume === 'number' && d.status.volume >= 0 && state.speakerVol == null) {
      state.speakerVol = d.status.volume;
      syncVolumeUi();
      syncMute();
    }
    castFlagSave(lc.token, lc.trackId || trackId);
  }
  /** 状态轮询：每 ~1 秒问一次 /api/v1/cast/live，把音箱的真实状态、进度套回播放器 */
  function castStartSync(delayMs) {
    if (!state.castOn) return;
    clearTimeout(state.castTimer);
    const tickId = ++state.castTickSeq;
    const gen = state.castGen;
    const alive = () => state.castOn && gen === state.castGen && tickId === state.castTickSeq;
    const schedule = (ms) => { if (!alive()) return; clearTimeout(state.castTimer); state.castTimer = setTimeout(tick, ms); };
    const tick = async () => {
      if (!alive()) return;
      const cs = state.castSync;
      if (!cs || !cs.token) { schedule(300); return; }
      const token = cs.token;
      let d;
      try { d = await api('/api/v1/cast/live'); }
      catch (e) {
        if (!alive()) return;
        // 管理员关闭了该账号的流转权限：立即退出流转接回本机，不再重试
        if (e && e.message && e.message.indexOf('小爱流转') >= 0) {
          castFallbackToLocal('当前账号未开启小爱流转，已切回本机播放', null, { autoplay: true });
          return;
        }
        const c2 = state.castSync;
        if (!c2 || c2.token !== token) { schedule(400); return; }
        c2.fails = (c2.fails || 0) + 1;
        if (c2.fails >= 4) { castFallbackToLocal('连接小爱音箱失败，已切回本机播放', null, { autoplay: true }); return; }
        schedule(1500); return;
      }
      if (!alive()) return;
      const cur = state.castSync;
      if (!cur || cur.token !== token) { schedule(400); return; }
      if (!d.lastCast) {
        // 服务端已没有本次流转会话（管理员强制结束 / 服务重启）：退出流转，本机接着放
        castFallbackToLocal('小爱推送已被结束，已切回本机播放', null, { autoplay: true });
        return;
      }
      const lc = d.lastCast;
      if (d && Object.prototype.hasOwnProperty.call(d, 'queue')) {
        state.castQueueManaged = !!(d.queue && d.queue.active);
        if (state.cast) state.cast.queue = d.queue;
      }
      if (lc.token && lc.token !== token) {
        // 服务端托管队列自动切了下一首（或其它端推了新曲）：接管新歌显示与进度，本端不再自行推流
        castAdoptServerTrack(d, lc);
        schedule(500);
        return;
      }
      cur.fails = 0;
      if (state.cast) { state.cast.status = d.status || state.cast.status; if (d.lastCast) state.cast.lastCast = d.lastCast; }
      const keep = castApplyLive(d.status || {}, lc, d.serverNow);
      if (!alive() || !keep) return;
      schedule((state.castSync && state.castSync.playing) ? 900 : 1800);
    };
    state.castTimer = setTimeout(tick, delayMs == null ? 700 : delayMs);
  }
  /** 把一次实时探测结果套到同步状态与播放器 UI；返回 false 表示已触发自动续播/退出流转，当前轮询应让位
   *  判定核心：可冻结的歌曲时钟。
   *  - 时钟只在「确认音箱在播我们推的流」时走；暂停 / 小爱语音打断 / 按键暂停 / 位置冻结 / 尚未起播时时钟停住；
   *  - 推进用服务端时间戳 serverNow 的差值，不看本机时钟与服务端时钟的偏差；
   *  - 只有时钟走到曲尾（或停止时已在曲尾附近）才算自然播完；中途停下只当暂停，绝不切歌。 */
  function castApplyLive(stt, lc, serverNow) {
    const cs = state.castSync;
    if (!cs || !state.castOn) return false;
    if (state.castOpPending > 0) return true;
    const now = Date.now();
    const T = Number(serverNow) || Date.now();
    const elapsed = cs.srvAt > 0 && T >= cs.srvAt ? (T - cs.srvAt) : 0;
    cs.srvAt = T;
    const playState = Number(stt.status);
    if (typeof stt.volume === 'number' && stt.volume >= 0 && !state.castVolTimer && now - (state.castVolAt || 0) > 1200 && state.speakerVol !== stt.volume) {
      state.speakerVol = stt.volume;
      syncVolumeUi();
      syncMute();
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
    const wasPlaying = !!cs.playing;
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
      cs.otherCnt = (cs.otherCnt || 0) + 1;
      if (cs.otherCnt >= 3) {
        cs.otherCnt = 0;
        castFallbackToLocal('小爱音箱开始播放其它内容，已切回本机播放', null, { autoplay: true });
        return false;
      }
      cs.at = now;
    } else {
      if (resumeGrace && cs.playing) {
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
  /** 这一首自然放完：按播放模式自动续播下一首（规则与本地 nextTrack(true) 一致） */
  function castQueueMode() {
    return state.playMode === 'one' || state.playMode === 'shuffle' ? state.playMode : 'list';
  }
  function castQueuePayload(index, playNow) {
    const ids = (state.queue || []).map((t) => (t && t.id) || '').filter(Boolean).slice(0, 10000);
    const cur = currentTrack();
    return { trackIds: ids, index: index == null ? Math.max(0, state.qIndex) : index, currentTrackId: cur ? cur.id : '', mode: castQueueMode(), playNow: playNow !== false };
  }
  /** 调服务端托管队列接口；旧服务端（1.0.10 及更早无此接口，返回 404）自动退回单机 /cast/play 保持兼容 */
  async function postCastQueue(payload, fallbackTrackId) {
    try {
      return await api('/api/v1/cast/queue', { method: 'POST', body: payload });
    } catch (e) {
      if (e && /404/.test(String(e.message || ''))) {
        if (payload && payload.playNow === false) return { ok: true, queue: null };
        return await api('/api/v1/cast/play', { method: 'POST', body: { trackId: fallbackTrackId } });
      }
      throw e;
    }
  }
  let castQueueMetaTimer = null;
  function syncCastQueueMeta() {
    if (!state.castOn || !state.castQueueManaged || !state.queue.length) return;
    clearTimeout(castQueueMetaTimer);
    castQueueMetaTimer = setTimeout(() => {
      if (!state.castOn || !state.castQueueManaged) return;
      api('/api/v1/cast/queue', { method: 'POST', body: castQueuePayload(null, false) }).catch(() => {});
    }, 250);
  }
  /** 服务端把歌切到了另一首（本端没有发起推流）：对齐本地队列下标、刷新歌曲信息并接管新 token 的进度 */
  function castAdoptServerTrack(d, lc) {
    const q = state.queue || [];
    const qInfo = d && d.queue;
    let idx = -1;
    if (qInfo && Number.isInteger(qInfo.index) && q[qInfo.index] && q[qInfo.index].id === lc.trackId) idx = qInfo.index;
    if (idx < 0) idx = q.findIndex((x) => x && x.id === lc.trackId);
    state.castEndedToken = '';
    if (state.cast) { state.cast.status = (d && d.status) || state.cast.status; state.cast.lastCast = lc; }
    if (idx >= 0) {
      state.qIndex = idx;
      state.pendingSeek = 0;
      setProgress(0);
      resetTonearm();
      applyNowPlaying(q[idx]);
    } else {
      $('npcTitle').textContent = lc.title || '未知歌曲';
      $('npcArtist').textContent = lc.artist || '未知艺术家';
      $('plCur').textContent = '00:00';
      $('npcCur').textContent = '00:00';
      document.title = (lc.title || '未知歌曲') + ' - 青柠音乐';
    }
    const dur = Number(lc.durationMs) || (idx >= 0 ? Number(q[idx].durationMs) : 0) || 0;
    state.castSync = castNewSync(lc.token, lc.trackId, dur, true);
    castSetPlayingUi(true);
    castPaintProgress();
    castFlagSave(lc.token, lc.trackId);
    refreshPlayingHighlight();
  }
  function castDoEnded(lc) {
    if (!state.castOn) return false;
    const token = (lc && lc.token) || '';
    if (state.castQueueManaged) {
      // 服务端托管连播：自动切歌由服务端执行，本端只停本地时钟并继续轮询，等新 token 出现再接管显示
      if (token && state.castEndedToken === token) return true;
      state.castEndedToken = token;
      if (state.castSync) state.castSync.playing = false;
      castSetPlayingUi(false);
      castPaintProgress();
      return true;
    }
    if (token && state.castEndedToken === token) return true;
    state.castEndedToken = token;
    const q = state.queue;
    if (!q.length) { if (state.castSync) state.castSync.playing = false; castSetPlayingUi(false); return false; }
    if (state.playMode === 'one') { castPlayIndex(state.qIndex); return false; }
    if (q.length <= 1) { roamPlay(true); return false; }
    if (state.playMode === 'shuffle') { castPlayIndex(pickShuffleIndex()); return false; }
    castPlayIndex(state.qIndex + 1 < q.length ? state.qIndex + 1 : 0);
    return false;
  }
  function castGoNext() {
    if (!state.queue.length) return;
    if (state.queue.length <= 1 && state.playMode !== 'one') { roamPlay(true); return; }
    if (state.playMode === 'shuffle') { castPlayIndex(pickShuffleIndex()); return; }
    castPlayIndex(state.qIndex + 1 < state.queue.length ? state.qIndex + 1 : 0);
  }
  function castGoPrev() {
    if (!state.queue.length) return;
    if (state.playMode === 'shuffle') { castPlayIndex(pickShuffleIndex()); return; }
    castPlayIndex(state.qIndex - 1 >= 0 ? state.qIndex - 1 : state.queue.length - 1);
  }
  /** 流转模式下切换曲目：本机 audio 继续静音不动，只把新曲推给音箱并更新播放器 UI */
  async function castPlayIndex(index) {
    const list = state.queue;
    if (index < 0 || index >= list.length) return;
    const t = list[index];
    state.qIndex = index;
    state.pendingSeek = 0;
    state.lastPosSave = 0;
    setProgress(0);
    resetTonearm();
    applyNowPlaying(t);
    const seq = ++state.castPushSeq;
    const gen = state.castGen;
    state.castEndedToken = '';
    state.castSync = castNewSync('', t.id, t.durationMs, true);
    state.castSync.pushSeq = seq;
    castSetPlayingUi(true);
    castPaintProgress();
    try {
      const d = await postCastQueue(castQueuePayload(index, true), t.id);
      if (!state.castOn || gen !== state.castGen || seq !== state.castPushSeq) return;
      castAdoptPush(d, t.id, seq);
      castSetPlayingUi(true);
      castPaintProgress();
      castStartSync();
      if (d && d.transcode) toast('已转为 ' + String(d.format).toUpperCase() + ' 并推送到小爱音箱');
    } catch (e) {
      if (!state.castOn || gen !== state.castGen || seq !== state.castPushSeq) return;
      toast('推送到小爱失败：' + e.message);
      if (state.castSync) { state.castSync.playing = false; state.castSync.token = ''; }
      castSetPlayingUi(false);
      castPaintProgress();
      refreshCastPresence();
    }
  }
  /** 弹出的小气泡里点一下音箱：把当前曲推送到小爱，进入流转模式 */
  async function startCastPush() {
    const t = currentTrack();
    if (!t) { toast('还没有播放中的歌曲，先从曲库点一首歌'); return; }
    const c = state.cast || {};
    if (!c.loggedIn) { toast(c.configured || c.account ? '小米账号登录已失效，请到「设置 → 小爱音箱」重新登录或扫码' : '请先到「设置 → 小爱音箱」扫码绑定小米账号'); return; }
    if (!c.deviceName) { toast('还没有选择音箱，请先到「设置 → 小爱音箱」选一台小爱音箱'); return; }
    closeCastPop();
    const wasLocalPlaying = !audio.paused;
    const localPos = Number(audio.currentTime) || 0;
    const already = state.castOn;
    if (!already) {
      castEnterMode();
      if (!audio.paused) audio.pause();
    }
    const seq = ++state.castPushSeq;
    const gen = ++state.castGen;
    state.castEndedToken = '';
    state.castSync = castNewSync('', t.id, t.durationMs, true);
    state.castSync.pushSeq = seq;
    setProgress(0);
    $('plCur').textContent = '00:00';
    $('npcCur').textContent = '00:00';
    castSetPlayingUi(true);
    castPaintProgress();
    try {
      const d = await postCastQueue(castQueuePayload(state.qIndex, true), t.id);
      if (!state.castOn || gen !== state.castGen || seq !== state.castPushSeq) return;
      castAdoptPush(d, t.id, seq);
      castSetPlayingUi(true);
      castPaintProgress();
      castStartSync();
      toast('已推送到「' + ((d && d.deviceName) || c.deviceName || '小爱音箱') + '」：' + t.title + (d && d.transcode ? '（已转为 ' + String(d.format).toUpperCase() + '）' : ''));
    } catch (e) {
      if (gen !== state.castGen) return;
      // 推送失败：若这是从本机发起的，退回本机原来的进度
      if (!already) castFallbackToLocal('推送到小爱失败：' + e.message, localPos, { autoplay: wasLocalPlaying });
      else { toast('推送到小爱失败：' + e.message); if (state.castSync) { state.castSync.playing = false; state.castSync.token = ''; } castSetPlayingUi(false); }
      refreshCastPresence();
    }
  }
  /**
   * 流转模式：把音箱明确设为播放（true）或暂停（false）。
   * 与 [castTogglePlay] 不同，这里是幂等语义：系统媒体键的 play / pause 必须走这里，
   * 否则「已是播放态再收到 play」会被错误地切成暂停。
   */
  async function castSetPlaying(target) {
    if (!state.castOn) return;
    const cs = state.castSync;
    if (!cs) return;
    target = !!target;
    if ((state.castOpPending || 0) > 0) return; // 上一次控制尚未完成：忽略连点，避免竞态
    if (!cs.token) {
      // 上次推送没成功：要播放就重推当前曲；要暂停则只需把 UI 置为暂停
      if (target) castPlayIndex(state.qIndex);
      else { cs.playing = false; cs.resumeGraceUntil = 0; castSetPlayingUi(false); castPaintProgress(); }
      return;
    }
    if (!!cs.playing === target) {
      // 已经是目标状态：只校准 UI，不重复给音箱发指令
      castSetPlayingUi(target);
      castPaintProgress();
      return;
    }
    const wasPlaying = !!cs.playing;
    const seq = (state.castOpSeq = (state.castOpSeq || 0) + 1);
    state.castOpPending = (state.castOpPending || 0) + 1;
    if (wasPlaying) cs.posBase = castPosMs();
    cs.playing = target;
    cs.anchored = true; cs.srvAt = 0; cs.at = Date.now();
    cs.lastRepPos = 0; cs.posMoved = false; cs.lastRepAt = 0; cs.frozen = false;
    cs.otherCnt = 0;
    cs.resumeGraceUntil = target ? (Date.now() + 4500) : 0;
    castSetPlayingUi(target);
    castPaintProgress();
    try {
      const d = await api('/api/v1/cast/' + (target ? 'resume' : 'pause'), { method: 'POST' });
      if (state.castOn && state.castSync === cs && seq === state.castOpSeq) {
        const stt = (d && d.status) || {};
        if (state.cast) state.cast.status = stt;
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
      if (state.castOn && state.castSync === cs && seq === state.castOpSeq) {
        cs.playing = wasPlaying;
        cs.srvAt = 0; cs.at = Date.now();
        cs.resumeGraceUntil = 0;
        castSetPlayingUi(wasPlaying);
        toast('控制小爱音箱失败：' + e.message);
      }
    } finally {
      state.castOpPending = Math.max(0, (state.castOpPending || 1) - 1);
      if (state.castOn && state.castSync === cs && seq === state.castOpSeq) castStartSync(900);
    }
  }
  /** 流转模式下的播放/暂停按钮：切换当前状态 */
  function castTogglePlay() {
    if (!state.castOn) return;
    const cs = state.castSync;
    if (!cs) return;
    return castSetPlaying(!cs.playing);
  }
  /** 本机从指定进度装载并播放当前曲（取消推送 / 音箱被占用 / 推送失败时用） */
  function localResumeTrack(t, posMs, autoplay) {
    state.transcodeTried = '';
    state.pendingSeek = 0;
    state.lastPosSave = 0;
    const dur = Number(t.durationMs) || 0;
    setProgress(dur > 0 ? Math.min(1, Math.max(0, posMs / dur)) : 0);
    $('plCur').textContent = fmtTime(posMs / 1000);
    $('npcCur').textContent = fmtClock(posMs / 1000);
    if (dur > 0) { $('plDur').textContent = fmtTime(dur / 1000); $('npcDur').textContent = fmtClock(dur / 1000); }
    resetTonearm();
    if (state.localLoadedId !== t.id) { audio.src = streamUrl(t); state.localLoadedId = t.id; }
    let done = false;
    const apply = () => {
      if (done) return; done = true;
      try {
        const d = isFinite(audio.duration) ? audio.duration : dur / 1000;
        if (posMs > 1000 && d > 0) audio.currentTime = Math.min(Math.max(0, d - 0.3), posMs / 1000);
      } catch (e) { /* ignore */ }
      if (autoplay) {
        audio.play().then(() => { state.playing = true; setPlayIcon(true); syncDiscSpin(); }).catch((err) => { if (err && err.name === 'NotSupportedError') return; toast('播放失败：' + (err.message || err)); });
      } else { state.playing = false; setPlayIcon(false); syncDiscSpin(); }
      updateLyricHighlight(true);
    };
    if (audio.readyState >= 1) apply(); else audio.addEventListener('loadedmetadata', apply, { once: true });
  }
  /** 退出流转并把本机播放接回来（取消推送 / 音箱被占用 / 连接失败 / 推送失败共用） */
  function castFallbackToLocal(message, posOverrideMs, opts) {
    opts = opts || {};
    if (!state.castOn) return;
    const t = currentTrack();
    const pos = typeof posOverrideMs === 'number' ? posOverrideMs : castPosMs();
    castLeaveMode();
    closeCastPop();
    if (message) toast(message);
    if (t) localResumeTrack(t, pos, opts.autoplay !== false);
  }
  /** 再点一下流转按钮：停止小爱播放并清掉流转会话，本机从当前进度继续播放 */
  async function cancelCastToLocal() {
    if (!state.castOn) return;
    const t = currentTrack();
    const pos = castPosMs();
    castLeaveMode();
    closeCastPop();
    try {
      const d = await api('/api/v1/cast/stop', { method: 'POST' });
      if (state.cast) { state.cast.lastCast = null; state.cast.status = (d && d.status) || state.cast.status; }
    } catch (e) {
      if (state.cast) { state.cast.lastCast = null; }
    }
    paintCastButtons();
    if (t) {
      localResumeTrack(t, pos, true);
      toast('已取消推送，本机从 ' + fmtClock(pos / 1000) + ' 继续播放');
    } else {
      castSetPlayingUi(false);
    }
  }
  /** 页面刷新/重新登录后接管仍在进行的流转（本机保持静音，继续同步/控制音箱） */
  async function tryRestoreCastMode() {
    const f = castFlagRead();
    if (!f || !f.token) return;
    const c = state.cast;
    if (c && c.castAllowed === false) { castFlagClear(); return; }
    let cur = currentTrack();
    const sq = c && c.queue;
    const srvManaged = !!(sq && sq.active && String(sq.userId) === String(pbUid()) && c.lastCast && c.lastCast.trackId);
    if (srvManaged) {
      const mi = state.queue.findIndex((x) => x && x.id === c.lastCast.trackId);
      if (mi >= 0) { state.qIndex = mi; cur = state.queue[mi]; }
    }
    const okToken = srvManaged || (c && c.lastCast && c.lastCast.token === f.token);
    if (!c || !c.loggedIn || !c.lastCast || !okToken || !cur || cur.id !== c.lastCast.trackId) { castFlagClear(); return; }
    let live = null;
    try { live = await api('/api/v1/cast/live'); } catch (e) { castFlagClear(); return; }
    const stt = (live && live.status) || {};
    const lc = (live && live.lastCast) || c.lastCast;
    const now = Date.now();
    const dur = (Number(stt.durationMs) > 5000 ? Number(stt.durationMs) : 0) || Number(lc.durationMs) || 0;
    const ours = !!(stt.playing && stt.isOurs);
    const pausedOurs = Number(stt.status) === 2;
    const reportedPos = Number(stt.positionMs) > 0 ? Number(stt.positionMs) : 0;
    // 服务端时间基准估算已播位置（lc.startedAt 与 serverNow 同为服务端时钟）：只有音箱还在播我们的流或刚播完时才接管
    const estPos = reportedPos > 0 ? reportedPos : (() => {
      const started = Number(lc.startedAt) || 0;
      const anchor = Number(live && live.serverNow) || Date.now();
      if (!started) return 0;
      return Math.max(0, Math.min(dur || 1e12, anchor - started));
    })();
    const nearEnd = dur > 0 && estPos >= dur - 8000;
    if (!(ours || pausedOurs || nearEnd)) { castFlagClear(); return; }
    if (!audio.paused) audio.pause();
    castEnterMode();
    if (srvManaged) state.castQueueManaged = true;
    state.cast.status = stt;
    state.cast.lastCast = lc;
    const playing = ours;
    state.castSync = castNewSync(lc.token, cur.id, dur, playing);
    state.castSync.anchored = true;
    state.castSync.srvAt = Number(live && live.serverNow) || 0;
    state.castSync.at = now;
    state.castSync.posBase = Math.min(Math.max(0, estPos), dur > 0 ? dur : 1e12);
    state.castSync.lastRepPos = reportedPos;
    state.castSync.lastRepAt = reportedPos > 0 ? now : 0;
    castSetPlayingUi(playing);
    castStartSync(500);
    castPaintProgress();
  }
  function closeCastPop() {
    const pop = $('castPop');
    if (pop) { pop.hidden = true; pop.innerHTML = ''; }
    state.castPopOpen = false;
  }
  function openCastPop(anchor) {
    const c = state.cast || {};
    if (!c.loggedIn) { toast(c.configured || c.account ? '小米账号登录已失效，请到「设置 → 小爱音箱」重新登录或扫码' : '请先到「设置 → 小爱音箱」扫码绑定小米账号'); return; }
    if (!c.deviceName) { toast('还没有选择音箱，请先到「设置 → 小爱音箱」选一台小爱音箱'); return; }
    const pop = $('castPop');
    if (!pop || !anchor) return;
    const t = currentTrack();
    pop.innerHTML = '<button type="button" class="cast-pop-item" id="castPopItem" aria-label="推送到 ' + esc(c.deviceName) + '">'
      + '<span class="cast-pop-ic" aria-hidden="true">' + ICON('speaker') + '</span>'
      + '<span class="cast-pop-tx"><b>' + esc(c.deviceName) + '</b><i>' + (t ? '点一下，把当前歌曲推送到这台小爱' : '先从曲库点一首歌，再推送到这台小爱') + '</i></span>'
      + '</button>';
    pop.hidden = false;
    const r = anchor.getBoundingClientRect();
    const pw = pop.offsetWidth || 252, ph = pop.offsetHeight || 64;
    let left = r.left + r.width / 2 - pw / 2;
    left = Math.max(12, Math.min(window.innerWidth - pw - 12, left));
    let top = r.top - ph - 10;
    if (top < 12) top = Math.min(window.innerHeight - ph - 12, r.bottom + 10);
    pop.style.left = Math.round(left) + 'px';
    pop.style.top = Math.round(top) + 'px';
    state.castPopOpen = true;
    const item = $('castPopItem');
    if (item) {
      item.focus({ preventScroll: true });
      item.addEventListener('click', () => { closeCastPop(); startCastPush(); });
    }
  }
  /** 流转按钮：未推送 → 弹「音箱图标 + 名称」小气泡，点一下即推送；推送中 → 再点一下取消推送并恢复本机播放 */
  function openCastPanel(ev) {
    const raw = ev && (ev.currentTarget || ev.target);
    const anchor = raw && raw.closest ? (raw.closest('#npcCast, #plCast') || raw) : raw;
    if (!castAllowed()) { toast('当前账号未开启小爱流转，请联系管理员'); return; }
    if (state.castOn) { closeCastPop(); cancelCastToLocal(); return; }
    if (state.castPopOpen) { closeCastPop(); return; }
    if (castLockedByOther()) {
      // 按钮置灰但保留点击反馈：说明是谁在用，并顺手刷新一次占用状态（对方可能刚好结束）
      toast('小爱音箱正由「' + castLockWho() + '」推送，等对方结束后才能再推');
      refreshCastPresence();
      return;
    }
    openCastPop(anchor || $('npcCast'));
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
    const back = $('npcOpen');
    if (back) back.focus({ preventScroll: true });
  }

  // ------------------------------------------------------------ 登录 / 会话
  // 登录页主标题按时段换词：清晨 / 午后 / 晚上 / 深夜（浏览器本地时间）
  function loginTimeWord(d) {
    const h = (d || new Date()).getHours();
    if (h >= 5 && h < 11) return '清晨';
    if (h >= 11 && h < 18) return '午后';
    if (h >= 18 && h < 23) return '晚上';
    return '深夜';
  }
  function syncLoginTitle() {
    const el = $('loginTitle');
    if (el) el.innerHTML = '自己的曲库，<br>' + loginTimeWord() + '慢慢听。';
  }
  function showLogin() {
    syncLoginTitle();
    stopQrLogin();
    switchLoginTab('pwd');
    $('setupView').classList.add('hidden');
    $('loginView').classList.remove('hidden');
    $('appView').classList.add('hidden');
    closeUserMenu();
    document.title = '登录 - 青柠音乐';
    $('loginUser').focus();
  }
  function userDisplayName(u) {
    if (!u) return '';
    return String(u.displayName || u.username || '').trim();
  }
  /* 头像：有自定义头像用图片，否则用昵称首字 + 渐变小圆 */
  function avatarHtml(u, cls) {
    const name = userDisplayName(u) || '?';
    if (u && u.avatar) return '<span class="' + cls + '"><img src="' + esc(u.avatar) + '" alt=""></span>';
    return '<span class="' + cls + '" aria-hidden="true">' + esc(name.charAt(0).toUpperCase() || '?') + '</span>';
  }
  function applyUserChip() {
    const u = state.user || {};
    const name = userDisplayName(u);
    const nm = $('userName');
    if (nm) nm.textContent = name;
    const av = $('userAvatar');
    if (av) {
      if (u.avatar) av.innerHTML = '<img src="' + esc(u.avatar) + '" alt="">';
      else av.textContent = (name || '?').trim().charAt(0).toUpperCase() || '?';
    }
    // 扫描曲库是管理员功能：非管理员隐藏左上扫描小按钮与头像菜单里的「扫描曲库」（服务端同样会 403）
    const admin = !!u.isAdmin;
    const sb = $('scanBtn');
    if (sb) sb.hidden = !admin;
    const sm = document.querySelector('#userMenu [data-menu="scan"]');
    if (sm) sm.hidden = !admin;
  }
  function showApp() {
    $('setupView').classList.add('hidden');
    $('loginView').classList.add('hidden');
    $('appView').classList.remove('hidden');
    applyUserChip();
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
      await afterLogin(data);
    } catch (e) {
      $('loginErr').textContent = e.message || '登录失败';
    } finally {
      $('loginBtn').disabled = false;
    }
  }
  /* 密码登录与扫码登录成功后共用：写入会话并进入主界面 */
  async function afterLogin(data) {
    state.token = data.token;
    state.user = data.user;
    localStorage.setItem(TOKEN_KEY, data.token);
    // 首次引导：账号已建好但第 2 步（小爱音箱）还没完成/跳过时，登录后接着引导（仅管理员）
    if (data.user && data.user.isAdmin) {
      try {
        const sst = await api('/api/v1/setup/status');
        if (sst && sst.needsCast) { showSetup(2, sst); return; }
      } catch (e) { /* 旧服务端没有该接口时忽略 */ }
    }
    showApp();
    await enterApp();
  }

  // ------------------------------------------------------------ 首次使用引导（1.0.2 起）
  // 首次安装打开 Web 端：第 1 步设置管理员账号密码（服务端不再内置默认密码），
  // 第 2 步绑定小爱音箱（复用设置页的小爱登录 / 扫码 / 设备选择逻辑），可跳过。
  const setupState = { step: 1, cast: null, busy: false };

  function setupCastReady() {
    const c = setupState.cast || {};
    return !!(c.loggedIn && c.deviceId);
  }
  function setupUpdateFinish() {
    const btn = $('setupFinishBtn');
    if (btn) btn.disabled = !setupCastReady();
  }
  function setupSetStepDot(step) {
    const d1 = $('setupDot1'), d2 = $('setupDot2');
    if (d1) { d1.classList.toggle('is-on', step === 1); d1.classList.toggle('is-done', step > 1); }
    if (d2) d2.classList.toggle('is-on', step === 2);
  }
  /** 引导第 2 步的小爱音箱卡片：未登录 → 米家扫码 + 账号密码登录（与设置页同款元素 id）；已登录 → 选择目标音箱 */
  function setupCastHtml(castD) {
    const c = castD || {};
    if (c.loggedIn) {
      const cur = c.deviceName
        ? ('当前：' + c.deviceName + (c.deviceModel ? '（' + c.deviceModel + '）' : ''))
        : '从米家账号下的小爱音箱里选一台';
      return '<div class="setup-cast__ok"><span class="setup-cast__ico" aria-hidden="true">' + ICON('speaker') + '</span>'
        + '<div><b>小米账号已登录</b><span>' + esc(c.account || '') + '</span></div></div>'
        + '<div class="field setup-field"><label for="setCastDevice">选择目标音箱</label>'
        + '<select id="setCastDevice" class="setup-select" aria-label="目标音箱" disabled><option value="">正在读取设备…</option></select>'
        + '<span class="setup-hint" id="setCastDevHint">' + esc(cur) + '</span></div>';
    }
    return '<div class="cast-qr" id="castQrBox">'
      + '<div class="cast-qr-imgwrap"><img id="castQrImg" class="cast-qr-img" alt="小米账号登录二维码" hidden>'
      + '<div class="cast-qr-mask" id="castQrMask" hidden><span id="castQrMaskText">二维码已过期</span><button type="button" class="set-btn" id="castQrRefresh"><span>刷新二维码</span></button></div></div>'
      + '<div class="cast-qr-side"><div class="cast-qr-status" id="castQrStatus" role="status" aria-live="polite">正在生成二维码…</div>'
      + '<p class="cast-qr-tips" id="castQrTips">正在向小米申请登录二维码…</p>'
      + '<div class="cast-qr-acts"><button type="button" class="set-btn" id="castQrReload"><span>换一张二维码</span></button></div></div></div>'
      + '<div class="setup-or"><span>或</span></div>'
      + '<button type="button" class="btn-ghost setup-pw-toggle" id="castPwToggle" aria-expanded="false" aria-controls="castPwWrap"><span>改用小米账号密码登录</span></button>'
      + '<div class="cast-pw setup-pw" id="castPwWrap" hidden>'
      + '<div class="cast-form" id="castLoginBox">'
      + '<input id="setCastUser" class="set-input" type="text" placeholder="小米账号（手机号 / 邮箱）" autocomplete="off" spellcheck="false" aria-label="小米账号">'
      + '<input id="setCastPass" class="set-input" type="password" placeholder="密码" autocomplete="off" aria-label="小米账号密码">'
      + '<button type="button" class="set-btn" id="setCastLogin">' + ICON('user') + '<span>登录</span></button></div>'
      + '<div class="cast-form" id="castCaptchaBox" hidden><img id="castCaptchaImg" class="cast-captcha-img" alt="图形验证码"><input id="castCaptchaCode" class="set-input" type="text" placeholder="输入图中字符" autocomplete="off" maxlength="8" aria-label="图形验证码">'
      + '<button type="button" class="set-btn" id="castCaptchaSubmit"><span>提交验证码</span></button><button type="button" class="set-btn" id="castCaptchaRefresh"><span>换一张</span></button></div>'
      + '<div class="cast-verify" id="castVerifyBox" hidden>'
      + '<div class="cast-verify-tip"><b>需要短信 / 邮箱二次验证</b><span>① 点下面按钮在新标签页打开小米验证页面　② 在小米页面点「获取验证码」　③ 把收到的验证码填到下面（不要在小米页面提交）</span></div>'
      + '<div class="cast-form"><a id="castVerifyLink" class="set-btn cast-verify-link" target="_blank" rel="noopener noreferrer" hidden><span>打开小米验证页面 ↗</span></a>'
      + '<input id="castVerifyCode" class="set-input" type="text" placeholder="短信 / 邮箱验证码" autocomplete="off" maxlength="10" aria-label="二次验证码"><button type="button" class="set-btn" id="castVerifySubmit"><span>完成验证</span></button></div></div>'
      + '</div>';
  }
  async function setupRenderCast() {
    let c = null;
    try { c = await api('/api/v1/cast/status'); } catch (e) { /* 状态读取失败按未登录渲染 */ }
    const box = $('setupCastBox');
    if (!box) return;
    box.innerHTML = setupCastHtml(c || {});
    setupState.cast = c || {};
    const on = (id, ev, fn) => { const el = $(id); if (el) el.addEventListener(ev, fn); };
    const afterOk = async () => { await setupRenderCast(); };
    bindCastLoginSettings(on, afterOk);
    initCastQrSettings(on, afterOk);
    initCastDeviceList(c || {}, (dev) => {
      if (!setupState.cast) setupState.cast = {};
      setupState.cast.deviceId = dev.deviceId;
      setupState.cast.deviceName = dev.name;
      setupState.cast.deviceModel = dev.hardware || '';
      setupUpdateFinish();
    });
    setupUpdateFinish();
  }
  function showSetup(step, sst) {
    const s = step === 2 ? 2 : 1;
    setupState.step = s;
    stopQrLogin();
    $('loginView').classList.add('hidden');
    $('appView').classList.add('hidden');
    $('setupView').classList.remove('hidden');
    closeUserMenu();
    document.title = '首次使用引导 - 青柠音乐';
    $('setupStep1').classList.toggle('hidden', s !== 1);
    $('setupStep2').classList.toggle('hidden', s !== 2);
    setupSetStepDot(s);
    if (s === 1) {
      const u = $('setupUser');
      if (u && !u.value) u.value = (sst && sst.defaultUsername) || 'admin';
      const err = $('setupAccErr');
      if (err) err.textContent = '';
      setTimeout(() => { const f = $('setupPass'); if (f) f.focus(); }, 40);
    } else {
      const box = $('setupCastBox');
      if (box) box.innerHTML = '<p class="loading" role="status">正在读取小米账号状态…</p>';
      setupUpdateFinish();
      setupRenderCast();
    }
  }
  async function setupSubmitAccount(ev) {
    if (ev) ev.preventDefault();
    const username = (($('setupUser') || {}).value || '').trim();
    const password = ($('setupPass') || {}).value || '';
    const password2 = ($('setupPass2') || {}).value || '';
    const err = $('setupAccErr');
    const fail = (msg) => { if (err) err.textContent = msg; };
    fail('');
    if (!username) return fail('请输入用户名');
    if (username.length < 2 || username.length > 24) return fail('用户名长度需为 2–24 个字符');
    if (password.length < 6) return fail('密码长度需为 6–64 位');
    if (password !== password2) return fail('两次输入的密码不一致');
    const btn = $('setupAccBtn');
    if (btn) btn.disabled = true;
    try {
      const data = await api('/api/v1/setup/account', { method: 'POST', body: { username, password, deviceId: 'web-' + navigator.userAgent.slice(0, 40) } });
      state.token = data.token;
      state.user = data.user;
      localStorage.setItem(TOKEN_KEY, data.token);
      showSetup(2);
    } catch (e) {
      fail(e.message || '创建账号失败，请重试');
    } finally {
      if (btn) btn.disabled = false;
    }
  }
  async function setupFinishCast(skipped) {
    if (setupState.busy) return;
    if (!skipped) {
      const c = setupState.cast || {};
      if (!c.loggedIn) { toast('请先完成小米账号登录，或点「跳过，稍后设置」'); return; }
      if (!c.deviceId) { toast('请先选择一台小爱音箱，或点「跳过，稍后设置」'); return; }
    }
    setupState.busy = true;
    const skipBtn = $('setupSkipBtn'), finBtn = $('setupFinishBtn');
    if (skipBtn) skipBtn.disabled = true;
    if (finBtn) finBtn.disabled = true;
    try {
      await api('/api/v1/setup/complete', { method: 'POST', body: { skipped: !!skipped } });
      if (skipped) fetch('/api/v1/cast/qr', { method: 'DELETE' }).catch(() => {});
      await enterApp();
    } catch (e) {
      toast('保存失败：' + e.message);
      if (skipBtn) skipBtn.disabled = false;
      setupUpdateFinish();
    } finally {
      setupState.busy = false;
    }
  }

  // ------------------------------------------------------------ 扫码登录（服务端 0.3.12）
  // 本页出一次性登录码（qingning://login?code=…，不含账号密码）→ 手机端已登录后「我的 → 扫一扫」确认 → 本页轮询取回会话 token
  const QR_POLL_MS = 1500;
  // deadline：本地截止时间（用服务端返回的 expiresIn 算，不依赖本机时钟与服务端一致）；gen：轮询代次，切 tab / 刷新后旧轮询自动作废
  const qrLogin = { code: '', timer: 0, deadline: 0, gen: 0 };
  // 停止轮询并作废当前登录码（revoke=false 用于登录已成功时）：DELETE 通知服务端撤销旧码（已确认未取走的会话一并撤销）
  function stopQrLogin(revoke) {
    qrLogin.gen += 1;
    if (qrLogin.timer) { clearTimeout(qrLogin.timer); qrLogin.timer = 0; }
    const old = qrLogin.code;
    qrLogin.code = '';
    qrLogin.deadline = 0;
    if (revoke !== false && old) {
      fetch('/api/v1/auth/qr/' + encodeURIComponent(old), { method: 'DELETE', keepalive: true }).catch(() => {});
    }
  }
  function switchLoginTab(mode) {
    const qr = mode === 'qr';
    const tp = $('tabPwd'), tq = $('tabQr'), form = $('loginForm'), pane = $('loginQrPane');
    if (!tp || !tq || !form || !pane) return;
    tp.classList.toggle('is-on', !qr); tq.classList.toggle('is-on', qr);
    tp.setAttribute('aria-selected', String(!qr)); tq.setAttribute('aria-selected', String(qr));
    form.classList.toggle('hidden', qr);
    pane.classList.toggle('hidden', !qr);
    const sub = $('loginSub');
    if (sub) sub.textContent = qr ? '用已登录的青柠音乐手机端扫一扫，确认后这台设备自动登录' : '用服务端账号密码登录，或让已登录的手机扫一扫授权';
    if (qr) startQrLogin(); else stopQrLogin();
    if (!qr) { $('loginErr').textContent = ''; $('loginUser').focus(); }
    // 无障碍：tab 采用 roving tabindex（只有当前 tab 在 Tab 键序里），方向键在「密码登录 / 手机扫码」间切换
    tp.tabIndex = qr ? -1 : 0; tq.tabIndex = qr ? 0 : -1;
    for (const [el, target] of [[tp, 'qr'], [tq, 'pwd']]) {
      el.onkeydown = (e) => {
        if (e.key === 'ArrowRight' || e.key === 'ArrowLeft' || e.key === 'Home' || e.key === 'End') {
          e.preventDefault();
          switchLoginTab(target);
          $(target === 'qr' ? 'tabQr' : 'tabPwd').focus();
        }
      };
    }
  }
  function setQrStatus(text, tone) {
    const el = $('loginQrStatus');
    if (!el) return;
    el.textContent = text;
    el.className = 'login-qr__status' + (tone ? ' is-' + tone : '');
  }
  async function startQrLogin() {
    stopQrLogin();
    const gen = qrLogin.gen;
    const box = $('loginQrCode');
    if (box) box.innerHTML = '';
    setQrStatus('正在生成登录二维码…', '');
    $('loginQrRefresh').disabled = true;
    let d;
    try {
      d = await api('/api/v1/auth/qr', { method: 'POST', body: { kind: 'web' } });
    } catch (e) {
      if (gen !== qrLogin.gen) return;
      setQrStatus((e.message || '生成二维码失败'), 'bad');
      $('loginQrRefresh').disabled = false;
      return;
    }
    if (gen !== qrLogin.gen) return; // 期间切回密码登录或已重新生成
    qrLogin.code = d.code;
    qrLogin.deadline = Date.now() + Math.max(0, d.expiresIn || 0) * 1000;
    if (box) box.innerHTML = qrSvg(d.qr || '');
    setQrStatus('等待手机扫码…（' + (d.expiresIn || 0) + ' 秒后失效）', '');
    $('loginQrRefresh').disabled = false;
    qrLogin.timer = setTimeout(() => pollQrLogin(gen), QR_POLL_MS);
  }
  async function pollQrLogin(gen) {
    qrLogin.timer = 0;
    if (gen !== qrLogin.gen || !qrLogin.code) return;
    let d;
    try {
      d = await api('/api/v1/auth/qr/' + encodeURIComponent(qrLogin.code));
    } catch (e) {
      if (gen !== qrLogin.gen) return;
      // 网络异常：本地已到截止时间就按过期处理并停止轮询（不再无限重试）；否则稍后重试
      if (qrLogin.deadline && Date.now() >= qrLogin.deadline) {
        stopQrLogin();
        setQrStatus('二维码已过期，请点「刷新二维码」重新生成', 'warn');
        return;
      }
      qrLogin.timer = setTimeout(() => pollQrLogin(gen), 2500);
      return;
    }
    if (gen !== qrLogin.gen) return;
    const st = d.status;
    if (st === 'approved' && d.token) {
      stopQrLogin(false);
      const box = $('loginQrCode');
      if (box) box.innerHTML = '';
      setQrStatus('已确认，正在进入…', 'ok');
      await afterLogin(d);
      return;
    }
    if (st === 'denied') { qrLogin.code = ''; setQrStatus('手机上拒绝了这次登录 · 可点「刷新二维码」重新发起', 'warn'); return; }
    if (st === 'expired') { qrLogin.code = ''; qrLogin.deadline = 0; setQrStatus('二维码已过期，请点「刷新二维码」重新生成', 'warn'); return; }
    // 用服务端给的剩余有效期校准本地截止时间（避免计时漂移）
    if (typeof d.expiresIn === 'number' && d.expiresIn > 0) qrLogin.deadline = Date.now() + d.expiresIn * 1000;
    if (st === 'scanned') {
      setQrStatus('已扫码，请在手机上点「确认登录」' + (d.approver && d.approver.username ? '（' + d.approver.username + '）' : ''), 'ok');
    } else {
      const left = qrLogin.deadline ? Math.max(0, Math.ceil((qrLogin.deadline - Date.now()) / 1000)) : 0;
      setQrStatus('等待手机扫码…（' + left + ' 秒后失效）', '');
    }
    qrLogin.timer = setTimeout(() => pollQrLogin(gen), QR_POLL_MS);
  }
  function logout(silent) {
    if (state.queue.length) { savePlaybackPos(); savePlaybackState(); }
    // 退出登录：退出流转模式并让小爱停止播放（不再把本机接回来）
    if (state.castOn) { api('/api/v1/cast/stop', { method: 'POST' }).catch(() => {}); castLeaveMode(); }
    closeCastPop();
    if (!silent && state.token) { api('/api/v1/auth/logout', { method: 'POST' }).catch(() => {}); }
    state.token = '';
    state.user = null;
    localStorage.removeItem(TOKEN_KEY);
    audio.pause();
    audio.removeAttribute('src');
    if (state.playerOpen) closePlayer();
    state.queue = []; state.qIndex = -1;
    // 换账号登录时不带上一个账号的收藏、最近播放与首页推荐
    state.favs = new Set();
    state.recentTracks = [];
    state.homeTracks = [];
    state.homeAlbums = [];
    state.homeChip = 'all';
    state.viewTracks = [];
    state.lyricsCache.clear();
    state.viewCache = {};
    state.cast = null;
    state.castLock = null;
    state.castPopOpen = false;
    stopCastPresencePoll();
    paintCastButtons();
    resetPlayerUi();
    showLogin();
  }
  async function enterApp() {
    try {
      const me = await api('/api/v1/me');
      state.user = me.user;
      showApp();
    } catch (e) { showLogin(); return; }
    await Promise.all([loadFavs(), refreshStats()]);
    restorePlayback();
    await loadRailAlbums();
    await setView('home');
    refreshScanStatus();
    watchEnrich();
    await refreshCastUi();
    await tryRestoreCastMode();
    startCastPresencePoll(2500);
  }

  // 左侧「我的专辑」= 当前账号最近听过的专辑：按播放历史（最近播放在前）去重专辑取前 5 张，每切一首歌自动更新；
  // 新账号还没听过歌（历史为空）时回退到最近入库的 5 张专辑；点标题进入完整专辑页
  async function loadRailAlbums() {
    const box = $('railAlbums');
    if (!box) return;
    try {
      let list = [];
      try {
        const h = await api('/api/v1/history?limit=100');
        const seen = new Set();
        for (const t of (h.list || [])) {
          if (!t.albumId || !t.album || seen.has(t.albumId)) continue;
          seen.add(t.albumId);
          list.push({ id: t.albumId, name: t.album, artist: t.artist || '', coverId: t.coverId || null, coverUri: t.coverUri || null });
          if (list.length >= 5) break;
        }
      } catch (e) { /* 历史读取失败则回退 */ }
      if (!list.length) {
        const d = await api('/api/v1/albums?size=5');
        list = (d.list || []).slice(0, 5);
      }
      box.dataset.first = list[0] ? list[0].id : '';
      if (!list.length) { box.innerHTML = '<p class="rail-empty">扫描曲库后，这里会列出专辑。</p>'; return; }
      box.innerHTML = list.map((a) => '<button type="button" class="pl-row" data-album="' + esc(a.id) + '" title="' + esc(a.name) + '">'
        + coverHtml(a, 'pl-av', 96, a.name || a.id) + '<span class="n">' + esc(a.name) + '</span></button>').join('');
    } catch (e) { /* ignore */ }
  }

  async function loadFavs() {
    try {
      const d = await api('/api/v1/favorites?size=500');
      state.favs = new Set((d.list || []).map((t) => t.id));
      $('countFavorites').textContent = state.favs.size ? fmtNum(state.favs.size) : '';
    } catch (e) { /* 收藏数失败不阻塞主流程 */ }
  }

  // ------------------------------------------------------------ 右栏统计
  function renderStats(s) {
    if (!s) return;
    state.stats = s;
    $('countTracks').textContent = fmtNum(s.tracks);
    $('countAlbums').textContent = fmtNum(s.albums);
    $('countArtists').textContent = fmtNum(s.artists);
    $('countFavorites').textContent = state.favs.size ? fmtNum(state.favs.size) : '';
    $('fmtTotal').textContent = fmtNum(s.tracks) + ' 首';

    const fmts = s.formats || [];
    let lossless = 0, mp3 = 0, other = 0, losslessBytes = 0;
    fmts.forEach((f) => {
      const name = String(f.format || '').toLowerCase();
      if (isLosslessFormat(name)) { lossless += f.count; losslessBytes += f.sizeBytes || 0; }
      else if (name === 'mp3') mp3 += f.count;
      else other += f.count;
    });
    const total = Math.max(1, s.tracks || 0);
    const rows = [
      { label: '无损', count: lossless, color: 'var(--mint)' },
      { label: 'MP3', count: mp3, color: 'var(--accent)' },
      { label: '其他', count: other, color: 'var(--fg-mute)' },
    ];
    $('fmtBars').innerHTML = rows.map((r) => {
      const pct = Math.round((r.count / total) * 100);
      const w = r.count > 0 ? Math.max(pct, 4) : 0;
      return '<div class="q-row"><span>' + r.label + '</span><i style="--w:' + w + '%;--c:' + r.color + '"></i><b>' + pct + '%</b></div>';
    }).join('');

    const ratio = s.sizeBytes ? Math.round((losslessBytes / s.sizeBytes) * 100) : 0;
    $('storageSize').textContent = fmtSize(s.sizeBytes || 0);
    $('storageBar').style.width = ratio + '%';
    $('storageMeta').textContent = fmtNum(s.tracks) + ' 首 · ' + fmtNum(s.albums) + ' 张专辑 · ' + fmtNum(s.artists) + ' 位艺术家 · 无损占 ' + ratio + '%';
  }

  async function refreshStats() {
    try {
      const s = await api('/api/v1/library/stats');
      renderStats(s);
    } catch (e) { /* ignore */ }
  }

  function updateSyncText(s) {
    const el = $('syncText');
    if (!el) return;
    if (s && s.state === 'scanning') {
      if (s.stage === 'parse') el.textContent = '正在解析 ' + fmtNum(s.processed || 0) + ' / ' + fmtNum(s.toParse || 0);
      else if (s.stage === 'write') el.textContent = '正在写入曲库…';
      else el.textContent = '正在扫描 · 已发现 ' + fmtNum(s.totalFound || 0) + ' 首';
      return;
    }
    if (!s || !s.finishedAt) {
      el.textContent = state.stats ? '已收录 ' + fmtNum(state.stats.tracks) + ' 首歌曲' : '已连接音乐库';
      return;
    }
    const ago = Math.max(0, Math.floor(Date.now() / 1000 - s.finishedAt));
    if (ago < 60) el.textContent = '刚刚已同步';
    else if (ago < 3600) el.textContent = Math.floor(ago / 60) + ' 分钟前已同步';
    else if (ago < 86400) el.textContent = Math.floor(ago / 3600) + ' 小时前已同步';
    else el.textContent = Math.floor(ago / 86400) + ' 天前已同步';
  }

  // ------------------------------------------------------------ 用户菜单
  function openUserMenu() {
    $('userMenu').classList.remove('hidden');
    $('userBtn').setAttribute('aria-expanded', 'true');
  }
  function closeUserMenu() {
    const m = $('userMenu');
    if (!m || m.classList.contains('hidden')) return;
    m.classList.add('hidden');
    $('userBtn').setAttribute('aria-expanded', 'false');
  }

  // ------------------------------------------------------------ 导航与视图骨架
  function setActiveNav(view) {
    document.querySelectorAll('.nav-item[data-view]').forEach((b) => {
      if (b.dataset.view === view) b.setAttribute('aria-current', 'page'); else b.removeAttribute('aria-current');
    });
  }
  function emptyHtml(icon, title, hint) {
    return '<div class="empty"><span class="empty-ico" aria-hidden="true">' + ICON(icon || 'note') + '</span>'
      + '<h3>' + esc(title) + '</h3><p>' + esc(hint || '') + '</p></div>';
  }
  // ---- 视图快照缓存：切换回看过的菜单先秒开上次画面，再后台静默拉新数据替换（不再每次「正在读取…」干等）
  function cachedView(key) {
    return (state.viewCache && state.viewCache[key]) || '';
  }
  function rememberView(key) {
    state.viewCache = state.viewCache || {};
    const el = $('content');
    if (el && el.innerHTML) state.viewCache[key] = el.innerHTML;
  }
  function paintCachedView(key) {
    const html = cachedView(key);
    if (!html) return false;
    $('content').innerHTML = html;
    return true;
  }

  async function setView(view) {
    state.view = view;
    // 视图代次：每切一次菜单 +1；还在路上的旧视图请求返回后发现自己过期就直接丢弃，避免慢请求把新页面盖回去
    state.navSeq = (state.navSeq || 0) + 1;
    stopRecTimer();
    closeUserMenu();
    $('searchInput').value = '';
    setActiveNav(view);
    const chips = $('chips');
    if (chips) chips.hidden = view !== 'home';
    if (view === 'home') await loadHome();
    else if (view === 'tracks') await loadTracks(true);
    else if (view === 'albums') await loadAlbums();
    else if (view === 'artists') await loadArtists();
    else if (view === 'favorites') await loadFavorites();
    else if (view === 'playlists') await loadPlaylists();
    else if (view === 'history') await loadHistory();
    else if (view === 'settings') await loadSettings();
    $('content').scrollTop = 0;
  }

  // ------------------------------------------------------------ 卡片 / 曲目行 / 表格
  function albumCard(a) {
    return '<button type="button" class="al" data-album="' + esc(a.id) + '">'
      + '<span class="al-wrap">' + coverHtml(a, '', 320, a.name || a.id) + '<span class="al-play" aria-hidden="true">' + ICON('play') + '</span></span>'
      + '<span class="al-t">' + esc(a.name) + '</span>'
      + '<span class="al-a">' + esc(a.artist || '未知艺术家') + (a.trackCount ? ' · ' + a.trackCount + ' 首' : '') + '</span></button>';
  }
  function artistCard(a) {
    // 有在线获取到的头像就用真图（avatarId → /api/v1/cover/{id}），没有则用首字渐变占位
    const av = a.avatarId ? { coverId: a.avatarId, name: a.name } : null;
    return '<button type="button" class="ar" data-artist="' + esc(a.id) + '" data-name="' + esc(a.name) + '">'
      + coverHtml(av, '', 240, a.name || a.id)
      + '<span class="ar-t">' + esc(a.name) + '</span>'
      + '<span class="ar-a">' + a.trackCount + ' 首' + (a.albumCount ? ' · ' + a.albumCount + ' 张专辑' : '') + '</span></button>';
  }
  function fmtLabel(t) {
    const f = String(t.format || '其他').toUpperCase();
    let extra = '';
    if (isLossless(t)) {
      const bits = t.bitDepth || 16;
      const khz = t.sampleRateHz ? Math.round(t.sampleRateHz / 1000) : 0;
      extra = khz ? bits + '/' + khz : '';
    } else if (t.bitrateBps) {
      extra = Math.round(t.bitrateBps / 1000) + 'k';
    }
    return { f, extra };
  }
  function tblHeadHtml() {
    return '<thead><tr><th class="c">#</th><th>标题</th><th>专辑</th><th>格式</th><th>时长</th><th><span class="sr-only">操作</span></th></tr></thead>';
  }
  function trackRowHtml(t, idx, opts) {
    opts = opts || {};
    const cur = state.queue[state.qIndex];
    const playing = !!(cur && cur.id === t.id);
    const fav = state.favs.has(t.id);
    const fl = fmtLabel(t);
    return '<tr class="trk' + (playing ? ' playing' : '') + '" data-id="' + esc(t.id) + '" data-idx="' + idx + '">'
      + '<td><button type="button" class="row-play" data-play aria-label="播放 ' + esc(t.title) + (t.artist ? '，' + esc(t.artist) : '') + '">'
      + '<span class="n num">' + String(idx + 1).padStart(2, '0') + '</span>'
      + '<span class="bars" aria-hidden="true"><i></i><i></i><i></i></span>'
      + '<span class="ico" aria-hidden="true">' + ICON('play') + '</span></button></td>'
      + '<td><div class="col-main">' + (opts.plain ? '' : coverHtml(t, '', 96))
      + '<div class="col-text"><div class="trk-t">' + esc(t.title) + '</div><div class="trk-a">' + esc(t.artist || '未知艺术家') + '</div></div></div></td>'
      + '<td class="col-album">' + esc(t.album || '—') + '</td>'
      + '<td><span class="col-fmt' + (isLossless(t) ? ' lossless' : '') + '">' + esc(fl.f) + (fl.extra ? ' <span class="fmt-x">' + esc(fl.extra) + '</span>' : '') + '</span></td>'
      + '<td class="col-dur num">' + fmtTime((t.durationMs || 0) / 1000) + '</td>'
      + '<td><div class="row-acts">'
      + (opts.inPlaylist
        ? '<button type="button" class="icon-btn row-plup" data-pl-up="' + idx + '" aria-label="把 ' + esc(t.title) + ' 上移" title="上移"' + (idx <= 0 ? ' disabled' : '') + '>' + ICON('up') + '</button>'
        + '<button type="button" class="icon-btn row-pldown" data-pl-down="' + idx + '" aria-label="把 ' + esc(t.title) + ' 下移" title="下移"' + (typeof opts.playlistLast === 'number' && idx >= opts.playlistLast ? ' disabled' : '') + '>' + ICON('down') + '</button>'
        + '<button type="button" class="icon-btn row-plrm" data-pl-remove="' + esc(t.id) + '" data-title="' + esc(t.title) + '" aria-label="把 ' + esc(t.title) + ' 移出歌单" title="移出歌单">' + ICON('close') + '</button>'
        : '<button type="button" class="icon-btn row-pladd" data-pl-add="' + esc(t.id) + '" data-title="' + esc(t.title) + '" aria-label="把 ' + esc(t.title) + ' 添加到歌单" title="添加到歌单">' + ICON('plus') + '</button>')
      + '<button type="button" class="icon-btn row-fav' + (fav ? ' liked' : '') + '" data-fav="' + esc(t.id) + '" data-title="' + esc(t.title) + '" aria-pressed="' + fav + '" aria-label="' + (fav ? '取消收藏 ' : '收藏 ') + esc(t.title) + '" title="' + (fav ? '取消收藏' : '收藏') + '">'
      + ICON(fav ? 'heart-fill' : 'heart') + '</button></div></td></tr>';
  }
  function tblHtml(tracks, opts) {
    return '<table class="tbl">' + tblHeadHtml() + '<tbody>' + tracks.map((t, i) => trackRowHtml(t, i, opts)).join('') + '</tbody></table>';
  }
  function playAllBtnHtml() {
    return '<div class="sec-actions"><button type="button" class="btn-primary" data-playall>' + ICON('play') + '<span>播放全部</span></button></div>';
  }

  // ------------------------------------------------------------ 全部歌曲 / 收藏 / 最近播放
  async function loadTracks(reset) {
    if (state.loading) return;
    state.loading = true;
    const seq = state.navSeq;
    const hadCache = !!reset && paintCachedView('tracks');
    if (reset && !hadCache) $('content').innerHTML = '<p class="loading" role="status">正在读取全部歌曲…</p>';
    try {
      if (reset) { state.tracks = []; state.page = 1; }
      const d = await api('/api/v1/tracks?page=' + state.page + '&size=100&sort=plays,desc');
      if (seq !== state.navSeq) return;
      state.total = d.total;
      state.tracks = state.tracks.concat(d.list);
      state.viewTracks = state.tracks;
      const totalDur = state.tracks.reduce((n, t) => n + (t.durationMs || 0), 0);
      const sub = '共 ' + fmtNum(state.total) + ' 首 · 按播放次数' + (state.tracks.length >= state.total && totalDur ? ' · ' + fmtLong(totalDur) : '');
      const more = state.tracks.length < state.total;
      const top = $('content').scrollTop;
      $('content').innerHTML = '<section class="view" id="view-tracks">'
        + '<div class="sec-h"><h2>全部歌曲</h2><span class="s">' + esc(sub) + '</span>' + (state.tracks.length ? playAllBtnHtml() : '') + '</div>'
        + (state.tracks.length
          ? tblHtml(state.tracks) + (more ? '<button type="button" class="btn-ghost loadmore" id="loadMoreBtn">加载更多</button>' : '')
          : emptyHtml('note', '曲库还是空的', '在左侧点扫描按钮，把音乐目录收进来。'))
        + '</section>';
      document.title = '全部歌曲 - 青柠音乐';
      $('content').scrollTop = reset ? 0 : top;
      const mb = $('loadMoreBtn');
      if (mb) mb.onclick = async () => { state.page += 1; await loadTracks(false); };
      rememberView('tracks');
    } catch (e) { if (seq === state.navSeq && !hadCache) toast(e.message); }
    finally { state.loading = false; }
  }

  async function loadFavorites() {
    document.title = '收藏 - 青柠音乐';
    const seq = state.navSeq;
    const hadCache = paintCachedView('favorites');
    try {
      const d = await api('/api/v1/favorites?size=500');
      if (seq !== state.navSeq) return;
      state.favs = new Set(d.list.map((t) => t.id));
      state.viewTracks = d.list;
      $('countFavorites').textContent = d.total ? fmtNum(d.total) : '';
      const totalDur = d.list.reduce((n, t) => n + (t.durationMs || 0), 0);
      $('content').innerHTML = '<section class="view" id="view-favorites">'
        + '<div class="sec-h"><h2>我的收藏</h2><span class="s">共 ' + fmtNum(d.list.length) + ' 首' + (totalDur ? ' · ' + fmtLong(totalDur) : '') + '</span>' + (d.list.length ? playAllBtnHtml() : '') + '</div>'
        + (d.list.length ? tblHtml(d.list) : emptyHtml('heart', '还没有收藏', '在歌曲列表右侧点爱心，收藏会出现在这里。'))
        + '</section>';
      $('content').scrollTop = 0;
      rememberView('favorites');
    } catch (e) { if (seq === state.navSeq && !hadCache) toast(e.message); }
  }

  async function loadHistory() {
    document.title = '最近播放 - 青柠音乐';
    const seq = state.navSeq;
    const hadCache = paintCachedView('history');
    try {
      const d = await api('/api/v1/history?limit=100');
      if (seq !== state.navSeq) return;
      state.viewTracks = d.list || [];
      $('content').innerHTML = '<section class="view" id="view-history">'
        + '<div class="sec-h"><h2>最近播放</h2><span class="s">最近 ' + fmtNum(state.viewTracks.length) + ' 首 · 按播放时间倒序</span>' + (state.viewTracks.length ? playAllBtnHtml() : '') + '</div>'
        + (state.viewTracks.length ? tblHtml(state.viewTracks) : emptyHtml('clock', '还没有播放记录', '播放过的歌曲会记在这里。'))
        + '</section>';
      $('content').scrollTop = 0;
      rememberView('history');
    } catch (e) { if (seq === state.navSeq && !hadCache) toast(e.message); }
  }

  // ------------------------------------------------------------ 歌单（0.3.10）
  function playlistCoverHtml(p, cls, size, seed) {
    if (p && p.coverUri) return '<span class="cv' + (cls ? ' ' + cls : '') + '"><img loading="lazy" decoding="async" src="' + esc(p.coverUri) + '" alt=""></span>';
    return coverHtml({}, cls || '', size || 320, (p && p.name) || seed || '歌单');
  }
  function playlistCard(p) {
    return '<button type="button" class="al" data-playlist="' + esc(p.id) + '">'
      + '<span class="al-wrap">' + playlistCoverHtml(p, '', 320) + '<span class="al-play" aria-hidden="true">' + ICON('play') + '</span></span>'
      + '<span class="al-t">' + esc(p.name) + '</span>'
      + '<span class="al-a">' + p.trackCount + ' 首' + (p.description ? ' · ' + esc(p.description) : '') + '</span></button>';
  }
  async function loadPlaylists() {
    document.title = '歌单 - 青柠音乐';
    const seq = state.navSeq;
    const hadCache = paintCachedView('playlists');
    try {
      const d = await api('/api/v1/playlists');
      if (seq !== state.navSeq) return;
      const list = d.list || [];
      const cnt = $('countPlaylists');
      if (cnt) cnt.textContent = d.total ? fmtNum(d.total) : '';
      $('content').innerHTML = '<section class="view" id="view-playlists">'
        + '<div class="sec-h"><h2>我的歌单</h2><span class="s">共 ' + fmtNum(list.length) + ' 个 · 按最近更新排序</span>'
        + '<div class="sec-actions"><button type="button" class="btn-primary" data-pl-new>' + ICON('plus') + '<span>新建歌单</span></button></div></div>'
        + (list.length ? '<div class="album-grid">' + list.map(playlistCard).join('') + '</div>'
          : emptyHtml('note', '还没有歌单', '点右上角「新建歌单」，再把喜欢的歌加进来。'))
        + '</section>';
      $('content').scrollTop = 0;
      rememberView('playlists');
    } catch (e) { if (seq === state.navSeq && !hadCache) toast(e.message); }
  }
  async function openPlaylist(id) {
    const seq = ++state.navSeq;
    try {
      const d = await api('/api/v1/playlists/' + encodeURIComponent(id));
      if (seq !== state.navSeq) return;
      const tracks = d.tracks || [];
      state.view = 'playlist';
      state.currentPlaylistId = id;
      state.currentPlaylist = d;
      state.viewTracks = tracks;
      setActiveNav('playlists');
      document.title = d.name + ' - 青柠音乐';
      const totalMs = tracks.reduce((n, t) => n + (t.durationMs || 0), 0);
      const meta = [tracks.length + ' 首', totalMs > 0 ? fmtLong(totalMs) : ''].filter(Boolean).map((x) => '<span>' + esc(x) + '</span>').join('');
      $('content').innerHTML = '<section class="view" id="view-playlist">'
        + '<button type="button" class="backpill" id="backBtn">' + ICON('back') + '<span>歌单</span></button>'
        + '<div class="detail">'
        + playlistCoverHtml(d, 'detail__cover', 640)
        + '<div class="detail__info"><p class="detail__eyebrow">歌单</p>'
        + '<h1 class="detail__title">' + esc(d.name) + '</h1>'
        + '<p class="detail__sub">' + esc(d.description || '还没有简介') + '</p>'
        + '<p class="detail__meta">' + meta + '</p>'
        + '<div class="detail__actions">'
        + '<button type="button" class="btn-primary" id="plPlayBtn">' + ICON('play') + '<span>播放全部</span></button>'
        + '<button type="button" class="btn-ghost" data-pl-rename>' + ICON('edit') + '<span>改名</span></button>'
        + '<button type="button" class="btn-ghost" data-pl-del>' + ICON('trash') + '<span>删除歌单</span></button>'
        + '</div></div></div>'
        + '<div class="tbl-wrap"><div class="sec-h"><h2>曲目</h2><span class="s">共 ' + tracks.length + ' 首 · 点右侧 ↑ ↓ 调整顺序，× 移出歌单</span></div>'
        + (tracks.length ? tblHtml(tracks, { plain: true, inPlaylist: true, playlistLast: tracks.length - 1 }) : emptyHtml('note', '歌单还是空的', '在歌曲列表右侧点「＋」把歌曲加进来。'))
        + '</div></section>';
      $('content').scrollTop = 0;
      $('backBtn').onclick = () => { setView('playlists'); };
      $('plPlayBtn').onclick = () => { if (tracks.length) playListAt(tracks, 0); };
    } catch (e) { toast(e.message); }
  }
  async function createPlaylistFlow() {
    const name = await qnPrompt({
      eyebrow: '歌单', icon: 'note', title: '新建歌单',
      lead: '给歌单起个名字，之后可以随时把喜欢的歌加进来。',
      placeholder: '歌单名称（最多 60 个字符）', hint: '1–60 个字符', unit: '个字符', secret: false,
      minLen: 1, maxLen: 60, confirmText: '创建歌单',
    });
    if (name === null) return;
    try {
      const d = await api('/api/v1/playlists', { method: 'POST', body: { name } });
      toast('已创建歌单「' + d.name + '」');
      await openPlaylist(d.id);
    } catch (e) { toast(e.message); }
  }
  async function openPlaylistPicker(trackId, title) {
    let list = [];
    try { list = (await api('/api/v1/playlists')).list || []; } catch (e) { toast(e.message); return; }
    const scrim = document.createElement('div');
    scrim.className = 'dlg-scrim';
    scrim.innerHTML = '<div class="dlg" role="dialog" aria-modal="true" aria-labelledby="qnDlgTitle" tabindex="-1">'
      + '<div class="dlg__top"><span class="dlg__ico" aria-hidden="true">' + ICON('note') + '</span><div class="dlg__head"><span class="dlg__eyebrow">添加到歌单</span><h2 class="dlg__title" id="qnDlgTitle">' + esc(title || '选择歌单') + '</h2></div></div>'
      + '<div class="dlg__body scroll"><div class="pl-pick">'
      + (list.length ? list.map((p) => '<button type="button" class="pl-pick__item" data-pick="' + esc(p.id) + '"><span class="pl-pick__name">' + esc(p.name) + '</span><span class="pl-pick__sub">' + p.trackCount + ' 首</span></button>').join('')
        : '<p class="dlg-lead">还没有歌单，点下面「新建歌单」创建一个。</p>')
      + '</div></div><div class="dlg__foot"><button type="button" class="btn-ghost" data-dlg="cancel">取消</button><button type="button" class="btn-primary" data-dlg="new">新建歌单</button></div></div>';
    document.body.appendChild(scrim);
    requestAnimationFrame(() => scrim.classList.add('is-open'));
    const onKey = (e) => { if (e.key === 'Escape') { e.preventDefault(); close(); } };
    let closed = false;
    const close = () => {
      if (closed) return;
      closed = true;
      scrim.classList.remove('is-open');
      document.removeEventListener('keydown', onKey, true);
      setTimeout(() => scrim.remove(), 320);
    };
    document.addEventListener('keydown', onKey, true);
    scrim.addEventListener('click', async (e) => {
      if (e.target === scrim) { close(); return; }
      if (e.target.closest('[data-dlg="cancel"]')) { close(); return; }
      if (e.target.closest('[data-dlg="new"]')) {
        close();
        const name = await qnPrompt({
          eyebrow: '歌单', icon: 'note', title: '新建歌单并添加',
          lead: '新歌单创建后会自动把这首歌加进去。',
          placeholder: '歌单名称（最多 60 个字符）', hint: '1–60 个字符', unit: '个字符', secret: false,
          minLen: 1, maxLen: 60, confirmText: '创建并添加',
        });
        if (name === null) return;
        try {
          const d = await api('/api/v1/playlists', { method: 'POST', body: { name } });
          await api('/api/v1/playlists/' + encodeURIComponent(d.id) + '/tracks', { method: 'POST', body: { trackId } });
          toast('已添加到歌单「' + d.name + '」');
        } catch (err) { toast(err.message); }
        return;
      }
      const pick = e.target.closest('[data-pick]');
      if (pick) {
        const pname = (pick.querySelector('.pl-pick__name') || {}).textContent || '';
        try {
          await api('/api/v1/playlists/' + encodeURIComponent(pick.dataset.pick) + '/tracks', { method: 'POST', body: { trackId } });
          toast('已添加到歌单「' + pname + '」');
          close();
        } catch (err) { toast(err.message); }
      }
    });
  }
  async function removeFromPlaylist(plId, trackId) {
    if (!plId) return;
    try {
      await api('/api/v1/playlists/' + encodeURIComponent(plId) + '/tracks/' + encodeURIComponent(trackId), { method: 'DELETE' });
      toast('已移出歌单');
      // 返回时校验：期间切到别的歌单 / 页面则不再刷新，避免把用户拉回旧歌单
      if (state.view === 'playlist' && state.currentPlaylistId === plId) await openPlaylist(plId);
    } catch (e) { toast(e.message); }
  }
  async function renamePlaylistFlow(plId) {
    if (!plId) return;
    const cur = (state.currentPlaylist && state.currentPlaylist.id === plId) ? state.currentPlaylist : null;
    const name = await qnPrompt({
      eyebrow: '歌单', icon: 'note', title: '修改歌单名称',
      lead: cur ? '给「' + cur.name + '」起个新名字（最多 60 个字符）。' : '给歌单起个新名字（最多 60 个字符）。',
      placeholder: '歌单名称（最多 60 个字符）', hint: '1–60 个字符', unit: '个字符', secret: false,
      initial: cur ? cur.name : '',
      minLen: 1, maxLen: 60, confirmText: '保存',
    });
    if (name === null) return;
    try {
      const d = await api('/api/v1/playlists/' + encodeURIComponent(plId), { method: 'PUT', body: { name } });
      if (state.currentPlaylist && state.currentPlaylist.id === plId) state.currentPlaylist = Object.assign({}, state.currentPlaylist, { name: d.name });
      toast('已改名为「' + d.name + '」');
      if (state.view === 'playlist' && state.currentPlaylistId === plId) await openPlaylist(plId);
    } catch (e) { toast(e.message); }
  }
  async function movePlaylistTrack(plId, index, delta) {
    if (!plId || state.plOrdering) return;
    if (state.view !== 'playlist' || state.currentPlaylistId !== plId) return;
    const tracks = (state.viewTracks || []).slice();
    const to = index + delta;
    if (!(index >= 0 && index < tracks.length && to >= 0 && to < tracks.length)) return;
    const moved = tracks.splice(index, 1)[0];
    tracks.splice(to, 0, moved);
    state.plOrdering = true;
    try {
      await api('/api/v1/playlists/' + encodeURIComponent(plId) + '/tracks/order', { method: 'PUT', body: { trackIds: tracks.map((t) => t.id) } });
      // 返回时校验仍是同一歌单：期间切走则不再刷新
      if (state.view === 'playlist' && state.currentPlaylistId === plId) await openPlaylist(plId);
    } catch (e) { toast(e.message); }
    finally { state.plOrdering = false; }
  }
  async function deletePlaylistFlow(plId) {
    if (!plId) return;
    const ok = await qnDialog({
      eyebrow: '歌单', icon: 'warn', tone: 'warn', title: '删除这个歌单？',
      lead: '歌单删除后无法恢复；曲库里的歌曲不受影响。',
      confirmText: '删除歌单',
    });
    if (!ok) return;
    try {
      await api('/api/v1/playlists/' + encodeURIComponent(plId), { method: 'DELETE' });
      toast('已删除歌单');
      state.currentPlaylistId = '';
      state.currentPlaylist = null;
      await setView('playlists');
    } catch (e) { toast(e.message); }
  }

  // 修改自己的密码（旧密码 + 新密码；网页内验证，不用原生 prompt）
  function qnChangePassword() {
    return new Promise((resolve) => {
      const scrim = document.createElement('div');
      scrim.className = 'dlg-scrim';
      scrim.innerHTML = '<div class="dlg" role="dialog" aria-modal="true" aria-labelledby="qnDlgTitle" tabindex="-1">'
        + '<div class="dlg__top"><span class="dlg__ico" aria-hidden="true">' + ICON('shield') + '</span>'
        + '<div class="dlg__head"><span class="dlg__eyebrow">账号安全</span><h2 class="dlg__title" id="qnDlgTitle">修改登录密码</h2></div></div>'
        + '<div class="dlg__body">'
        + '<p class="dlg-lead">修改后，这台设备保持登录，其他设备的登录会立即失效。</p>'
        + '<div class="dlg-field"><div class="dlg-field__box"><input class="dlg-input" id="pwOld" type="password" autocomplete="current-password" placeholder="当前密码" aria-label="当前密码"></div></div>'
        + '<div class="dlg-field"><div class="dlg-field__box"><input class="dlg-input" id="pwNew" type="password" autocomplete="new-password" placeholder="新密码（6–64 位）" aria-label="新密码"><button type="button" class="dlg-eye" id="pwEye" aria-label="显示密码" aria-pressed="false">' + ICON('eye') + '</button></div></div>'
        + '<p class="dlg-hint" id="pwHint" role="status">新密码至少 6 位，最多 64 位</p>'
        + '</div>'
        + '<div class="dlg__foot"><button type="button" class="btn-ghost" data-dlg="cancel">取消</button><button type="button" class="btn-primary" data-dlg="ok" disabled>保存新密码</button></div></div>';
      document.body.appendChild(scrim);
      requestAnimationFrame(() => scrim.classList.add('is-open'));
      const oldI = scrim.querySelector('#pwOld');
      const newI = scrim.querySelector('#pwNew');
      const hint = scrim.querySelector('#pwHint');
      const okBtn = scrim.querySelector('[data-dlg="ok"]');
      const cancelBtn = scrim.querySelector('[data-dlg="cancel"]');
      const eye = scrim.querySelector('#pwEye');
      let done = false;
      let busy = false;
      const close = (val) => {
        if (done) return;
        done = true;
        scrim.classList.remove('is-open');
        document.removeEventListener('keydown', onKey, true);
        setTimeout(() => scrim.remove(), 320);
        resolve(val);
      };
      const validate = () => {
        const n = newI.value.length;
        if (!oldI.value) { hint.textContent = '请输入当前密码'; hint.classList.add('is-bad'); okBtn.disabled = true; return; }
        if (n > 0 && n < 6) { hint.textContent = '新密码至少 6 位，还差 ' + (6 - n) + ' 位'; hint.classList.add('is-bad'); okBtn.disabled = true; return; }
        if (n > 64) { hint.textContent = '新密码最多 64 位'; hint.classList.add('is-bad'); okBtn.disabled = true; return; }
        if (n >= 6 && oldI.value === newI.value) { hint.textContent = '新密码不能与当前密码相同'; hint.classList.add('is-bad'); okBtn.disabled = true; return; }
        if (n >= 6) { hint.textContent = '长度符合要求'; hint.classList.remove('is-bad'); okBtn.disabled = false; return; }
        hint.textContent = '新密码至少 6 位，最多 64 位'; hint.classList.remove('is-bad'); okBtn.disabled = true;
      };
      const submit = async () => {
        if (busy || okBtn.disabled) return;
        busy = true;
        okBtn.disabled = true;
        try {
          const d = await api('/api/v1/me/password', { method: 'POST', body: { oldPassword: oldI.value, newPassword: newI.value } });
          toast('密码已修改' + (d.revokedSessions ? '，其他 ' + d.revokedSessions + ' 个设备已退出登录' : ''));
          close(true);
        } catch (e) {
          busy = false;
          hint.textContent = e.message || '修改失败';
          hint.classList.add('is-bad');
          okBtn.disabled = newI.value.length < 6;
        }
      };
      const onKey = (e) => {
        if (e.key === 'Escape') { e.preventDefault(); close(false); return; }
        if (e.key === 'Tab') {
          const list = [oldI, newI, eye, cancelBtn, okBtn];
          const i = list.indexOf(document.activeElement);
          e.preventDefault();
          const next = e.shiftKey ? (i <= 0 ? list.length - 1 : i - 1) : (i < 0 || i >= list.length - 1 ? 0 : i + 1);
          list[next].focus();
        }
      };
      scrim.addEventListener('click', (e) => { if (e.target === scrim) close(false); });
      cancelBtn.addEventListener('click', () => close(false));
      okBtn.addEventListener('click', submit);
      oldI.addEventListener('input', validate);
      newI.addEventListener('input', validate);
      [oldI, newI].forEach((el) => el.addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); submit(); } }));
      eye.addEventListener('click', () => {
        const show = newI.type === 'password';
        newI.type = show ? 'text' : 'password';
        eye.setAttribute('aria-pressed', String(show));
        eye.setAttribute('aria-label', show ? '隐藏密码' : '显示密码');
        eye.innerHTML = ICON(show ? 'eye-off' : 'eye');
      });
      document.addEventListener('keydown', onKey, true);
      requestAnimationFrame(() => oldI.focus());
    });
  }

  // ------------------------------------------------------------ 专辑 / 艺术家 / 详情
  // 专辑页：每页 300 张，底部「加载更多」继续翻页（曲库上千张时不再只显示前 300 张）；
  // 切回已看过的专辑页时秒开缓存并按已加载页数静默刷新，不丢已翻的页
  async function loadAlbums(more) {
    document.title = '专辑 - 青柠音乐';
    const seq = state.navSeq;
    const first = !more;
    if (more) {
      if (state.albumsLoading) return;
      state.albumsLoading = true;
      state.albumsPage = (state.albumsPage || 1) + 1;
    }
    const hadCache = first && paintCachedView('albums');
    if (first && !hadCache) {
      state.albumsPage = 1;
      $('content').innerHTML = '<p class="loading" role="status">正在读取专辑…</p>';
    }
    try {
      let d;
      if (first && hadCache && state.albumsPage > 1) {
        // 静默刷新：把之前已经翻过的页一起重新拉一遍
        const pages = [];
        for (let pg = 1; pg <= state.albumsPage; pg++) pages.push(api('/api/v1/albums?page=' + pg + '&size=300'));
        const res = await Promise.all(pages);
        d = { total: res[0].total, list: res.reduce((acc, r) => acc.concat(r.list || []), []) };
      } else {
        d = await api('/api/v1/albums?page=' + state.albumsPage + '&size=300');
        if (!first) d = { total: d.total, list: (state.albums || []).concat(d.list || []) };
      }
      if (seq !== state.navSeq) {
        if (more) state.albumsPage = Math.max(1, (state.albumsPage || 2) - 1);
        return;
      }
      const list = d.list || [];
      state.albums = list;
      state.viewTracks = [];
      if (!list.length) {
        $('content').innerHTML = '<section class="view">' + emptyHtml('disc', '还没有专辑', '在左侧点扫描按钮把音乐目录收进来，专辑会按标签自动归并。') + '</section>';
        state.viewCache.albums = '';
        return;
      }
      const total = d.total || list.length;
      const moreLeft = list.length < total;
      const top = $('content').scrollTop;
      $('content').innerHTML = '<section class="view" id="view-albums">'
        + '<div class="sec-h"><h2>全部专辑</h2><span class="s">' + fmtNum(total) + ' 张 · 按最近入库排序' + (list.length < total ? ' · 已显示 ' + fmtNum(list.length) + ' 张' : '') + '</span></div>'
        + '<div class="album-grid">' + list.map(albumCard).join('') + '</div>'
        + (moreLeft ? '<button type="button" class="btn-ghost loadmore" id="loadMoreAlbums">加载更多（还有 ' + fmtNum(total - list.length) + ' 张）</button>' : '')
        + '</section>';
      $('content').scrollTop = first ? 0 : top;
      const mb = $('loadMoreAlbums');
      if (mb) mb.onclick = () => { mb.disabled = true; mb.textContent = '正在读取…'; loadAlbums(true); };
      rememberView('albums');
    } catch (e) {
      if (seq !== state.navSeq) {
        if (more) state.albumsPage = Math.max(1, (state.albumsPage || 2) - 1);
        return;
      }
      if (more) {
        state.albumsPage = Math.max(1, (state.albumsPage || 2) - 1);
        const btn = $('loadMoreAlbums');
        if (btn) { btn.disabled = false; btn.textContent = '加载更多'; }
        toast(e.message);
      } else if (!hadCache) toast(e.message);
    } finally {
      if (more) state.albumsLoading = false;
    }
  }

  async function loadArtists(keepPoll) {
    document.title = '艺术家 - 青柠音乐';
    const seq = state.navSeq;
    if (!keepPoll) {
      state.artistsPoll = 0;
      clearTimeout(state.artistsTimer);
      if (!paintCachedView('artists')) $('content').innerHTML = '<p class="loading" role="status">正在读取艺术家…</p>';
    }
    try {
      const d = await api('/api/v1/artists');
      if (seq !== state.navSeq) return;
      if (keepPoll && state.view !== 'artists') return;
      state.viewTracks = [];
      if (!d.length) {
        if (keepPoll) return;
        $('content').innerHTML = '<section class="view">' + emptyHtml('user', '还没有艺术家', '扫描曲库后，这里会按艺术家汇总。') + '</section>';
        return;
      }
      const top = $('content').scrollTop;
      $('content').innerHTML = '<section class="view" id="view-artists">'
        + '<div class="sec-h"><h2>全部艺术家</h2><span class="s">' + fmtNum(d.length) + ' 位 · 按曲目数量排序</span></div>'
        + '<div class="artist-grid">' + d.map(artistCard).join('') + '</div></section>';
      $('content').scrollTop = keepPoll ? top : 0;
      rememberView('artists');
      // 有艺术家还没头像：后端已在后台从公开接口自动获取，这里隔几秒静默刷新（最多 4 次），拿到头像就显示出来
      if (d.some((a) => !a.avatarId) && (state.artistsPoll || 0) < 4) {
        state.artistsPoll = (state.artistsPoll || 0) + 1;
        clearTimeout(state.artistsTimer);
        state.artistsTimer = setTimeout(() => { if (state.view === 'artists') loadArtists(true); }, 2500);
      }
    } catch (e) { if (!keepPoll) toast(e.message); }
  }

  async function openAlbum(id) {
    const seq = ++state.navSeq;
    try {
      const d = await api('/api/v1/albums/' + encodeURIComponent(id));
      if (seq !== state.navSeq) return;
      const a = d.album;
      const tracks = d.tracks || [];
      state.view = 'album';
      state.viewTracks = tracks;
      setActiveNav('albums');
      document.title = a.name + ' - 青柠音乐';
      const totalMs = tracks.reduce((n, t) => n + (t.durationMs || 0), 0);
      const meta = [a.year ? a.year + ' 年' : '', tracks.length + ' 首', totalMs > 0 ? fmtLong(totalMs) : ''].filter(Boolean)
        .map((s) => '<span>' + esc(s) + '</span>').join('');
      $('content').innerHTML = '<section class="view" id="view-album">'
        + '<button type="button" class="backpill" id="backBtn">' + ICON('back') + '<span>专辑</span></button>'
        + '<div class="detail">'
        + coverHtml(a, 'detail__cover', 640, a.name || a.id)
        + '<div class="detail__info"><p class="detail__eyebrow">专辑</p>'
        + '<h1 class="detail__title">' + esc(a.name) + '</h1>'
        + '<p class="detail__sub">' + esc(a.artist || '未知艺术家') + '</p>'
        + '<p class="detail__meta">' + meta + '</p>'
        + '<div class="detail__actions"><button type="button" class="btn-primary" id="albumPlayBtn">' + ICON('play') + '<span>播放全部</span></button></div>'
        + '</div></div>'
        + '<div class="tbl-wrap"><div class="sec-h"><h2>曲目</h2><span class="s">共 ' + tracks.length + ' 首</span></div>'
        + (tracks.length ? tblHtml(tracks, { plain: true }) : emptyHtml('disc', '这张专辑还没有曲目', '')) + '</div>'
        + '</section>';
      $('content').scrollTop = 0;
      $('backBtn').onclick = () => { setView('albums'); };
      $('albumPlayBtn').onclick = () => playListAt(tracks, 0);
    } catch (e) { toast(e.message); }
  }

  // 艺术家详情页打开时还没头像：后台正在自动补全，隔几秒轮询一次（最多 5 次），拿到后原地换图
  let artistAvatarTimer = null;
  let artistAvatarTries = 0;
  function pollArtistDetailAvatar(id, name) {
    clearTimeout(artistAvatarTimer);
    if (artistAvatarTries >= 5) return;
    artistAvatarTries += 1;
    artistAvatarTimer = setTimeout(async () => {
      if (state.view !== 'artist' || state.currentArtistId !== id) return;
      try {
        const info = await api('/api/v1/artists/' + encodeURIComponent(id));
        if (state.view !== 'artist' || state.currentArtistId !== id) return;
        if (info && info.avatarId) {
          const el = document.querySelector('#view-artist .detail__cover');
          if (el) applyCover(el, { coverId: info.avatarId, name: info.name || name }, 480);
          return;
        }
        pollArtistDetailAvatar(id, name);
      } catch (e) { pollArtistDetailAvatar(id, name); }
    }, 2500);
  }

  async function openArtist(id, name) {
    const seq = ++state.navSeq;
    try {
      const [d, info] = await Promise.all([
        api('/api/v1/artists/' + encodeURIComponent(id) + '/tracks'),
        api('/api/v1/artists/' + encodeURIComponent(id)).catch(() => null),
      ]);
      if (seq !== state.navSeq) return;
      const tracks = d.list || [];
      state.view = 'artist';
      state.currentArtistId = id;
      artistAvatarTries = 0;
      clearTimeout(artistAvatarTimer);
      state.viewTracks = tracks;
      setActiveNav('artists');
      document.title = (name || '艺术家') + ' - 青柠音乐';
      const albums = {};
      tracks.forEach((t) => { if (t.album) albums[t.album] = 1; });
      const albumCount = Object.keys(albums).length;
      const totalMs = tracks.reduce((n, t) => n + (t.durationMs || 0), 0);
      const meta = [tracks.length + ' 首歌曲', albumCount ? albumCount + ' 张专辑' : '', totalMs > 0 ? fmtLong(totalMs) : ''].filter(Boolean)
        .map((s) => '<span>' + esc(s) + '</span>').join('');
      $('content').innerHTML = '<section class="view" id="view-artist">'
        + '<button type="button" class="backpill" id="backBtn">' + ICON('back') + '<span>艺术家</span></button>'
        + '<div class="detail">'
        + coverHtml(info && info.avatarId ? { coverId: info.avatarId, name: info.name || name } : null, 'detail__cover detail__cover--round', 480, name || id)
        + '<div class="detail__info"><p class="detail__eyebrow">艺术家</p>'
        + '<h1 class="detail__title">' + esc(name || '未知艺术家') + '</h1>'
        + '<p class="detail__meta">' + meta + '</p>'
        + '<div class="detail__actions"><button type="button" class="btn-primary" id="albumPlayBtn">' + ICON('play') + '<span>播放全部</span></button></div>'
        + '</div></div>'
        + '<div class="tbl-wrap"><div class="sec-h"><h2>曲目</h2><span class="s">共 ' + tracks.length + ' 首</span></div>'
        + (tracks.length ? tblHtml(tracks) : emptyHtml('user', '这位艺术家还没有曲目', '')) + '</div>'
        + '</section>';
      $('content').scrollTop = 0;
      $('backBtn').onclick = () => { setView('artists'); };
      $('albumPlayBtn').onclick = () => playListAt(tracks, 0);
      if (!(info && info.avatarId)) pollArtistDetailAvatar(id, name);
    } catch (e) { toast(e.message); }
  }

  // ------------------------------------------------------------ 首页：轮播 / 漫游 / 仪表盘
  function shuffleCopy(arr) {
    const a = (arr || []).slice();
    for (let i = a.length - 1; i > 0; i--) {
      const j = Math.floor(Math.random() * (i + 1));
      const tmp = a[i]; a[i] = a[j]; a[j] = tmp;
    }
    return a;
  }

  /* 推荐歌曲：收藏优先，其次无损，其余补齐；每组内打散后取前 6 首 */
  /* 首页「为你推荐」按账号来：收藏优先 → 最近常听的歌手 → 其它无损 → 其余；不足 6 首再用最近听过的与整库补齐 */
  function pickRecSlides(tracks) {
    const arr = tracks || [];
    if (!arr.length) return [];
    const recent = state.recentTracks || [];
    const recentIds = new Set(recent.map((t) => t.id));
    const tasteArtists = new Set(recent.map((t) => (t.artist || '').trim()).filter(Boolean));
    const favs = arr.filter((t) => state.favs.has(t.id));
    const favIds = new Set(favs.map((t) => t.id));
    const taste = arr.filter((t) => !favIds.has(t.id) && !recentIds.has(t.id) && tasteArtists.has((t.artist || '').trim()));
    const tasteIds = new Set(taste.map((t) => t.id));
    const lossless = arr.filter((t) => !favIds.has(t.id) && !tasteIds.has(t.id) && !recentIds.has(t.id) && isLossless(t));
    const lossIds = new Set(lossless.map((t) => t.id));
    const rest = arr.filter((t) => !favIds.has(t.id) && !tasteIds.has(t.id) && !lossIds.has(t.id) && !recentIds.has(t.id));
    const out = shuffleCopy(favs).concat(shuffleCopy(taste), shuffleCopy(lossless), shuffleCopy(rest));
    const seen = new Set(out.map((t) => t.id));
    for (const t of shuffleCopy(arr.filter((x) => recentIds.has(x.id)))) { if (out.length >= 6) break; if (!seen.has(t.id)) { out.push(t); seen.add(t.id); } }
    for (const t of shuffleCopy(arr)) { if (out.length >= 6) break; if (!seen.has(t.id)) { out.push(t); seen.add(t.id); } }
    return out.slice(0, 6);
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
  async function roamPlay(auto) {
    if (state.roamBusy) return false;
    state.roamBusy = true;
    try {
      const pool = await fetchRoamPool();
      if (!pool.length) { toast('曲库还是空的'); return false; }
      const queue = shuffleCopy(pool);
      const cur = currentTrack();
      if (cur && queue.length > 1 && queue[0].id === cur.id) { const tmp = queue[0]; queue[0] = queue[1]; queue[1] = tmp; }
      setPlayMode('shuffle');
      playListAt(queue, 0);
      toast(auto ? '播放列表只有一首歌，已自动切换为随机播放' : '漫游播放：整库随机 ' + queue.length + ' 首');
      return true;
    } catch (e) { toast(e.message); return false; } finally { state.roamBusy = false; }
  }

  function renderRecent() {
    const el = $('recentList');
    if (!el) return;
    const list = state.recentTracks || [];
    if (!list.length) { el.innerHTML = '<p class="rc-empty">播放过的歌曲会出现在这里。</p>'; return; }
    el.innerHTML = list.slice(0, 4).map((t, i) =>
      '<button type="button" class="rc" data-recent="' + i + '" title="' + esc(t.title) + '">' + coverHtml(t, '', 96)
      + '<span class="rc-m"><b>' + esc(t.title) + '</b><span>' + esc(t.artist || '未知艺术家') + '</span></span></button>'
    ).join('');
  }
  function pushRecent(t) {
    const list = (state.recentTracks || []).filter((x) => x.id !== t.id);
    list.unshift(t);
    state.recentTracks = list.slice(0, 4);
    renderRecent();
  }

  function bentoHtml(albums, tracks, recent, stats) {
    const cards = [];
    const recSlides = pickRecSlides(tracks);
    state.recSlides = recSlides;
    state.recIndex = 0;
    state.recPaused = false;
    if (recSlides.length) {
      const slides = recSlides.map((t, i) => {
        const stack = [0, 1, 2].map((k) => {
          const s = recSlides[(i + k) % recSlides.length];
          return '<span class="mini">' + coverHtml(s, '', 320) + '</span>';
        }).join('');
        const sub = [t.artist, t.album].filter(Boolean).map((s) => '<span>' + esc(s) + '</span>').join('');
        return '<button type="button" class="rec-slide' + (i === 0 ? ' is-active' : '') + '" data-rec-play="' + i + '" aria-label="推荐歌曲 ' + (i + 1) + '：' + esc(t.title) + (t.artist ? '，' + esc(t.artist) : '') + '，点击播放">'
          + '<span class="bt-art" aria-hidden="true"></span>'
          + '<span class="stack" aria-hidden="true">' + stack + '</span>'
          + '<span class="bt-k">为你推荐</span>'
          + '<span class="bt-t">' + esc(t.title) + '</span>'
          + '<span class="bt-s">' + sub + '</span>'
          + '<span class="bt-btn">立即播放</span>'
          + '<span class="bt-play" aria-hidden="true">' + ICON('play') + '</span></button>';
      }).join('');
      const dots = recSlides.map((t, i) => '<button type="button" class="rec-dot' + (i === 0 ? ' is-active' : '') + '" data-rec-dot="' + i + '"' + (i === 0 ? ' aria-current="true"' : '') + ' aria-label="切换到第 ' + (i + 1) + ' 首：' + esc(t.title) + '"></button>').join('');
      cards.push('<div class="bt bt-a bt-rec" id="recCard" role="group" aria-roledescription="轮播" aria-label="推荐歌曲">'
        + slides + '<div class="rec-dots" role="group" aria-label="切换推荐歌曲">' + dots + '</div></div>');
    } else if (albums[0]) {
      const hero = albums[0];
      cards.push('<button type="button" class="bt bt-a" data-album="' + esc(hero.id) + '">'
        + '<span class="bt-art" aria-hidden="true"></span>'
        + '<span class="stack" aria-hidden="true"><span class="mini">' + coverHtml(hero, '', 320, hero.name || hero.id) + '</span></span>'
        + '<span class="bt-k">最近入库专辑</span><span class="bt-t">' + esc(hero.name) + '</span>'
        + '<span class="bt-s"><span>' + esc(hero.artist) + '</span><span>' + hero.trackCount + ' 首</span></span>'
        + '<span class="bt-btn">查看专辑</span>'
        + '<span class="bt-play" aria-hidden="true">' + ICON('chevron') + '</span></button>');
    }

    cards.push('<button type="button" class="bt bt-b" data-goto="favorites">'
      + '<span class="bt-art" aria-hidden="true"></span>'
      + '<span class="bt-deco" aria-hidden="true">' + ICON('heart-fill') + '</span>'
      + '<span class="bt-num num" aria-hidden="true"><span id="bentoFavCount">' + state.favs.size + '</span><small>首</small></span>'
      + '<span class="bt-t">我的收藏</span>'
      + '<span class="bt-s">收藏的歌曲都在这里</span>'
      + '<span class="bt-play" aria-hidden="true">' + ICON('chevron') + '</span></button>');

    cards.push('<button type="button" class="bt bt-c" data-roam="1">'
      + '<span class="bt-art" aria-hidden="true"></span>'
      + '<span class="bt-badge" aria-hidden="true">' + ICON('shuffle') + '</span>'
      + '<span class="bt-t">漫游播放</span>'
      + '<span class="bt-s">随机播放整库 · ' + fmtNum(stats.tracks) + ' 首</span>'
      + '<span class="bt-play" aria-hidden="true">' + ICON('play') + '</span></button>');

    const cont = recent[0] || null;
    const contArt = cont || tracks[0] || null;
    if (cont) {
      const sub = [cont.artist, cont.album].filter(Boolean).join(' · ');
      cards.push('<button type="button" class="bt bt-d" data-continue="1">'
        + '<span class="bt-art" aria-hidden="true"></span>'
        + '<span class="bt-cover" aria-hidden="true">' + coverHtml(cont, '', 360) + '</span>'
        + '<span class="bt-k">继续聆听</span>'
        + '<span class="bt-t">' + esc(cont.title) + '</span>'
        + '<span class="bt-s">' + esc(sub) + '</span>'
        + '<span class="bt-btn">接着听</span>'
        + '<span class="bt-play" aria-hidden="true">' + ICON('play') + '</span></button>');
    } else {
      cards.push('<button type="button" class="bt bt-d" data-home-play="all">'
        + '<span class="bt-art" aria-hidden="true"></span>'
        + (contArt ? '<span class="bt-cover" aria-hidden="true">' + coverHtml(contArt, '', 360) + '</span>' : '')
        + '<span class="bt-k">整库播放</span>'
        + '<span class="bt-t">继续聆听</span>'
        + '<span class="bt-s">' + fmtNum(stats.tracks) + ' 首 · 从最近入库开始</span>'
        + '<span class="bt-btn">播放全部</span>'
        + '<span class="bt-play" aria-hidden="true">' + ICON('play') + '</span></button>');
    }

    const collage = albums.slice(0, 3);
    cards.push('<button type="button" class="bt bt-e" data-goto="albums">'
      + '<span class="bt-art" aria-hidden="true"></span>'
      + (collage.length ? '<span class="bt-collage" aria-hidden="true">' + collage.map((a) => coverHtml(a, '', 240, a.name || a.id)).join('') + '</span>' : '')
      + '<span class="bt-k">专辑</span>'
      + '<span class="bt-t">专辑全览</span>'
      + '<span class="bt-s">' + fmtNum(stats.albums) + ' 张专辑 · ' + fmtNum(stats.artists) + ' 位艺术家</span>'
      + '<span class="bt-play" aria-hidden="true">' + ICON('disc') + '</span></button>');

    cards.push('<button type="button" class="bt bt-f" data-goto="tracks">'
      + '<span class="bt-art" aria-hidden="true"></span>'
      + '<span class="bt-num bt-num--sm num" aria-hidden="true">' + fmtNum(stats.tracks) + '<small>首</small></span>'
      + '<span class="bt-t">全部歌曲</span>'
      + '<span class="bt-s">' + (stats.durationMs ? '总时长 ' + esc(fmtLong(stats.durationMs)) + ' · ' : '') + '按播放次数排序</span>'
      + '<span class="bt-play" aria-hidden="true">' + ICON('chevron') + '</span></button>');

    return cards.join('');
  }

  function buildChips(tracks) {
    const genreCount = {};
    tracks.forEach((t) => {
      const g = (t.genre || '').trim();
      if (g && g !== '未知' && g !== 'Unknown') genreCount[g] = (genreCount[g] || 0) + 1;
    });
    const genres = Object.keys(genreCount).sort((a, b) => genreCount[b] - genreCount[a]).slice(0, 4);
    state.homeChips = [
      { id: 'all', label: '全部' },
      { id: 'recent', label: '最近添加' },
      { id: 'lossless', label: '无损音质' },
      { id: 'fav', label: '收藏' },
    ].concat(genres.map((g) => ({ id: 'genre:' + g, label: g })));
    if (!state.homeChips.some((c) => c.id === state.homeChip)) state.homeChip = 'all';
    const box = $('chips');
    if (!box) return;
    box.innerHTML = state.homeChips.map((c) => '<button type="button" class="chip" aria-pressed="' + (c.id === state.homeChip) + '" data-chip="' + esc(c.id) + '">' + esc(c.label) + '</button>').join('');
    box.hidden = state.view !== 'home';
  }

  function homeFilteredTracks() {
    const all = state.homeTracks || [];
    const c = state.homeChip || 'all';
    // 「全部」= 全部歌曲，按全库播放次数倒序（后端 sort=plays,desc）；其余筛选仍基于最新入库的 100 首
    if (c === 'all') return state.homePlayTracks || all;
    if (c === 'recent') { const cut = Date.now() / 1000 - 7 * 86400; return all.filter((t) => !t.createdAt || t.createdAt >= cut); }
    if (c === 'lossless') return all.filter(isLossless);
    if (c === 'fav') return all.filter((t) => state.favs.has(t.id));
    if (c.indexOf('genre:') === 0) { const g = c.slice(6); return all.filter((t) => (t.genre || '').trim() === g); }
    return all;
  }
  function homeListMeta(list) {
    if (state.homeChip === 'all') return { title: '全部歌曲', sub: '共 ' + fmtNum(state.homeTotal || list.length) + ' 首 · 按播放次数' };
    const titles = { recent: '最近添加', lossless: '无损音质', fav: '我的收藏' };
    const title = titles[state.homeChip] || (state.homeChip.indexOf('genre:') === 0 ? state.homeChip.slice(6) : '歌曲');
    let sub = '共 ' + fmtNum(list.length) + ' 首';
    if (state.homeChip === 'recent') {
      const today = (state.homeTracks || []).filter((t) => isToday(t.createdAt)).length;
      sub = today ? '今天 ' + today + ' 首' : '共 ' + fmtNum(state.homeTracks.length) + ' 首';
    }
    return { title, sub };
  }
  function renderHomeList() {
    const all = homeFilteredTracks();
    const limit = state.homeChip === 'all' || state.homeChip === 'recent' ? 10 : 60;
    const list = all.slice(0, limit);
    state.viewTracks = list;
    const meta = homeListMeta(all);
    const titleEl = $('homeListTitle');
    const subEl = $('homeListSub');
    const body = $('homeTracks');
    if (titleEl) titleEl.textContent = meta.title;
    if (subEl) subEl.textContent = meta.sub;
    if (body) {
      body.innerHTML = list.length ? list.map((t, i) => trackRowHtml(t, i)).join('') : '<tr><td colspan="6"><p class="home-empty">这个筛选下还没有歌曲。</p></td></tr>';
    }
  }

  async function loadHome() {
    stopRecTimer();
    document.title = '首页 - 青柠音乐';
    const seq = state.navSeq;
    const hadCache = paintCachedView('home');
    if (!hadCache) $('content').innerHTML = '<p class="loading" role="status">正在读取曲库…</p>';
    try {
      const [albumsD, tracksD, playedD, stats, historyD] = await Promise.all([
        api('/api/v1/albums?size=24'),
        api('/api/v1/tracks?page=1&size=100&sort=createdAt,desc'),
        api('/api/v1/tracks?page=1&size=100&sort=plays,desc'),
        api('/api/v1/library/stats'),
        api('/api/v1/history?limit=5').catch(() => ({ list: [] })),
      ]);
      if (seq !== state.navSeq) return; // 期间已切换到别的菜单，丢弃这次结果
      const albums = albumsD.list || [];
      const tracks = tracksD.list || [];
      state.homeTracks = tracks;
      state.homePlayTracks = playedD.list || [];
      state.homeTotal = playedD.total || stats.tracks || 0;
      state.homeAlbums = albums;
      state.recentTracks = historyD.list || [];
      renderStats(stats);
      renderRecent();
      if (!albums.length && !tracks.length) {
        $('chips').hidden = true;
        $('content').innerHTML = '<section class="view">' + emptyHtml('inbox', '曲库还是空的', '点左侧「我的专辑」旁的扫描按钮，把音乐目录收进来。') + '</section>';
        state.viewCache.home = '';
        return;
      }
      buildChips(tracks);
      const all = homeFilteredTracks();
      const list = all.slice(0, state.homeChip === 'all' || state.homeChip === 'recent' ? 10 : 60);
      state.viewTracks = list;
      const meta = homeListMeta(all);
      $('content').innerHTML = '<section class="view" id="view-home">'
        + '<div class="bento">' + bentoHtml(albums, tracks, state.recentTracks, stats) + '</div>'
        + '<div class="sec-h"><h2 id="homeListTitle">' + esc(meta.title) + '</h2><span class="s" id="homeListSub">' + esc(meta.sub) + '</span>'
        + '<button type="button" class="more" data-goto="tracks"><span>全部</span>' + ICON('chevron') + '</button></div>'
        + '<table class="tbl">' + tblHeadHtml() + '<tbody id="homeTracks">'
        + list.map((t, i) => trackRowHtml(t, i)).join('') + '</tbody></table>'
        + '</section>';
      $('content').scrollTop = 0;
      startRecTimer();
      rememberView('home');
    } catch (e) {
      if (seq !== state.navSeq) return;
      if (hadCache) { startRecTimer(); return; } // 后台刷新失败：保留缓存画面
      $('content').innerHTML = '<section class="view">' + emptyHtml('note', '曲库读取失败', e.message) + '</section>';
    }
  }

  // ------------------------------------------------------------ 搜索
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
  async function doSearch(q, keepPoll) {
    const seq = state.navSeq;
    if (!keepPoll) {
      state.searchPoll = 0;
      clearTimeout(state.searchAvatarTimer);
    }
    try {
      const d = await api('/api/v1/search?q=' + encodeURIComponent(q) + '&limit=60');
      if (seq !== state.navSeq) return; // 搜索返回前已经切走（点菜单/打开专辑等），不覆盖新页面
      if (keepPoll && (state.view !== 'search' || $('searchInput').value.trim() !== q)) return;
      state.view = 'search';
      stopRecTimer();
      setActiveNav('');
      $('chips').hidden = true;
      state.searchTracks = d.tracks;
      state.viewTracks = d.tracks;
      document.title = '搜索「' + q + '」 - 青柠音乐';
      let html = '';
      if (!d.tracks.length && !d.albums.length && !d.artists.length) {
        html = emptyHtml('search', '没有找到「' + q + '」', '换一个歌名、艺术家或专辑关键词试试。');
      } else {
        if (d.tracks.length) {
          html += '<section class="search-sec" aria-label="歌曲"><div class="sec-h"><h2>歌曲</h2><span class="s">' + d.tracks.length + ' 首</span>' + playAllBtnHtml() + '</div>'
            + tblHtml(d.tracks) + '</section>';
        }
        if (d.albums.length) {
          html += '<section class="search-sec" aria-label="专辑"><div class="sec-h"><h2>专辑</h2><span class="s">' + d.albums.length + ' 张</span></div>'
            + '<div class="album-grid">' + d.albums.map(albumCard).join('') + '</div></section>';
        }
        if (d.artists.length) {
          html += '<section class="search-sec" aria-label="艺术家"><div class="sec-h"><h2>艺术家</h2><span class="s">' + d.artists.length + ' 位</span></div>'
            + '<div class="artist-grid">' + d.artists.map(artistCard).join('') + '</div></section>';
        }
      }
      const prevTop = $('content').scrollTop;
      $('content').innerHTML = '<section class="view" id="view-search">'
        + '<div class="sec-h"><h2>搜索「' + esc(q) + '」</h2><span class="s">' + d.tracks.length + ' 首歌曲 · ' + d.albums.length + ' 张专辑 · ' + d.artists.length + ' 位艺术家</span></div>'
        + html + '</section>';
      $('content').scrollTop = keepPoll ? prevTop : 0;
      // 搜索命中的艺术家如果在后台补到了头像，隔几秒静默重搜最多 4 次把它们显示出来
      if (d.artists.some((a) => !a.avatarId) && (state.searchPoll || 0) < 4) {
        state.searchPoll = (state.searchPoll || 0) + 1;
        clearTimeout(state.searchAvatarTimer);
        state.searchAvatarTimer = setTimeout(() => {
          if (state.view === 'search' && $('searchInput').value.trim() === q) doSearch(q, true);
        }, 2500);
      }
    } catch (e) { if (seq === state.navSeq && !keepPoll) toast(e.message); }
  }

  // ------------------------------------------------------------ 播放控制 / 右栏同步
  function resetPlayerUi() {
    $('npcTitle').textContent = '未在播放';
    $('npcArtist').textContent = '从列表里选一首歌开始';
    $('npcCur').textContent = '00:00';
    $('npcDur').textContent = '00:00';
    $('plFmt').innerHTML = '';
    setPlayIcon(false);
    setProgress(0);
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
    ['npcPlay', 'plPlay'].forEach((id) => {
      const b = $(id);
      if (!b) return;
      b.innerHTML = icon;
      b.setAttribute('aria-label', label);
      b.title = label;
      b.disabled = initial;
    });
    ['npcPrev', 'npcNext', 'npcRepeat', 'plPrev', 'plNext', 'plMode', 'plQueue'].forEach((id) => {
      const b = $(id);
      if (b) b.disabled = initial;
    });
    const npc = $('npc');
    if (npc) npc.classList.toggle('is-playing', playing && !initial);
  }

  function setProgress(ratio) {
    const pct = Math.max(0, Math.min(100, ratio * 100));
    const el = $('plProgress');
    if (el) {
      el.style.setProperty('--pct', pct.toFixed(1) + '%');
      el.value = String(Math.round(pct * 10));
    }
    const ring = $('npcRing');
    if (ring) {
      const clamped = Math.max(0, Math.min(1, ratio));
      ring.style.strokeDashoffset = ((2 * Math.PI * 58) * (1 - clamped)).toFixed(1);
    }
    // 黑胶唱机摆臂：随播放进度从外圈缓慢摆向唱片中心（封面上方约 17°）
    const arm = $('plTonearm');
    if (arm) {
      const clamped = Math.max(0, Math.min(1, ratio));
      arm.style.transform = 'rotate(' + (clamped * 19).toFixed(2) + 'deg)';
    }
  }

  /* 切歌时摆臂回到原点（外圈起始位置） */
  function resetTonearm() {
    const arm = $('plTonearm');
    if (!arm) return;
    arm.classList.add('is-reset');
    arm.style.transform = 'rotate(0deg)';
    clearTimeout(state.armTimer);
    state.armTimer = setTimeout(() => arm.classList.remove('is-reset'), 800);
  }

  function syncMute() {
    const muted = state.castOn ? castMutedNow() : audio.muted;
    [['btnVol', 'npc'], ['plMute', 'pl']].forEach(([id]) => {
      const b = $(id);
      if (!b) return;
      b.setAttribute('aria-pressed', String(muted));
      b.innerHTML = ICON(muted ? 'volume-x' : 'volume');
      b.title = muted ? '取消静音' : '静音';
      b.setAttribute('aria-label', b.title);
    });
  }
  function toggleMute() {
    if (state.castOn) { castToggleMute(); return; }
    audio.muted = !audio.muted;
    syncMute();
  }

  /* 音量：右栏、播放页、设置页三处滑杆共用同一份偏好并持久化；流转模式下显示/调节的是小爱音箱的音量 */
  function syncVolumeUi() {
    const v = (state.castOn && state.speakerVol != null) ? state.speakerVol : state.prefs.volume;
    ['volume', 'npVol', 'setVol'].forEach((id) => {
      const el = $(id);
      if (!el) return;
      el.value = String(v);
      el.style.setProperty('--pct', v + '%');
    });
    const nv = $('npVolVal'); if (nv) nv.textContent = String(v);
    const sv = $('setVolVal'); if (sv) sv.textContent = String(v);
  }
  function setVolume(raw) {
    let v = Math.round(Number(raw));
    if (!isFinite(v)) v = 100;
    v = Math.max(0, Math.min(100, v));
    if (state.castOn) { castSetVolume(v); return; }
    state.prefs.volume = v;
    audio.volume = v / 100;
    audio.muted = false;
    savePrefs();
    syncVolumeUi();
    syncMute();
  }

  // ---- 播放进度持久化（按账号存 localStorage）：刷新页面 / 重新登录后恢复队列、当前曲、播放模式与进度（不自动播放）
  function pbUid() { return (state.user && state.user.id) || ''; }
  function pbQueueKey(uid) { return 'qn_pb_q_' + uid; }
  function pbStateKey(uid) { return 'qn_pb_s_' + uid; }
  function pbPosKey(uid) { return 'qn_pb_p_' + uid; }
  function slimTrack(t) {
    return {
      id: t.id, title: t.title, artist: t.artist || '', artistId: t.artistId || null, album: t.album || '', albumId: t.albumId || null,
      durationMs: t.durationMs || 0, format: t.format || '', codec: t.codec || '', genre: t.genre || '', bitrateBps: t.bitrateBps || 0,
      sampleRateHz: t.sampleRateHz || 0, channels: t.channels || 0, bitDepth: t.bitDepth || 0, sizeBytes: t.sizeBytes || 0,
      coverId: t.coverId || null, coverUri: t.coverUri || null, streamUri: t.streamUri, trackNo: t.trackNo || 0, year: t.year || 0, createdAt: t.createdAt || 0,
    };
  }
  function savePlaybackState() {
    const uid = pbUid();
    if (!uid) return;
    try {
      const t = currentTrack();
      localStorage.setItem(pbStateKey(uid), JSON.stringify({ i: state.qIndex, mode: state.playMode, id: t ? t.id : '' }));
    } catch (e) { /* ignore */ }
  }
  function savePlaybackPos() {
    const uid = pbUid();
    const t = currentTrack();
    if (!uid || !t) return;
    try {
      const pos = state.castOn ? (castPosMs() / 1000) : (Number(audio.currentTime) || 0);
      localStorage.setItem(pbPosKey(uid), JSON.stringify({ id: t.id, t: Math.max(0, pos) }));
      state.lastPosSave = pos;
    } catch (e) { /* ignore */ }
  }
  function savePlaybackQueue() {
    const uid = pbUid();
    if (!uid) return;
    try {
      if (!state.queue.length) {
        localStorage.removeItem(pbQueueKey(uid)); localStorage.removeItem(pbStateKey(uid)); localStorage.removeItem(pbPosKey(uid));
        return;
      }
      let payload = JSON.stringify({ v: 1, q: state.queue.map(slimTrack) });
      // 队列特别大（漫游整库几千首）时压缩存储；仍超出 localStorage 预算就只保留当前曲，至少能续播这一首
      if (payload.length > 3200000) {
        const cur = state.queue[state.qIndex];
        payload = JSON.stringify({ v: 1, q: cur ? [slimTrack(cur)] : [], trimmed: true });
        state.pbTrimmed = true;
      } else {
        state.pbTrimmed = false;
      }
      localStorage.setItem(pbQueueKey(uid), payload);
      savePlaybackState();
      savePlaybackPos();
    } catch (e) {
      try { localStorage.removeItem(pbQueueKey(uid)); } catch (e2) { /* ignore */ }
    }
  }
  function restorePlayback() {
    const uid = pbUid();
    if (!uid) return;
    let saved = null, st = null, pos = null;
    try {
      saved = JSON.parse(localStorage.getItem(pbQueueKey(uid)) || 'null');
      st = JSON.parse(localStorage.getItem(pbStateKey(uid)) || 'null');
      pos = JSON.parse(localStorage.getItem(pbPosKey(uid)) || 'null');
    } catch (e) { saved = null; }
    if (!saved || !Array.isArray(saved.q) || !saved.q.length) return;
    const q = saved.q.filter((t) => t && t.id && t.streamUri);
    if (!q.length) return;
    let idx = st && Number.isInteger(st.i) ? st.i : 0;
    if (saved.trimmed) idx = 0;
    if (idx < 0 || idx >= q.length) idx = 0;
    state.queue = q;
    state.qIndex = idx;
    state.transcodeTried = '';
    state.lastPosSave = 0;
    setPlayMode((st && st.mode) || 'list');
    const t = q[idx];
    resetTonearm();
    setProgress(0);
    audio.src = streamUrl(t);
    state.localLoadedId = t.id;
    $('npcTitle').textContent = t.title;
    $('npcArtist').textContent = [t.artist, t.album].filter(Boolean).join(' · ') || '未知艺术家';
    $('npcCur').textContent = '00:00';
    $('npcDur').textContent = '00:00';
    $('plFmt').innerHTML = t.format ? '<span>' + esc(String(t.format).toUpperCase()) + '</span>' : '';
    applyPlayerTrack(t);
    loadLyricsFor(t);
    ensureCoverOnline(t);
    document.title = t.title + '，' + t.artist + ' - 青柠音乐';
    if ('mediaSession' in navigator) {
      try { navigator.mediaSession.metadata = new MediaMetadata({ title: t.title, artist: t.artist, album: t.album }); } catch (e) { /* ignore */ }
    }
    setPlayIcon(false);
    refreshPlayingHighlight();
    const startAt = pos && pos.id === t.id ? Number(pos.t) || 0 : 0;
    state.pendingSeek = startAt > 1 ? startAt : 0;
    const applyPos = () => {
      const target = state.pendingSeek;
      if (!target) return;
      state.pendingSeek = 0;
      try {
        if (isFinite(audio.duration) && target < audio.duration - 1) {
          audio.currentTime = target;
          setProgress(target / audio.duration);
          $('plCur').textContent = fmtTime(target);
          $('npcCur').textContent = fmtClock(target);
          updateLyricHighlight(true);
        }
      } catch (e) { /* ignore */ }
    };
    if (audio.readyState >= 1) applyPos(); else audio.addEventListener('loadedmetadata', applyPos, { once: true });
    preloadNextTrack();
  }

  // 预加载下一首的元数据（列表循环取下一首；随机模式取随机候选；单曲循环不预载）
  let preloadEl = null;
  function preloadNextTrack() {
    try {
      const q = state.queue;
      if (q.length < 2 || !state.token) return;
      let nt = null;
      if (state.playMode === 'shuffle') { const i = pickShuffleIndex(); nt = q[i] || null; }
      else if (state.playMode !== 'one') nt = q[(state.qIndex + 1) % q.length] || null;
      if (!nt) return;
      if (!preloadEl) { preloadEl = new Audio(); preloadEl.preload = 'metadata'; preloadEl.muted = true; }
      if (preloadEl.dataset.tid === nt.id) return;
      preloadEl.dataset.tid = nt.id;
      preloadEl.src = streamUrl(nt);
    } catch (e) { /* 预加载失败不影响播放 */ }
  }
  function seekBy(delta) {
    if (!state.queue.length) return;
    if (state.castOn) { toast('小爱音箱播放时暂不支持拖动进度'); return; }
    try {
      const d = isFinite(audio.duration) ? audio.duration : 0;
      const next = Math.max(0, Math.min(d || 1e9, (Number(audio.currentTime) || 0) + delta));
      audio.currentTime = next;
      if (d > 0) setProgress(next / d);
      updateLyricHighlight(true);
    } catch (e) { /* ignore */ }
  }

  function playListAt(list, index) {
    if (!list || !list.length) return;
    state.queue = list.slice();
    playIndex(index);
    savePlaybackQueue(); // 队列整体变化时才序列化整个队列
  }

  /* 切歌后的播放器信息刷新（标题/歌手/封面/歌词/历史/标题栏/高亮/持久化）：本机播放与流转模式共用 */
  function applyNowPlaying(t) {
    $('npcTitle').textContent = t.title;
    $('npcArtist').textContent = [t.artist, t.album].filter(Boolean).join(' · ') || '未知艺术家';
    $('npcCur').textContent = '00:00';
    pushRecent(t);
    // 播放页只保留格式标签（位深 / 采样率 / 码率不再重复展示，完整参数在「歌曲信息」面板里）
    $('plFmt').innerHTML = t.format ? '<span>' + esc(String(t.format).toUpperCase()) + '</span>' : '';
    applyPlayerTrack(t);
    loadLyricsFor(t);
    ensureCoverOnline(t);
    if (state.sheet === 'queue') renderQueueSheet();
    else if (state.sheet === 'info') renderInfoSheet();
    document.title = t.title + '，' + t.artist + ' - 青柠音乐';
    if ('mediaSession' in navigator) {
      try { navigator.mediaSession.metadata = new MediaMetadata({ title: t.title, artist: t.artist, album: t.album }); } catch (e) { /* ignore */ }
    }
    api('/api/v1/history/' + encodeURIComponent(t.id), { method: 'POST' }).catch(() => {});
    // 侧栏「我的专辑」跟着播放历史走：当前专辑不是第一张时才重新拉取，避免同专辑内切歌反复刷新
    const railBox = $('railAlbums');
    if (railBox && railBox.dataset.first !== t.albumId) loadRailAlbums();
    refreshPlayingHighlight();
    savePlaybackState();
  }

  function playIndex(index) {
    const list = state.queue;
    if (index < 0 || index >= list.length) return;
    if (state.castOn) { castPlayIndex(index); return; } // 流转模式：点歌/播放全部/漫游都改成推给音箱
    state.qIndex = index;
    const t = list[index];
    state.transcodeTried = '';
    state.pendingSeek = 0;
    state.lastPosSave = 0;
    setProgress(0);
    resetTonearm();
    audio.src = streamUrl(t);
    state.localLoadedId = t.id;
    audio.play().then(() => { state.playing = true; setPlayIcon(true); }).catch((err) => { if (err && err.name === 'NotSupportedError') return; toast('播放失败：' + (err.message || err)); });
    applyNowPlaying(t);
    savePlaybackPos();
    preloadNextTrack();
  }

  function refreshPlayingHighlight() {
    const cur = state.queue[state.qIndex];
    document.querySelectorAll('tr.trk').forEach((el) => {
      el.classList.toggle('playing', !!(cur && el.dataset.id === cur.id));
    });
  }

  function togglePlay() {
    if (!state.queue.length) return;
    if (state.castOn) { castTogglePlay(); return; } // 流转模式：播放/暂停发给小爱音箱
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
    if (state.castOn) { // 流转模式：下一首/自然播完都由音箱接着放
      if (fromEnded) castDoEnded((state.cast && state.cast.lastCast) || {});
      else castGoNext();
      return;
    }
    if (state.playMode === 'one' && fromEnded) {
      audio.currentTime = 0;
      audio.play().catch((e) => toast('播放失败：' + (e.message || e)));
      return;
    }
    // 播放列表只有一首歌且没开单曲循环：不原地打转，自动切到随机播放（整库随机接着放）
    if (state.queue.length <= 1 && state.playMode !== 'one') { roamPlay(true); return; }
    if (state.playMode === 'shuffle') { playIndex(pickShuffleIndex()); return; }
    playIndex(state.qIndex + 1 < state.queue.length ? state.qIndex + 1 : 0);
  }
  function prevTrack() {
    if (!state.queue.length) return;
    if (state.castOn) { // 流转模式：播放超过 3 秒 = 从头重放当前曲；否则上一首
      const cs = state.castSync;
      if (!cs || !cs.token || castPosMs() > 3000) castPlayIndex(state.qIndex);
      else castGoPrev();
      return;
    }
    if (audio.currentTime > 3) { audio.currentTime = 0; updateLyricHighlight(true); return; }
    if (state.playMode === 'shuffle') { playIndex(pickShuffleIndex()); return; }
    playIndex(state.qIndex - 1 >= 0 ? state.qIndex - 1 : state.queue.length - 1);
  }

  function paintFav(btn, on) {
    btn.setAttribute('aria-pressed', String(on));
    btn.classList.toggle('liked', on);
    btn.title = on ? '取消收藏' : '收藏';
    btn.innerHTML = ICON(on ? 'heart-fill' : 'heart');
    const title = btn.dataset.title || '';
    btn.setAttribute('aria-label', (on ? '取消收藏 ' : '收藏 ') + title);
  }

  async function toggleFav(id, btn) {
    const on = !state.favs.has(id);
    try {
      await api('/api/v1/favorites/' + encodeURIComponent(id), { method: on ? 'POST' : 'DELETE' });
      if (on) state.favs.add(id); else state.favs.delete(id);
      $('countFavorites').textContent = state.favs.size ? fmtNum(state.favs.size) : '';
      document.querySelectorAll('[data-fav]').forEach((b) => { if (b.dataset.fav === id) paintFav(b, on); });
      const cur = currentTrack();
      if (cur && cur.id === id) syncPlayerFav(cur);
      const bf = $('bentoFavCount');
      if (bf) bf.textContent = state.favs.size;
      if (state.view === 'favorites' && !on) { await loadFavorites(); return; }
      if (state.view === 'home' && (state.homeChip === 'fav' || state.homeChip === 'all')) renderHomeList();
    } catch (e) { toast(e.message); }
  }

  // ------------------------------------------------------------ 事件绑定
  function bindNavEvents() {
    $('loginForm').addEventListener('submit', doLogin);
    if ($('setupAccForm')) $('setupAccForm').addEventListener('submit', setupSubmitAccount);
    if ($('setupSkipBtn')) $('setupSkipBtn').addEventListener('click', () => setupFinishCast(true));
    if ($('setupFinishBtn')) $('setupFinishBtn').addEventListener('click', () => setupFinishCast(false));
    $('tabPwd').addEventListener('click', () => switchLoginTab('pwd'));
    $('tabQr').addEventListener('click', () => switchLoginTab('qr'));
    $('loginQrRefresh').addEventListener('click', () => startQrLogin());
    // 关闭 / 刷新页面时主动作废仍在等待的登录码（DELETE 请求用 keepalive 发出）
    window.addEventListener('pagehide', () => { stopQrLogin(); });
    $('logoutBtn').addEventListener('click', () => logout(false));
    $('navSettings').addEventListener('click', () => setView('settings'));

    $('nav').addEventListener('click', (e) => {
      const b = e.target.closest('.nav-item[data-view]');
      if (b) setView(b.dataset.view);
    });
    $('searchInput').addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); runSearchNow(); } });
    $('searchInput').addEventListener('input', onSearchInput);

    // 用户菜单
    $('userBtn').addEventListener('click', (e) => {
      e.stopPropagation();
      if ($('userMenu').classList.contains('hidden')) openUserMenu(); else closeUserMenu();
    });
    $('userMenu').addEventListener('click', (e) => {
      const item = e.target.closest('[data-menu]');
      if (!item) return;
      closeUserMenu();
      if (item.dataset.menu === 'settings') setView('settings');
      else if (item.dataset.menu === 'scan') startScan();
      else if (item.dataset.menu === 'logout') logout(false);
    });
    document.addEventListener('click', (e) => {
      if (!e.target.closest || !e.target.closest('.user-wrap')) closeUserMenu();
    });

    // 首页筛选胶囊
    $('chips').addEventListener('click', (e) => {
      const chip = e.target.closest('[data-chip]');
      if (!chip) return;
      state.homeChip = chip.dataset.chip;
      $('chips').querySelectorAll('.chip').forEach((c) => c.setAttribute('aria-pressed', String(c.dataset.chip === state.homeChip)));
      renderHomeList();
    });

  }

  function bindRailEvents() {
    // 右栏
    $('npcOpen').addEventListener('click', openPlayer);
    // 右栏正在播放的封面（唱片+进度环）同样作为进入播放页的入口
    $('npRingWrap').addEventListener('click', openPlayer);
    $('npRingWrap').addEventListener('keydown', (e) => {
      if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); openPlayer(); }
    });
    $('npcPlay').addEventListener('click', togglePlay);
    $('npcPrev').addEventListener('click', prevTrack);
    $('npcNext').addEventListener('click', () => nextTrack(false));
    $('npcRepeat').addEventListener('click', cyclePlayMode);
    $('npcFav').addEventListener('click', () => { const t = currentTrack(); if (t) toggleFav(t.id, null); });
    $('btnVol').addEventListener('click', toggleMute);
    // 首页右栏「正在播放」卡的播放列表按钮：就在首页拉出队列抽屉，不跳转播放页（进播放页用右上角展开按钮 npcOpen）
    $('npcQueue').addEventListener('click', () => {
      if (state.sheet === 'queue') { closeSheet(); return; }
      if (!state.queue.length) { toast('播放列表还是空的'); return; }
      openSheet('queue');
    });
    $('npVol').addEventListener('input', (e) => setVolume(e.target.value));
    $('npcCast').addEventListener('click', openCastPanel);
    $('recentList').addEventListener('click', (e) => {
      const b = e.target.closest('[data-recent]');
      if (b) playListAt(state.recentTracks, Number(b.dataset.recent));
    });
    $('recentMore').addEventListener('click', () => setView('history'));
    $('railAlbums').addEventListener('click', (e) => {
      const b = e.target.closest('[data-album]');
      if (b) openAlbum(b.dataset.album);
    });

  }

  function bindContentEvents() {
    // 主内容区（事件委托）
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
      const chip = e.target.closest('[data-chip]');
      if (chip) { chip.click(); return; }
      const cont = e.target.closest('[data-continue]');
      if (cont) { if (state.recentTracks.length) playListAt(state.recentTracks, 0); return; }
      const homePlay = e.target.closest('[data-home-play]');
      if (homePlay) { if (state.homeTracks.length) playListAt(state.homeTracks, 0); return; }
      const playAll = e.target.closest('[data-playall]');
      if (playAll) { if (state.viewTracks.length) playListAt(state.viewTracks, 0); return; }
      const go = e.target.closest('[data-goto]');
      if (go) { setView(go.dataset.goto); return; }
      const album = e.target.closest('[data-album]');
      if (album) { openAlbum(album.dataset.album); return; }
      const artist = e.target.closest('[data-artist]');
      if (artist) { openArtist(artist.dataset.artist, artist.dataset.name || ''); return; }
      const plNew = e.target.closest('[data-pl-new]');
      if (plNew) { createPlaylistFlow(); return; }
      const plCard = e.target.closest('[data-playlist]');
      if (plCard) { openPlaylist(plCard.dataset.playlist); return; }
      const plAdd = e.target.closest('[data-pl-add]');
      if (plAdd) { e.stopPropagation(); openPlaylistPicker(plAdd.dataset.plAdd, plAdd.dataset.title || ''); return; }
      const plRm = e.target.closest('[data-pl-remove]');
      if (plRm) { e.stopPropagation(); removeFromPlaylist(state.currentPlaylistId, plRm.dataset.plRemove); return; }
      const plUp = e.target.closest('[data-pl-up]');
      if (plUp) { e.stopPropagation(); movePlaylistTrack(state.currentPlaylistId, Number(plUp.dataset.plUp), -1); return; }
      const plDown = e.target.closest('[data-pl-down]');
      if (plDown) { e.stopPropagation(); movePlaylistTrack(state.currentPlaylistId, Number(plDown.dataset.plDown), 1); return; }
      const plRename = e.target.closest('[data-pl-rename]');
      if (plRename) { renamePlaylistFlow(state.currentPlaylistId); return; }
      const plDel = e.target.closest('[data-pl-del]');
      if (plDel) { deletePlaylistFlow(state.currentPlaylistId); return; }
      const row = e.target.closest('tr.trk');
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
      if (document.hidden) { stopRecTimer(); if (state.queue.length) savePlaybackPos(); } else startRecTimer();
      // 切回前台立即刷新一次小爱音箱占用状态（别人是否正在推送）
      if (!document.hidden && state.token && state.user) startCastPresencePoll(0);
      // 流转中切回前台：立刻补一次音箱状态探测（后台期间可能被节流，回来后马上对齐进度 / 补上播完切歌）
      if (!document.hidden && state.castOn && state.castSync && state.castSync.token) castStartSync(120);
    });
    window.addEventListener('focus', () => { if (state.token && state.user && !document.hidden) startCastPresencePoll(0); });

  }

  function bindPlayerEvents() {
    // 播放页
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
    $('plCast').addEventListener('click', openCastPanel);
    $('plSheetBody').addEventListener('click', (e) => {
      const qi = e.target.closest('[data-q]');
      if (qi) playIndex(Number(qi.dataset.q));
    });
    document.addEventListener('click', (e) => {
      if (!state.castPopOpen) return;
      if (e.target.closest && (e.target.closest('#castPop') || e.target.closest('#npcCast, #plCast'))) return;
      closeCastPop();
    });
    window.addEventListener('resize', () => { if (state.castPopOpen) closeCastPop(); });
    $('plSheetBody').addEventListener('scroll', () => {
      if (state.sheet !== 'queue' || state.queue.length <= 40) return;
      if (state.qRaf) return;
      state.qRaf = requestAnimationFrame(() => { state.qRaf = 0; renderQueueWindow(false); });
    });
    $('plProgress').addEventListener('input', () => {
      if (state.castOn) { toast('小爱音箱播放时暂不支持拖动进度'); castPaintProgress(); return; }
      const v = Number($('plProgress').value) / 1000;
      $('plProgress').style.setProperty('--pct', (v * 100).toFixed(1) + '%');
      if (audio.duration > 0) { audio.currentTime = v * audio.duration; updateLyricHighlight(true); }
    });
    $('volume').addEventListener('input', (e) => setVolume(e.target.value));
    $('plMute').addEventListener('click', toggleMute);

    document.addEventListener('keydown', (e) => {
      if ((e.ctrlKey || e.metaKey) && (e.key === 'k' || e.key === 'K')) {
        e.preventDefault();
        $('searchInput').focus();
        $('searchInput').select();
        return;
      }
      if (e.key === 'Escape') {
        if (state.castPopOpen) { closeCastPop(); return; }
        if (state.sheet) { closeSheet(); return; }
        if (state.playerOpen) { closePlayer(); return; }
        if (!$('userMenu').classList.contains('hidden')) { closeUserMenu(); return; }
        return;
      }
      // 全局快捷键：空格 播放/暂停；← / → 快退 / 快进 5 秒（输入框、进度条等聚焦时不抢按键）
      const tgt = e.target || {};
      const tag = (tgt.tagName || '').toUpperCase();
      if (e.ctrlKey || e.metaKey || e.altKey || tgt.isContentEditable || tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return;
      if ((e.key === ' ' || e.code === 'Space') && tag !== 'BUTTON' && tag !== 'A') {
        if (!state.queue.length) return;
        e.preventDefault();
        togglePlay();
        return;
      }
      if (e.key === 'ArrowRight') { e.preventDefault(); seekBy(5); return; }
      if (e.key === 'ArrowLeft') { e.preventDefault(); seekBy(-5); return; }
    });
    window.addEventListener('resize', () => {
      if (!state.playerOpen) return;
      layoutLyrics();
      updateLyricHighlight(true);
    });
    window.addEventListener('pagehide', () => { if (state.queue.length) savePlaybackPos(); });

  }

  function bindAudioEvents() {
    audio.addEventListener('play', () => { if (state.castOn) return; state.playing = true; setPlayIcon(true); syncDiscSpin(); if ('mediaSession' in navigator) { try { navigator.mediaSession.playbackState = 'playing'; } catch (e) { /* ignore */ } } });
    audio.addEventListener('pause', () => { if (state.castOn) return; state.playing = false; setPlayIcon(false); syncDiscSpin(); savePlaybackPos(); if ('mediaSession' in navigator) { try { navigator.mediaSession.playbackState = 'paused'; } catch (e) { /* ignore */ } } });
    audio.addEventListener('ended', () => nextTrack(true));
    audio.addEventListener('error', () => {
      const t = currentTrack();
      if (!t) return;
      if (!state.prefs.autoTranscode) {
        toast('浏览器不支持直接播放这个格式，可在「设置 → 播放」里开启自动转码');
        return;
      }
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
      $('plDur').textContent = fmtTime(audio.duration);
      $('npcDur').textContent = fmtClock(audio.duration);
    });
    audio.addEventListener('timeupdate', () => {
      if (state.castOn) return; // 流转模式下进度由 castPaintProgress 按音箱位置驱动
      $('plCur').textContent = fmtTime(audio.currentTime);
      $('npcCur').textContent = fmtClock(audio.currentTime);
      const ae = document.activeElement;
      if (audio.duration > 0 && ae !== $('plProgress')) setProgress(audio.currentTime / audio.duration);
      if (state.playerOpen) updateLyricHighlight(false);
      // 每 3 秒左右记一次播放进度（切歌 / 退出 / 刷新后可续播）
      if (Math.abs((Number(audio.currentTime) || 0) - (state.lastPosSave || 0)) >= 3) savePlaybackPos();
      if ('mediaSession' in navigator && typeof navigator.mediaSession.setPositionState === 'function' && audio.duration > 0 && isFinite(audio.duration)) {
        const nowMs = Date.now();
        if (!state.lastPosUi || nowMs - state.lastPosUi > 1000) {
          state.lastPosUi = nowMs;
          try { navigator.mediaSession.setPositionState({ duration: audio.duration, playbackRate: audio.playbackRate || 1, position: Math.min(audio.currentTime, audio.duration) }); } catch (e) { /* ignore */ }
        }
      }
    });

    $('scanBtn').addEventListener('click', startScan);
    $('railAlbumsMore').addEventListener('click', () => setView('albums'));

    if ('mediaSession' in navigator) {
      try {
        navigator.mediaSession.setActionHandler('previoustrack', prevTrack);
        navigator.mediaSession.setActionHandler('nexttrack', () => nextTrack(false));
        // play / pause 必须用明确的播放/暂停语义，不能共用切换按钮，否则重复触发会反向切歌态
        navigator.mediaSession.setActionHandler('play', () => { if (state.castOn) castSetPlaying(true); else audio.play().catch(() => {}); });
        navigator.mediaSession.setActionHandler('pause', () => { if (state.castOn) castSetPlaying(false); else audio.pause(); });
        navigator.mediaSession.setActionHandler('seekbackward', () => seekBy(-10));
        navigator.mediaSession.setActionHandler('seekforward', () => seekBy(10));
        navigator.mediaSession.setActionHandler('seekto', (d) => {
          if (state.castOn) return;
          if (d && typeof d.seekTime === 'number' && isFinite(audio.duration)) {
            audio.currentTime = Math.max(0, Math.min(audio.duration, d.seekTime));
            updateLyricHighlight(true);
          }
        });
      } catch (e) { /* ignore */ }
    }
  }

  function bindEvents() {
    bindNavEvents();
    bindRailEvents();
    bindContentEvents();
    bindPlayerEvents();
    bindAudioEvents();
  }

  // ------------------------------------------------------------ 曲库扫描
  async function refreshScanStatus() {
    try {
      const s = await api('/api/v1/library/status');
      updateSyncText(s);
      paintSetScan(s);
      if (s.state === 'scanning') {
        state.scanning = true;
        $('scanBtn').disabled = true;
        $('scanBtn').classList.add('is-spinning');
        // 只保留一条轮询链（设置页与用户菜单可能同时触发刷新，不能叠加多个定时器）
        clearTimeout(state.scanTimer);
        state.scanTimer = setTimeout(() => refreshScanStatus(), 700);
      } else {
        $('scanBtn').disabled = false;
        $('scanBtn').classList.remove('is-spinning');
        if (s.state === 'failed') {
          state.scanning = false;
          toast(s.message || '扫描失败');
        } else if (s.state === 'cancelled') {
          state.scanning = false;
          toast('已取消扫描');
        } else if (state.scanning && s.state === 'done') {
          state.scanning = false;
          toast('扫描完成：新增 ' + s.added + ' 首，缺失 ' + s.missing + ' 首');
          state.viewCache = {};
          await loadFavs();
          await refreshStats();
          await loadRailAlbums();
          if (state.view === 'home') await loadHome();
          else if (state.view === 'albums') await loadAlbums();
          else if (state.view === 'artists') await loadArtists();
          else if (state.view === 'favorites') await loadFavorites();
          else if (state.view === 'history') await loadHistory();
          else if (state.view === 'tracks') await loadTracks(true);
          else if (state.view === 'settings') await loadSettings();
          setTimeout(watchEnrich, 600);
        }
      }
    } catch (e) { /* ignore */ }
  }

  async function startScan() {
    try {
      const d = await api('/api/v1/library/scan', { method: 'POST' });
      state.scanning = true;
      toast(d.started ? '已开始扫描曲库…' : '扫描正在进行中…');
      refreshScanStatus();
    } catch (e) { toast(e.message); }
  }

  async function cancelScan() {
    try {
      const d = await api('/api/v1/library/scan/cancel', { method: 'POST' });
      toast(d.cancelled ? '正在停止扫描…' : '当前没有进行中的扫描');
      refreshScanStatus();
    } catch (e) { toast(e.message); }
  }

  // ------------------------------------------------------------ 设置
  function agoText(epoch) {
    const ago = Math.max(0, Math.floor(Date.now() / 1000 - epoch));
    if (ago < 60) return '刚刚';
    if (ago < 3600) return Math.floor(ago / 60) + ' 分钟前';
    if (ago < 86400) return Math.floor(ago / 3600) + ' 小时前';
    return Math.floor(ago / 86400) + ' 天前';
  }
  function scanStatusText(s) {
    if (!s) return '未知';
    if (s.state === 'scanning') {
      if (s.stage === 'parse') {
        const p = s.processed || 0, t = s.toParse || 0;
        const pct = t ? Math.min(100, Math.round((p / t) * 100)) : 0;
        return '正在解析 ' + fmtNum(p) + ' / ' + fmtNum(t) + '（' + pct + '%）' + (s.current ? ' · ' + s.current : '');
      }
      if (s.stage === 'write') return '正在写入曲库（共 ' + fmtNum(s.totalFound || 0) + ' 首）…';
      return '正在遍历目录，已发现 ' + fmtNum(s.totalFound || 0) + ' 个音频文件' + (s.current ? ' · ' + s.current : '');
    }
    if (s.state === 'failed') return '上次扫描失败：' + (s.message || '未知原因');
    if (s.state === 'cancelled') return '上次扫描已手动停止';
    if (s.finishedAt) return '上次同步 ' + agoText(s.finishedAt) + ' · 发现 ' + fmtNum(s.totalFound || 0) + ' 首，新增 ' + fmtNum(s.added || 0) + '，缺失 ' + fmtNum(s.missing || 0);
    return '还没有扫描过';
  }
  function paintSetScan(s) {
    const busy = !!(s && s.state === 'scanning');
    const el = $('setScanState');
    if (el) el.textContent = scanStatusText(s);
    const scanBtn = $('setScan');
    if (scanBtn) { scanBtn.disabled = busy; scanBtn.hidden = busy; }
    const stopBtn = $('setScanStop');
    if (stopBtn) stopBtn.hidden = !busy;
    const bar = $('setScanBar');
    const fill = $('setScanFill');
    if (bar && fill) {
      bar.hidden = !busy;
      const total = (s && s.toParse) || 0;
      if (busy && s.stage === 'parse' && total > 0) {
        bar.classList.remove('is-indeterminate');
        const ratio = Math.max(0.02, Math.min(1, (s.processed || 0) / total));
        fill.style.transform = 'scaleX(' + ratio.toFixed(3) + ')';
      } else {
        bar.classList.toggle('is-indeterminate', busy);
        fill.style.transform = busy ? '' : 'scaleX(0)';
      }
    }
  }

  // ---- 设置页 · 小爱音箱卡片（小米账号登录 / 图形验证码 / 二次验证 / 设备选择 / 访问地址）
  function castCardHtml(castD) {
    const c = castD || {};
    const logged = !!c.loggedIn;
    const acc = logged
      ? '<div class="set-row"><span class="set-ico" aria-hidden="true">' + ICON('speaker') + '</span>'
        + '<div class="k"><b>小米账号</b><span>' + esc(c.account || '') + ' · 已登录（会话保存在服务端）</span></div>'
        + '<div class="v"><button type="button" class="set-btn is-danger" id="setCastLogout"><span>解除绑定</span></button></div></div>'
      : '<div class="set-row set-row--col"><div class="k"><b>米家扫码登录</b><span>用手机上的米家 App 扫一扫（小米手机也可在「设置 → 小米账号 → 扫一扫」），在手机上点确认后自动登录；不需要把账号密码交给本服务</span></div>'
        + '<div class="cast-qr" id="castQrBox">'
        + '<div class="cast-qr-imgwrap"><img id="castQrImg" class="cast-qr-img" alt="小米账号登录二维码" hidden>'
        + '<div class="cast-qr-mask" id="castQrMask" hidden><span id="castQrMaskText">二维码已过期</span><button type="button" class="set-btn" id="castQrRefresh"><span>刷新二维码</span></button></div></div>'
        + '<div class="cast-qr-side"><div class="cast-qr-status" id="castQrStatus" role="status" aria-live="polite">正在生成二维码…</div>'
        + '<p class="cast-qr-tips" id="castQrTips">正在向小米申请登录二维码…</p>'
        + '<div class="cast-qr-acts"><button type="button" class="set-btn" id="castQrReload"><span>换一张二维码</span></button></div></div></div></div>'
        + '<div class="set-row"><div class="k"><b>账号密码登录</b><span>不方便扫码时可用：账号密码只保存在服务端 data 目录，不会下发给浏览器</span></div>'
        + '<div class="v"><button type="button" class="set-btn" id="castPwToggle" aria-expanded="false" aria-controls="castPwWrap"><span>改用密码登录</span></button></div></div>'
        + '<div class="cast-pw" id="castPwWrap" hidden>'
        + '<div class="cast-form" id="castLoginBox">'
        + '<input id="setCastUser" class="set-input" type="text" placeholder="小米账号（手机号 / 邮箱）" autocomplete="off" spellcheck="false" aria-label="小米账号">'
        + '<input id="setCastPass" class="set-input" type="password" placeholder="密码" autocomplete="off" aria-label="小米账号密码">'
        + '<button type="button" class="set-btn" id="setCastLogin">' + ICON('user') + '<span>登录</span></button></div>'
        + '<div class="cast-form" id="castCaptchaBox" hidden><img id="castCaptchaImg" class="cast-captcha-img" alt="图形验证码"><input id="castCaptchaCode" class="set-input" type="text" placeholder="输入图中字符" autocomplete="off" maxlength="8" aria-label="图形验证码">'
        + '<button type="button" class="set-btn" id="castCaptchaSubmit"><span>提交验证码</span></button><button type="button" class="set-btn" id="castCaptchaRefresh"><span>换一张</span></button></div>'
        + '<div class="cast-verify" id="castVerifyBox" hidden>'
        + '<div class="cast-verify-tip"><b>需要短信 / 邮箱二次验证</b><span>① 点下面按钮在新标签页打开小米验证页面　② 在小米页面点「获取验证码」　③ 把收到的验证码填到下面（不要在小米页面提交）</span></div>'
        + '<div class="cast-form"><a id="castVerifyLink" class="set-btn cast-verify-link" target="_blank" rel="noopener noreferrer" hidden><span>打开小米验证页面 ↗</span></a>'
        + '<input id="castVerifyCode" class="set-input" type="text" placeholder="短信 / 邮箱验证码" autocomplete="off" maxlength="10" aria-label="二次验证码"><button type="button" class="set-btn" id="castVerifySubmit"><span>完成验证</span></button></div></div>'
        + '</div>';
    const devRow = logged
      ? '<div class="set-row"><div class="k"><b>目标音箱</b><span id="setCastDevHint">' + esc(c.deviceName ? ('当前：' + c.deviceName + (c.deviceModel ? '（' + c.deviceModel + '）' : '')) : '从米家账号下的小爱音箱里选一台') + '</span></div>'
        + '<div class="v"><select id="setCastDevice" class="set-input cast-select" aria-label="目标音箱" disabled><option value="">正在读取设备…</option></select></div></div>'
      : '';
    const lk = c.castLock || {};
    const lockRow = lk.busy
      ? '<div class="set-row"><div class="k"><b>' + (lk.mine ? '小爱音箱使用中（你）' : '小爱音箱使用中') + '</b><span>'
        + (lk.mine
          ? '你正在推送到小爱音箱，其他用户的流转按钮已锁定；取消推送或退出登录后自动释放'
          : '「' + esc(lk.name || '其他用户') + '」正在推送到小爱音箱，其他用户的流转按钮已锁定；对方取消推送后自动释放')
        + '</span></div>'
        + (lk.canForce ? '<div class="v"><button type="button" class="set-btn is-danger" id="setCastForceStop"><span>强制结束占用</span></button></div>' : '')
        + '</div>'
      : '';
    return '<section class="set-card" aria-labelledby="setHAi"><div class="set-h"><h2 id="setHAi">小爱音箱</h2><span class="s">把歌曲流转到同一局域网的小爱音箱播放</span></div><div class="set-list">'
      + acc + lockRow + devRow
      + '<div class="set-row set-row--col"><div class="k"><b>音箱访问地址（可选）</b><span>音箱会按这个地址来拉流；留空自动使用当前访问地址（局域网 IP 时即 http://IP:端口），通过域名或反向代理访问时建议填写 NAS 的局域网地址</span></div>'
      + '<div class="cast-form"><input id="setCastBase" class="set-input" type="text" placeholder="' + esc(c.castBase || '自动') + '" value="' + esc(c.castBaseOverride || '') + '" autocomplete="off" spellcheck="false" aria-label="音箱访问地址"><button type="button" class="set-btn" id="setCastBaseSave"><span>保存</span></button></div></div>'
      + '</div></section>';
  }
  function castShowPw(show) {
    const wrap = $('castPwWrap');
    const btn = $('castPwToggle');
    if (wrap) wrap.hidden = !show;
    if (btn) {
      btn.setAttribute('aria-expanded', show ? 'true' : 'false');
      btn.innerHTML = '<span>' + (show ? '收起密码登录' : '改用密码登录') + '</span>';
    }
  }
  async function castLoginFlow(d, afterOk) {
    if (d && d.state === 'ok') {
      toast('已绑定小米账号');
      if (afterOk) await afterOk(); else await loadSettings();
      return;
    }
    const capBox = $('castCaptchaBox');
    const verBox = $('castVerifyBox');
    if (d && d.state === 'captcha') {
      castShowPw(true);
      if (capBox) capBox.hidden = false;
      if (verBox) verBox.hidden = true;
      const img = $('castCaptchaImg');
      if (img && d.image) img.src = 'data:image/png;base64,' + d.image;
      const code = $('castCaptchaCode');
      if (code) { code.value = ''; code.focus(); }
      toast(d.message || '请输入图形验证码');
    } else if (d && d.state === 'verify') {
      castShowPw(true);
      if (verBox) verBox.hidden = false;
      if (capBox) capBox.hidden = true;
      const link = $('castVerifyLink');
      if (link) {
        const vu = d.verifyUrl || '';
        if (/^https?:\/\//i.test(vu)) { link.href = vu; link.hidden = false; }
        else { link.hidden = true; link.removeAttribute('href'); }
      }
      const code = $('castVerifyCode');
      if (code) { code.value = ''; code.focus(); }
      toast(d.message || '请先打开小米验证页面获取验证码');
    }
  }
  function bindCastLoginSettings(on, afterOk) {
    // 登录
    const submitLogin = async () => {
      const u = (($('setCastUser') || {}).value || '').trim();
      const pw = ($('setCastPass') || {}).value || '';
      if (!u || !pw) { toast('请输入小米账号和密码'); return; }
      const btn = $('setCastLogin');
      if (btn) { btn.disabled = true; btn.textContent = '登录中…'; }
      try { await castLoginFlow(await api('/api/v1/cast/account', { method: 'POST', body: { username: u, password: pw } }), afterOk); }
      catch (e) { toast(e.message); }
      const b = $('setCastLogin');
      if (b && b.isConnected) { b.disabled = false; b.innerHTML = ICON('user') + '<span>登录</span>'; }
    };
    on('setCastLogin', 'click', submitLogin);
    on('setCastPass', 'keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); submitLogin(); } });
    on('setCastUser', 'keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); submitLogin(); } });
    // 图形验证码
    const submitCaptcha = async () => {
      const code = (($('castCaptchaCode') || {}).value || '').trim();
      if (!code) { toast('请输入图中的验证码'); return; }
      try { await castLoginFlow(await api('/api/v1/cast/captcha', { method: 'POST', body: { code } }), afterOk); }
      catch (e) { toast(e.message); }
    };
    on('castCaptchaSubmit', 'click', submitCaptcha);
    on('castCaptchaCode', 'keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); submitCaptcha(); } });
    on('castCaptchaRefresh', 'click', async () => {
      try {
        const d = await api('/api/v1/cast/captcha/refresh', { method: 'POST' });
        const img = $('castCaptchaImg');
        if (img && d && d.image) img.src = 'data:image/png;base64,' + d.image;
        const inp = $('castCaptchaCode');
        if (inp) { inp.value = ''; inp.focus(); }
      } catch (e) { toast(e.message); }
    });
    // 二次验证
    const submitVerify = async () => {
      const code = (($('castVerifyCode') || {}).value || '').trim();
      if (!code) { toast('请输入短信/邮箱验证码'); return; }
      try { await castLoginFlow(await api('/api/v1/cast/verify', { method: 'POST', body: { code } }), afterOk); }
      catch (e) { toast(e.message); }
    };
    on('castVerifySubmit', 'click', submitVerify);
    on('castVerifyCode', 'keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); submitVerify(); } });
  }

  function initCastQrSettings(on, afterOk) {
    // ---- 米家扫码登录（默认方式；密码表单收在「改用密码登录」里）----
    castShowPw(false);
    const qr = { gen: 0, id: '', timer: null, tick: null, expiresAt: 0, fails: 0 };
    const qrAlive = (gen) => gen === qr.gen && !!($('castQrImg') && $('castQrImg').isConnected);
    const qrStop = () => { qr.gen++; clearTimeout(qr.timer); clearInterval(qr.tick); qr.timer = null; qr.tick = null; };
    const qrStatus = (text, cls) => { const el = $('castQrStatus'); if (el) { el.textContent = text; el.className = 'cast-qr-status' + (cls ? ' ' + cls : ''); } };
    const qrMask = (show, text) => { const m = $('castQrMask'); if (m) m.hidden = !show; const t = $('castQrMaskText'); if (t && text) t.textContent = text; };
    const qrCountdown = () => {
      const left = Math.max(0, Math.round((qr.expiresAt - Date.now()) / 1000));
      if (!left) { qrStop(); qrMask(true, '二维码已过期'); qrStatus('二维码已过期，请点「刷新二维码」', 'is-err'); return; }
      qrStatus('等待扫码… 二维码 ' + Math.floor(left / 60) + ':' + String(left % 60).padStart(2, '0') + ' 后过期');
    };
    const qrPollLoop = async (gen) => {
      if (!qrAlive(gen)) return;
      try {
        const r = await api('/api/v1/cast/qr/poll', { method: 'POST' });
        if (!qrAlive(gen)) return;
        if (r && r.state === 'ok') {
          qrStop();
          qrMask(true, '登录成功');
          toast('已通过米家扫码登录小米账号');
          if (afterOk) await afterOk(); else await loadSettings();
          return;
        }
        if (r && r.state === 'expired') {
          qrStop();
          qrMask(true, '二维码已过期');
          qrStatus(r.message || '二维码已过期，请刷新', 'is-err');
          return;
        }
        qr.fails = 0;
        qr.timer = setTimeout(() => qrPollLoop(gen), 350);
      } catch (e) {
        if (!qrAlive(gen)) return;
        qr.fails++;
        if (qr.fails >= 3) { qrStop(); qrMask(true, '状态查询失败'); qrStatus('查询扫码状态失败：' + e.message + '，请点「刷新二维码」重试', 'is-err'); return; }
        qr.timer = setTimeout(() => qrPollLoop(gen), 1500);
      }
    };
    const qrPaint = (d) => {
      qrStop();
      const gen = qr.gen;
      qr.id = d.id || '';
      qr.expiresAt = Number(d.expiresAt) || (Date.now() + 120000);
      qr.fails = 0;
      const img = $('castQrImg');
      if (img && d.image) { img.src = 'data:image/png;base64,' + d.image; img.hidden = false; }
      qrMask(false);
      const tips = $('castQrTips');
      if (tips) tips.textContent = d.tips || '请用米家 App 扫一扫，并在手机上点确认';
      qrCountdown();
      qr.tick = setInterval(() => { if (!qrAlive(gen)) { clearInterval(qr.tick); return; } qrCountdown(); }, 1000);
      qr.timer = setTimeout(() => qrPollLoop(gen), 600);
    };
    const qrFail = (msg) => { qrStop(); qrMask(true, '生成失败'); qrStatus(msg || '生成二维码失败', 'is-err'); };
    const qrStart = async () => {
      qrStop();
      qrMask(false, '正在生成…');
      qrStatus('正在生成二维码…');
      const img = $('castQrImg');
      if (img) { img.hidden = true; img.removeAttribute('src'); }
      const tips = $('castQrTips');
      if (tips) tips.textContent = '正在向小米申请登录二维码…';
      try {
        const d = await api('/api/v1/cast/qr', { method: 'POST' });
        if (!($('castQrBox') && $('castQrBox').isConnected)) return;
        if (d && d.image) qrPaint(d); else qrFail('小米没有返回二维码图片');
      } catch (e) {
        if ($('castQrBox') && $('castQrBox').isConnected) qrFail(e.message);
      }
    };
    const qrResume = async () => {
      try {
        const d = await api('/api/v1/cast/qr');
        if (!($('castQrBox') && $('castQrBox').isConnected)) return;
        if (d && d.state === 'qr' && d.image && Number(d.expiresAt) - Date.now() > 5000) qrPaint(d);
        else qrStart();
      } catch (e) {
        if ($('castQrBox') && $('castQrBox').isConnected) qrStart();
      }
    };
    on('castQrRefresh', 'click', qrStart);
    on('castQrReload', 'click', qrStart);
    if ($('castQrBox')) qrResume();
    on('castPwToggle', 'click', () => { const w = $('castPwWrap'); castShowPw(w ? w.hidden : true); });
  }

  /** 拉取米家账号下的小爱音箱列表并填充 #setCastDevice（设置页与首次引导共用）；onDevicePicked 在选择成功后回调 */
  function initCastDeviceList(c, onDevicePicked) {
    const sel = $('setCastDevice');
    if (!sel || !c.loggedIn) return;
    api('/api/v1/cast/devices').then((d) => {
      const s2 = $('setCastDevice');
      if (!s2 || !s2.isConnected) return;
      const list = (d && d.devices) || [];
      if (!list.length) {
        s2.innerHTML = '<option value="">没有找到小爱音箱</option>';
        const hint = $('setCastDevHint');
        if (hint) hint.textContent = '米家账号下没有找到小爱音箱';
        return;
      }
      s2.innerHTML = list.map((dv) => '<option value="' + esc(dv.deviceId) + '">' + esc(dv.name)
        + (dv.hardware ? '（' + esc(dv.hardware) + '）' : '')
        + (dv.presence && dv.presence !== 'online' ? ' · 离线' : '') + '</option>').join('');
      if (c.deviceId && list.some((dv) => dv.deviceId === c.deviceId)) s2.value = c.deviceId;
      s2.disabled = false;
      const hint = $('setCastDevHint');
      if (hint) hint.textContent = '从米家账号下的小爱音箱里选一台（' + list.length + ' 台）';
      s2.addEventListener('change', async () => {
        const v = s2.value;
        if (!v) return;
        s2.disabled = true;
        try {
          const r = await api('/api/v1/cast/device', { method: 'POST', body: { deviceId: v } });
          toast('已选择音箱：' + r.device.name);
          if (state.cast) { state.cast.deviceId = r.device.deviceId; state.cast.deviceName = r.device.name; state.cast.deviceModel = r.device.hardware; }
          if (hint) hint.textContent = '当前：' + r.device.name + (r.device.hardware ? '（' + r.device.hardware + '）' : '');
          if (onDevicePicked) onDevicePicked(r.device);
        } catch (e) { toast(e.message); }
        s2.disabled = false;
      });
    }).catch((e) => {
      const s2 = $('setCastDevice');
      if (s2 && s2.isConnected) { s2.innerHTML = '<option value="">读取设备失败</option>'; }
      const hint = $('setCastDevHint');
      if (hint) hint.textContent = '读取设备失败：' + e.message + '（重新打开设置页可重试）';
    });
  }

  function initCastDeviceSettings(c, on) {
    // 强制结束别人的推送占用（管理员）
    on('setCastForceStop', 'click', async () => {
      const lk = (state.cast && state.cast.castLock) || {};
      const who = lk.name || '其他用户';
      const ok = await qnDialog({
        eyebrow: '小爱音箱 · 占用管理',
        icon: 'speaker',
        tone: 'warn',
        title: '强制结束「' + who + '」的推送？',
        lead: '结束占用后，小爱音箱会停止播放，「' + who + '」的设备会切回本机续播。',
        confirmText: '强制结束',
      });
      if (!ok) return;
      const btn = $('setCastForceStop');
      if (btn) btn.disabled = true;
      try {
        await api('/api/v1/cast/stop', { method: 'POST' });
        toast('已结束「' + who + '」的小爱推送占用');
        await loadSettings();
      } catch (e) {
        toast('强制结束失败：' + e.message);
        if (btn && btn.isConnected) btn.disabled = false;
      }
    });
    // 解除绑定
    on('setCastLogout', 'click', async () => {
      const ok = await qnDialog({
        eyebrow: '小爱音箱',
        icon: 'speaker',
        title: '解除小米账号绑定？',
        lead: '服务端保存的小米登录凭据、会话与音箱选择会被清除，之后需要重新扫码登录才能继续流转。',
        confirmText: '解除绑定',
      });
      if (!ok) return;
      try {
        await api('/api/v1/cast/account', { method: 'DELETE' });
        toast('已解除小米账号绑定');
        await loadSettings();
      } catch (e) { toast(e.message); }
    });
    initCastDeviceList(c);
    // 音箱访问地址
    on('setCastBaseSave', 'click', async () => {
      const inp = $('setCastBase');
      const v = ((inp && inp.value) || '').trim();
      try {
        const d = await api('/api/v1/cast/config', { method: 'POST', body: { castBase: v } });
        toast(v ? '已保存音箱访问地址' : '已恢复自动获取访问地址');
        if (state.cast) { state.cast.castBaseOverride = d.castBaseOverride; state.cast.castBase = d.castBase; }
        if (inp) { inp.value = d.castBaseOverride || ''; inp.placeholder = d.castBase || '自动'; }
      } catch (e) { toast(e.message); }
    });
  }

  function initCastSettings(castD) {
    const c = castD || {};
    const on = (id, ev, fn) => { const el = $(id); if (el) el.addEventListener(ev, fn); };
    bindCastLoginSettings(on);
    initCastQrSettings(on);
    initCastDeviceSettings(c, on);
  }

  async function loadSettings() {
    document.title = '设置 - 青柠音乐';
    const seq = state.navSeq;
    $('content').innerHTML = '<p class="loading" role="status">正在读取设置…</p>';
    try {
      // 非管理员：设置页只保留「自己的账号」与「关于」，其余管理项不请求也不渲染
      const wantAdminData = !!(state.user && state.user.isAdmin);
      const [health, me, stats, st, dirsD, en, usersD, castD, tlsD, netD, dlD] = await Promise.all([
        api('/api/v1/health').catch(() => null),
        api('/api/v1/me').catch(() => null),
        wantAdminData ? api('/api/v1/library/stats').catch(() => state.stats) : Promise.resolve(null),
        wantAdminData ? api('/api/v1/library/status').catch(() => null) : Promise.resolve(null),
        wantAdminData ? api('/api/v1/library/dirs').catch(() => null) : Promise.resolve(null),
        wantAdminData ? api('/api/v1/library/enrich/status').catch(() => null) : Promise.resolve(null),
        wantAdminData ? api('/api/v1/users').catch(() => null) : Promise.resolve(null),
        wantAdminData ? api('/api/v1/cast/status').catch(() => null) : Promise.resolve(null),
        wantAdminData ? api('/api/v1/tls/status').catch(() => null) : Promise.resolve(null),
        wantAdminData ? api('/api/v1/network/settings').catch(() => null) : Promise.resolve(null),
        api('/api/v1/client/downloads').catch(() => null), // 客户端下载（公开接口，非管理员也可见）
      ]);
      if (seq !== state.navSeq) return;
      state.health = health;
      if (me && me.user) { state.user = me.user; applyUserChip(); }
      if (me && me.user && !!me.user.isAdmin !== wantAdminData) return loadSettings();
      renderSettings(health, me, stats, st, dirsD, en, usersD, castD, tlsD, netD, dlD);
      if (en && en.state === 'running') watchEnrich();
    } catch (e) {
      if (seq !== state.navSeq) return;
      $('content').innerHTML = '<section class="view">' + emptyHtml('note', '设置读取失败', e.message) + '</section>';
    }
  }

  // ------------------------------------------------------------ HTTPS（证书上传启用；同端口 http/https 自动识别）
  // ------------------------------------------------------------ 外网访问（默认关闭；开启后监听所有接口，含公网 IPv6）
  function externalAccessCardHtml(net) {
    const on = !!(net && net.externalAccess);
    const desc = on
      ? '已开启：监听所有网络接口（含公网 IPv6 / IPv4）。设备具备公网 IPv6 或路由器做了端口映射时，互联网上的任何人都能访问本服务的登录页与接口'
      : '已关闭：只监听本机（127.0.0.1）与局域网私有地址，不监听公网地址；公网 IPv6 / IPv4 无法连接';
    return '<section class="set-card" aria-labelledby="setHExt"><div class="set-h"><h2 id="setHExt">外网访问</h2><span class="s">默认关闭，只允许局域网访问</span></div><div class="set-list">'
      + '<div class="set-row"><div class="k"><b>允许外网访问</b><span id="setExtDesc">' + desc + '</span></div>'
      + '<div class="v"><button type="button" class="sw" id="setExternal" role="switch" aria-checked="' + on + '" aria-label="外网访问"></button></div></div>'
      + '<div class="set-row set-row--col"><div class="k"><span>风险提示：开启后本服务会监听所有网络接口（含公网 IPv6 / IPv4）。若设备具备公网 IPv6 且网络放行，或路由器做了端口映射，互联网上的任何人都能访问本服务的登录页与接口。服务自带账号登录鉴权与权限分级（管理员 / 普通用户），曲库与媒体接口均需登录，但公网暴露仍会增加被扫描与尝试登录的风险：请使用强密码，按需开启，不用时及时关闭。</span></div></div>'
      + '</div></section>';
  }

  function initExternalAccessSettings() {
    const btn = $('setExternal');
    if (!btn) return;
    btn.addEventListener('click', async () => {
      const cur = btn.getAttribute('aria-checked') === 'true';
      const next = !cur;
      if (next) {
        const ok = await qnDialog({
          eyebrow: '安全确认',
          icon: 'warn',
          tone: 'warn',
          title: '开启外网访问？',
          lead: '开启后本服务将监听所有网络接口（含公网 IPv6 / IPv4）；当前通过局域网访问不受影响。',
          html:
            '<div class="dlg-sec is-warn">'
            + '<h3 class="dlg-sec__h">' + ICON('warn') + '公网暴露风险</h3>'
            + '<ul class="dlg-list">'
            + '<li>设备具备<b>公网 IPv6</b> 且防火墙 / 路由器放行时，互联网上的任何人都能访问本服务的登录页与接口。</li>'
            + '<li>路由器设置了端口映射时，公网 IPv4 同样可以直接访问本服务。</li>'
            + '<li>暴露在公网后，服务可能被自动化扫描、尝试登录。</li>'
            + '</ul></div>'
            + '<div class="dlg-sec is-safe">'
            + '<h3 class="dlg-sec__h">' + ICON('shield') + '访问控制措施</h3>'
            + '<ul class="dlg-list">'
            + '<li>除登录与探针外，曲库、媒体流、封面、歌词与管理接口<b>均需登录</b>后凭令牌访问。</li>'
            + '<li>权限分级：管理员 / 普通用户，管理功能仅管理员可用；登录失败限流、会话有效期管理。</li>'
            + '<li>随时可在本页关闭外网访问，关闭后立即只监听本机与局域网。</li>'
            + '</ul></div>'
            + '<p class="dlg-footnote">请使用强密码，并在不需要外网访问时及时关闭。</p>',
          confirmText: '确认开启',
        });
        if (!ok) return;
      } else {
        const ok = await qnDialog({
          eyebrow: '安全确认',
          icon: 'shield',
          title: '关闭外网访问？',
          lead: '关闭后将只监听本机与局域网地址，公网（含公网 IPv6 / IPv4）将无法访问本服务；当前通过外网连接的页面会断开，局域网访问不受影响。',
          confirmText: '确认关闭',
          focus: 'confirm',
        });
        if (!ok) return;
      }
      btn.disabled = true;
      try {
        const d = await api('/api/v1/network/settings', { method: 'PUT', body: { externalAccess: next } });
        const on = !!(d && d.externalAccess);
        btn.setAttribute('aria-checked', String(on));
        const desc = $('setExtDesc');
        if (desc) desc.textContent = on
          ? '已开启：监听所有网络接口（含公网 IPv6 / IPv4）。设备具备公网 IPv6 或路由器做了端口映射时，互联网上的任何人都能访问本服务的登录页与接口'
          : '已关闭：只监听本机（127.0.0.1）与局域网私有地址，不监听公网地址；公网 IPv6 / IPv4 无法连接';
        toast(on ? '已开启外网访问（监听所有接口，含公网 IPv6 / IPv4）' : '已关闭外网访问（仅监听本机与局域网地址）');
      } catch (e) {
        toast('切换外网访问失败：' + e.message);
      } finally {
        btn.disabled = false;
      }
    });
  }

  function tlsCardHtml(tls) {
    const on = !!(tls && tls.enabled);
    return '<section class="set-card" aria-labelledby="setHTls"><div class="set-h"><h2 id="setHTls">HTTPS 访问</h2><span class="s">与 HTTP 共用 58300 端口，上传证书后立即生效、无需重启</span></div><div class="set-list">'
      + '<div class="set-row"><div class="k"><b>HTTPS 状态</b><span>' + (on
        ? '已启用：可用 https://<你的域名>:58300/ 访问；原来的 http 地址仍然可用'
        : '未启用：上传证书后可用 https://<你的域名>:58300/ 访问；原来的 http 地址仍然可用')
      + '</span></div><div class="v"><span class="set-tag">' + (on ? '已启用' : '未启用') + '</span></div></div>'
      + '<div class="set-row set-row--col"><div class="k"><b>证书与私钥（PEM）</b><span>分别选择证书文件（fullchain / 证书链 .pem 或 .crt，带上中间证书更好）与私钥文件（.key）；可从证书服务商、Let\'s Encrypt 或飞牛「证书管理」里下载 Nginx 版 PEM</span></div>'
      + '<div class="cast-form" id="tlsForm">'
      + '<input type="file" id="tlsCertFile" accept=".pem,.crt,.cer,.txt" aria-label="证书文件">'
      + '<input type="file" id="tlsKeyFile" accept=".key,.pem,.txt" aria-label="私钥文件">'
      + '<button type="button" class="set-btn" id="tlsSave"><span>保存并启用 HTTPS</span></button>'
      + (on ? '<button type="button" class="set-btn is-danger" id="tlsRemove"><span>关闭 HTTPS</span></button>' : '')
      + '</div></div>'
      + '</div></section>';
  }
  function initTlsSettings() {
    const save = $('tlsSave');
    if (!save) return;
    const readText = (file) => new Promise((resolve, reject) => {
      const fr = new FileReader();
      fr.onload = () => resolve(String(fr.result || ''));
      fr.onerror = () => reject(new Error('读取文件失败：' + file.name));
      fr.readAsText(file);
    });
    save.addEventListener('click', async () => {
      const cf = $('tlsCertFile');
      const kf = $('tlsKeyFile');
      const certF = cf && cf.files && cf.files[0];
      const keyF = kf && kf.files && kf.files[0];
      if (!certF || !keyF) { toast('请选择证书文件和私钥文件'); return; }
      save.disabled = true;
      try {
        const [cert, key] = await Promise.all([readText(certF), readText(keyF)]);
        await api('/api/v1/tls', { method: 'PUT', body: { cert, key } });
        toast('HTTPS 已启用：现在可以用 https:// 访问');
        await loadSettings();
      } catch (e) {
        toast('启用 HTTPS 失败：' + e.message);
        if (save.isConnected) save.disabled = false;
      }
    });
    const rm = $('tlsRemove');
    if (rm) rm.addEventListener('click', async () => {
      const ok = await qnDialog({
        eyebrow: 'HTTPS 访问',
        icon: 'warn',
        tone: 'warn',
        title: '关闭 HTTPS？',
        lead: '服务器上保存的证书与私钥会被删除，之后只能通过 http:// 访问，已有的 https:// 地址将无法打开。',
        confirmText: '关闭 HTTPS',
      });
      if (!ok) return;
      rm.disabled = true;
      try {
        await api('/api/v1/tls', { method: 'DELETE' });
        toast('已关闭 HTTPS（仅提供 http）');
        await loadSettings();
      } catch (e) {
        toast('关闭 HTTPS 失败：' + e.message);
        if (rm.isConnected) rm.disabled = false;
      }
    });
  }

  function settingsDirHtml(dirList) {
    return dirList.length
      ? dirList.map((d) => '<div class="set-dir"><svg class="icon" aria-hidden="true"><use href="#i-inbox"/></svg>'
        + '<span class="set-dir-p">' + esc(d.path) + '</span>'
        + (d.exists === false ? '<span class="set-tag">目录不存在</span>' : '')
        + '<button type="button" class="set-dir-x" data-dir-remove="' + esc(d.path) + '" aria-label="把 ' + esc(d.path) + ' 移出曲库" title="移出曲库"><svg class="icon" aria-hidden="true"><use href="#i-close"/></svg></button></div>').join('')
      : '<div class="set-empty">还没有音乐目录。在下面添加一个文件夹；飞牛版也可以在应用中心「青柠音乐 → 应用设置 → 可访问文件」里授权。</div>';
  }

  function settingsTilesHtml(sts) {
    const tiles = [
      ['曲目', fmtNum(sts.tracks || 0) + ' 首'],
      ['专辑', fmtNum(sts.albums || 0) + ' 张'],
      ['艺术家', fmtNum(sts.artists || 0) + ' 位'],
      ['总时长', sts.durationMs ? fmtLong(sts.durationMs) : '—'],
      ['占用', fmtSize(sts.sizeBytes || 0)],
    ].map(([k, v]) => '<div class="set-stat"><b>' + esc(v) + '</b><span>' + esc(k) + '</span></div>').join('');
    return tiles;
  }

  function settingsAdminAccountsHtml(user, usersD, isAdmin) {
    // 账号管理：只有管理员才渲染（服务端同样只允许管理员调用 /api/v1/users 相关接口）
    let adminHtml = '';
    if (isAdmin) {
      // 权限层级：最高权限管理员（最初创建的账号）> 后设置的管理员 > 普通用户
      // - 最高权限管理员不能被任何人更改/删除/注销，也不能被降级
      // - 后设置的管理员只能由最高权限管理员调整角色、重置密码、删除；他们自己只能管理普通用户和新增普通账号
      const ownerViewer = !!user.isOwner;
      const users = (usersD && usersD.users) || [];
      const rows = users.map((u) => {
        const self = u.id === user.id;
        const dn = userDisplayName(u);
        const roleTxt = u.isOwner ? '最高权限管理员' : (u.isAdmin ? '管理员' : '普通用户');
        const roleCls = u.isOwner ? ' is-owner' : (u.isAdmin ? '' : ' is-user');
        const canManage = !self && !u.isOwner && (ownerViewer || !u.isAdmin);
        const ops = canManage
          ? '<div class="acct-ops">'
            + (ownerViewer ? '<button type="button" class="set-btn" data-user-role="' + esc(u.id) + '" data-to-admin="' + (u.isAdmin ? '0' : '1') + '"><span>' + (u.isAdmin ? '取消管理员' : '设为管理员') + '</span></button>' : '')
            + '<button type="button" class="set-btn" data-user-pw="' + esc(u.id) + '" data-username="' + esc(u.username) + '"><span>重置密码</span></button>'
            + '<button type="button" class="set-btn is-danger" data-user-del="' + esc(u.id) + '" data-username="' + esc(u.username) + '"><span>删除</span></button>'
            + '</div>'
          : '';
        const castCtl = canManage
          ? '<div class="acct-cast" title="允许该账号把歌曲流转到小爱音箱；关闭后无法推送或控制，正在流转的会立即停止">'
            + '<span>流转到小爱</span>'
            + '<button type="button" class="sw" role="switch" aria-checked="' + (u.castEnabled ? 'true' : 'false') + '" aria-label="允许「' + esc(dn) + '」流转到小爱音箱" data-user-cast="' + esc(u.id) + '" data-username="' + esc(u.username) + '"></button></div>'
          : '';
        return '<div class="acct-item" data-user-row="' + esc(u.id) + '" data-owner="' + (u.isOwner ? '1' : '0') + '" data-admin="' + (u.isAdmin ? '1' : '0') + '">'
          + avatarHtml(u, 'acct-av')
          + '<div class="acct-main"><b>' + esc(dn) + (self ? '（我）' : '') + '</b><span>@' + esc(u.username) + ' · 收藏 ' + fmtNum(u.favoriteCount || 0) + ' 首 · 播放 ' + fmtNum(u.playCount || 0) + ' 次'
          + (u.lastSeenAt ? ' · 最近活跃 ' + esc(agoText(u.lastSeenAt)) : ' · 还没登录过') + '</span></div>'
          + '<span class="acct-role' + roleCls + '">' + roleTxt + '</span>'
          + castCtl
          + ops
          + '</div>';
      }).join('');
      const hint = ownerViewer
        ? '曲库对所有账号共享；收藏、播放记录和首页「为你推荐」按账号分别保存。最高权限管理员不可被更改或注销；后设置的管理员只能由你来调整角色、重置密码或删除。流转到小爱音箱默认允许，可按账号单独关闭（关闭时该账号正在进行的流转会立即停止）'
        : '曲库对所有账号共享；收藏、播放记录和首页「为你推荐」按账号分别保存。最高权限管理员与其他管理员账号你不能更改或删除，只能管理普通用户和新增普通账号。流转到小爱音箱默认允许，可按账号单独关闭（关闭时该账号正在进行的流转会立即停止）';
      adminHtml = '<div class="set-row set-row--col"><div class="k"><b>账号管理</b><span>' + hint + '</span></div>'
        + '<div class="acct-list" id="acctList">' + (rows || '<div class="set-empty">还没有账号</div>') + '</div>'
        + '<div class="acct-add"><div class="acct-add-row">'
        + '<input id="newUserName" class="set-input" type="text" maxlength="24" placeholder="用户名（登录用，2–24 位）" autocomplete="off" spellcheck="false" aria-label="新账号用户名">'
        + '<input id="newDisplayName" class="set-input" type="text" maxlength="24" placeholder="昵称（可选）" autocomplete="off" aria-label="新账号昵称">'
        + '<input id="newUserPass" class="set-input" type="password" maxlength="64" placeholder="初始密码（至少 6 位）" autocomplete="new-password" aria-label="新账号初始密码">'
        + '</div><div class="acct-add-row">'
        + (ownerViewer ? '<label class="acct-check"><input type="checkbox" id="newUserAdmin"><span>设为管理员</span></label>' : '')
        + '<button type="button" class="set-btn" id="newUserAdd"><svg class="icon" aria-hidden="true"><use href="#i-user"/></svg><span>新增账号</span></button></div></div></div>';
    }

    return adminHtml;
  }

  function settingsAdminCardsHtml(isAdmin, p, dirList, sts, st, en, castD, tlsD, netD) {
    const dirHtml = settingsDirHtml(dirList);
    const tiles = settingsTilesHtml(sts);
    const segs = BITRATES.map((b) => '<button type="button" class="seg-b" data-bitrate="' + b + '" aria-pressed="' + (p.bitrate === b) + '">' + b + '</button>').join('');
    // 非管理员：设置页只有「账号」与「关于」两张卡片；播放偏好、曲库、歌词封面补全、小爱音箱属于管理员设置
    let adminCards = '';
    if (isAdmin) {
      adminCards = ''
      + '<section class="set-card" aria-labelledby="setHPlay"><div class="set-h"><h2 id="setHPlay">播放</h2><span class="s">保存在这台设备的浏览器里</span></div><div class="set-list">'
      + '<div class="set-row"><div class="k"><b>音量</b><span>与右栏、播放页的音量滑杆同步</span></div>'
      + '<div class="v set-vol"><input id="setVol" class="fader fader--vol" type="range" min="0" max="100" step="1" aria-label="音量"><span class="num set-vol-v" id="setVolVal">' + p.volume + '</span></div></div>'
      + '<div class="set-row"><div class="k"><b>自动转码回退</b><span>浏览器无法直接播放 ALAC、APE 等格式时，自动切到服务端 MP3 转码</span></div>'
      + '<div class="v"><button type="button" class="sw" id="setAutoTranscode" role="switch" aria-checked="' + p.autoTranscode + '" aria-label="自动转码回退"></button></div></div>'
      + '<div class="set-row"><div class="k"><b>转码码率</b><span>自动转码时使用的 MP3 码率（kbps）</span></div>'
      + '<div class="v"><div class="seg" role="group" aria-label="转码码率">' + segs + '</div></div></div>'
      + '</div></section>'

      + '<section class="set-card" aria-labelledby="setHLib"><div class="set-h"><h2 id="setHLib">曲库</h2><span class="s">只读扫描，不会改动或删除原文件</span></div><div class="set-list">'
      + '<div class="set-row set-row--col"><div class="k"><b>音乐目录</b><span>只读扫描，不会改动原文件；添加或移除后立即自动重新扫描，无需重启。只能添加服务器允许的音乐目录（飞牛应用需先在应用中心「青柠音乐 → 应用设置 → 可访问文件」授权该文件夹）</span></div>'
      + '<div class="set-dirs" id="setDirs">' + dirHtml + '</div>'
      + '<div class="set-dir-add"><input id="setDirInput" class="set-input" type="text" placeholder="例如 /vol1/1000/音乐" autocomplete="off" spellcheck="false" aria-label="要添加的文件夹路径">'
      + '<button type="button" class="set-btn" id="setDirAdd"><svg class="icon" aria-hidden="true"><use href="#i-inbox"/></svg><span>添加文件夹</span></button></div>'
      + '</div>'
      + '<div class="set-row set-row--col"><div class="k"><b>曲库统计</b><span>当前已收录的内容</span></div><div class="set-stats">' + tiles + '</div></div>'
      + '<div class="set-row"><div class="k k--grow"><b>同步状态</b><span id="setScanState">' + esc(scanStatusText(st)) + '</span><div class="scan-bar" id="setScanBar" hidden><i id="setScanFill"></i></div></div>'
      + '<div class="v"><button type="button" class="set-btn" id="setScanStop" hidden><span>停止扫描</span></button>'
      + '<button type="button" class="set-btn" id="setScan"><svg class="icon" aria-hidden="true"><use href="#i-scan"/></svg><span id="setScanLabel">扫描曲库</span></button></div></div>'
      + '</div></section>'

      + '<section class="set-card" aria-labelledby="setHMeta"><div class="set-h"><h2 id="setHMeta">歌词、封面与头像</h2></div><div class="set-list">'
      + '<div class="set-row"><div class="k"><b>自动获取</b><span>扫描完成后自动补齐缺失的歌词（LRC）、专辑封面与艺术家头像，播放时也会按需补全；只写入曲库数据，不改动原文件</span></div>'
      + '<div class="v"><button type="button" class="sw" id="setOnlineMeta" role="switch" aria-checked="' + ((!en || en.enabled !== false) ? 'true' : 'false') + '" aria-label="自动获取歌词与封面"></button></div></div>'
      + '<div class="set-row"><div class="k k--grow"><b>补全状态</b><span id="setEnrichState">' + esc(enrichStatusText(en)) + '</span><div class="scan-bar" id="setEnrichBar" hidden><i id="setEnrichFill"></i></div></div>'
      + '<div class="v"><button type="button" class="set-btn" id="setEnrichStop" hidden><span>停止补全</span></button>'
      + '<button type="button" class="set-btn" id="setEnrichRun"><svg class="icon" aria-hidden="true"><use href="#i-note"/></svg><span>立即补全</span></button></div></div>'
      + '</div></section>'

      + castCardHtml(castD)
      + tlsCardHtml(tlsD)
      + externalAccessCardHtml(netD);
    }

    return adminCards;
  }

  function bindSettingsEvents(castD) {
    // 音乐目录：添加 / 移除（服务端立即生效并自动重扫，无需重启）
    const dirInput = $('setDirInput');
    const dirAdd = $('setDirAdd');
    const submitDir = async () => {
      const path = ((dirInput && dirInput.value) || '').trim();
      if (!path) { toast('请输入要添加的文件夹路径'); if (dirInput) dirInput.focus(); return; }
      if (dirAdd) dirAdd.disabled = true;
      try {
        await api('/api/v1/library/dirs', { method: 'POST', body: { path } });
        toast('已添加文件夹，正在扫描曲库…');
        await loadSettings();
        refreshScanStatus();
      } catch (e) {
        toast(e.message);
        if (dirAdd) dirAdd.disabled = false;
      }
    };
    if (dirAdd) dirAdd.addEventListener('click', submitDir);
    if (dirInput) dirInput.addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); submitDir(); } });
    const dirsBox = $('setDirs');
    if (dirsBox) dirsBox.addEventListener('click', async (e) => {
      const b = e.target.closest('[data-dir-remove]');
      if (!b) return;
      b.disabled = true;
      try {
        await api('/api/v1/library/dirs/remove', { method: 'POST', body: { path: b.dataset.dirRemove } });
        toast('已移出音乐目录');
        await loadSettings();
        refreshScanStatus();
      } catch (err) {
        toast(err.message);
        b.disabled = false;
      }
    });

    const sv = $('setVol');
    if (sv) sv.addEventListener('input', (e) => setVolume(e.target.value));
    const sw = $('setAutoTranscode');
    if (sw) sw.addEventListener('click', () => {
      state.prefs.autoTranscode = !state.prefs.autoTranscode;
      sw.setAttribute('aria-checked', String(state.prefs.autoTranscode));
      savePrefs();
      toast(state.prefs.autoTranscode ? '已开启自动转码回退' : '已关闭自动转码回退');
    });
    $('content').querySelectorAll('.seg-b[data-bitrate]').forEach((b) => b.addEventListener('click', () => {
      state.prefs.bitrate = Number(b.dataset.bitrate);
      savePrefs();
      $('content').querySelectorAll('.seg-b[data-bitrate]').forEach((x) => x.setAttribute('aria-pressed', String(x === b)));
      toast('转码码率：' + state.prefs.bitrate + ' kbps');
    }));
    // 个人资料：昵称
    const nickInput = $('setNickname');
    const nickBtn = $('setNickSave');
    const saveNick = async () => {
      const displayName = ((nickInput && nickInput.value) || '').trim();
      if (nickBtn) nickBtn.disabled = true;
      try {
        const d = await api('/api/v1/me/profile', { method: 'POST', body: { displayName } });
        state.user = d.user;
        applyUserChip();
        toast('昵称已保存');
        await loadSettings();
      } catch (e) { toast(e.message); if (nickBtn) nickBtn.disabled = false; }
    };
    if (nickBtn) nickBtn.addEventListener('click', saveNick);
    if (nickInput) nickInput.addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); saveNick(); } });
    // 个人资料：头像（本地裁成 160×160 再上传，服务端存成压缩后的 data URL）
    const avPick = $('setAvatarPick');
    const avFile = $('setAvatarFile');
    if (avPick && avFile) avPick.addEventListener('click', () => avFile.click());
    if (avFile) avFile.addEventListener('change', async () => {
      const f = avFile.files && avFile.files[0];
      if (!f) return;
      if (!/^image\//.test(f.type || '')) { toast('请选择图片文件（PNG / JPEG / WebP）'); avFile.value = ''; return; }
      if (f.size > 8 * 1024 * 1024) { toast('图片太大，请选择 8MB 以内的图片'); avFile.value = ''; return; }
      try {
        const dataUrl = await resizeAvatar(f, 160);
        const d = await api('/api/v1/me/profile', { method: 'POST', body: { avatar: dataUrl } });
        state.user = d.user;
        applyUserChip();
        toast('头像已更新');
        await loadSettings();
      } catch (e) { toast(e.message || '头像处理失败'); }
      avFile.value = '';
    });
    const avClear = $('setAvatarClear');
    if (avClear) avClear.addEventListener('click', async () => {
      try {
        const d = await api('/api/v1/me/profile', { method: 'POST', body: { avatar: '' } });
        state.user = d.user;
        applyUserChip();
        toast('已移除头像');
        await loadSettings();
      } catch (e) { toast(e.message); }
    });
    // 管理员：新增账号 / 改角色 / 重置密码 / 删除
    const newUserAdd = $('newUserAdd');
    const addUser = async () => {
      const username = (($('newUserName') || {}).value || '').trim();
      const displayName = (($('newDisplayName') || {}).value || '').trim();
      const password = ($('newUserPass') || {}).value || '';
      const asAdmin = !!(($('newUserAdmin') || {}).checked);
      if (!username) { toast('请输入用户名'); if ($('newUserName')) $('newUserName').focus(); return; }
      if (password.length < 6) { toast('初始密码至少 6 位'); if ($('newUserPass')) $('newUserPass').focus(); return; }
      if (newUserAdd) newUserAdd.disabled = true;
      try {
        await api('/api/v1/users', { method: 'POST', body: { username, displayName, password, isAdmin: asAdmin } });
        toast('已新增账号「' + username + '」');
        await loadSettings();
      } catch (e) { toast(e.message); if (newUserAdd) newUserAdd.disabled = false; }
    };
    if (newUserAdd) newUserAdd.addEventListener('click', addUser);
    ['newUserName', 'newDisplayName', 'newUserPass'].forEach((id) => {
      const el = $(id);
      if (el) el.addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); addUser(); } });
    });
    const acctList = $('acctList');
    if (acctList) acctList.addEventListener('click', async (e) => {
      const castB = e.target.closest('[data-user-cast]');
      if (castB) {
        const next = castB.getAttribute('aria-checked') !== 'true';
        const uname = castB.dataset.username || '该账号';
        castB.disabled = true;
        try {
          const r = await api('/api/v1/users/' + encodeURIComponent(castB.dataset.userCast) + '/cast', { method: 'POST', body: { enabled: next } });
          toast(next ? '已允许「' + uname + '」流转到小爱音箱'
            : '已关闭「' + uname + '」的小爱流转' + (r && r.castStopped ? '，并停止了该账号正在进行的播放' : ''));
          await loadSettings();
        } catch (err) { toast(err.message); castB.disabled = false; }
        return;
      }
      const roleB = e.target.closest('[data-user-role]');
      if (roleB) {
        const makeAdmin = roleB.dataset.toAdmin === '1';
        roleB.disabled = true;
        try {
          await api('/api/v1/users/' + encodeURIComponent(roleB.dataset.userRole) + '/role', { method: 'POST', body: { isAdmin: makeAdmin } });
          toast(makeAdmin ? '已设为管理员' : '已取消管理员');
          await loadSettings();
        } catch (err) { toast(err.message); roleB.disabled = false; }
        return;
      }
      const pwB = e.target.closest('[data-user-pw]');
      if (pwB) {
        const uname = pwB.dataset.username;
        const pw = await qnPrompt({
          eyebrow: '账号管理',
          icon: 'shield',
          title: '为「' + uname + '」设置新密码',
          lead: '保存后该账号的旧登录会立即失效，需要用新密码重新登录。',
          placeholder: '输入新密码（6–64 位）',
          hint: '至少 6 位，最多 64 位',
          minLen: 6,
          maxLen: 64,
          confirmText: '保存新密码',
        });
        if (pw === null) return;
        try {
          await api('/api/v1/users/' + encodeURIComponent(pwB.dataset.userPw) + '/password', { method: 'POST', body: { password: pw } });
          toast('已重置「' + uname + '」的密码，旧登录已失效');
        } catch (err) { toast(err.message); }
        return;
      }
      const delB = e.target.closest('[data-user-del]');
      if (delB) {
        const ok = await qnDialog({
          eyebrow: '账号管理',
          icon: 'warn',
          tone: 'warn',
          title: '删除账号「' + delB.dataset.username + '」？',
          lead: '该账号的收藏与播放记录会一并删除，且无法恢复；曲库文件不受影响。',
          confirmText: '删除账号',
        });
        if (!ok) return;
        delB.disabled = true;
        try {
          await api('/api/v1/users/' + encodeURIComponent(delB.dataset.userDel), { method: 'DELETE' });
          toast('已删除账号「' + delB.dataset.username + '」');
          await loadSettings();
        } catch (err) { toast(err.message); delB.disabled = false; }
      }
    });

    const pwc = $('setPwChange');
    if (pwc) pwc.addEventListener('click', () => { qnChangePassword(); });
    const so = $('setLogout');
    if (so) so.addEventListener('click', () => logout(false));
    const sc = $('setScan');
    if (sc) sc.addEventListener('click', startScan);
    const ss = $('setScanStop');
    if (ss) ss.addEventListener('click', cancelScan);
    initCastSettings(castD);
    initTlsSettings();
    initExternalAccessSettings();
    const om = $('setOnlineMeta');
    if (om) om.addEventListener('click', async () => {
      const next = om.getAttribute('aria-checked') !== 'true';
      try {
        const d = await api('/api/v1/library/enrich/config', { method: 'POST', body: { enabled: next } });
        om.setAttribute('aria-checked', String(!!d.enabled));
        toast(next ? (d.started ? '已开启自动获取，开始补全歌词与封面…' : '已开启自动获取歌词与封面') : '已关闭自动获取歌词与封面');
        if (d.started) watchEnrich(); else refreshEnrichStatus();
      } catch (e) { toast(e.message); }
    });
    const er = $('setEnrichRun');
    if (er) er.addEventListener('click', startEnrich);
    const es = $('setEnrichStop');
    if (es) es.addEventListener('click', cancelEnrich);
  }

  // 用 qrcode-generator（MIT）把内容画成自适应 SVG：单一 path 拼深色模块，边缘锐利、任意缩放不糊
  function qrSvg(text) {
    if (typeof qrcode !== 'function') return '';
    try {
      const q = qrcode(0, 'M');
      q.addData(text);
      q.make();
      const n = q.getModuleCount();
      let d = '';
      for (let r = 0; r < n; r++) {
        for (let c = 0; c < n; c++) if (q.isDark(r, c)) d += 'M' + c + ' ' + r + 'h1v1h-1z';
      }
      return '<svg viewBox="0 0 ' + n + ' ' + n + '" shape-rendering="crispEdges" role="img" aria-label="青柠音乐登录二维码" data-modules="' + n + '"><rect width="' + n + '" height="' + n + '" fill="#fff"/><path d="' + d + '" fill="#15121A"/></svg>';
    } catch (e) {
      return '';
    }
  }

  // 客户端下载卡片（1.0.0 起，位于「关于」之前）：数据来自 GET /api/v1/client/downloads
  function fmtSize(bytes) {
    const n = Number(bytes) || 0;
    if (n <= 0) return '';
    const mb = n / (1024 * 1024);
    return (mb >= 10 ? Math.round(mb) : mb.toFixed(1)) + ' MB';
  }

  function downloadsCardHtml(dl) {
    const d = dl || {};
    const items = Array.isArray(d.items) ? d.items : [];
    const relUrl = d.releaseUrl || 'https://github.com/ziyang89/QingningMusicEcosystem/releases/latest';
    const ico = { windows: 'win', phone: 'phone', pad: 'pad', tv: 'tv', tvLegacy: 'tv-legacy', car: 'car' };
    const tiles = items.map((it) => {
      const icon = '<span class="dl-ico"><svg aria-hidden="true"><use href="#i-' + (ico[it.platform] || 'download') + '"/></svg></span>';
      const name = esc(it.name || '') + (it.tag ? '<span class="dl-tag">' + esc(it.tag) + '</span>' : '');
      if (!it.available || !it.url) {
        return '<span class="dl-tile is-off" aria-disabled="true">' + icon
          + '<span class="dl-txt"><span class="dl-name">' + name + '</span><span class="dl-meta">暂无下载（服务端未配置该平台版本）</span></span></span>';
      }
      const meta = [];
      if (it.hint) meta.push(esc(it.hint));
      if (it.version) meta.push('<span class="ver">v' + esc(it.version) + '</span>');
      const size = fmtSize(it.size);
      if (size) meta.push(esc(size));
      return '<a class="dl-tile" href="' + esc(it.url) + '" target="_blank" rel="noopener noreferrer" title="下载 ' + esc(it.name || '') + '">'
        + icon
        + '<span class="dl-txt"><span class="dl-name">' + name + '</span><span class="dl-meta">' + meta.join('<span class="dot">·</span>') + '</span></span>'
        + '<span class="dl-go"><svg aria-hidden="true"><use href="#i-download"/></svg></span></a>';
    }).join('');
    const sv = d.server || {};
    const sSize = fmtSize(sv.size);
    const serverLink = sv.url
      ? '<a class="dl-link" href="' + esc(sv.url) + '" target="_blank" rel="noopener noreferrer" title="下载飞牛 NAS 服务端安装包">'
        + '<svg aria-hidden="true"><use href="#i-server"/></svg><span>' + esc(sv.name || '飞牛 NAS 服务端') + '</span>'
        + '<span class="ver">' + esc(sv.hint || 'fpk') + (sv.version ? ' · v' + esc(sv.version) : '') + (sSize ? ' · ' + esc(sSize) : '') + '</span></a>'
      : '';
    const backupUrl = typeof d.backupUrl === 'string' ? d.backupUrl.trim() : '';
    const backupLink = backupUrl
      ? '<a class="dl-link" href="' + esc(backupUrl) + '" target="_blank" rel="noopener noreferrer" title="备用下载（百度网盘）">'
        + '<svg aria-hidden="true"><use href="#i-cloud"/></svg><span>备用下载 · 百度网盘</span><svg aria-hidden="true"><use href="#i-ext"/></svg></a>'
      : '';
    const ghLink = '<a class="dl-link dl-link--gh" href="' + esc(relUrl) + '" target="_blank" rel="noopener noreferrer" title="打开 GitHub Releases 查看全部版本与更新说明">'
      + '<svg aria-hidden="true"><use href="#i-tag"/></svg><span>全部版本与更新说明</span><svg aria-hidden="true"><use href="#i-ext"/></svg></a>';
    return '<section class="set-card" aria-labelledby="setHDownload">'
      + '<div class="set-h"><h2 id="setHDownload">客户端下载</h2><span class="s">在手机、平板、电视、车机与 Windows 上使用青柠音乐</span></div>'
      + (tiles ? '<div class="dl-grid">' + tiles + '</div>' : '<p class="dl-empty">暂时无法获取客户端下载信息，请检查网络后刷新页面。</p>')
      + '<div class="dl-foot"><div class="dl-links">' + serverLink + backupLink + ghLink + '</div>'
      + '<span class="dl-note"><svg aria-hidden="true"><use href="#i-check"/></svg>链接始终指向最新版本</span></div>'
      + '</section>';
  }

  function renderSettings(health, me, stats, st, dirsD, en, usersD, castD, tlsD, netD, dlD) {
    const user = (me && me.user) || state.user || {};
    const isAdmin = !!user.isAdmin;
    const dirList = (dirsD && dirsD.dirs) || ((health && health.musicDirs) || []).map((d) => ({ path: d, exists: true }));
    const p = state.prefs;
    const sts = stats || state.stats || {};
    const role = user.isAdmin ? '管理员' : '普通用户';
    const favCount = (me && typeof me.favoriteCount === 'number') ? me.favoriteCount : state.favs.size;
    const kv = (k, v) => '<div class="set-row"><span class="set-k">' + esc(k) + '</span><span class="set-v">' + esc(v) + '</span></div>';
    const adminHtml = isAdmin ? settingsAdminAccountsHtml(user, usersD, isAdmin) : '';
    const adminCards = isAdmin ? settingsAdminCardsHtml(isAdmin, p, dirList, sts, st, en, castD, tlsD, netD) : '';
    $('content').innerHTML = '<section class="view" id="view-settings">'
      + '<div class="set-head"><h1>设置</h1><p>' + (isAdmin ? '账号、播放偏好、曲库与本地服务信息' : '账号、客户端下载与关于') + '</p></div>'
      + '<div class="set">'

      + '<section class="set-card" aria-labelledby="setHAccount"><div class="set-h"><h2 id="setHAccount">账号</h2><span class="s">' + (isAdmin ? (user.isOwner ? '最高权限管理员：可新增和管理账号' : '可新增账号、管理普通用户') : '每个人都可以设置自己的头像和昵称') + '</span></div><div class="set-list">'
      + '<div class="set-row"><div class="set-profile">' + avatarHtml(user, 'set-av')
      + '<div class="set-profile-info"><div class="set-profile-row">'
      + '<input id="setNickname" class="set-input" type="text" maxlength="24" value="' + esc(userDisplayName(user)) + '" placeholder="昵称" aria-label="昵称" autocomplete="off">'
      + '<button type="button" class="set-btn" id="setNickSave"><span>保存昵称</span></button></div>'
      + '<span class="set-profile-role">@' + esc(user.username || '未登录') + ' · ' + esc(role) + ' · 已收藏 ' + fmtNum(favCount) + ' 首</span></div>'
      + '<div class="v"><button type="button" class="set-btn" id="setAvatarPick"><svg class="icon" aria-hidden="true"><use href="#i-user"/></svg><span>' + (user.avatar ? '更换头像' : '设置头像') + '</span></button>'
      + (user.avatar ? '<button type="button" class="set-btn" id="setAvatarClear"><span>移除头像</span></button>' : '')
      + '<button type="button" class="set-btn" id="setPwChange"><svg class="icon" aria-hidden="true"><use href="#i-shield"/></svg><span>修改密码</span></button>'
      + '<button type="button" class="set-btn" id="setLogout"><svg class="icon" aria-hidden="true"><use href="#i-logout"/></svg><span>退出登录</span></button></div>'
      + '<input type="file" id="setAvatarFile" accept="image/png,image/jpeg,image/webp,image/gif" hidden></div></div>'
      + adminHtml
      + '</div></section>'

      + adminCards

      + downloadsCardHtml(dlD)

      + '<section class="set-card" aria-labelledby="setHAbout"><div class="set-h"><h2 id="setHAbout">关于</h2></div><div class="set-list">'
      + kv('服务端', health ? ('青柠音乐服务端 ' + health.version) : '未连接')
      + kv('接口', '/api/v1')
      + kv('转码', health && health.transcode ? '已启用（服务端 ffmpeg）' : '未启用')
      + '<div class="set-row"><span class="set-k">项目介绍</span><span class="set-v"><a class="set-link" href="' + esc((dlD && dlD.siteUrl) || 'https://ziyang89.github.io/QingningMusicEcosystem/') + '" target="_blank" rel="noopener noreferrer" title="打开青柠音乐项目介绍页">ziyang89.github.io/QingningMusicEcosystem<svg aria-hidden="true"><use href="#i-ext"/></svg></a></span></div>'
      + kv('字体', 'Poppins · JetBrains Mono（SIL OFL 1.1）')
      + '</div></section>'

      + '</div></section>';

    bindSettingsEvents(castD);
    syncVolumeUi();
    paintSetScan(st);
    paintSetEnrich(en);
  }

  // ------------------------------------------------------------ 启动
  async function boot() {
    bindEvents();
    resetPlayerUi();
    setPlayMode(state.playMode);
    audio.volume = state.prefs.volume / 100;
    syncVolumeUi();
    syncMute();
    // 首次使用引导（1.0.2 起）：还没有任何账号 → 先设置管理员账号密码（旧服务端无此接口时按普通流程）
    let sst = null;
    try { sst = await api('/api/v1/setup/status'); } catch (e) { sst = null; }
    if (sst && sst.needsAccount) { showSetup(1, sst); return; }
    if (state.token) {
      try {
        const me = await api('/api/v1/me');
        state.user = me.user;
        // 账号已建好但引导第 2 步（小爱音箱）还没完成或跳过 → 接着引导（仅管理员）
        if (sst && sst.needsCast && me.user && me.user.isAdmin) { showSetup(2, sst); return; }
        showApp();
        await enterApp();
        return;
      } catch (e) { /* fall through to login */ }
    }
    showLogin();
  }
  boot();
})();

// PWA：注册 Service Worker（应用外壳离线可开；在线始终走网络，不会残留旧版本脚本）。
// 需要安全上下文（https 或 localhost）；纯 HTTP 局域网访问时浏览器不注册，忽略即可。
if ('serviceWorker' in navigator) {
  window.addEventListener('load', () => {
    navigator.serviceWorker.register('/sw.js').catch(() => { /* 忽略：不支持或非安全上下文 */ });
  });
}
