// Inkframe Service Worker — Stale-While-Revalidate shell caching for instant loads & offline support.
const CACHE_NAME = 'inkframe-pwa-v1';
const SHELL_ASSETS = [
  '/',
  '/index.html',
  '/manifest.webmanifest',
  '/styles/tokens.css',
  '/styles/app.css',
  '/data/catalogs.js',
  '/src/app.js',
  '/src/config.js',
  '/src/state.js',
  '/src/services/api.js',
  '/src/services/audioPlayer.js',
  '/src/services/localReader.js',
  '/src/components/playerBar.js',
  '/src/components/stickyNotes.js',
  '/src/views/homeView.js',
  '/src/views/freeLibraryView.js',
  '/src/views/bookstoreView.js',
  '/src/views/mediaViews.js',
  '/src/views/communityView.js',
  '/src/views/focusAndShelfView.js',
];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME)
      .then((cache) => cache.addAll(SHELL_ASSETS))
      .then(() => self.skipWaiting())
      .catch(() => self.skipWaiting()),
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k))))
      .then(() => self.clients.claim()),
  );
});

self.addEventListener('fetch', (event) => {
  const req = event.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  // Never intercept cross-origin media streams or backend API calls
  if (url.origin !== self.location.origin) return;
  if (url.pathname.startsWith('/inkframe/') || url.pathname.startsWith('/kosync/') || url.pathname === '/health' || url.pathname === '/metrics') {
    return;
  }

  event.respondWith(
    caches.match(req).then((cached) => {
      const network = fetch(req).then((res) => {
        if (res && res.status === 200 && res.type === 'basic') {
          const copy = res.clone();
          caches.open(CACHE_NAME).then((cache) => cache.put(req, copy));
        }
        return res;
      }).catch(() => cached);
      return cached || network;
    }),
  );
});
