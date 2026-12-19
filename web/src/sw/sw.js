/* eslint-env serviceworker */
// Tiwi service worker. Built by the `tiwi-service-worker` Vite plugin (see vite.config.js), which
// injects __SW_VERSION__ and __PRECACHE_MANIFEST__.
import {
  ENV_SCRIPT_KEY,
  IMAGE_CACHE_MAX_ENTRIES,
  IMAGE_CACHE_NAME,
  NAVIGATION_TIMEOUT_MS,
  SHELL_INDEX_KEY,
  classifyRequest,
  isCacheableResponse,
  keysToEvict,
  sanitizeSessionInjection,
  shellCacheName,
  staleShellCaches,
} from '../offline/swRouting.js';

const VERSION = typeof __SW_VERSION__ === 'string' ? __SW_VERSION__ : 'dev';
const PRECACHE = typeof __PRECACHE_MANIFEST__ === 'object' ? __PRECACHE_MANIFEST__ : [];
const SHELL_CACHE = shellCacheName(VERSION);
const ORIGIN = self.location.origin;
// Offline mode is behind a feature flag; without it the worker only makes the app installable
const OFFLINE_ENABLED = new URL(self.location.href).searchParams.get('offline') === '1';

async function cacheSanitizedText(cache, key, response, contentType) {
  if (!isCacheableResponse(response.status, response.type)) return;
  const text = sanitizeSessionInjection(await response.clone().text());
  await cache.put(
    key,
    new Response(text, { status: 200, headers: { 'Content-Type': contentType } }),
  );
}

async function refreshDynamicShell(cache) {
  const results = await Promise.allSettled([
    fetch('/', { cache: 'reload', credentials: 'same-origin' }).then((res) =>
      cacheSanitizedText(cache, SHELL_INDEX_KEY, res, 'text/html; charset=utf-8'),
    ),
    fetch(ENV_SCRIPT_KEY, { cache: 'reload', credentials: 'same-origin' }).then((res) =>
      cacheSanitizedText(cache, ENV_SCRIPT_KEY, res, 'application/javascript; charset=utf-8'),
    ),
  ]);
  return results;
}

self.addEventListener('install', (event) => {
  event.waitUntil(
    (async () => {
      if (OFFLINE_ENABLED) {
        const cache = await caches.open(SHELL_CACHE);
        // index.html and env.js are user specific, so a failure (for example 401) must not block install
        await refreshDynamicShell(cache);
        if (PRECACHE.length > 0) await cache.addAll(PRECACHE);
      }
      await self.skipWaiting();
    })(),
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    (async () => {
      const names = await caches.keys();
      // With offline mode off, no shell or browsing cache is kept (downloads are left alone)
      const stale = OFFLINE_ENABLED
        ? staleShellCaches(names, SHELL_CACHE)
        : names.filter((name) => name.startsWith('tiwi-shell-') || name === IMAGE_CACHE_NAME);
      await Promise.all(stale.map((name) => caches.delete(name)));
      await self.clients.claim();
    })(),
  );
});

function withTimeout(promise, ms) {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('timeout')), ms);
    promise.then(
      (value) => {
        clearTimeout(timer);
        resolve(value);
      },
      (error) => {
        clearTimeout(timer);
        reject(error);
      },
    );
  });
}

async function handleNavigation(request) {
  const cache = await caches.open(SHELL_CACHE);
  try {
    const response = await withTimeout(fetch(request), NAVIGATION_TIMEOUT_MS);
    if (response.ok && (response.headers.get('content-type') || '').includes('text/html')) {
      cacheSanitizedText(cache, SHELL_INDEX_KEY, response, 'text/html; charset=utf-8').catch(() => {});
    }
    return response;
  } catch {
    const cached = await cache.match(SHELL_INDEX_KEY);
    if (cached) return cached;
    return new Response('Offline', { status: 503, headers: { 'Content-Type': 'text/plain' } });
  }
}

