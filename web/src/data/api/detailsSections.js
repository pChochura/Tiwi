import { canonicalUrl } from '../models/mediaRef.js';
import { MARK_AS_WATCHED_PROGRESS_THRESHOLD } from '../local/progressStore.js';
import { isPromptSnoozed } from '../local/promptStateStore.js';
import { DISMISSED_KEY, PromptType } from './homeSectionPlanner.js';

/** Pure rules of the extra sections of the details screen. Mirrors DetailsItemsBuilder.kt. */

/** Recommendations become a spotlight slideshow when this many of them have a backdrop. */
export const SPOTLIGHT_MIN_BACKDROPS = 3;
export const SPOTLIGHT_MAX_SLIDES = 6;
export const MAX_ROW_ITEMS = 12;
export const MIN_DIRECTOR_TITLES = 4;
export const DID_YOU_LIKE_MIN_PROGRESS = 0.5;
export const COLLAGE_BACKDROPS = 4;

const keyOf = (item) => canonicalUrl(item.url, item.isTvShow);

/** Whether the title (a series: the series progress) counts as watched. */
export function isFinished(progress) {
  return (progress ?? 0) >= MARK_AS_WATCHED_PROGRESS_THRESHOLD;
}

/** Title of the "similar" row: "Because you watched this" once the title is finished. */
export function similarRowTitle(progress, { becauseWatched, similar }) {
  return isFinished(progress) ? becauseWatched : similar;
}

/** Slides of the recommendations spotlight, or null when the poster row stays. */
export function spotlightSlides(recommendations) {
  const withBackdrop = (recommendations || []).filter((m) => m?.backgroundUrl);
  if (withBackdrop.length < SPOTLIGHT_MIN_BACKDROPS) return null;
  return withBackdrop.slice(0, SPOTLIGHT_MAX_SLIDES);
}

/** The collection only gets its banner and row with more than one title. */
export function hasCollection(parts) {
  return (parts || []).length > 1;
}

/** Canonical keys of the collection titles: later rows of the details page leave them out. */
export function collectionSeenKeys(parts) {
  return new Set((parts || []).map((p) => canonicalUrl(p.url)));
}

/** The part after the one being viewed, else the first other part; null when there is none. */
export function nextCollectionPart(parts, currentUrl) {
  const list = parts || [];
  const current = canonicalUrl(currentUrl);
  const index = list.findIndex((p) => canonicalUrl(p.url) === current);
  if (index >= 0 && index + 1 < list.length) return list[index + 1];
  return list.find((p) => canonicalUrl(p.url) !== current) || null;
}

/** First cast member with the given role (ACTOR or DIRECTOR), in the order of the credits. */
export function firstWithRole(people, role) {
  return (people || []).find((p) => p?.role === role) || null;
}

/** Titles without the current one and without `seen`, at most `max`. */
export function trimRow(items, currentUrl, { seen = new Set(), max = MAX_ROW_ITEMS } = {}) {
  const current = canonicalUrl(currentUrl);
  const out = [];
  const own = new Set();
  for (const item of items || []) {
    if (!item?.url) continue;
    const key = keyOf(item);
    if (key === current || seen.has(key) || own.has(key)) continue;
    own.add(key);
    out.push(item);
    if (out.length >= max) break;
  }
  return out;
}

/** The director's row: only worth showing with at least MIN_DIRECTOR_TITLES other titles. */
export function directorRow(items, currentUrl, seen) {
  const row = trimRow(items, currentUrl, { seen });
  return row.length >= MIN_DIRECTOR_TITLES ? row : [];
}

/**
 * Whether the "Did you like it?" card shows: the title is at least half watched, not a favorite,
 * not disliked and neither the question nor a dismissal is snoozed for it.
 */
export function shouldAskDidYouLike({
  progress,
  isFavorite,
  isDisliked,
  promptState,
  url,
  now = Date.now(),
}) {
  if ((progress ?? 0) < DID_YOU_LIKE_MIN_PROGRESS) return false;
  if (isFavorite || isDisliked) return false;
  const key = canonicalUrl(url);
  return (
    !isPromptSnoozed(promptState, PromptType.DID_YOU_LIKE, key, now) &&
    !isPromptSnoozed(promptState, DISMISSED_KEY, key, now)
  );
}

/** Stable backdrops for the "Can't decide?" collage: the first distinct ones, in page order. */
export function collageBackdrops(lists, count = COLLAGE_BACKDROPS) {
  const urls = [];
  for (const list of lists) {
    for (const item of list || []) {
      if (item?.backgroundUrl && !urls.includes(item.backgroundUrl)) urls.push(item.backgroundUrl);
    }
  }
  return urls.slice(0, count);
}

/** Pool the surprise falls back on besides discovery: what the page already loaded. */
export function surpriseExtraPool(lists, currentUrl) {
  return trimRow(lists.flat(), currentUrl, { max: Infinity });
}

/** Genres to bias the surprise by: the title's own, else those of the loaded titles. */
export function surpriseGenres(genreIds, loaded) {
  if ((genreIds || []).length > 0) return genreIds;
  const counts = new Map();
  for (const item of loaded || []) {
    for (const id of item.genreIds || []) counts.set(id, (counts.get(id) || 0) + 1);
  }
  return [...counts.entries()].sort((a, b) => b[1] - a[1]).map(([id]) => id).slice(0, 4);
}

const CAST_GROUPS = [
  ['DIRECTOR', 'common_director'],
  ['WRITER', 'common_writer'],
  ['ACTOR', 'common_cast'],
];

/**
 * Cast & crew as ONE ordered list: directors, writers, then cast. Each item has a `pill`
 * (string key of the group, only on the first of each non-empty group) and a `subtitle`
 * (the crew role key, or the character name for actors). `label` maps a string key to text.
 */
export function castAndCrewItems(people, label = (k) => k) {
  const list = (people || []).filter(Boolean);
  const out = [];
  for (const [role, key] of CAST_GROUPS) {
    const group = list.filter((p) => (role === 'ACTOR' ? p.role !== 'DIRECTOR' && p.role !== 'WRITER' : p.role === role));
    group.forEach((person, i) => {
      out.push({
        person,
        pill: i === 0 ? label(key) : null,
        subtitle: role === 'ACTOR' ? person.character?.trim() || null : label(key),
      });
    });
  }
  return out;
}

/** Up to two uppercase initials from the first letters of the first two words. */
export function personInitials(name) {
  return String(name || '')
    .split(/\s+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((w) => Array.from(w)[0].toUpperCase())
    .join('');
}
