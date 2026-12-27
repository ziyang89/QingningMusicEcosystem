/* 桌面歌词浮窗：接收主窗口推送的歌词状态，提供悬停控制条与配色/字号设置 */
(() => {
'use strict';
const { invoke } = window.__TAURI__.core;
const { listen, emit } = window.__TAURI__.event;
const $ = (id) => document.getElementById(id);

const prefs = { theme: 3, size: 1 };
try { Object.assign(prefs, JSON.parse(localStorage.getItem('qn_desk_lyric_pref') || '{}')); } catch (e) { /* ignore */ }
if (!(prefs.theme >= 0 && prefs.theme <= 3)) prefs.theme = 3;
if (!(prefs.size >= 0 && prefs.size <= 2)) prefs.size = 1;

function savePrefs() {
  try { localStorage.setItem('qn_desk_lyric_pref', JSON.stringify(prefs)); } catch (e) { /* ignore */ }
}
function applyPrefs() {
  document.body.dataset.theme = String(prefs.theme);
  document.body.dataset.size = String(prefs.size);
  document.querySelectorAll('[data-theme-opt]').forEach((b) => b.classList.toggle('is-on', Number(b.dataset.themeOpt) === prefs.theme));
  document.querySelectorAll('[data-size-opt]').forEach((b) => b.classList.toggle('is-on', Number(b.dataset.sizeOpt) === prefs.size));
  if (lastState) renderText(lastState);
}

let lastState = null;
function setPlaying(playing) {
  const b = $('dlPlay');
  if (!b) return;
  b.innerHTML = '<svg viewBox="0 0 24 24" aria-hidden="true"><use href="#dl-' + (playing ? 'pause' : 'play') + '"/></svg>';
  b.title = playing ? '暂停' : '播放';
  b.setAttribute('aria-label', b.title);
}

function renderText(s) {
  const pill = $('dlPill');
  const tx = $('dlText');
  if (!pill || !tx) return;
  let text = '';
  let empty = false;
  if (s.hasLyric) {
    text = s.text || '';
    if (!text) { text = '♪'; }
  } else if (s.loading) {
    text = '正在加载歌词…'; empty = true;
  } else if (s.title) {
    text = s.title + ' · 暂无歌词'; empty = true;
  } else {
    text = '青柠音乐'; empty = true;
  }
  tx.textContent = text;
  pill.classList.toggle('is-empty', empty);
  tx.classList.remove('is-wrap');
  const len = Array.from(text).length;
  let fs = [30, 36, 42][prefs.size] || 36;
  if (!empty && len > 14) fs = Math.max(20, Math.round(fs * 14 / len));
  if (empty && len > 18) fs = Math.max(18, Math.round(fs * 18 / len));
  tx.style.fontSize = fs + 'px';
  // 单行仍然放不下（英文长句）：改为两行居中排版，字号回到 22~24px，仍超出才两行省略
  if (!empty && tx.scrollWidth > tx.clientWidth + 1) {
    tx.classList.add('is-wrap');
    tx.style.fontSize = Math.min(fs, 24) + 'px';
  }
}

function applyState(s) {
  if (!s) return;
  lastState = s;
  renderText(s);
  setPlaying(!!s.playing);
}

// 悬停显示控制条
document.documentElement.addEventListener('mouseenter', () => document.body.classList.add('hover'));
document.documentElement.addEventListener('mouseleave', () => {
  document.body.classList.remove('hover');
  closePanel();
});
function closePanel() {
  const p = $('dlPanel');
  if (p) p.classList.remove('open');
  document.body.classList.remove('panel-open');
}
function togglePanel() {
  const p = $('dlPanel');
  if (!p) return;
  const open = !p.classList.contains('open');
  p.classList.toggle('open', open);
  document.body.classList.toggle('panel-open', open);
  if (open) applyPrefs();
}

function stop(e) { e.stopPropagation(); }

$('dlPrev').addEventListener('click', (e) => { stop(e); emit('lyrics_cmd', 'prev'); });
$('dlNext').addEventListener('click', (e) => { stop(e); emit('lyrics_cmd', 'next'); });
$('dlPlay').addEventListener('click', (e) => { stop(e); emit('lyrics_cmd', 'toggle'); });
$('dlRewind').addEventListener('click', (e) => { stop(e); emit('lyrics_cmd', 'rewind'); });
$('dlForward').addEventListener('click', (e) => { stop(e); emit('lyrics_cmd', 'forward'); });
$('dlClose').addEventListener('click', (e) => { stop(e); closePanel(); emit('lyrics_cmd', 'close'); });
$('dlLock').addEventListener('click', async (e) => {
  stop(e);
  closePanel();
  document.body.classList.remove('hover');
  document.body.classList.add('locked');
  try { await invoke('lyrics_set_locked', { locked: true }); } catch (err) { /* ignore */ }
  emit('lyrics_cmd', 'locked');
});
$('dlTheme').addEventListener('click', (e) => {
  stop(e);
  prefs.theme = (prefs.theme + 1) % 4;
  applyPrefs(); savePrefs();
});
$('dlGear').addEventListener('click', (e) => { stop(e); togglePanel(); });

document.querySelectorAll('[data-size-opt]').forEach((b) => {
  b.addEventListener('click', (e) => { stop(e); prefs.size = Number(b.dataset.sizeOpt); applyPrefs(); savePrefs(); });
});
document.querySelectorAll('[data-theme-opt]').forEach((b) => {
  b.addEventListener('click', (e) => { stop(e); prefs.theme = Number(b.dataset.themeOpt); applyPrefs(); savePrefs(); });
});
// 阻止在按钮上按下时触发窗口拖动
document.querySelectorAll('button').forEach((b) => b.addEventListener('mousedown', (e) => e.stopPropagation()));

applyPrefs();
listen('lyrics_state', (ev) => applyState(ev.payload)).catch(() => {});
// 主窗口每次重新打开桌面歌词都会重置锁定状态
listen('lyrics_reset', () => {
  document.body.classList.remove('locked');
  document.body.classList.remove('hover');
  closePanel();
}).catch(() => {});
window.addEventListener('focus', () => document.body.classList.remove('locked'));
document.addEventListener('visibilitychange', () => { if (!document.hidden) document.body.classList.remove('locked'); });
// 窗口显示/重新加载后向主窗口要一次最新状态
emit('lyrics_cmd', 'ready').catch(() => {});
})();
