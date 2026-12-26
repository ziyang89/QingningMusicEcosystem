// 青柠音乐 Web 端 Service Worker：只缓存「应用外壳」静态资源，接口与媒体流全部走网络。
// 策略：网络优先（在线始终拿服务端最新版，服务端升级后不会残留旧脚本），断网时回退到缓存的外壳。
// 作用：让浏览器把网页识别为可安装的 PWA（纯血鸿蒙 / iOS / 安卓「添加到主屏幕」后独立窗口运行）。
const CACHE = 'qn-shell-v1';
const SHELL = [
  '/',
  '/style.css',
  '/app.js',
  '/qrcode.js',
  '/manifest.webmanifest',
  '/favicon.svg',
  '/icons/icon-192.png',
  '/icons/icon-512.png',
  '/icons/icon-maskable-512.png',
  '/icons/apple-touch-icon.png',
  '/fonts/poppins-400.woff2',
  '/fonts/poppins-500.woff2',
  '/fonts/poppins-600.woff2',
  '/fonts/poppins-700.woff2',
  '/fonts/jetbrains-mono-400.woff2',
  '/fonts/jetbrains-mono-500.woff2',
];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE)
      .then((cache) => cache.addAll(SHELL))
      .catch(() => { /* 任一资源缺失也不阻塞安装 */ })
      .then(() => self.skipWaiting()),
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k))))
      .then(() => self.clients.claim()),
  );
});

self.addEventListener('fetch', (event) => {
  const req = event.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin !== self.location.origin) return;
  // 接口 / 媒体流 / 带 Range 的请求不经过缓存（音频拖动进度依赖 Range）
  if (url.pathname.startsWith('/api/') || req.headers.has('range')) return;

  event.respondWith(
    fetch(req)
      .then((resp) => {
        if (resp && resp.ok && resp.type === 'basic') {
          const copy = resp.clone();
          caches.open(CACHE).then((cache) => cache.put(req, copy)).catch(() => {});
        }
        return resp;
      })
      .catch(() =>
        caches.match(req)
          .then((hit) => hit || (req.mode === 'navigate' ? caches.match('/') : null))
          .then((hit) => hit || Response.error()),
      ),
  );
});
