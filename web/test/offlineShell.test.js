import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {
  classifyRequest,
  isCacheableResponse,
  keysToEvict,
  sanitizeSessionInjection,
  shellCacheName,
  staleShellCaches,
} from '../src/offline/swRouting.js';
import { apiCacheKey, isNetworkFailure } from '../src/offline/persistentApiCache.js';
import { createConnectivity, FAILURE_PROBE_COOLDOWN_MS } from '../src/offline/connectivity.js';
import { collectPrecacheManifest, manifestVersion } from '../scripts/sw-manifest.js';

const ORIGIN = 'https://tiwi.example';

test('session injection is removed from index.html and env.js', () => {
  const html = '<script>window.__ENV__={"a":1};window.__INITIAL_SESSION__={"token":"abc","username":"u"};</script></head>';
  const out = sanitizeSessionInjection(html);
  assert.ok(!out.includes('abc'));
  assert.ok(out.includes('window.__INITIAL_SESSION__=null;'));
  assert.ok(out.includes('window.__ENV__={"a":1};'));
  const env = 'window.__ENV__ = {"a":1};\nwindow.__INITIAL_SESSION__ = {"token":"t"};';
  assert.ok(!sanitizeSessionInjection(env).includes('"t"'));
  assert.equal(sanitizeSessionInjection('window.__INITIAL_SESSION__=null;'), 'window.__INITIAL_SESSION__=null;');
});

test('requests are classified for the service worker', () => {
  const c = (url, extra = {}) => classifyRequest({ url, ...extra }, ORIGIN, ['/icons/icon-192.png']);
  assert.equal(c(`${ORIGIN}/`, { mode: 'navigate' }), 'navigate');
  assert.equal(c(`${ORIGIN}/details/x`, { mode: 'navigate' }), 'navigate');
  assert.equal(c(`${ORIGIN}/env.js`), 'env');
  assert.equal(c(`${ORIGIN}/icons/icon-192.png`), 'precache');
  assert.equal(c(`${ORIGIN}/assets/index-abc.js`), 'asset');
  assert.equal(c(`${ORIGIN}/api/proxy?url=x`), 'ignore');
  assert.equal(c(`${ORIGIN}/api/tts`, { method: 'POST' }), 'ignore');
  assert.equal(c(`${ORIGIN}/offline/1/media.mp4`), 'ignore');
  assert.equal(c(`${ORIGIN}/health`), 'ignore');
  assert.equal(c('https://image.tmdb.org/t/p/w500/a.jpg'), 'image');
  assert.equal(c('https://api.themoviedb.org/3/movie/1'), 'ignore');
  assert.equal(c('not a url at all', {}), 'ignore');
});

test('cache housekeeping helpers', () => {
  assert.equal(shellCacheName('abc'), 'tiwi-shell-abc');
  assert.deepEqual(
    staleShellCaches(['tiwi-shell-old', 'tiwi-shell-new', 'tiwi-images-v1', 'other'], 'tiwi-shell-new'),
    ['tiwi-shell-old'],
  );
  assert.deepEqual(keysToEvict(['a', 'b', 'c', 'd'], 3), ['a']);
  assert.deepEqual(keysToEvict(['a'], 3), []);
  assert.equal(isCacheableResponse(200, 'basic'), true);
  assert.equal(isCacheableResponse(401, 'basic'), false);
  assert.equal(isCacheableResponse(200, 'opaque'), false);
});

test('api cache keys never contain the api key', () => {
  assert.equal(apiCacheKey('https://x/3/movie/1?api_key=SECRET&language=pl'), 'https://x/3/movie/1?language=pl');
  assert.equal(apiCacheKey('https://x/3/movie/1?language=pl&api_key=SECRET'), 'https://x/3/movie/1?language=pl');
  assert.equal(apiCacheKey('https://x/3/movie/1?api_key=SECRET'), 'https://x/3/movie/1');
  assert.equal(isNetworkFailure(new TypeError('Failed to fetch')), true);
  assert.equal(isNetworkFailure(new Error('TMDB HTTP 500')), false);
});

test('connectivity goes offline on a failed probe and recovers', async () => {
  let reachable = false;
  let clock = 0;
  const timers = [];
  const c = createConnectivity({
    probe: async () => reachable,
    now: () => clock,
    setTimer: (fn) => timers.push(fn) && timers.length,
    clearTimer: () => {},
  });
  let reconnects = 0;
  c.onReconnect(() => { reconnects += 1; });
  assert.equal(c.isOnline(), true);
  await c.reportNetworkFailure();
  assert.equal(c.isOnline(), false);
  assert.equal(timers.length, 1, 're-check scheduled');
  reachable = true;
  await timers.shift()();
  assert.equal(c.isOnline(), true);
  assert.equal(reconnects, 1);
});

test('connectivity probes at most once per cooldown after failures', async () => {
  let probes = 0;
  let clock = 1_000_000;
  const c = createConnectivity({ probe: async () => { probes += 1; return true; }, now: () => clock, setTimer: () => 1 });
  await c.reportNetworkFailure();
  await c.reportNetworkFailure();
  assert.equal(probes, 1);
  clock += FAILURE_PROBE_COOLDOWN_MS + 1;
  await c.reportNetworkFailure();
  assert.equal(probes, 2);
});

test('a successful response brings the app back online', () => {
  const c = createConnectivity({ probe: async () => false, initialOnline: false, setTimer: () => 1 });
  assert.equal(c.isOnline(), false);
  c.reportNetworkSuccess();
  assert.equal(c.isOnline(), true);
});

test('precache manifest skips dynamic and compressed files and versions by content names', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'tiwi-dist-'));
  fs.mkdirSync(path.join(dir, 'assets'));
  fs.mkdirSync(path.join(dir, 'icons'));
  for (const f of ['index.html', 'index.html.br', 'sw.js', 'manifest.webmanifest', 'assets/a-1.js', 'assets/a-1.js.br', 'icons/i.png']) {
    fs.writeFileSync(path.join(dir, f), 'x');
  }
  const manifest = collectPrecacheManifest(dir);
  assert.deepEqual(manifest, ['/assets/a-1.js', '/icons/i.png', '/manifest.webmanifest']);
  assert.notEqual(manifestVersion(manifest), manifestVersion([...manifest, '/assets/b-2.js']));
  assert.equal(manifestVersion(manifest), manifestVersion(manifest));
});

test('home snapshot lives in localStorage in offline mode', async () => {
  const store = new Map();
  globalThis.window = {
    localStorage: {
      getItem: (k) => (store.has(k) ? store.get(k) : null),
      setItem: (k, v) => store.set(k, String(v)),
      removeItem: (k) => store.delete(k),
    },
  };
  const { setFeatureEnabled, FeatureFlag } = await import('../src/featureFlags.js');
  setFeatureEnabled(FeatureFlag.OFFLINE_MODE, true);
  const { saveHomeSnapshot, loadHomeSnapshot, HOME_SNAPSHOT_KEY } = await import('../src/data/local/homeSnapshot.js');
  const catalog = { featuredItems: [{ url: 'movie_1' }], sections: [{ titleKey: 'k', movies: [{ url: 'movie_2' }] }] };
  assert.equal(saveHomeSnapshot(catalog, { language: 'en-US' }), true);
  assert.ok(store.has(HOME_SNAPSHOT_KEY));
  assert.equal(loadHomeSnapshot({ language: 'en-US' }).featuredItems[0].url, 'movie_1');
  setFeatureEnabled(FeatureFlag.OFFLINE_MODE, false);
  delete globalThis.window;
});
