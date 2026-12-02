import test from 'node:test';
import assert from 'node:assert/strict';

test('getPersonalizedRecommendations excludes all favorites, filters low votes, caps per seed, and ignores abandoned progress', async () => {
  process.env.VITE_TMDB_API_KEY = 'test_api_key';
  const { favoritesStore } = await import('../src/data/local/favoritesStore.js');
  const { progressStore } = await import('../src/data/local/progressStore.js');
  const { getPersonalizedRecommendations } = await import('../src/data/api/recommendationManager.js');

  favoritesStore.set(
    Array.from({ length: 8 }, (_, idx) => ({
      url: `movie_${idx + 1}`,
      titlePl: `Fav ${idx + 1}`,
      posterUrl: `/p${idx + 1}.jpg`,
      isTvShow: false,
      genreIds: [28],
    })),
  );
  progressStore.set([
    {
      kind: 'InProgress',
      url: 'movie_50',
      parentUrl: 'movie_50',
      posterUrl: '/p50.jpg',
      titlePl: 'Abandoned',
      progressPercentage: 0.1,
      timestamp: Date.now(),
    },
  ]);

  const originalFetch = globalThis.fetch;
  const requestedUrls = [];
  globalThis.fetch = async (url) => {
    requestedUrls.push(String(url));
    if (String(url).includes('/discover/')) {
      return { ok: true, status: 200, json: async () => ({ page: 1, total_pages: 1, results: [] }) };
    }
    return {
      ok: true,
      status: 200,
      json: async () => ({
        page: 1,
        total_pages: 1,
        results: [
          { id: 7, title: 'Fav 7', poster_path: '/7.jpg', vote_count: 500, vote_average: 8.0 },
          { id: 301, title: 'Low Votes', poster_path: '/301.jpg', vote_count: 12, vote_average: 9.0 },
          { id: 401, title: 'Rec 1', poster_path: '/401.jpg', vote_count: 400, vote_average: 7.2 },
          { id: 402, title: 'Rec 2', poster_path: '/402.jpg', vote_count: 400, vote_average: 7.5 },
          { id: 403, title: 'Rec 3', poster_path: '/403.jpg', vote_count: 400, vote_average: 7.8 },
          { id: 404, title: 'Rec 4', poster_path: '/404.jpg', vote_count: 400, vote_average: 8.1 },
          { id: 405, title: 'Rec 5', poster_path: '/405.jpg', vote_count: 400, vote_average: 8.5 },
        ],
      }),
    };
  };

  try {
    const { movies } = await getPersonalizedRecommendations(1);
    assert.equal(requestedUrls.some((u) => u.includes('/movie/50/recommendations')), false);
    assert.equal(movies.some((m) => m.url === 'movie_7'), false);
    assert.equal(movies.some((m) => m.url === 'movie_301'), false);
    assert.equal(movies.length, 4);
    assert.equal(movies[0].url, 'movie_404');
  } finally {
    globalThis.fetch = originalFetch;
    favoritesStore.set([]);
    progressStore.set([]);
  }
});

test('getMediaDetails loads collectionMovies only when collection has more than 1 movie', async () => {
  process.env.VITE_TMDB_API_KEY = 'test_api_key';
  const { getMediaDetails, clearMediaDetailsCache } = await import('../src/data/api/tmdbClient.js');
  clearMediaDetailsCache();

  const originalFetch = globalThis.fetch;
  globalThis.fetch = async (url) => {
    const u = String(url);
    if (u.includes('/collection/900')) {
      return {
        ok: true,
        status: 200,
        json: async () => ({
          id: 900,
          parts: [
            { id: 102, title: 'Part 2', poster_path: '/2.jpg', release_date: '2022-01-01', vote_average: 7.5 },
            { id: 101, title: 'Part 1', poster_path: '/1.jpg', release_date: '2020-01-01', vote_average: 8.0 },
          ],
        }),
      };
    }
    if (u.includes('/collection/901')) {
      return {
        ok: true,
        status: 200,
        json: async () => ({
          id: 901,
          parts: [{ id: 103, title: 'Solo Part', poster_path: '/3.jpg', release_date: '2021-01-01' }],
        }),
      };
    }
    if (u.includes('/movie/101')) {
      return {
        ok: true,
        status: 200,
        json: async () => ({
          id: 101,
          title: 'Part 1',
          belongs_to_collection: { id: 900 },
        }),
      };
    }
    return {
      ok: true,
      status: 200,
      json: async () => ({
        id: 103,
        title: 'Solo Part',
        belongs_to_collection: { id: 901 },
      }),
    };
  };

  try {
    const multi = await getMediaDetails({ url: 'movie_101', isTvShow: false });
    assert.deepEqual(
      multi.collectionMovies.map((m) => m.url),
      ['movie_101', 'movie_102'],
    );

    const single = await getMediaDetails({ url: 'movie_103', isTvShow: false });
    assert.deepEqual(single.collectionMovies, []);
  } finally {
    globalThis.fetch = originalFetch;
    clearMediaDetailsCache();
  }
});
