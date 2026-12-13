import { TmdbFeed, fetchFeedPage } from './tmdbClient.js';
import { randomPage, pickOne } from './rowRandom.js';
import { topGenreIds, pickSurprise } from './homeSectionPlanner.js';

/**
 * Titles "Surprise me" can pick from: random pages of a taste-matched genre (when the user has
 * favorites), plus random pages of popular movies and series, plus whatever Home already loaded.
 */
export async function loadSurprisePool({ favorites, watchlist, rng, extra = [], fetchPage = fetchFeedPage }) {
  const genreId = pickOne(topGenreIds(favorites, watchlist), rng);
  const requests = [
    fetchPage(TmdbFeed.MOVIES_POPULAR, randomPage(rng, 20)),
    fetchPage(TmdbFeed.TV_POPULAR, randomPage(rng, 10)),
  ];
  if (genreId != null) {
    const mediaType = rng() < 0.7 ? 'MOVIE' : 'TV';
    requests.push(
      fetchPage({ type: TmdbFeed.DISCOVER_BY_GENRE, mediaType, genreId }, randomPage(rng, 5)),
    );
  }
  const settled = await Promise.allSettled(requests);
  const pool = [...extra];
  for (const res of settled) {
    if (res.status === 'fulfilled') pool.push(...(res.value?.movies || []));
  }
  return pool;
}

/** Fetches a pool and picks one title; null when nothing usable came back. */
export async function chooseSurpriseTitle({ favorites, watchlist, progress, dislikedKeys, rng, extra, fetchPage }) {
  const pool = await loadSurprisePool({ favorites, watchlist, rng, extra, fetchPage });
  return pickSurprise({ pool, favorites, watchlist, progress, dislikedKeys, rng });
}
