import test from 'node:test';
import assert from 'node:assert/strict';

process.env.VITE_TMDB_API_KEY = 'test_api_key';
const { DISCOVER_LOOKUPS, loadDiscoverBatch } = await import('../src/data/api/discoverFeed.js');
const { createRng } = await import('../src/data/api/rowRandom.js');
const { PromptType, planHomePrompts, scopedSpotKey, withDiscoverPrompt, withoutDismissed } =
  await import('../src/data/api/homeSectionPlanner.js');
const { STRINGS_EN } = await import('../src/i18n/strings.en.js');
const { STRINGS_PL } = await import('../src/i18n/strings.pl.js');

const movie = (id, extra = {}) => ({
  url: `movie_${id}`,
  titlePl: `Movie ${id}`,
  posterUrl: `poster_${id}`,
  backgroundUrl: `backdrop_${id}`,
  isTvShow: false,
  genreIds: [],
  voteCount: 1000,
  ...extra,
});
const movies = (from, to) => Array.from({ length: to - from + 1 }, (_, i) => movie(from + i));
const trailerOf = (url) => `https://www.youtube.com/watch?v=vid_${url}`;
const enrich = async ({ url }) => ({
  trailerUrl: trailerOf(url),
  logoUrl: null,
  certification: '12',
  genres: ['Drama'],
  duration: '1h 40m',
});
const load = (overrides = {}) =>
  loadDiscoverBatch({
    favorites: [],
    watchlist: [],
    progress: [],
    dislikedKeys: new Set(),
    rng: createRng(7, 'discover'),
    shown: new Set(),
    loadPool: async () => movies(1, 40),
    recommend: async () => ({ movies: [] }),
    enrich,
    ...overrides,
  });
const urls = (items) => items.map((i) => i.url);

test('a batch has titles with their trailer and details, the same for the same seed', async () => {
  const batch = await load();
  assert.equal(batch.length, DISCOVER_LOOKUPS);
  assert.equal(batch[0].youtubeId, `vid_${batch[0].url}`);
  assert.deepEqual(batch[0].genres, ['Drama']);
  assert.deepEqual(urls(batch), urls(await load()));
});

test('later batches never repeat a title', async () => {
  const shown = new Set();
  const rng = createRng(1, 'discover');
  const all = [];
  for (let i = 0; i < 4; i += 1) all.push(...urls(await load({ shown, rng })));
  assert.equal(all.length, 40);
  assert.equal(new Set(all).size, 40);
  assert.deepEqual(await load({ shown, rng }), []);
});

test('known, disliked and imageless titles are left out', async () => {
  const batch = await load({
    loadPool: async () => [...movies(1, 5), movie(6, { backgroundUrl: '' })],
    favorites: [movie(1)],
    watchlist: [movie(2)],
    progress: [{ url: 'movie_3', parentUrl: 'movie_3' }],
    dislikedKeys: new Set(['movie_4']),
  });
  assert.deepEqual(urls(batch), ['movie_5']);
});

test('titles without a trailer are dropped and more are looked up', async () => {
  let lookups = 0;
  const batch = await load({
    enrich: async (request) => {
      lookups += 1;
      const extra = await enrich(request);
      return lookups <= DISCOVER_LOOKUPS ? { ...extra, trailerUrl: null } : extra;
    },
  });
  assert.equal(lookups, DISCOVER_LOOKUPS * 2);
  assert.equal(batch.length, DISCOVER_LOOKUPS);
});

test('failed requests give an empty batch without using the titles up', async () => {
  const shown = new Set();
  const failing = async () => {
    throw new Error('offline');
  };
  assert.deepEqual(await load({ shown, enrich: failing, recommend: failing }), []);
  assert.equal(shown.size, 0);
  assert.equal((await load({ shown })).length, DISCOVER_LOOKUPS);
});

test('the feed card takes a free slot, moves no question and can be dismissed', () => {
  const plan = planHomePrompts({ candidates: movies(1, 30), rng: createRng(7, 'prompts') });
  const withCard = withDiscoverPrompt(plan);
  const [card, ...rest] = withCard.inline;
  assert.equal(card.type, PromptType.DISCOVER);
  assert.deepEqual(rest, plan.inline);
  assert.ok(!plan.inline.some((p) => p.afterRow === card.afterRow));
  const hidden = withoutDismissed(withCard, new Set([scopedSpotKey(card)]));
  assert.deepEqual(hidden, plan);
});

test('feed strings exist in English and Polish', () => {
  const keys = Object.keys(STRINGS_EN).filter((k) => /^(home_prompt_)?discover_/.test(k));
  assert.equal(keys.length, 10);
  for (const key of keys) assert.ok(STRINGS_PL[key], key);
});
