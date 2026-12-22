import { parseMediaRef } from '../data/models/mediaRef.js';
import { analytics } from './analytics.js';

// Analytics event names. Keep in sync with Android's `AnalyticsEvent` (core:data, data/telemetry/Analytics.kt).
export const AnalyticsEvent = Object.freeze({
  // Session
  APP_OPEN: 'app_open',
  APP_FOREGROUND: 'app_foreground',
  APP_BACKGROUND: 'app_background',

  // Browsing and generated sections
  ROW_GENERATED: 'row_generated',
  ROWS_EXHAUSTED: 'rows_exhausted',
  ROW_GENERATION_FAILED: 'row_generation_failed',
  ROW_PAGE_LOADED: 'row_page_loaded',
  ROW_ITEM_OPENED: 'row_item_opened',
  DONT_RECOMMEND: 'dont_recommend',
  CATEGORY_OPENED: 'category_opened',

  // Details, search, library
  DETAILS_OPENED: 'details_opened',
  SEARCH_PERFORMED: 'search_performed',
  FAVORITE_ADDED: 'favorite_added',
  FAVORITE_REMOVED: 'favorite_removed',
  WATCHLIST_ADDED: 'watchlist_added',
  WATCHLIST_REMOVED: 'watchlist_removed',
  HISTORY_ITEM_REMOVED: 'history_item_removed',

  // Playback
  PLAY_STARTED: 'play_started',
  PLAY_PROGRESS: 'play_progress',
  PLAY_COMPLETED: 'play_completed',
  PLAY_FAILED: 'play_failed',
  SOURCE_SWITCHED: 'source_switched',
  NEXT_EPISODE_PLAYED: 'next_episode_played',
  SUBTITLES_SELECTED: 'subtitles_selected',
  LEKTOR_TOGGLED: 'lektor_toggled',

  // Account and devices
  LOGIN_SUCCESS: 'login_success',
  LOGIN_FAILED: 'login_failed',
  LOGOUT: 'logout',
  ONBOARDING_STARTED: 'onboarding_started',
  ONBOARDING_COMPLETED: 'onboarding_completed',
  ONBOARDING_SKIPPED: 'onboarding_skipped',
  DEVICE_PAIRED: 'device_paired',

  // Offline downloads (web only for now)
  DOWNLOAD_STARTED: 'download_started',
  DOWNLOAD_COMPLETED: 'download_completed',
  DOWNLOAD_FAILED: 'download_failed',
  DOWNLOAD_REMOVED: 'download_removed',
  OFFLINE_PLAY_STARTED: 'offline_play_started',

  // Trailer feed (web on mobile viewports only)
  DISCOVER_OPENED: 'discover_opened',
  DISCOVER_CLOSED: 'discover_closed',
  TRAILER_FAILED: 'trailer_failed',

  // Other
  SETTING_CHANGED: 'setting_changed',
  SCREENSAVER_SHOWN: 'screensaver_shown',
});

/** Playback milestones reported once per title as `play_progress`. */
export const PLAY_PROGRESS_MILESTONES = [25, 50, 75, 90];

/** The highest milestone reached at `percent` that is above `lastReported`, or null. */
export function nextPlayMilestone(percent, lastReported) {
  let hit = null;
  for (const m of PLAY_PROGRESS_MILESTONES) if (m > lastReported && m <= percent) hit = m;
  return hit;
}

/**
 * `content_type` (`movie`, `show`, `episode`) and `content_id` (the public TMDB key, e.g. `movie_603`;
 * episodes report their show). Empty for urls that are not TMDB references.
 */
export function contentData(url, isTvShowHint = null) {
  const ref = parseMediaRef(url, isTvShowHint);
  if (!ref) return {};
  return {
    content_type: ref.isEpisode ? 'episode' : ref.isTvShow ? 'show' : 'movie',
    content_id: ref.parentKey,
  };
}

/** Records where a title was opened from. `source` is e.g. `{ source: 'featured' }` or a row description. */
export function trackItemOpened(screen, item, source) {
  if (!item) return;
  analytics.track(AnalyticsEvent.ROW_ITEM_OPENED, {
    screen,
    ...(source || { source: 'unknown' }),
    ...contentData(item.url, item.isTvShow),
  });
}
