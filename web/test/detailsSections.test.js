import test from 'node:test';
import assert from 'node:assert/strict';
import {
  collageBackdrops,
  directorRow,
  firstWithRole,
  hasCollection,
  nextCollectionPart,
  shouldAskDidYouLike,
  similarRowTitle,
  spotlightSlides,
  surpriseGenres,
  trimRow,
} from '../src/data/api/detailsSections.js';

const m = (id, extra = {}) => ({ url: `movie_${id}`, isTvShow: false, ...extra });

test('spotlight needs 3 recommendations with a backdrop and caps at 6 slides', () => {
  assert.equal(spotlightSlides([m(1, { backgroundUrl: 'a' }), m(2, { backgroundUrl: 'b' }), m(3)]), null);
  const many = Array.from({ length: 9 }, (_, i) => m(i + 1, { backgroundUrl: `b${i}` }));
  assert.equal(spotlightSlides(many).length, 6);
  assert.equal(spotlightSlides([m(1, { backgroundUrl: 'a' }), m(2), m(3, { backgroundUrl: 'c' }), m(4, { backgroundUrl: 'd' })]).length, 3);
});

test('collection helpers', () => {
  assert.equal(hasCollection([m(1)]), false);
  const parts = [m(1), m(2), m(3)];
  assert.equal(nextCollectionPart(parts, 'movie_1').url, 'movie_2');
  assert.equal(nextCollectionPart(parts, 'movie_3').url, 'movie_1');
  assert.equal(nextCollectionPart([m(1)], 'movie_1'), null);
});

test('rows exclude the current and seen titles, and the director row needs 4', () => {
  assert.deepEqual(trimRow([m(1), m(2), m(2), m(3)], 'movie_1').map((x) => x.url), ['movie_2', 'movie_3']);
  const many = Array.from({ length: 20 }, (_, i) => m(i + 2));
  assert.equal(trimRow(many, 'movie_1').length, 12);
  assert.equal(trimRow(many, 'movie_1', { seen: new Set(['movie_2']) })[0].url, 'movie_3');
  assert.equal(directorRow([m(1), m(2), m(3), m(4)], 'movie_1').length, 0);
  assert.equal(directorRow([m(1), m(2), m(3), m(4), m(5)], 'movie_1').length, 4);
  assert.equal(firstWithRole([{ role: 'DIRECTOR', id: 1 }, { role: 'ACTOR', id: 2 }], 'ACTOR').id, 2);
});

test('similar row title switches once the title is finished', () => {
  const names = { becauseWatched: 'B', similar: 'S' };
  assert.equal(similarRowTitle(0.94, names), 'S');
  assert.equal(similarRowTitle(0.95, names), 'B');
});

test('did you like it eligibility', () => {
  const base = { progress: 0.5, isFavorite: false, isDisliked: false, promptState: { entries: [] }, url: 'movie_1', now: 1000 };
  assert.equal(shouldAskDidYouLike(base), true);
  assert.equal(shouldAskDidYouLike({ ...base, progress: 0.49 }), false);
  assert.equal(shouldAskDidYouLike({ ...base, isFavorite: true }), false);
  assert.equal(shouldAskDidYouLike({ ...base, isDisliked: true }), false);
  for (const type of ['did_you_like', 'dismissed']) {
    const promptState = { entries: [{ type, url: 'movie_1', until: 2000 }] };
    assert.equal(shouldAskDidYouLike({ ...base, promptState }), false);
    assert.equal(shouldAskDidYouLike({ ...base, promptState, now: 3000 }), true);
  }
});

test('collage backdrops are distinct and stable', () => {
  const a = [m(1, { backgroundUrl: 'x' }), m(2, { backgroundUrl: 'x' }), m(3, { backgroundUrl: 'y' })];
  const b = [m(4, { backgroundUrl: 'z' }), m(5, { backgroundUrl: 'w' }), m(6, { backgroundUrl: 'v' })];
  assert.deepEqual(collageBackdrops([a, b]), ['x', 'y', 'z', 'w']);
  assert.deepEqual(collageBackdrops([a, b]), collageBackdrops([a, b]));
});

test('surprise genres: own first, else most common of the loaded titles', () => {
  assert.deepEqual(surpriseGenres([1, 2], [m(1, { genreIds: [9] })]), [1, 2]);
  assert.deepEqual(surpriseGenres([], [m(1, { genreIds: [9, 8] }), m(2, { genreIds: [9] })]), [9, 8]);
});

test('genre-biased surprise pool discovers by at most 2 of the given genres', async () => {
  process.env.VITE_TMDB_API_KEY = 'test_api_key';
  const { loadSurprisePool } = await import('../src/data/api/surprisePool.js');
  const { PromptScope } = await import('../src/data/api/homeSectionPlanner.js');
  const calls = [];
  const fetchPage = async (feed) => {
    calls.push(feed);
    return { movies: [{ url: `movie_${calls.length}`, isTvShow: false, genreIds: [feed.genreId] }] };
  };
  const pool = await loadSurprisePool({
    favorites: [],
    watchlist: [],
    rng: () => 0.3,
    scope: PromptScope.MOVIES,
    genreIds: [18, 35, 80],
    fetchPage,
  });
  assert.equal(calls.length, 2);
  assert.ok(calls.every((c) => c.mediaType === 'MOVIE' && [18, 35, 80].includes(c.genreId)));
  assert.equal(pool.length, 2);
  const tv = [];
  await loadSurprisePool({
    favorites: [],
    watchlist: [],
    rng: () => 0.3,
    scope: PromptScope.TV_SHOWS,
    genreIds: [18],
    fetchPage: async (feed) => (tv.push(feed), { movies: [] }),
  });
  assert.deepEqual(tv.map((c) => c.mediaType), ['TV']);
});

test('cast and crew is one row with group pills and characters', async () => {
  const { castAndCrewItems, personInitials } = await import('../src/data/api/detailsSections.js');
  const people = [
    { id: 1, name: 'Ann', role: 'ACTOR', character: 'Neo' },
    { id: 2, name: 'Bob', role: 'ACTOR', avatarUrl: 'x' },
    { id: 3, name: 'Wes', role: 'WRITER' },
    { id: 4, name: 'Dan', role: 'DIRECTOR' },
  ];
  const labels = { common_director: 'Director', common_writer: 'Writer', common_cast: 'Cast' };
  const items = castAndCrewItems(people, (k) => labels[k]);
  assert.deepEqual(items.map((i) => i.person.name), ['Dan', 'Wes', 'Ann', 'Bob']);
  assert.deepEqual(items.map((i) => i.pill), ['Director', 'Writer', 'Cast', null]);
  assert.deepEqual(items.map((i) => i.subtitle), ['Director', 'Writer', 'Neo', null]);
  assert.equal(personInitials('anna maria kowalska'), 'AM');
  assert.equal(personInitials('Cher'), 'C');
});
