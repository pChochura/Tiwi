import { canonicalUrl, getParentKey } from '../models/mediaRef.js';
import { buildSeenSet } from './excludeSeen.js';
import { distinctBySeries, isSampled } from '../local/continueWatchingMapper.js';
import { isPromptSnoozed } from '../local/promptStateStore.js';

// Decides which prompt cards ("Did you like X?", "Finish what you started", "What do you think
// about this one?", "Surprise me") appear on Home and where. Pure: stores and an rng in, plain
// descriptors out. The Android client mirrors this file (HomeSectionPlanner.kt).

export const PromptType = {
  DID_YOU_LIKE: 'did_you_like',
  FINISH_STARTED: 'finish_started',
  WHAT_THINK: 'what_think',
  SURPRISE: 'surprise',
};

const DAY_MS = 24 * 60 * 60 * 1000;
export const DID_YOU_LIKE_WINDOW_MS = 14 * DAY_MS;
export const FINISH_MIN_IDLE_MS = 3 * DAY_MS;
export const FINISH_MAX_IDLE_MS = 180 * DAY_MS;
export const FINISH_MIN_PROGRESS = 0.05;
export const FINISH_MAX_PROGRESS = 0.85;
/** Important cards (did you like / finish) shown right below the hero. */
export const MAX_PINNED_IMPORTANT = 1;
/** Prompt cards mixed between the rows while scrolling. */
export const MAX_INLINE_PROMPTS = 4;
/** First inline card goes after row index 1; then every INLINE_ROW_SPACING rows. */
export const FIRST_INLINE_AFTER_ROW = 1;
export const INLINE_ROW_SPACING = 3;
export const SURPRISE_MIN_VOTES = 200;
const TOP_GENRES = 3;

function subjectKey(item) {
  return item.parentUrl || item.url;
}

function isBlocked(urls, dislikedKeys) {
  if (!dislikedKeys || dislikedKeys.size === 0) return false;
  return urls.some((u) => u && dislikedKeys.has(getParentKey(u)));
}

function isFavoriteSubject(favorites, key) {
  const canon = canonicalUrl(key);
  return favorites.some((f) => canonicalUrl(f.url) === canon);
}

function isSeries(item) {
  return Boolean(item.parentUrl) && item.parentUrl !== item.url;
}

function toSubject(item) {
  const series = isSeries(item);
  return {
    url: subjectKey(item),
    isTvShow: series,
    titlePl: (series ? item.seriesTitle : null) || item.titlePl,
    posterUrl: item.posterUrl,
  };
}

/** Titles finished recently (a movie, or the last episode of a series). Newest first. */
export function planDidYouLike({ now, progress, favorites, dislikedKeys, promptState }) {
  const out = [];
  const seen = new Set();
  for (const item of progress) {
    if (item.kind !== 'Watched') continue;
    if (now - (item.timestamp || 0) > DID_YOU_LIKE_WINDOW_MS) continue;
    if (isSeries(item) && item.hasNextEpisode) continue;
    const subject = toSubject(item);
    if (seen.has(subject.url)) continue;
    if (isBlocked([subject.url, item.url], dislikedKeys)) continue;
    if (isFavoriteSubject(favorites, subject.url)) continue;
    if (isPromptSnoozed(promptState, PromptType.DID_YOU_LIKE, subject.url, now)) continue;
    seen.add(subject.url);
    out.push({
      type: PromptType.DID_YOU_LIKE,
      id: `${PromptType.DID_YOU_LIKE}:${subject.url}`,
      item: subject,
      daysAgo: Math.max(0, Math.floor((now - (item.timestamp || 0)) / DAY_MS)),
      timestamp: item.timestamp || 0,
    });
  }
  return out.sort((a, b) => b.timestamp - a.timestamp);
}

