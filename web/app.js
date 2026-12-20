/* 小橙音乐 Web 端：原生 JS 单页，零依赖 */
(function () {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const TOKEN_KEY = 'xc_token';
  const ICON = (name, cls) => '<svg class="icon' + (cls ? ' ' + cls : '') + '" aria-hidden="true"><use href="#i-' + name + '"/></svg>';

  const state = {
    token: localStorage.getItem(TOKEN_KEY) || '',
    user: null,
    view: 'tracks',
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
  function artBox(t, cls, size) {
    const u = coverUrl(t, size);
    if (u) return '<span class="' + cls + '"><img loading="lazy" decoding="async" src="' + esc(u) + '" alt=""></span>';
    return '<span class="' + cls + '">' + ICON('note') + '</span>';
  }

  // ------------------------------------------------------------ auth
  function showLogin() {
    $('loginView').classList.remove('hidden');
    $('appView').classList.add('hidden');
    document.title = '登录 · 小橙音乐';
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
    await setView('tracks');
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
    document.title = title + ' · 小橙音乐';
  }

  function setPlayAll(visible) {
    $('playAllBtn').hidden = !visible;
  }

  async function setView(view) {
    state.view = view;
    $('searchInput').value = '';
    setActiveNav(view);
    if (view === 'tracks') await loadTracks(true);
    else if (view === 'albums') await loadAlbums();
    else if (view === 'artists') await loadArtists();
    else if (view === 'favorites') await loadFavorites();
    else if (view === 'history') await loadHistory();
  }

  // ------------------------------------------------------------ track list rendering
  function trackRow(t, idx) {
    const playing = state.queue[state.qIndex] && state.queue[state.qIndex].id === t.id;
    const fav = state.favs.has(t.id);
    const sub = [t.artist, t.album].filter(Boolean).map((s) => '<span>' + esc(s) + '</span>').join('');
    return '<li class="track' + (playing ? ' is-playing' : '') + '" data-id="' + esc(t.id) + '" data-idx="' + idx + '">'
      + '<button type="button" class="track__main" data-play aria-label="播放 ' + esc(t.title) + '，' + esc(t.artist) + '">'
      + artBox(t, 'track__art', 96)
      + '<span class="track__text"><span class="track__title">' + esc(t.title) + '</span><span class="track__sub">' + sub + '</span></span>'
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
    const back = opts.back ? '<button type="button" class="btn btn--quiet backbtn" id="backBtn">' + ICON('back') + '<span>' + esc(opts.backLabel || '返回') + '</span></button>' : '';
    if (!tracks.length) {
      $('content').innerHTML = '<div class="content__inner">' + back
        + '<div class="empty"><p class="empty__title">' + esc(opts.emptyTitle || '这里还没有歌曲') + '</p><p class="empty__hint">' + esc(opts.emptyHint || '') + '</p></div></div>';
    } else {
      $('content').innerHTML = '<div class="content__inner">' + back
        + '<ol class="tr-list">' + tracks.map((t, i) => trackRow(t, i)).join('') + '</ol>'
        + (opts.more ? '<button type="button" class="btn loadmore" id="loadMoreBtn">加载更多</button>' : '')
        + '</div>';
    }
    const backBtn = $('backBtn');
    if (backBtn) backBtn.onclick = () => setView(opts.backTarget || 'albums');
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
        more,
        onMore: async () => { state.page += 1; await loadTracks(false); if (state.tracks.length >= state.total) { const b = $('loadMoreBtn'); if (b) b.remove(); } },
      });
    } catch (e) {
      renderTrackList([], { title: '全部歌曲', meta: [], emptyTitle: '曲库读取失败', emptyHint: e.message });
    } finally { state.loading = false; }
  }

  // ------------------------------------------------------------ albums
  async function loadAlbums() {
    setHeader('专辑', []);
    setPlayAll(false);
    try {
      const d = await api('/api/v1/albums?size=300');
      setHeader('专辑', ['共 ' + d.total + ' 张', '按最近入库排序']);
      if (!d.list.length) {
        $('content').innerHTML = '<div class="content__inner"><div class="empty"><p class="empty__title">还没有专辑</p><p class="empty__hint">在左侧点「扫描曲库」把音乐目录收进来。</p></div></div>';
        return;
      }
      $('content').innerHTML = '<div class="content__inner"><div class="album-grid">' + d.list.map((a) => {
        const cu = a.coverId ? coverUrl({ coverId: a.coverId }, 320) : '';
        const cover = cu ? '<span class="album__art"><img loading="lazy" decoding="async" src="' + esc(cu) + '" alt=""></span>' : '<span class="album__art">' + ICON('note') + '</span>';
        return '<button type="button" class="album" data-album="' + esc(a.id) + '">' + cover
          + '<span class="album__name">' + esc(a.name) + '</span>'
          + '<span class="album__sub"><span>' + esc(a.artist) + '</span><span>' + a.trackCount + ' 首</span></span></button>';
      }).join('') + '</div></div>';
    } catch (e) { toast(e.message); }
  }

  async function openAlbum(id) {
    try {
      const d = await api('/api/v1/albums/' + encodeURIComponent(id));
      const a = d.album;
      renderTrackList(d.tracks, {
        title: a.name,
        meta: [a.artist, a.trackCount + ' 首', a.year ? a.year + ' 年' : ''],
        back: true, backLabel: '返回专辑', backTarget: 'albums',
      });
      state.view = 'album';
    } catch (e) { toast(e.message); }
  }

  // ------------------------------------------------------------ artists
  async function loadArtists() {
    setHeader('歌手', []);
    setPlayAll(false);
    try {
      const d = await api('/api/v1/artists');
      setHeader('歌手', ['共 ' + d.length + ' 位', '按曲目数量排序']);
      if (!d.length) {
        $('content').innerHTML = '<div class="content__inner"><div class="empty"><p class="empty__title">还没有歌手</p><p class="empty__hint">扫描曲库后，这里会按歌手汇总。</p></div></div>';
        return;
      }
      $('content').innerHTML = '<div class="content__inner"><div class="artist-list">' + d.map((a) =>
        '<button type="button" class="artist-row" data-artist="' + esc(a.id) + '" data-name="' + esc(a.name) + '">'
        + '<span class="artist-row__name">' + esc(a.name) + '</span>'
        + '<span class="artist-row__meta num"><span>' + a.trackCount + ' 首</span><span>' + a.albumCount + ' 张专辑</span></span></button>'
      ).join('') + '</div></div>';
    } catch (e) { toast(e.message); }
  }

  async function openArtist(id, name) {
    try {
      const d = await api('/api/v1/artists/' + encodeURIComponent(id) + '/tracks');
      renderTrackList(d.list, {
        title: name,
        meta: [d.total + ' 首', '按专辑排序'],
        back: true, backLabel: '返回歌手', backTarget: 'artists',
      });
      state.view = 'artist';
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
        if (state.view === 'search') await setView('tracks');
        return;
      }
      try {
        const d = await api('/api/v1/search?q=' + encodeURIComponent(q) + '&limit=60');
        state.view = 'search';
        setActiveNav('');
        state.searchTracks = d.tracks;
        state.viewTracks = d.tracks;
        setHeader('搜索：' + q, [d.tracks.length + ' 首歌曲', d.albums.length + ' 张专辑', d.artists.length + ' 位歌手']);
        setPlayAll(d.tracks.length > 0);
        let html = '';
        if (!d.tracks.length && !d.albums.length && !d.artists.length) {
          html = '<div class="empty"><p class="empty__title">没有找到「' + esc(q) + '」</p><p class="empty__hint">换一个歌名、歌手或专辑关键词试试。</p></div>';
        } else {
          if (d.tracks.length) {
            html += '<section><div class="sec-head"><h2>歌曲</h2><span class="count num">' + d.tracks.length + ' 首</span></div>'
              + '<ol class="tr-list">' + d.tracks.map((t, i) => trackRow(t, i)).join('') + '</ol></section>';
          }
          if (d.albums.length) {
            html += '<section><div class="sec-head"><h2>专辑</h2><span class="count num">' + d.albums.length + ' 张</span></div><div class="album-grid">' + d.albums.map((a) => {
              const cu = a.coverId ? coverUrl({ coverId: a.coverId }, 320) : '';
              const cover = cu ? '<span class="album__art"><img loading="lazy" decoding="async" src="' + esc(cu) + '" alt=""></span>' : '<span class="album__art">' + ICON('note') + '</span>';
              return '<button type="button" class="album" data-album="' + esc(a.id) + '">' + cover
                + '<span class="album__name">' + esc(a.name) + '</span><span class="album__sub"><span>' + esc(a.artist) + '</span></span></button>';
            }).join('') + '</div></section>';
          }
          if (d.artists.length) {
            html += '<section><div class="sec-head"><h2>歌手</h2><span class="count num">' + d.artists.length + ' 位</span></div><div class="artist-list">' + d.artists.map((a) =>
              '<button type="button" class="artist-row" data-artist="' + esc(a.id) + '" data-name="' + esc(a.name) + '">'
              + '<span class="artist-row__name">' + esc(a.name) + '</span>'
              + '<span class="artist-row__meta num"><span>' + a.trackCount + ' 首</span><span>' + a.albumCount + ' 张专辑</span></span></button>'
            ).join('') + '</div></section>';
          }
        }
        $('content').innerHTML = '<div class="content__inner">' + html + '</div>';
      } catch (e) { toast(e.message); }
    }, 260);
  }

  // ------------------------------------------------------------ player / dock
  function setDockArt(t) {
    const el = $('pCover');
    const u = coverUrl(t, 96);
    el.innerHTML = u ? '<img loading="lazy" decoding="async" src="' + esc(u) + '" alt="">' : ICON('note');
  }

  function resetDock() {
    $('pTitle').textContent = '未在播放';
    $('pSub').innerHTML = '<span>从列表里选一首歌开始</span>';
    $('pCover').innerHTML = ICON('note');
    $('pFmt').innerHTML = '';
    setPlayIcon(false);
    setProgress(0);
    $('tCur').textContent = '0:00';
    $('tDur').textContent = '0:00';
  }

  function setPlayIcon(playing) {
    const initial = !state.queue.length;
    $('btnPlay').innerHTML = ICON(playing ? 'pause' : 'play');
    $('btnPlay').setAttribute('aria-label', playing ? '暂停' : '播放');
    $('btnPlay').title = playing ? '暂停' : '播放';
    $('btnPlay').disabled = initial;
    $('btnPrev').disabled = initial;
    $('btnNext').disabled = initial;
  }

  function setProgress(ratio) {
    const pct = Math.max(0, Math.min(100, ratio * 100));
    $('progress').style.setProperty('--pct', pct.toFixed(1) + '%');
    $('progress').value = String(Math.round(pct * 10));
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
    audio.src = streamUrl(t);
    audio.play().then(() => { state.playing = true; setPlayIcon(true); }).catch((err) => { toast('播放失败：' + (err.message || err)); });
    $('pTitle').textContent = t.title;
    $('pSub').innerHTML = '<span>' + esc(t.artist) + '</span><span>' + esc(t.album) + '</span>';
    setDockArt(t);
    const fmt = [];
    if (t.format) fmt.push(t.format);
    if (t.bitDepth) fmt.push(t.bitDepth + 'bit');
    if (t.sampleRateHz) fmt.push((t.sampleRateHz / 1000).toFixed(t.sampleRateHz % 1000 ? 1 : 0) + 'kHz');
    if (t.bitrateBps) fmt.push(Math.round(t.bitrateBps / 1000) + 'kbps');
    $('pFmt').innerHTML = fmt.map((s) => '<span>' + esc(s) + '</span>').join('');
    document.title = t.title + '，' + t.artist + ' · 小橙音乐';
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
  function nextTrack() {
    if (!state.queue.length) return;
    playIndex(state.qIndex + 1 < state.queue.length ? state.qIndex + 1 : 0);
  }
  function prevTrack() {
    if (!state.queue.length) return;
    if (audio.currentTime > 3) { audio.currentTime = 0; return; }
    playIndex(state.qIndex - 1 >= 0 ? state.qIndex - 1 : state.queue.length - 1);
  }

  async function toggleFav(id, btn) {
    const on = !state.favs.has(id);
    try {
      await api('/api/v1/favorites/' + encodeURIComponent(id), { method: on ? 'POST' : 'DELETE' });
      if (on) state.favs.add(id); else state.favs.delete(id);
      $('countFavorites').textContent = state.favs.size || '';
      if (btn) {
        btn.setAttribute('aria-pressed', String(on));
        btn.title = on ? '取消收藏' : '收藏';
        btn.innerHTML = ICON(on ? 'heart-fill' : 'heart');
        const label = btn.getAttribute('aria-label') || '';
        btn.setAttribute('aria-label', on ? label.replace('收藏 ', '取消收藏 ') : label.replace('取消收藏 ', '收藏 '));
      }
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
      const album = e.target.closest('[data-album]');
      if (album) { openAlbum(album.dataset.album); return; }
      const artist = e.target.closest('[data-artist]');
      if (artist) { openArtist(artist.dataset.artist, artist.dataset.name || (artist.querySelector('.artist-row__name') || {}).textContent || ''); return; }
      const row = e.target.closest('.track');
      if (row) {
        const idx = Number(row.dataset.idx);
        const list = state.view === 'search' ? state.searchTracks : state.viewTracks;
        playListAt(list, idx);
      }
    });

    $('btnPlay').addEventListener('click', togglePlay);
    $('btnNext').addEventListener('click', nextTrack);
    $('btnPrev').addEventListener('click', prevTrack);

    audio.addEventListener('play', () => { state.playing = true; setPlayIcon(true); });
    audio.addEventListener('pause', () => { state.playing = false; setPlayIcon(false); });
    audio.addEventListener('ended', nextTrack);
    audio.addEventListener('error', () => { if (audio.src) toast('音频加载失败，请检查文件是否还在目录里'); });
    audio.addEventListener('loadedmetadata', () => { $('tDur').textContent = fmtTime(audio.duration); });
    audio.addEventListener('timeupdate', () => {
      $('tCur').textContent = fmtTime(audio.currentTime);
      if (audio.duration > 0 && document.activeElement !== $('progress')) {
        setProgress(audio.currentTime / audio.duration);
      }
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
        navigator.mediaSession.setActionHandler('nexttrack', nextTrack);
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
        setTimeout(() => refreshScanStatus(), 1200);
      } else {
        $('scanBtn').disabled = false;
        if (s.state === 'failed') {
          state.scanning = false;
          $('scanStatus').textContent = s.message || '扫描失败';
        } else if (state.scanning && s.state === 'done') {
          state.scanning = false;
          $('scanStatus').textContent = '扫描完成：新增 ' + s.added + ' 首，缺失 ' + s.missing + ' 首。';
          await loadFavs();
          await refreshStats();
          if (state.view === 'albums') await loadAlbums();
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
