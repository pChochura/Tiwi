import { TmdbFeed, fetchFeedPage } from './tmdbClient.js';
import { randomPage, pickOne, seededShuffle } from './rowRandom.js';
import { topGenreIds, pickSurprise, PromptScope, acceptsLibrary } from './homeSectionPlanner.js';

/** Genres of the opened title a biased pool is drawn from. */
export const MAX_BIASED_GENRES = 2;

/** The kinds of title (TMDB media types) a screen covers. */
function mediaTypesOf(scope) {
  if (scope === PromptScope.MOVIES) return ['MOVIE'];
  if (scope === PromptScope.TV_SHOWS) return ['TV'];
  return ['MOVIE', 'TV'];
}

/**
 * Titles "Surprise me" (or a mood button) can pick from. By default: random pages of a
 * taste-matched genre (when the user has favorites), random pages of popular titles of the
 * screen's kind, plus whatever the screen already loaded. With a `mood`: random pages of that
 * mood's genre, for the movies and/or series the `scope` covers. Mirrors SurprisePool.kt.
 */
export async function loadSurprisePool({
  favorites,
  watchlist,
  rng,
  extra = [],
  scope = PromptScope.HOME,
  mood = null,
  genreIds = [],
  fetchPage = fetchFeedPage,
}) {
  const mediaTypes = mediaTypesOf(scope);
  const requests = [];
  const wantedGenres = [...new Set((genreIds || []).filter((id) => Number.isFinite(id)))];
  if (!mood && wantedGenres.length > 0) {
    // Details screen: random pages of up to MAX_BIASED_GENRES of the opened title's genres.
    for (const mediaType of mediaTypes) {
      for (const genreId of seededShuffle(wantedGenres, rng).slice(0, MAX_BIASED_GENRES)) {
        requests.push(
          fetchPage({ type: TmdbFeed.DISCOVER_BY_GENRE, mediaType, genreId }, randomPage(rng, 5)),
        );
      }
    }
  } else if (mood) {
    for (const mediaType of mediaTypes) {
      const genreId = mediaType === 'MOVIE' ? mood.movieGenreId : mood.tvGenreId;
      const feed = { type: TmdbFeed.DISCOVER_BY_GENRE, mediaType, genreId };
      requests.push(fetchPage(feed, randomPage(rng, 8)), fetchPage(feed, randomPage(rng, 8)));
    }
  } else if (scope === PromptScope.KIDS) {
    requests.push(
      fetchPage(TmdbFeed.KIDS_POPULAR_MOVIES, randomPage(rng, 5)),
      fetchPage(TmdbFeed.KIDS_TV_SHOWS, randomPage(rng, 5)),
      fetchPage(TmdbFeed.KIDS_TOP_RATED_FAMILY, randomPage(rng, 5)),
    );
  } else {
    if (mediaTypes.includes('MOVIE')) {
      requests.push(fetchPage(TmdbFeed.MOVIES_POPULAR, randomPage(rng, 20)));
    }
    if (mediaTypes.includes('TV')) {
      requests.push(fetchPage(TmdbFeed.TV_POPULAR, randomPage(rng, 10)));
    }
    const genreId = pickOne(topGenreIds(favorites, watchlist), rng);
    if (genreId != null) {
      const mediaType = mediaTypes.length === 1 ? mediaTypes[0] : rng() < 0.7 ? 'MOVIE' : 'TV';
      requests.push(
        fetchPage({ type: TmdbFeed.DISCOVER_BY_GENRE, mediaType, genreId }, randomPage(rng, 5)),
      );
    }
  }
  // A failed page only shrinks the pool.
  const settled = await Promise.allSettled(requests);
  const pool = [...extra];
  for (const res of settled) {
    if (res.status === 'fulfilled') pool.push(...(res.value?.movies || []));
  }
  return pool.filter(
    (item) =>
      acceptsLibrary(scope, item) ||
      (scope === PromptScope.KIDS && (item.genreIds || []).length === 0),
  );
}

/** Fetches a pool and picks one title; null when nothing usable came back. */
export async function chooseSurpriseTitle({
  favorites,
  watchlist,
  progress,
  dislikedKeys,
  rng,
  extra,
  scope = PromptScope.HOME,
  mood = null,
  genreIds = [],
  fetchPage,
}) {
  const pool = await loadSurprisePool({
    favorites,
    watchlist,
    rng,
    extra,
    scope,
    mood,
    genreIds,
    fetchPage,
  });
  const pick = pickSurprise({ pool, favorites, watchlist, progress, dislikedKeys, rng });
  if (pick || !(genreIds || []).length || mood) return pick;
  // The genres gave nothing usable: fall back to the plain pool.
  return chooseSurpriseTitle({
    favorites,
    watchlist,
    progress,
    dislikedKeys,
    rng,
    extra,
    scope,
    fetchPage,
  });
}