/** Started but dropped for a few days. One entry per series. Newest first. */
export function planFinishStarted({ now, progress, dislikedKeys, promptState }) {
  const out = [];
  for (const item of distinctBySeries(progress)) {
    if (item.kind !== 'InProgress') continue;
    if (isSampled(item, progress)) continue;
    const pct = item.progressPercentage || 0;
    if (pct < FINISH_MIN_PROGRESS || pct > FINISH_MAX_PROGRESS) continue;
    const idle = now - (item.timestamp || 0);
    if (idle < FINISH_MIN_IDLE_MS || idle > FINISH_MAX_IDLE_MS) continue;
    const subject = toSubject(item);
    if (isBlocked([subject.url, item.url], dislikedKeys)) continue;
    if (isPromptSnoozed(promptState, PromptType.FINISH_STARTED, subject.url, now)) continue;
    out.push({
      type: PromptType.FINISH_STARTED,
      id: `${PromptType.FINISH_STARTED}:${subject.url}`,
      item: subject,
      progressItem: item,
      percent: Math.round(pct * 100),
      season: isSeries(item) ? item.season : null,
      episode: isSeries(item) ? item.episode : null,
      timestamp: item.timestamp || 0,
    });
  }
  return out.sort((a, b) => b.timestamp - a.timestamp);
}

/** The ids of the genres the user leans towards, most frequent first. */
export function topGenreIds(favorites = [], watchlist = []) {
  const counts = new Map();
  for (const fav of favorites) {
    for (const gid of fav.genreIds || []) counts.set(gid, (counts.get(gid) || 0) + 2);
  }
  for (const item of watchlist) {
    for (const gid of item.genreIds || []) counts.set(gid, (counts.get(gid) || 0) + 1);
  }
  return [...counts.entries()]
    .sort((a, b) => b[1] - a[1] || a[0] - b[0])
    .slice(0, TOP_GENRES)
    .map(([gid]) => gid);
}

function genreOverlap(item, genres) {
  if (genres.length === 0) return 0;
  const own = item.genreIds || [];
  return genres.filter((g) => own.includes(g)).length;
}

function usableCandidates(candidates, { library, dislikedKeys, exclude = new Set() }) {
  const seen = buildSeenSet(library);
  const urls = new Set();
  const out = [];
  for (const item of candidates || []) {
    if (!item?.url || !item.posterUrl || urls.has(item.url)) continue;
    const canon = canonicalUrl(item.url);
    if (seen.has(canon) || exclude.has(canon)) continue;
    if (isBlocked([item.url], dislikedKeys)) continue;
    urls.add(item.url);
    out.push(item);
  }
  return out;
}

/** Weighted draw without replacement; weight = 1 + 2 * matching top genres. */
function drawWeighted(items, count, genres, rng) {
  const pool = items.map((item) => ({ item, weight: 1 + 2 * genreOverlap(item, genres) }));
  const picked = [];
  while (picked.length < count && pool.length > 0) {
    const total = pool.reduce((sum, e) => sum + e.weight, 0);
    let roll = rng() * total;
    let idx = 0;
    while (idx < pool.length - 1 && roll >= pool[idx].weight) {
      roll -= pool[idx].weight;
      idx += 1;
    }
    picked.push(pool[idx].item);
    pool.splice(idx, 1);
  }
  return picked;
}

/** Unseen titles from the loaded rows, leaning towards the user's favorite genres. */
export function planWhatThink({
  candidates,
  favorites,
  watchlist,
  progress,
  dislikedKeys,
  rng,
  count,
  exclude,
}) {
  if (count <= 0) return [];
  const library = { favorites, watchlist, progress };
  const pool = usableCandidates(candidates, { library, dislikedKeys, exclude });
  const genres = topGenreIds(favorites, watchlist);
  return drawWeighted(pool, count, genres, rng).map((item) => ({
    type: PromptType.WHAT_THINK,
    id: `${PromptType.WHAT_THINK}:${item.url}`,
    item,
  }));
}

/**
 * Picks the title behind "Surprise me": 70% from the user's top genres, 20% from other genres,
 * 10% anything. Unseen, not disliked, and (when the count is known) with enough votes.
 */
