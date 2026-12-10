import test from 'node:test';
import assert from 'node:assert/strict';

const memoryStorage = new Map();
if (typeof globalThis.localStorage === 'undefined') {
  globalThis.localStorage = {
    getItem: (k) => (memoryStorage.has(k) ? memoryStorage.get(k) : null),
    setItem: (k, v) => memoryStorage.set(k, String(v)),
    removeItem: (k) => memoryStorage.delete(k),
  };
}

const { createTtlCache } = await import('../src/data/api/ttlCache.js');

function fakeClock(start = 1000) {
  const clock = { t: start, now: () => clock.t };
  return clock;
}

test('ttlCache expires entries after ttlMs', () => {
  const clock = fakeClock();
  const cache = createTtlCache({ maxEntries: 10, ttlMs: 100, now: clock.now });
  cache.set('a', 1);
  clock.t += 99;
  assert.equal(cache.get('a'), 1);
  clock.t += 1;
  assert.equal(cache.get('a'), undefined);
  assert.equal(cache.size, 0);
});

test('ttlCache evicts the least recently used entry', () => {
  const cache = createTtlCache({ maxEntries: 2, ttlMs: 1000, now: () => 0 });
  cache.set('a', 1);
  cache.set('b', 2);
  assert.equal(cache.get('a'), 1); // a becomes most recent
  cache.set('c', 3);
  assert.equal(cache.get('b'), undefined);
  assert.equal(cache.get('a'), 1);
  assert.equal(cache.get('c'), 3);
});

test('ttlCache delete and clear', () => {
  const cache = createTtlCache({ maxEntries: 5, ttlMs: 1000, now: () => 0 });
  cache.set('a', 1);
  cache.set('b', 2);
  assert.equal(cache.delete('a'), true);
  assert.equal(cache.get('a'), undefined);
  cache.clear();
  assert.equal(cache.size, 0);
});

test('getOrLoad dedupes concurrent loads and caches the result', async () => {
  const cache = createTtlCache({ maxEntries: 5, ttlMs: 1000, now: () => 0 });
  let calls = 0;
  const loader = async () => {
    calls += 1;
    await new Promise((r) => setTimeout(r, 5));
    return 'v';
  };
  const [x, y] = await Promise.all([cache.getOrLoad('k', loader), cache.getOrLoad('k', loader)]);
  assert.equal(x, 'v');
  assert.equal(y, 'v');
  assert.equal(calls, 1);
  assert.equal(await cache.getOrLoad('k', loader), 'v');
  assert.equal(calls, 1);
});

test('getOrLoad does not cache rejections and clears the in-flight entry', async () => {
  const cache = createTtlCache({ maxEntries: 5, ttlMs: 1000, now: () => 0 });
  let calls = 0;
  await assert.rejects(cache.getOrLoad('k', async () => { calls += 1; throw new Error('boom'); }), /boom/);
  assert.equal(cache.get('k'), undefined);
  assert.equal(await cache.getOrLoad('k', async () => { calls += 1; return 'ok'; }), 'ok');
  assert.equal(calls, 2);
});

test('getOrLoad skips caching when shouldCache is false', async () => {
  const cache = createTtlCache({ maxEntries: 5, ttlMs: 1000, now: () => 0 });
  let calls = 0;
  const loader = async () => { calls += 1; return { empty: true }; };
  await cache.getOrLoad('k', loader, (v) => !v.empty);
  await cache.getOrLoad('k', loader, (v) => !v.empty);
  assert.equal(calls, 2);
});

function tmdbPage(ids) {
  return {
    page: 1,
    total_pages: 3,
    results: ids.map((id) => ({
      id,
      title: `Movie ${id}`,
      poster_path: `/p${id}.jpg`,
      backdrop_path: `/b${id}.jpg`,
      media_type: 'movie',
    })),
  };
}

test('fetchFeedPage serves the second call from cache and keys on language', async () => {
  process.env.VITE_TMDB_API_KEY = 'test_api_key';
  const { fetchFeedPage, TmdbFeed, clearFeedCaches } = await import('../src/data/api/tmdbClient.js');
  const { updateSetting } = await import('../src/data/local/settingsStore.js');
  const originalFetch = globalThis.fetch;
  const urls = [];
  globalThis.fetch = async (url) => {
    urls.push(String(url));
    return { ok: true, status: 200, json: async () => tmdbPage([1, 2]) };
  };
  try {
    clearFeedCaches();
    updateSetting('appLanguage', 'en');
    const a = await fetchFeedPage(TmdbFeed.MOVIES_POPULAR, 1);
    const b = await fetchFeedPage(TmdbFeed.MOVIES_POPULAR, 1);
    assert.equal(a.movies.length, 2);
    assert.equal(b, a);
    assert.equal(urls.length, 1);

    await fetchFeedPage(TmdbFeed.MOVIES_POPULAR, 2);
    assert.equal(urls.length, 2, 'different page is a different key');

    updateSetting('appLanguage', 'pl');
    await fetchFeedPage(TmdbFeed.MOVIES_POPULAR, 1);
    assert.equal(urls.length, 3, 'language change is a different key');
    assert.match(urls[2], /language=pl-PL/);

    // concurrent identical requests share one fetch
    clearFeedCaches();
    urls.length = 0;
    await Promise.all([
      fetchFeedPage(TmdbFeed.MOVIES_TOP_RATED, 1),
      fetchFeedPage(TmdbFeed.MOVIES_TOP_RATED, 1),
    ]);
    assert.equal(urls.length, 1);
  } finally {
    globalThis.fetch = originalFetch;
    clearFeedCaches();
    updateSetting('appLanguage', null);
  }
});