async function handleEnvScript(request) {
  const cache = await caches.open(SHELL_CACHE);
  try {
    const response = await withTimeout(fetch(request), NAVIGATION_TIMEOUT_MS);
    if (response.ok) {
      cacheSanitizedText(cache, ENV_SCRIPT_KEY, response, 'application/javascript; charset=utf-8').catch(() => {});
    }
    return response;
  } catch {
    const cached = await cache.match(ENV_SCRIPT_KEY);
    if (cached) return cached;
    throw new Error('env.js unavailable');
  }
}

async function handleCacheFirst(request) {
  const cache = await caches.open(SHELL_CACHE);
  const cached = await cache.match(request, { ignoreSearch: true });
  if (cached) return cached;
  const response = await fetch(request);
  if (isCacheableResponse(response.status, response.type)) {
    cache.put(request, response.clone()).catch(() => {});
  }
  return response;
}

async function trimImageCache(cache) {
  const keys = await cache.keys();
  await Promise.all(keysToEvict(keys, IMAGE_CACHE_MAX_ENTRIES).map((key) => cache.delete(key)));
}

// Titles' images are fetched with CORS so the cache holds real responses; opaque ones are accounted
// with a large padded size against the storage quota.
async function handleImage(request) {
  const cached = await caches.match(request.url);
  if (cached) return cached;
  const cache = await caches.open(IMAGE_CACHE_NAME);
  try {
    const response = await fetch(request.url, { mode: 'cors', credentials: 'omit' });
    if (response.ok) {
      cache.put(request.url, response.clone()).then(() => trimImageCache(cache)).catch(() => {});
    }
    return response;
  } catch {
    return Response.error();
  }
}

self.addEventListener('fetch', (event) => {
  if (!OFFLINE_ENABLED) return;
  const { request } = event;
  const kind = classifyRequest(
    { url: request.url, method: request.method, mode: request.mode },
    ORIGIN,
    PRECACHE,
  );
  switch (kind) {
    case 'navigate':
      event.respondWith(handleNavigation(request));
      break;
    case 'env':
      event.respondWith(handleEnvScript(request));
      break;
    case 'precache':
    case 'asset':
      event.respondWith(handleCacheFirst(request));
      break;
    case 'image':
      event.respondWith(handleImage(request));
      break;
    default:
      break;
  }
});

self.addEventListener('message', (event) => {
  const data = event.data || {};
  if (data.type === 'CLEAR_SESSION_SHELL') {
    // Logout: forget the user specific shell files so a stale session can never be restored
    event.waitUntil(
      (async () => {
        const cache = await caches.open(SHELL_CACHE);
        await cache.delete(SHELL_INDEX_KEY);
        await cache.delete(ENV_SCRIPT_KEY);
      })(),
    );
  } else if (data.type === 'REFRESH_SHELL') {
    event.waitUntil(caches.open(SHELL_CACHE).then(refreshDynamicShell));
  } else if (data.type === 'SKIP_WAITING') {
    self.skipWaiting();
  }
});

// Download notifications: buttons and clicks are handed to an open tab (the one running downloads)
const DOWNLOAD_TAG_PREFIX = 'tiwi-dl-';

async function focusOrOpen(hash) {
  const all = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
  const client = all[0];
  if (client) {
    if (hash) client.postMessage({ type: 'DOWNLOAD_NOTIFICATION_ACTION', action: 'open', hash });
    return client.focus();
  }
  return self.clients.openWindow(`/${hash ? `#${hash}` : ''}`);
}

self.addEventListener('notificationclick', (event) => {
  const notification = event.notification;
  const tag = notification.tag || '';
  if (!tag.startsWith(DOWNLOAD_TAG_PREFIX)) return;
  const data = notification.data || {};
  notification.close();
  if (event.action === 'pause' || event.action === 'cancel') {
    event.waitUntil(
      self.clients.matchAll({ type: 'window', includeUncontrolled: true }).then((all) => {
        all.forEach((c) => c.postMessage({ type: 'DOWNLOAD_NOTIFICATION_ACTION', action: event.action, id: data.id }));
      }),
    );
    return;
  }
  const hash = data.open === 'play' && data.id ? `offline/${encodeURIComponent(data.id)}` : 'downloads';
  event.waitUntil(focusOrOpen(hash));
});