export function pickSurprise({
  pool,
  favorites = [],
  watchlist = [],
  progress = [],
  dislikedKeys,
  rng,
  minVotes = SURPRISE_MIN_VOTES,
}) {
  const library = { favorites, watchlist, progress };
  let usable = usableCandidates(pool, { library, dislikedKeys });
  usable = usable.filter((m) => m.voteCount == null || m.voteCount >= minVotes);
  if (usable.length === 0) return null;

  const genres = topGenreIds(favorites, watchlist);
  const liked = usable.filter((m) => genreOverlap(m, genres) > 0);
  const other = usable.filter((m) => genreOverlap(m, genres) === 0);
  const roll = rng();
  let source = usable;
  if (genres.length > 0) {
    if (roll < 0.7 && liked.length > 0) source = liked;
    else if (roll < 0.9 && other.length > 0) source = other;
  }
  return source[Math.floor(rng() * source.length)];
}

/** Row indexes (zero-based, among the rows the plan covers) after which an inline card goes. */
export function inlineSlots(count) {
  return Array.from({ length: count }, (_, i) => FIRST_INLINE_AFTER_ROW + i * INLINE_ROW_SPACING);
}

/**
 * @returns {{ pinned: object[], inline: object[] }} `pinned` goes right below the hero: one
 * important card, or "Surprise me" once there are none left. `inline` cards carry `afterRow`, the
 * index of the row they follow. While an important card holds the pinned slot, "Surprise me"
 * takes the inline slot after the last question card, so the questions keep their count and
 * spacing. "Surprise me" is always shown.
 *
 * `previous` is the plan on screen. Its "what do you think" cards that are still valid keep their
 * place; only answered or no longer valid ones get a new title, drawn into the same place. So
 * dismissing one card never reshuffles the others, and focus can move to the card that took its
 * place.
 */
export function planHomePrompts({
  now = Date.now(),
  progress = [],
  favorites = [],
  watchlist = [],
  dislikedKeys = new Set(),
  promptState = null,
  candidates = [],
  rng,
  previous = null,
}) {
  const important = [
    ...planDidYouLike({ now, progress, favorites, dislikedKeys, promptState }),
    ...planFinishStarted({ now, progress, dislikedKeys, promptState }),
  ];
  const pinnedImportant = important.slice(0, MAX_PINNED_IMPORTANT);
  const overflow = important.slice(MAX_PINNED_IMPORTANT);

  const exclude = new Set(important.map((p) => canonicalUrl(p.item.url)));
  const thinkCount = Math.max(0, MAX_INLINE_PROMPTS - overflow.length);
  const library = { favorites, watchlist, progress };
  const kept = (previous?.inline || [])
    .filter((p) => p.type === PromptType.WHAT_THINK)
    .slice(0, thinkCount)
    .map((p) =>
      p.item && usableCandidates([p.item], { library, dislikedKeys, exclude }).length > 0
        ? p
        : null,
    );
  const keptUrls = kept.filter(Boolean).map((p) => canonicalUrl(p.item.url));
  const fresh = planWhatThink({
    candidates,
    favorites,
    watchlist,
    progress,
    dislikedKeys,
    rng,
    count: thinkCount - keptUrls.length,
    exclude: new Set([...exclude, ...keptUrls]),
  });
  // Kept cards stay at their index; freed indexes, then new ones, take fresh titles.
  const think = [...kept.map((p) => p || fresh.shift() || null), ...fresh]
    .filter(Boolean)
    .slice(0, thinkCount);

  // Alternate leftovers and "what do you think" so two cards of one type never sit side by side.
  const mixed = [];
  const a = [...overflow];
  const b = [...think];
  let fromOverflow = true;
  while ((a.length > 0 || b.length > 0) && mixed.length < MAX_INLINE_PROMPTS) {
    const source = (fromOverflow && a.length > 0) || b.length === 0 ? a : b;
    mixed.push(source.shift());
    fromOverflow = !fromOverflow;
  }
  const surprise = { type: PromptType.SURPRISE, id: PromptType.SURPRISE, item: null };
  const placeInline = (cards) => {
    const slots = inlineSlots(cards.length);
    return cards.map((p, i) => ({ ...p, afterRow: slots[i] }));
  };
  if (pinnedImportant.length === 0) return { pinned: [surprise], inline: placeInline(mixed) };
  return { pinned: pinnedImportant, inline: placeInline([...mixed, surprise]) };
}
