// Network first so new releases show up, but a slow network must not block opening.
const WAIT = 3000;
const CACHE = 'whale-radar';
const FILES = ['./', './manifest.webmanifest', './src/app.js', './src/radar.js', './src/core.js', './src/api.js', './src/pool.js', './src/live.js', './src/notes.js', './src/day.js', './src/style.css', './icons/192.png'];

self.addEventListener('install', (e) => e.waitUntil(caches.open(CACHE).then((c) => c.addAll(FILES))));
self.addEventListener('fetch', (e) => {
  if (e.request.method !== 'GET' || new URL(e.request.url).origin !== location.origin) return;
  e.respondWith((async () => {
    const cache = await caches.open(CACHE);
    const network = fetch(e.request).then(async (res) => {
      if (res.ok) await cache.put(e.request, res.clone());
      return res;
    });
    e.waitUntil(network.catch(() => {}));
    const cached = await cache.match(e.request, { ignoreSearch: true });
    if (!cached) return network;
    const timeout = new Promise((resolve) => setTimeout(resolve, WAIT, cached));
    return Promise.race([network.catch(() => cached), timeout]);
  })());
});
