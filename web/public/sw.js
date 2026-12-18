// Minimal service worker. It makes the app installable and deliberately caches nothing,
// so authenticated pages and API responses always come from the network.
self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (event) => event.waitUntil(self.clients.claim()));
self.addEventListener('fetch', () => {});
