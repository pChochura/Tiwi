// Pure decisions of the service worker, kept free of `self`/`caches` so they can be unit tested.

export const SHELL_CACHE_PREFIX = 'tiwi-shell-';
export const IMAGE_CACHE_NAME = 'tiwi-images-v1';
export const IMAGE_CACHE_MAX_ENTRIES = 300;
export const NAVIGATION_TIMEOUT_MS = 4000;
export const SHELL_INDEX_KEY = '/index.html';
export const ENV_SCRIPT_KEY = '/env.js';
export const IMAGE_HOSTS = new Set(['image.tmdb.org']);

export function shellCacheName(version) {
  return `${SHELL_CACHE_PREFIX}${version}`;
}

/**
 * The server writes the logged-in user's session into index.html and /env.js. A cached copy must
 * never carry it: it would sign a logged-out user back in. Offline the session comes from
 * localStorage, which the app already persists.
 */
export function sanitizeSessionInjection(text) {
  if (typeof text !== 'string') return text;
  return text.replace(
    /window\.__INITIAL_SESSION__\s*=\s*(?:null|\{[^\n]*?\})\s*;/g,
    'window.__INITIAL_SESSION__=null;',
  );
}

/**
 * Decides how a request is served.
 * @returns 'ignore' | 'navigate' | 'env' | 'precache' | 'asset' | 'image'
 */
export function classifyRequest({ url, method = 'GET', mode = 'cors' }, origin, precachePaths = []) {
  if (method !== 'GET') return 'ignore';
  let parsed;
  try {
    parsed = new URL(url, origin);
  } catch {
    return 'ignore';
  }
  if (parsed.origin !== origin) {
    return IMAGE_HOSTS.has(parsed.hostname) ? 'image' : 'ignore';
  }
  const path = parsed.pathname;
  if (path.startsWith('/api/') || path.startsWith('/offline/')) return 'ignore';
  if (path === '/logout' || path === '/health' || path === '/healthz') return 'ignore';
  if (mode === 'navigate') return 'navigate';
  if (path === ENV_SCRIPT_KEY) return 'env';
  if (precachePaths.includes(path)) return 'precache';
  if (path.startsWith('/assets/')) return 'asset';
  return 'ignore';
}

/** Cache entries to drop so that at most `max` remain; `keys` are in insertion order, oldest first. */
export function keysToEvict(keys, max) {
  const excess = keys.length - max;
  return excess > 0 ? keys.slice(0, excess) : [];
}

/** Names of caches that belong to older shell versions. */
export function staleShellCaches(cacheNames, currentName) {
  return cacheNames.filter((name) => name.startsWith(SHELL_CACHE_PREFIX) && name !== currentName);
}

/** Only complete successful responses are stored, never a 401 challenge or a redirect. */
export function isCacheableResponse(status, type = 'basic') {
  return status === 200 && type !== 'opaque' && type !== 'opaqueredirect' && type !== 'error';
}