test('fetchFeedPage does not cache errors or empty results', async () => {
  process.env.VITE_TMDB_API_KEY = 'test_api_key';
  const { fetchFeedPage, TmdbFeed, clearFeedCaches } = await import('../src/data/api/tmdbClient.js');
  const originalFetch = globalThis.fetch;
  let calls = 0;
  let mode = 'error';
  globalThis.fetch = async () => {
    calls += 1;
    if (mode === 'error') return { ok: false, status: 500, json: async () => ({}) };
    if (mode === 'empty') return { ok: true, status: 200, json: async () => tmdbPage([]) };
    return { ok: true, status: 200, json: async () => tmdbPage([7]) };
  };
  try {
    clearFeedCaches();
    const err = await fetchFeedPage(TmdbFeed.MOVIES_POPULAR, 1);
    assert.ok(err.errorMessage);
    mode = 'empty';
    const empty = await fetchFeedPage(TmdbFeed.MOVIES_POPULAR, 1);
    assert.equal(empty.movies.length, 0);
    mode = 'ok';
    const ok = await fetchFeedPage(TmdbFeed.MOVIES_POPULAR, 1);
    assert.equal(ok.movies.length, 1);
    assert.equal(calls, 3);
    await fetchFeedPage(TmdbFeed.MOVIES_POPULAR, 1);
    assert.equal(calls, 3);
  } finally {
    globalThis.fetch = originalFetch;
    clearFeedCaches();
  }
});

test('searchMulti caches successful searches', async () => {
  process.env.VITE_TMDB_API_KEY = 'test_api_key';
  const { searchMulti, clearFeedCaches } = await import('../src/data/api/tmdbClient.js');
  const originalFetch = globalThis.fetch;
  let calls = 0;
  globalThis.fetch = async () => {
    calls += 1;
    return { ok: true, status: 200, json: async () => tmdbPage([5]) };
  };
  try {
    clearFeedCaches();
    await searchMulti(' matrix ', 1);
    await searchMulti('matrix', 1);
    assert.equal(calls, 1);
    await searchMulti('matrix', 2);
    assert.equal(calls, 2);
  } finally {
    globalThis.fetch = originalFetch;
    clearFeedCaches();
  }
});

test('category lists are keyed by language', async () => {
  process.env.VITE_TMDB_API_KEY = 'test_api_key';
  const { getMovieCategories, clearFeedCaches } = await import('../src/data/api/tmdbClient.js');
  const { updateSetting } = await import('../src/data/local/settingsStore.js');
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async (url) => ({
    ok: true,
    status: 200,
    json: async () => ({ genres: [{ id: 28, name: String(url).includes('pl-PL') ? 'Akcja' : 'Action' }] }),
  });
  try {
    clearFeedCaches();
    updateSetting('appLanguage', 'en');
    assert.equal((await getMovieCategories())[0].name, 'Action');
    updateSetting('appLanguage', 'pl');
    assert.equal((await getMovieCategories())[0].name, 'Akcja');
  } finally {
    globalThis.fetch = originalFetch;
    clearFeedCaches();
    updateSetting('appLanguage', null);
  }
});

test('home snapshot round-trips, is language keyed and size capped', async () => {
  const { serializeHomeSnapshot, parseHomeSnapshot, HOME_SNAPSHOT_VERSION } =
    await import('../src/data/local/homeSnapshot.js');
  const movie = (i) => ({
    url: `movie_${i}`,
    titlePl: `Title ${i} `.repeat(5),
    posterUrl: `https://image.tmdb.org/t/p/w500/p${i}.jpg`,
    isTvShow: false,
    junk: 'dropped',
  });
  const catalog = {
    featuredItems: [movie(1), movie(2)],
    sections: [{ titleKey: 'home_recommended', feed: 'MOVIES_POPULAR', page: 2, hasMore: true, movies: [movie(3), movie(4)] }],
  };
  const json = serializeHomeSnapshot(catalog, { language: 'en-US', now: 42 });
  const restored = parseHomeSnapshot(json, { language: 'en-US' });
  assert.equal(restored.featuredItems.length, 2);
  assert.equal(restored.sections[0].movies[1].url, 'movie_4');
  assert.equal(restored.sections[0].page, 2);
  assert.equal(restored.featuredItems[0].junk, undefined);
  assert.equal(restored.savedAt, 42);

  assert.equal(parseHomeSnapshot(json, { language: 'pl-PL' }), null);
  assert.equal(parseHomeSnapshot(json.replace(`"v":${HOME_SNAPSHOT_VERSION}`, '"v":99'), { language: 'en-US' }), null);
  assert.equal(parseHomeSnapshot('not json', { language: 'en-US' }), null);
  assert.equal(parseHomeSnapshot(null), null);

  const big = {
    featuredItems: [movie(1)],
    sections: [{ titleKey: 'home_recommended', feed: 'F', page: 1, hasMore: false, movies: Array.from({ length: 200 }, (_, i) => movie(i)) }],
  };
  const capped = serializeHomeSnapshot(big, { language: 'en-US', maxChars: 6000 });
  assert.ok(capped.length <= 6000);
  assert.ok(parseHomeSnapshot(capped, { language: 'en-US' }).sections[0].movies.length < 200);
  assert.equal(serializeHomeSnapshot(big, { language: 'en-US', maxChars: 50 }), null);
});
