import { languageTag } from '../../i18n/locale.js';
import { isOfflineModeEnabled } from '../../featureFlags.js';

// Last successful Home catalog, kept in localStorage so Home can paint instantly on reload (and
// stay usable offline after a restart) while fresh data loads. Stored raw (before disliked/seen filtering); filtering happens at
// display time exactly as for fresh data.
export const HOME_SNAPSHOT_KEY = 'tiwi_home_snapshot';
export const HOME_SNAPSHOT_VERSION = 1;
export const HOME_SNAPSHOT_MAX_CHARS = 200_000;
const MAX_FEATURED = 10;

const KEPT_ITEM_FIELDS = [
  'url',
  'titlePl',
  'posterUrl',
  'backgroundUrl',
  'isTvShow',
  'tiwiRating',
  'filmanRating',
  'year',
  'detailsRequest',
  'logoUrl',
  'certification',
  'titleEn',
  'description',
  'imdbRating',
  'genreIds',
  'voteCount',
  'originalLanguage',
];

function slimItem(item) {
  const out = {};
  for (const k of KEPT_ITEM_FIELDS) {
    if (item[k] !== undefined) out[k] = item[k];
  }
  return out;
}

function slimSection(section, perSection) {
  return {
    titleKey: section.titleKey,
    feed: section.feed,
    page: section.page,
    hasMore: Boolean(section.hasMore),
    movies: (section.movies || []).slice(0, perSection).map(slimItem),
  };
}

/** Returns a JSON string no longer than maxChars (shrinking rows), or null if it cannot fit. */
export function serializeHomeSnapshot(
  { featuredItems = [], sections = [] },
  { language = languageTag(), maxChars = HOME_SNAPSHOT_MAX_CHARS, now = Date.now() } = {},
) {
  const featured = featuredItems.slice(0, MAX_FEATURED).map(slimItem);
  for (const perSection of [Infinity, 40, 20, 10, 5]) {
    const json = JSON.stringify({
      v: HOME_SNAPSHOT_VERSION,
      language,
      savedAt: now,
      featuredItems: featured,
      sections: sections.map((s) => slimSection(s, perSection)),
    });
    if (json.length <= maxChars) return json;
  }
  return null;
}

/** Parses a stored snapshot; null when missing, malformed, from another version or language. */
export function parseHomeSnapshot(raw, { language = languageTag() } = {}) {
  if (!raw) return null;
  try {
    const data = JSON.parse(raw);
    if (!data || data.v !== HOME_SNAPSHOT_VERSION || data.language !== language) return null;
    if (!Array.isArray(data.featuredItems) || !Array.isArray(data.sections)) return null;
    const sections = data.sections.filter(
      (s) => s && typeof s.titleKey === 'string' && Array.isArray(s.movies),
    );
    const featuredItems = data.featuredItems.filter((m) => m && typeof m.url === 'string');
    if (featuredItems.length === 0 && sections.length === 0) return null;
    return { featuredItems, sections, savedAt: Number(data.savedAt) || 0 };
  } catch {
    return null;
  }
}

function storage() {
  try {
    if (typeof window === 'undefined') return null;
    // Offline mode keeps it across restarts; otherwise it lasts for the session as before
    return isOfflineModeEnabled() ? window.localStorage : window.sessionStorage;
  } catch {
    return null;
  }
}

export function saveHomeSnapshot(catalog, options) {
  const store = storage();
  if (!store) return false;
  try {
    const json = serializeHomeSnapshot(catalog, options);
    if (json === null) {
      store.removeItem(HOME_SNAPSHOT_KEY);
      return false;
    }
    store.setItem(HOME_SNAPSHOT_KEY, json);
    return true;
  } catch {
    return false;
  }
}

export function loadHomeSnapshot(options) {
  const store = storage();
  if (!store) return null;
  try {
    return parseHomeSnapshot(store.getItem(HOME_SNAPSHOT_KEY), options);
  } catch {
    return null;
  }
}
