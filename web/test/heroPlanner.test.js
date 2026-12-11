import test from 'node:test';
import assert from 'node:assert/strict';

process.env.VITE_TMDB_API_KEY = 'test_api_key';

const { planHeroes, loadHero, HeroScreen, HERO_LIMIT, HERO_SOURCES } = await import('../src/data/api/heroPlanner.js');
const { loadRandomizedFeedCatalog } = await import('../src/data/api/randomFeedPage.js');
const { createRng } = await import('../src/data/api/rowRandom.js');

const item = (id, backdrop = true) => ({
  url: `movie_${id}`,
  titlePl: `Title ${id}`,
  posterUrl: `poster_${id}`,
  backgroundUrl: backdrop ? `backdrop_${id}` : null,
});
const range = (a, b) => Array.from({ length: b - a + 1 }, (_, i) => item(a + i));
const ids = (list) => list.map((m) => Number(m.url.slice('movie_'.length)));

test('later screens skip titles featured by earlier ones', () => {
  const heroes = planHeroes({
    [HeroScreen.HOME]: [range(1, 5)],
    [HeroScreen.MOVIES]: [range(3, 9)],
    [HeroScreen.KIDS]: [range(1, 12)],
  });
  assert.deepEqual(ids(heroes.HOME), [1, 2, 3, 4, 5]);
  assert.deepEqual(ids(heroes.MOVIES), [6, 7, 8, 9]);
  assert.deepEqual(ids(heroes.KIDS), [10, 11, 12]);
});

test('sources are interleaved, de-duplicated and capped at ten', () => {
  const hero = planHeroes({ [HeroScreen.MOVIES]: [range(1, 8), range(5, 20)] }).MOVIES;
  assert.deepEqual(ids(hero), [1, 5, 2, 6, 3, 7, 4, 8, 9, 10]);
  assert.equal(hero.length, HERO_LIMIT);
});

test('titles without a backdrop never reach the hero', () => {
  const hero = planHeroes({ [HeroScreen.TV_SHOWS]: [[item(1, false), item(2)]] }).TV_SHOWS;
  assert.deepEqual(ids(hero), [2]);
});

test('loadHero does not depend on which screens were opened, and catalogs use it', async () => {
  // Every source returns the same titles: each screen must still get a disjoint hero.
  const fetchPage = async (feed, page) => ({
    movies: range(1, 40), featuredItems: range(1, 5), page, hasMore: false, errorMessage: null, feed,
  });
  const kids = await loadHero(HeroScreen.KIDS, fetchPage);
  const tv = await loadHero(HeroScreen.TV_SHOWS, fetchPage);
  const movies = await loadHero(HeroScreen.MOVIES, fetchPage);
  const home = await loadHero(HeroScreen.HOME, fetchPage);
  assert.deepEqual(ids(home), range(1, 10).map((_, i) => i + 1));
  assert.deepEqual(ids(movies), [11, 12, 13, 14, 15, 16, 17, 18, 19, 20]);
  assert.deepEqual(ids(tv), [21, 22, 23, 24, 25, 26, 27, 28, 29, 30]);
  assert.deepEqual(ids(kids), [31, 32, 33, 34, 35, 36, 37, 38, 39, 40]);

  const catalog = await loadRandomizedFeedCatalog(
    [{ feed: HERO_SOURCES.MOVIES[0], titleKey: 'x', includeInFeatured: true }],
    { rng: createRng(1), library: {}, fetchPage, heroScreen: HeroScreen.MOVIES },
  );
  assert.deepEqual(ids(catalog.featuredItems), ids(movies));
});
