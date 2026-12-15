import test from 'node:test';
import assert from 'node:assert/strict';
import { collectionScreenParts, collectionScreenTitle } from '../src/data/api/collectionScreen.js';
import { collectionSeenKeys, hasCollection } from '../src/data/api/detailsSections.js';

const m = (id) => ({ url: `movie_${id}`, isTvShow: false });

test('collection screen keeps all parts in API order and drops broken ones', () => {
  const details = { collectionMovies: [m(3), m(1), { title: 'x' }, m(2)] };
  assert.deepEqual(collectionScreenParts(details).map((p) => p.url), ['movie_3', 'movie_1', 'movie_2']);
  assert.deepEqual(collectionScreenParts(null), []);
  assert.deepEqual(collectionScreenParts({}), []);
});

test('collection screen title prefers the route title', () => {
  const fmt = (n) => `Collection: ${n}`;
  assert.equal(collectionScreenTitle('Given', null, fmt), 'Given');
  assert.equal(collectionScreenTitle('', { baseItem: { titlePl: 'Rocky' } }, fmt), 'Collection: Rocky');
  assert.equal(collectionScreenTitle('', null, fmt), '');
});

test('details page: collection titles are still excluded from later rows', () => {
  const parts = [m(1), m(2), m(3)];
  assert.equal(hasCollection(parts), true);
  const seen = collectionSeenKeys(parts);
  assert.equal(seen.size, 3);
  assert.equal(collectionSeenKeys(null).size, 0);
});
