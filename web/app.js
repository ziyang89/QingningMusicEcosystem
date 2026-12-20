/* 小橙音乐 Web 端（零依赖单页，原生 JS） */
(function () {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const TOKEN_KEY = 'xc_token';

  const state = {
    token: localStorage.getItem(TOKEN_KEY) || '',
    user: null,
    view: 'tracks',        // tracks | albums | artists | favorites | album | artist | search
    tracks: [],
    page: 1,
    total: 0,
    loading: false,
    queue: [],
    qIndex: -1,
    playing: false,
    favs: new Set(),
    scanning: false,
  };

  const audio = $('audio');

  // ------------------------------------------------------------ utils
  function esc(s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  }
  function fmtTime(sec) {
    if (!isFinite(sec) || sec < 0) sec = 0;
    sec = Math.floor(sec);
    const m = Math.floor(sec / 60), s = sec % 60;
    return m + ':' + (s < 10 ? '0' : '') + s;
  }
  function fmtSize(bytes) {
    if (!bytes) return '';
    const mb = bytes / 1024 / 1024;
    return mb >= 1 ? mb.toFixed(1) + ' MB' : Math.round(bytes / 1024) + ' KB';
  }
  let toastTimer = null;
  function toast(msg) {
    const el = $('toast');
    el.textContent = msg;
    el.classList.remove('hidden');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => el.classList.add('hidden'), 2600);
  }

  async function api(path, opts) {
    opts = opts || {};
    const headers = Object.assign({ 'Content-Type': 'application/json' }, opts.headers || {});
    if (state.token) headers['Authorization'] = 'Bearer ' + state.token;
    const res = await fetch(path, { method: opts.method || 'GET', headers, body: opts.body ? JSON.stringify(opts.body) : undefined });
    let json = null;
    try { json = await res.json(); } catch (e) { /* ignore */ }
    if (!res.ok || !json || json.code !== 0) {
      const msg = (json && json.msg) || ('请求失败 HTTP ' + res.status);
      if (res.status === 401 && state.token) { logout(true); }
      throw new Error(msg);
    }
    return json.data;
  }

  function coverUrl(t, size) {
    if (t && t.coverId) return '/api/v1/cover/' + encodeURIComponent(t.coverId) + '?size=' + (size || 96) + (state.token ? '&token=' + state.token : '');
    return '';
  }
  function streamUrl(t) {
    return t.streamUri + '?token=' + encodeURIComponent(state.token);
  }
  function artHtml(t, cls) {
    const u = coverUrl(t, 96);
    if (u) return '<img class="' + cls + '" loading="lazy" src="' + esc(u) + '" alt="">';
    return '<div class="' + cls + ' ph">&#9834;</div>';
  }

  // ------------------------------------------------------------ auth views
  function showLogin() {
    $('loginView').classList.remove('hidden');
    $('appView').classList.add('hidden');
  }
  function showApp() {
    $('loginView').classList.add('hidden');
    $('appView').classList.remove('hidden');
    $('userName').textContent = state.user ? state.user.username + (state.user.isAdmin ? '（管理员）' : '') : '';
  }

  async function doLogin() {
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
    state.queue = []; state.qIndex = -1; resetPlayerUi();
    showLogin();
  }

  async function enterApp() {
    try {
      const me = await api('/api/v1/me');
      state.user = me.user;
      showApp();
    } catch (e) { showLogin(); return; }
    await loadFavs();
    setView('tracks');
  }

  async function loadFavs() {
    try {
      const d = await api('/api/v1/favorites?size=500');
      state.favs = new Set((d.list || []).map((t) => t.id));
    } catch (e) { /* ignore */ }
  }

  // ------------------------------------------------------------ navigation
  function setActiveNav(view) {
    document.querySelectorAll('.nav-btn').forEach((b) => b.classList.toggle('active', b.dataset.view === view));
  }

  async function setView(view) {
    state.view = view;
    $('searchInput').value = '';
    setActiveNav(view);
    if (view === 'tracks') await loadTracks(true);
    else if (view === 'albums') await loadAlbums();
    else if (view === 'artists') await loadArtists();
    else if (view === 'favorites') await loadFavorites();
  }

  // ------------------------------------------------------------ renderers
  const listArea = () => $('listArea');

  function trackRowHtml(t, idx) {
    const playing = state.queue[state.qIndex] && state.queue[state.qIndex].id === t.id;
    const fav = state.favs.has(t.id);
    const sub = [t.artist, t.album, t.format, t.bitDepth ? t.bitDepth + 'bit' : '', t.sampleRateHz ? (t.sampleRateHz / 1000).toFixed(t.sampleRateHz % 1000 ? 1 : 0) + 'kHz' : ''].filter(Boolean).join(' · ');
    return '<div class="tr-row' + (playing ? ' playing' : '') + '" data-idx="' + idx + '">'
      + artHtml(t, 'tr-cover')
      + '<div class="tr-main"><div class="tr-title">' + esc(t.title) + '</div><div class="tr-sub">' + esc(sub) + '</div></div>'
      + '<button class="fav-btn' + (fav ? ' on' : '') + '" data-fav="' + esc(t.id) + '" title="收藏">' + (fav ? '&#9829;' : '&#9825;') + '</button>'
      + '<div class="tr-dur">' + fmtTime(t.durationMs / 1000) + '</div></div>';
  }

  function renderTrackList(tracks, opts) {
    opts = opts || {};
    state.viewTracks = tracks;
    if (!tracks.length) {
      listArea().innerHTML = '<div class="content-inner"><div class="empty">' + esc(opts.empty || '暂无歌曲') + '</div></div>';
      return;
    }
    const head = opts.title ? '<div class="sec-head">' + (opts.back ? '<button class="btn ghost back" id="backBtn">&#8592; 返回</button>' : '')
      + '<h2>' + esc(opts.title) + '</h2><span class="count">' + esc(opts.subtitle || '') + '</span></div>' : '';
    listArea().innerHTML = '<div class="content-inner">' + head
      + '<div class="tr-list" id="trList">' + tracks.map((t, i) => trackRowHtml(t, i)).join('') + '</div>'
      + (opts.more ? '<button class="btn load-more" id="loadMoreBtn">加载更多</button>' : '')
      + '</div>';
    const backBtn = $('backBtn');
    if (backBtn) backBtn.onclick = () => setView(opts.backTo || 'albums');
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
      renderTrackList(state.tracks, {
        title: '全部歌曲', subtitle: '共 ' + state.total + ' 首',
        more: state.tracks.length < state.total,
        onMore: async () => { state.page += 1; await loadTracks(false); if (state.tracks.length >= state.total) { const b = $('loadMoreBtn'); if (b) b.remove(); } },
      });
      $('listArea').dataset.ctx = 'tracks';
    } catch (e) { toast(e.message); renderTrackList([], { empty: e.message }); }
    finally { state.loading = false; }
  }

  async function loadAlbums() {
    try {
      const d = await api('/api/v1/albums?size=300');
      if (!d.list.length) { listArea().innerHTML = '<div class="content-inner"><div class="empty">暂无专辑</div></div>'; return; }
      listArea().innerHTML = '<div class="content-inner"><div class="sec-head"><h2>专辑</h2><span class="count">共 ' + d.total + ' 张</span></div><div class="album-grid">'
        + d.list.map((a) => {
          const cu = a.coverId ? coverUrl({ coverId: a.coverId }, 300) : '';
          const cover = cu ? '<img class="ac-cover" loading="lazy" src="' + esc(cu) + '" alt="">' : '<div class="ac-cover ph">&#9834;</div>';
          return '<div class="album-card" data-album="' + esc(a.id) + '">' + cover + '<div class="ac-name">' + esc(a.name) + '</div><div class="ac-sub">' + esc(a.artist) + ' · ' + a.trackCount + ' 首</div></div>';
        }).join('') + '</div></div>';
    } catch (e) { toast(e.message); }
  }

  async function openAlbum(id) {
    try {
      const d = await api('/api/v1/albums/' + encodeURIComponent(id));
      const a = d.album;
      renderTrackList(d.tracks, { title: a.name, subtitle: a.artist + (a.year ? ' · ' + a.year + ' 年' : '') + ' · ' + a.trackCount + ' 首', back: true, backTo: 'albums' });
      state.view = 'album';
      listArea().dataset.ctx = 'album';
    } catch (e) { toast(e.message); }
  }

  async function loadArtists() {
    try {
      const d = await api('/api/v1/artists');
      if (!d.length) { listArea().innerHTML = '<div class="content-inner"><div class="empty">暂无歌手</div></div>'; return; }
      listArea().innerHTML = '<div class="content-inner"><div class="sec-head"><h2>歌手</h2><span class="count">共 ' + d.length + ' 位</span></div><div class="artist-grid">'
        + d.map((a) => '<button class="artist-card" data-artist="' + esc(a.id) + '"><span class="avatar">' + esc(a.name.slice(0, 1)) + '</span><span><div class="an">' + esc(a.name) + '</div><div class="as">' + a.trackCount + ' 首歌 · ' + a.albumCount + ' 张专辑</div></span></button>').join('')
        + '</div></div>';
    } catch (e) { toast(e.message); }
  }

  async function openArtist(id, name) {
    try {
      const d = await api('/api/v1/artists/' + encodeURIComponent(id) + '/tracks');
      renderTrackList(d.list, { title: name, subtitle: d.total + ' 首', back: true, backTo: 'artists' });
      state.view = 'artist';
      listArea().dataset.ctx = 'artist';
    } catch (e) { toast(e.message); }
  }

  async function loadFavorites() {
    try {
      const d = await api('/api/v1/favorites?size=500');
      state.favs = new Set(d.list.map((t) => t.id));
      renderTrackList(d.list, { title: '我的收藏', subtitle: '共 ' + d.total + ' 首', empty: '还没有收藏，点歌曲右侧的 ♡ 收藏一下吧' });
      listArea().dataset.ctx = 'favorites';
    } catch (e) { toast(e.message); }
  }

  let searchTimer = null;
  function onSearchInput() {
    const q = $('searchInput').value.trim();
    clearTimeout(searchTimer);
    searchTimer = setTimeout(async () => {
      if (!q) { setView(state.view === 'search' ? 'tracks' : state.view); return; }
      try {
        const d = await api('/api/v1/search?q=' + encodeURIComponent(q) + '&limit=60');
        state.view = 'search';
        setActiveNav('');
        let html = '<div class="content-inner"><div class="sec-head"><h2>搜索「' + esc(q) + '」</h2><span class="count">' + d.tracks.length + ' 首歌曲 · ' + d.albums.length + ' 张专辑 · ' + d.artists.length + ' 位歌手</span></div>';
        if (!d.tracks.length && !d.albums.length && !d.artists.length) {
          html += '<div class="empty">没有找到相关内容</div></div>';
        } else {
          if (d.albums.length) html += '<div class="album-grid" style="margin-bottom:18px">' + d.albums.map((a) => {
            const cu = a.coverId ? coverUrl({ coverId: a.coverId }, 300) : '';
            const cover = cu ? '<img class="ac-cover" loading="lazy" src="' + esc(cu) + '" alt="">' : '<div class="ac-cover ph">&#9834;</div>';
            return '<div class="album-card" data-album="' + esc(a.id) + '">' + cover + '<div class="ac-name">' + esc(a.name) + '</div><div class="ac-sub">' + esc(a.artist) + '</div></div>';
          }).join('') + '</div>';
          if (d.tracks.length) {
            state.searchTracks = d.tracks;
            html += '<div class="tr-list" id="trList">' + d.tracks.map((t, i) => trackRowHtml(t, i)).join('') + '</div>';
          }
          html += '</div>';
        }
        listArea().innerHTML = html;
        listArea().dataset.ctx = 'search';
      } catch (e) { toast(e.message); }
    }, 280);
  }

  // ------------------------------------------------------------ player
  function setPlayerCover(url) {
    const img = $('pCover');
    if (url) { img.src = url; img.style.visibility = 'visible'; } else { img.removeAttribute('src'); img.style.visibility = 'hidden'; }
  }

  function resetPlayerUi() {
    $('pTitle').textContent = '未在播放';
    $('pArtist').textContent = '选择一首歌开始';
    setPlayerCover('');
    $('pFmt').textContent = '';
    $('btnPlay').innerHTML = '&#9654;';
    $('progress').value = 0;
    $('tCur').textContent = '0:00';
    $('tDur').textContent = '0:00';
    document.title = '小橙音乐';
  }

  function currentTracks() {
    // 当前列表区域对应的曲目数组与队列
    return state.queue;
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
    audio.play().then(() => { state.playing = true; updatePlayBtn(); }).catch((e) => { toast('播放失败：' + (e.message || e)); });
    $('pTitle').textContent = t.title;
    $('pArtist').textContent = t.artist + ' · ' + t.album;
    setPlayerCover(coverUrl(t, 96));
    $('pFmt').textContent = [t.format, t.bitrateBps ? Math.round(t.bitrateBps / 1000) + 'kbps' : '', t.bitDepth ? t.bitDepth + 'bit' : ''].filter(Boolean).join(' · ');
    document.title = t.title + ' - ' + t.artist + ' · 小橙音乐';
    if ('mediaSession' in navigator) {
      try { navigator.mediaSession.metadata = new MediaMetadata({ title: t.title, artist: t.artist, album: t.album }); } catch (e) { /* ignore */ }
    }
    // 记录播放历史（副作用，不阻塞）
    api('/api/v1/history/' + encodeURIComponent(t.id), { method: 'POST' }).catch(() => {});
    refreshPlayingHighlight();
  }

  function refreshPlayingHighlight() {
    const cur = state.queue[state.qIndex];
    document.querySelectorAll('.tr-row').forEach((el) => {
      const idx = Number(el.dataset.idx);
      const ctx = $('listArea').dataset.ctx;
      let t = null;
      if (ctx === 'tracks') t = state.tracks[idx]; else if (ctx === 'search') t = state.searchTracks && state.searchTracks[idx];
      else if (ctx === 'favorites' || ctx === 'album' || ctx === 'artist') t = state.viewTracks && state.viewTracks[idx];
      el.classList.toggle('playing', !!(cur && t && cur.id === t.id));
    });
  }

  function updatePlayBtn() { $('btnPlay').innerHTML = state.playing ? '&#10074;&#10074;' : '&#9654;'; }

  function togglePlay() {
    if (!state.queue.length) { toast('先在列表里点一首歌'); return; }
    if (audio.paused) { audio.play().catch(() => {}); } else { audio.pause(); }
  }
  function nextTrack() {
    if (!state.queue.length) return;
    if (state.qIndex + 1 < state.queue.length) playIndex(state.qIndex + 1);
    else playIndex(0);
  }
  function prevTrack() {
    if (!state.queue.length) return;
    if (audio.currentTime > 3) { audio.currentTime = 0; return; }
    if (state.qIndex - 1 >= 0) playIndex(state.qIndex - 1);
    else playIndex(state.queue.length - 1);
  }

  async function toggleFav(id, btn) {
    const on = !state.favs.has(id);
    try {
      await api('/api/v1/favorites/' + encodeURIComponent(id), { method: on ? 'POST' : 'DELETE' });
      if (on) state.favs.add(id); else state.favs.delete(id);
      if (btn) { btn.classList.toggle('on', on); btn.innerHTML = on ? '&#9829;' : '&#9825;'; }
      if (state.view === 'favorites' && !on) loadFavorites();
    } catch (e) { toast(e.message); }
  }

  // ------------------------------------------------------------ events
  function bindEvents() {
    $('loginBtn').onclick = doLogin;
    $('loginPass').addEventListener('keydown', (e) => { if (e.key === 'Enter') doLogin(); });
    $('loginUser').addEventListener('keydown', (e) => { if (e.key === 'Enter') $('loginPass').focus(); });
    $('logoutBtn').onclick = () => logout(false);

    $('nav').addEventListener('click', (e) => {
      const b = e.target.closest('.nav-btn');
      if (b) setView(b.dataset.view);
    });
    $('searchInput').addEventListener('input', onSearchInput);

    $('listArea').addEventListener('click', (e) => {
      const fav = e.target.closest('[data-fav]');
      if (fav) { e.stopPropagation(); toggleFav(fav.dataset.fav, fav); return; }
      const album = e.target.closest('[data-album]');
      if (album) { openAlbum(album.dataset.album); return; }
      const artist = e.target.closest('[data-artist]');
      if (artist) { openArtist(artist.dataset.artist, artist.querySelector('.an') ? artist.querySelector('.an').textContent : ''); return; }
      const row = e.target.closest('.tr-row');
      if (row) {
        const idx = Number(row.dataset.idx);
        const ctx = $('listArea').dataset.ctx;
        let list = [];
        if (ctx === 'tracks') list = state.tracks;
        else if (ctx === 'search') list = state.searchTracks || [];
        else if (ctx === 'favorites' || ctx === 'album' || ctx === 'artist') list = state.viewTracks || [];
        playListAt(list, idx);
      }
    });

    $('btnPlay').onclick = togglePlay;
    $('btnNext').onclick = nextTrack;
    $('btnPrev').onclick = prevTrack;

    audio.addEventListener('play', () => { state.playing = true; updatePlayBtn(); });
    audio.addEventListener('pause', () => { state.playing = false; updatePlayBtn(); });
    audio.addEventListener('ended', () => { nextTrack(); });
    audio.addEventListener('error', () => { if (audio.src) toast('音频加载失败'); });
    audio.addEventListener('loadedmetadata', () => { $('tDur').textContent = fmtTime(audio.duration); });
    audio.addEventListener('timeupdate', () => {
      $('tCur').textContent = fmtTime(audio.currentTime);
      if (audio.duration > 0 && document.activeElement !== $('progress')) {
        $('progress').value = Math.round((audio.currentTime / audio.duration) * 1000);
      }
    });
    $('progress').addEventListener('input', () => {
      if (audio.duration > 0) { audio.currentTime = (Number($('progress').value) / 1000) * audio.duration; }
    });
    $('volume').addEventListener('input', () => { audio.volume = Number($('volume').value) / 100; });
    $('btnVol').onclick = () => { audio.muted = !audio.muted; $('btnVol').style.opacity = audio.muted ? '0.4' : '1'; };

    $('scanBtn').onclick = startScan;

    if ('mediaSession' in navigator) {
      try {
        navigator.mediaSession.setActionHandler('previoustrack', prevTrack);
        navigator.mediaSession.setActionHandler('nexttrack', nextTrack);
        navigator.mediaSession.setActionHandler('play', () => audio.play());
        navigator.mediaSession.setActionHandler('pause', () => audio.pause());
      } catch (e) { /* ignore */ }
    }
  }

  // ------------------------------------------------------------ scan
  async function refreshScanStatus(showDone) {
    try {
      const s = await api('/api/v1/library/status');
      const bar = $('scanBar');
      if (s.state === 'scanning') {
        state.scanning = true;
        bar.classList.remove('hidden');
        $('scanText').textContent = '正在扫描曲库：' + (s.roots || []).join('、') + ' …';
        $('scanBtn').disabled = true;
        setTimeout(() => refreshScanStatus(true), 1200);
      } else {
        bar.classList.add('hidden');
        $('scanBtn').disabled = false;
        if (state.scanning || showDone) {
          state.scanning = false;
          toast(s.message || '扫描结束');
          if (s.state === 'done') {
            if (state.view === 'albums') loadAlbums(); else if (state.view === 'artists') loadArtists(); else if (state.view === 'favorites') loadFavorites(); else loadTracks(true);
          }
        }
      }
    } catch (e) { /* ignore */ }
  }

  async function startScan() {
    try {
      const d = await api('/api/v1/library/scan', { method: 'POST' });
      state.scanning = true;
      toast(d.started ? '已开始扫描曲库…' : '扫描已在进行中…');
      refreshScanStatus(false);
    } catch (e) { toast(e.message); }
  }

  // ------------------------------------------------------------ boot
  async function boot() {
    bindEvents();
    if (window.innerWidth <= 860) $('volume').value = 100;
    if (state.token) {
      try {
        const me = await api('/api/v1/me');
        state.user = me.user;
        showApp();
        await enterApp();
        refreshScanStatus(false);
        return;
      } catch (e) { /* fall through to login */ }
    }
    showLogin();
  }
  boot();
})();
