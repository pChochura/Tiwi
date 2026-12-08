import test from 'node:test';
import assert from 'node:assert/strict';

process.env.VITE_TMDB_API_KEY = 'test_api_key';

const { createRowGenerator, formatRowTitle } = await import('../src/data/api/rowGenerator.js');
const { RowScope } = await import('../src/data/api/rowRecipes.js');
const { buildDiscoverUrl, TmdbFeed } = await import('../src/data/api/tmdbClient.js');
const { createRng, randomPage, seededShuffle } = await import('../src/data/api/rowRandom.js');
const { excludeSeen } = await import('../src/data/api/excludeSeen.js');
const { buildTasteProfile } = await import('../src/data/api/tasteProfile.js');

const GENRES = new Map([
  [28, 'Action'], [12, 'Adventure'], [16, 'Animation'], [35, 'Comedy'], [80, 'Crime'], [99, 'Documentary'],
  [18, 'Drama'], [10751, 'Family'], [14, 'Fantasy'], [36, 'History'], [27, 'Horror'], [10402, 'Music'],
  [9648, 'Mystery'], [10749, 'Romance'], [878, 'Sci-Fi'], [53, 'Thriller'], [10752, 'War'], [37, 'Western'],
  [10759, 'Action & Adventure'], [10765, 'Sci-Fi & Fantasy'], [10768, 'War & Politics'], [10762, 'Kids'],
]);

function makeFetcher(log = []) {
  let counter = 0;
  return async (spec, page) => {
    log.push({ spec, page });
    const movies = Array.from({ length: 12 }, () => {
      counter += 1;
      return { url: `movie_${counter}`, titlePl: `T${counter}`, isTvShow: false, posterUrl: '/p.jpg' };
    });
    return { movies, hasMore: true, page };
  };
}

async function collect(scope, seed, rows = 6, extra = {}) {
  const log = [];
  const gen = createRowGenerator({
    scope,
    seed,
    ctx: { genreNames: { movie: GENRES, tv: GENRES }, profile: { entries: [] }, ...extra },
    fetchPage: makeFetcher(log),
  });
  const out = [];
  for (let i = 0; i < rows; i += 1) {
    const row = await gen.next();
    if (!row) break;
    out.push(row);
  }
  return { rows: out, log };
}

test('same seed replays the same rows, a different seed does not', async () => {
  const a = await collect(RowScope.HOME, 1234);
  const b = await collect(RowScope.HOME, 1234);
  const c = await collect(RowScope.HOME, 98765);
  assert.deepEqual(a.rows.map((r) => r.rowId), b.rows.map((r) => r.rowId));
  assert.notDeepEqual(a.rows.map((r) => r.rowId), c.rows.map((r) => r.rowId));
});

test('generator never repeats a recipe signature or a title across rows', async () => {
  const { rows } = await collect(RowScope.MOVIES, 42, 20);
  assert.ok(rows.length >= 10);
  assert.equal(new Set(rows.map((r) => r.rowId)).size, rows.length);
  const urls = rows.flatMap((r) => r.movies.map((m) => m.url));
  assert.equal(new Set(urls).size, urls.length);
});

test('movies scope only produces movie rows and tv scope only tv rows', async () => {
  const movies = await collect(RowScope.MOVIES, 7, 12);
  const tv = await collect(RowScope.TV, 7, 12);
  assert.ok(movies.rows.every((r) => r.mediaType === 'MOVIE'));
  assert.ok(tv.rows.every((r) => r.mediaType === 'TV'));
});

test('kids rows are always flagged kids, never keyword rows, and tv rows use the kids genre', async () => {
  const { rows } = await collect(RowScope.KIDS, 99, 25);
  assert.ok(rows.length > 5);
  for (const row of rows) {
    assert.equal(row.feed.kids, true);
    assert.ok(!row.rowId.startsWith('gen_keyword'));
    if (row.mediaType === 'TV') assert.match(String(row.feed.params.withGenres), /10762/);
  }
});

test('kids movie discover URLs always carry the certification limit', () => {
  const url = buildDiscoverUrl(
    { mediaType: 'MOVIE', kids: true, params: { withGenres: '16', sortBy: 'rating' } },
    3,
    'en-US',
    'US',
    { country: 'US', certificationLte: 'PG' },
  );
  assert.match(url, /certification_country=US/);
  assert.match(url, /certification\.lte=PG/);
  assert.match(url, /page=3/);
  assert.match(url, /sort_by=vote_average\.desc/);
});

test('discover URL maps tv date params and vote bounds', () => {
  const url = buildDiscoverUrl(
    { mediaType: 'TV', params: { dateGte: '1990-01-01', dateLte: '1999-12-31', voteCountLte: 2500, voteAverageGte: 7.4 } },
    1,
    'en-US',
    'US',
  );
  assert.match(url, /\/discover\/tv\?/);
  assert.match(url, /first_air_date\.gte=1990-01-01/);
  assert.match(url, /vote_count\.lte=2500/);
  assert.match(url, /vote_average\.gte=7\.4/);
});

