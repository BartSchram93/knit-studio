// Offline cache for the web version of Knit Studio.
//
// Every file of the app is kept on the device, so it opens without internet. On each start the
// network is asked for newer files; when a new build is published, the cache below gets a new
// name and the next start uses the new version. The knitting data itself is never stored here
// (it lives in IndexedDB, see knit-web.js) and is not touched by updates.
const CACHE = 'knit-studio-@KNIT_VERSION@';

self.addEventListener('install', (event) => {
  event.waitUntil((async () => {
    const cache = await caches.open(CACHE);
    // The core files; everything else (fonts, pdf.js) is cached the first time it is used.
    await cache.addAll(['./', 'index.html', 'knit-web.js', 'sql-wasm.js', 'sql-wasm.wasm', 'composeApp.js', 'manifest.webmanifest', 'apple-touch-icon.png', 'awake.mp4', 'awake.webm']);
    self.skipWaiting();
  })());
});

self.addEventListener('activate', (event) => {
  event.waitUntil((async () => {
    for (const key of await caches.keys()) if (key !== CACHE && key.startsWith('knit-studio-')) await caches.delete(key);
    await self.clients.claim();
  })());
});

// Network first, so a published update is picked up; the cached copy when offline, or when the
// network is so slow (a weak signal) that waiting would keep the app from opening.
const NETWORK_WAIT_MS = 4000;
self.addEventListener('fetch', (event) => {
  const req = event.request;
  if (req.method !== 'GET' || new URL(req.url).origin !== self.location.origin) return;
  event.respondWith((async () => {
    const cache = await caches.open(CACHE);
    const cached = await cache.match(req, { ignoreSearch: true });
    const network = fetch(req).then((fresh) => {
      if (fresh.ok) cache.put(req, fresh.clone());
      return fresh;
    });
    if (!cached) return network;
    const timeout = new Promise((resolve) => setTimeout(() => resolve(null), NETWORK_WAIT_MS));
    try {
      return (await Promise.race([network, timeout])) || cached;
    } catch (e) {
      return cached;
    }
  })());
});
