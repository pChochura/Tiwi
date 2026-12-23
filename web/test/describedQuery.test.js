import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

process.env.VITE_TMDB_API_KEY = 'test_api_key';
const { DESCRIBED_QUERY_LEXICON } = await import('../src/data/api/describedQueryLexicon.js');
const { describedFeeds, isDescriptive, parseDescribedQuery } = await import('../src/data/api/describedQuery.js');
const { searchTitles } = await import('../src/data/api/titleSearch.js');
const { clearFeedCaches } = await import('../src/data/api/tmdbClient.js');

const TODAY = '2026-12-23';

test('the lexicon is the same on Android', () => {
  const kotlin = readFileSync(
    new URL(
      '../../core/data/src/main/java/com/pointlessapps/filman/data/search/DescribedQueryLexicon.kt',
      import.meta.url,
    ),
    'utf8',
  );
  assert.equal(kotlin.split('"""')[1], DESCRIBED_QUERY_LEXICON);
});

test('a description becomes discover filters', () => {
  const query = parseDescribedQuery('Świąteczna komedia');
  assert.equal(query.unknown, '');
  const [movies, tv] = describedFeeds(query, TODAY);
  assert.deepEqual([movies.params.withGenres, movies.params.withKeywords], ['35', '207317']);
  assert.equal(tv.mediaType, 'TV');

  const series = parseDescribedQuery('najlepsze polskie seriale kryminalne z lat 90-tych');
  const feeds = describedFeeds(series, TODAY);
  assert.equal(feeds.length, 1);
  assert.deepEqual(
    { ...feeds[0].params },
    {
      withGenres: '80',
      withKeywords: null,
      withOriginCountry: 'PL',
      dateGte: '1990-01-01',
      dateLte: '1999-12-31',
      sortBy: 'rating',
      voteCountGte: 100,
    },
  );
  assert.equal(parseDescribedQuery('80s horror movies').fromYear, 1980);
});

test('longest phrase, several themes and genres series do not have', () => {
  assert.deepEqual(parseDescribedQuery('psychological thriller').themes, [[12565]]);
  assert.deepEqual(parseDescribedQuery('film o II wojnie światowej').themes, [[1956]]);
  const keywords = (text) => describedFeeds(parseDescribedQuery(text), TODAY).at(-1).params.withKeywords;
  assert.equal(keywords('filmy o zombie i psach'), '12377,15162');
  assert.equal(keywords('filmy o zombie'), '12377|186565');
  assert.equal(keywords('horror'), '315058');
});

test('titles are not descriptions', () => {
  assert.equal(parseDescribedQuery('Kevin sam w domu').unknown, 'kevin sam domu');
  assert.equal(parseDescribedQuery('A Christmas Carol').unknown, 'carol');
  for (const text of ['1917', 'The Best Movies', '']) assert.ok(!isDescriptive(parseDescribedQuery(text)), text);
});

test('one search returns titles, people and described titles', async () => {
  const originalFetch = globalThis.fetch;
  const title = (id, name) => ({ id, title: name, poster_path: '/p.jpg', media_type: 'movie' });
  let responses;
  globalThis.fetch = async (url) => {
    const { pathname } = new URL(url);
    const results = responses[pathname.replace('/3', '')];
    if (!results) throw new Error('unexpected failure');
    return { ok: true, status: 200, json: async () => ({ page: 1, total_pages: 2, results }) };
  };
  try {
    clearFeedCaches();
    responses = {
      '/search/multi': [title(1, 'Świąteczna komedia romantyczna')],
      '/discover/movie': [title(771, 'Kevin sam w domu')],
      '/discover/tv': [],
    };
    const comedy = await searchTitles('świąteczna komedia');
    assert.deepEqual(comedy.described.map((d) => [d.feed.mediaType, d.movies[0].url, d.hasMore]), [['MOVIE', 'movie_771', true]]);
    assert.equal(comedy.describedFirst, true);
    assert.deepEqual(comedy.people, []); // that request failed; the rest still shows
    assert.equal(comedy.errorMessage, null);

    responses = {
      '/search/multi': [title(2, 'Tom Hanks: The Nomad')],
      '/search/keyword': [{ id: 5, name: 'tom hanks fan' }],
      '/search/person': [
        { id: 31, name: 'Tom Hanks', profile_path: '/t.jpg', known_for_department: 'Acting' },
        { id: 32, name: 'Tom Hanks', profile_path: null, known_for_department: 'Acting' },
        { id: 33, name: 'Tom Hanks', profile_path: '/x.jpg', known_for_department: 'Lighting' },
      ],
    };
    const person = await searchTitles('tom hanks');
    assert.deepEqual(person.people.map((p) => [p.url, p.role]), [['31', 'ACTOR']]);
    assert.equal(person.peopleFirst, true);
    assert.deepEqual(person.described, []);
  } finally {
    globalThis.fetch = originalFetch;
    clearFeedCaches();
  }
});