test('random pages stay in range', () => {
  const rng = createRng(5, 'x');
  for (let i = 0; i < 200; i += 1) {
    const p = randomPage(rng, 6);
    assert.ok(p >= 1 && p <= 6);
  }
});

test('seededShuffle is deterministic and keeps every item', () => {
  const list = [1, 2, 3, 4, 5, 6, 7, 8];
  const a = seededShuffle(list, createRng(3, 'a'));
  const b = seededShuffle(list, createRng(3, 'a'));
  assert.deepEqual(a, b);
  assert.deepEqual([...a].sort(), list);
});

test('generator stops when rows keep coming back too small', async () => {
  const gen = createRowGenerator({
    scope: RowScope.MOVIES,
    seed: 1,
    ctx: { genreNames: { movie: GENRES, tv: GENRES } },
    fetchPage: async () => ({ movies: [{ url: 'movie_1' }], hasMore: false, page: 1 }),
  });
  assert.equal(await gen.next(), null);
  assert.equal(gen.isExhausted(), true);
  assert.equal(await gen.next(), null);
});

test('retries page 1 when a random page comes back empty', async () => {
  const calls = [];
  const gen = createRowGenerator({
    scope: RowScope.MOVIES,
    seed: 11,
    ctx: { genreNames: { movie: GENRES, tv: GENRES } },
    fetchPage: async (spec, page) => {
      calls.push(page);
      if (page > 1) return { movies: [], hasMore: false, page };
      return {
        movies: Array.from({ length: 8 }, (_, i) => ({ url: `movie_${i + 1}` })),
        hasMore: true,
        page: 1,
      };
    },
  });
  const row = await gen.next();
  assert.ok(row);
  assert.equal(row.page, 1);
});

test('excludeSeen drops favorites, watch later and anything with progress', () => {
  const items = ['movie_1', 'movie_2', 'movie_3', 'show_4', 'movie_5'].map((url) => ({ url }));
  const out = excludeSeen(items, {
    favorites: [{ url: 'movie_1' }],
    watchlist: [{ url: 'movie_2' }],
    progress: [{ url: 'show_4_1_2', parentUrl: 'show_4' }],
  });
  assert.deepEqual(out.map((i) => i.url), ['movie_3', 'movie_5']);
});

test('taste profile samples by seed and loads each title once', async () => {
  const loaded = [];
  const favorites = Array.from({ length: 12 }, (_, i) => ({ url: `movie_${i + 1}`, isTvShow: false }));
  const profile = await buildTasteProfile({
    favorites,
    progress: [],
    seed: 5,
    max: 8,
    loadDetails: async (request) => {
      loaded.push(request.url);
      return { key: request.url, recommendations: [], similar: [], keywords: [], directors: [], cast: [] };
    },
  });
  assert.equal(profile.entries.length, 8);
  assert.equal(new Set(loaded).size, 8);
  const other = await buildTasteProfile({
    favorites,
    seed: 77,
    max: 8,
    loadDetails: async (request) => ({ key: request.url }),
  });
  assert.notDeepEqual(profile.entries.map((e) => e.key), other.entries.map((e) => e.key));
});

test('profile based rows use appended details without extra requests', async () => {
  const entry = {
    key: 'movie_1',
    isTvShow: false,
    title: 'Heat',
    keywords: [{ id: 1, name: 'heist' }],
    directors: [{ id: 9, name: 'Michael Mann' }],
    cast: [{ id: 8, name: 'Al Pacino' }],
    recommendations: Array.from({ length: 8 }, (_, i) => ({ url: `movie_${100 + i}` })),
    similar: [],
  };
  const log = [];
  const gen = createRowGenerator({
    scope: RowScope.HOME,
    seed: 3,
    ctx: { genreNames: { movie: GENRES, tv: GENRES }, profile: { entries: [entry] } },
    fetchPage: makeFetcher(log),
  });
  const rows = [];
  for (let i = 0; i < 25; i += 1) {
    const r = await gen.next();
    if (r) rows.push(r);
  }
  const because = rows.find((r) => r.rowId === 'gen_because:movie_1');
  assert.ok(because, 'because-you-watched row was generated');
  assert.equal(because.feed, null);
  assert.equal(because.hasMore, false);
  assert.equal(formatRowTitle(because, (k, ...a) => `${k}:${a.join(',')}`, true), 'row_because_you_watched:Heat · common_tab_movies:');
});

test('feed constants are exposed', () => {
  assert.equal(TmdbFeed.DISCOVER, 'DISCOVER');
});
