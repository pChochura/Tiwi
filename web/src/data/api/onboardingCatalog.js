import { TmdbFeed } from './tmdbClient.js';
import { RECENTLY_FINISHED_WINDOW_MS } from '../local/continueWatchingMapper.js';
import { favoritesStore, toggleFavorite } from '../local/favoritesStore.js';
import { saveProgressItem, toWatchedProgressItem } from '../local/progressStore.js';

const DAY_MS = 24 * 60 * 60 * 1000;
// Titles picked during onboarding are history, not recent activity: stamp them just outside the
// "recently finished" window so they do not show up in Continue Watching or rewatch prompts.
export const ONBOARDING_BACKDATE_MS = RECENTLY_FINISHED_WINDOW_MS + DAY_MS;

const discover = (mediaType, withGenres, sortBy = 'popularity') => ({
  type: TmdbFeed.DISCOVER,
  mediaType,
  params: { withGenres, sortBy, voteCountGte: 200 },
});

/** Rows of the picker, in display order. `titleKey` is an i18n key. */
export const ONBOARDING_ROWS = [
  { id: 'trending', titleKey: 'onboarding_row_trending', feed: TmdbFeed.TRENDING_ALL_DAY },
  { id: 'popular_movies', titleKey: 'onboarding_row_popular_movies', feed: TmdbFeed.MOVIES_POPULAR },
  { id: 'popular_tv', titleKey: 'onboarding_row_popular_tv', feed: TmdbFeed.TV_POPULAR },
  { id: 'top_movies', titleKey: 'onboarding_row_top_movies', feed: TmdbFeed.MOVIES_TOP_RATED },
  { id: 'top_tv', titleKey: 'onboarding_row_top_tv', feed: TmdbFeed.TV_TOP_RATED },
  { id: 'action', titleKey: 'onboarding_row_action', feed: discover('MOVIE', '28') },
  { id: 'comedy', titleKey: 'onboarding_row_comedy', feed: discover('MOVIE', '35') },
  { id: 'drama', titleKey: 'onboarding_row_drama', feed: discover('MOVIE', '18') },
  { id: 'scifi', titleKey: 'onboarding_row_scifi', feed: discover('MOVIE', '878') },
  { id: 'horror', titleKey: 'onboarding_row_horror', feed: discover('MOVIE', '27') },
  { id: 'crime_tv', titleKey: 'onboarding_row_crime_tv', feed: discover('TV', '80') },
  { id: 'animation', titleKey: 'onboarding_row_animation', feed: discover('MOVIE', '16') },
  { id: 'family', titleKey: 'onboarding_row_family', feed: TmdbFeed.KIDS_POPULAR_MOVIES },
];

/**
 * Drops titles that already appeared in an earlier row (so each title can be picked in one place
 * only) and rows left without titles. [rows]: [{ id, titleKey, items }].
 */
export function dedupeRows(rows, maxPerRow = 20) {
  const seen = new Set();
  const out = [];
  for (const row of rows) {
    const items = [];
    for (const item of row.items || []) {
      if (!item?.url || seen.has(item.url)) continue;
      seen.add(item.url);
      items.push(item);
      if (items.length >= maxPerRow) break;
    }
    if (items.length > 0) out.push({ ...row, items });
  }
  return out;
}

/** Poster urls for the animated collage, spread across rows so genres mix. */
export function collagePosters(rows, limit = 36) {
  const out = [];
  const seen = new Set();
  for (let i = 0; out.length < limit; i += 1) {
    let any = false;
    for (const row of rows) {
      const item = row.items?.[i];
      if (!item) continue;
      any = true;
      if (item.posterUrl && !seen.has(item.posterUrl)) {
        seen.add(item.posterUrl);
        out.push(item.posterUrl);
        if (out.length >= limit) break;
      }
    }
    if (!any) break;
  }
  return out;
}

/**
 * Saves the picks: [watched] become Watched history entries (movies at 100%, shows at show level),
 * [liked] are added to favorites. Both are lists of catalog items.
 */
export function applyOnboardingSelection({ watched = [], liked = [] }, now = Date.now()) {
  for (const item of watched) {
    saveProgressItem({
      ...toWatchedProgressItem(item),
      timestamp: now - ONBOARDING_BACKDATE_MS,
    });
  }
  for (const item of liked) {
    const already = favoritesStore.get().some((m) => m.url === item.url);
    if (!already) toggleFavorite(item);
  }
}
