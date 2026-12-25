// Network first, cache as fallback, so a new release shows up on the next open.
const CACHE = 'whale-radar';
const FILES = ['./', './manifest.webmanifest', './src/app.js', './src/radar.js', './src/core.js', './src/api.js', './src/pool.js', './src/style.css', './icons/192.png'];

self.addEventListener('install', (e) => e.waitUntil(caches.open(CACHE).then((c) => c.addAll(FILES))));
self.addEventListener('fetch', (e) => {
  if (e.request.method !== 'GET' || new URL(e.request.url).origin !== location.origin) return;
  e.respondWith((async () => {
    const cache = await caches.open(CACHE);
    try {
      const res = await fetch(e.request);
      if (res.ok) await cache.put(e.request, res.clone());
      return res;
    } catch {
      return (await cache.match(e.request, { ignoreSearch: true })) ?? Response.error();
    }
  })());
});
