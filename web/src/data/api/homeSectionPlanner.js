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

/**
 * Prompt-state key of titles hidden with a card's close button. Such a title gets no prompt card
 * of any type until the snooze ends; it is not disliked, so rows still show it.
 */
export const DISMISSED_KEY = 'dismissed';

/** Weight of a title shown on the previous visit, against 1 for the others. */
const SHOWN_BEFORE_WEIGHT = 0.2;

/** Canonical urls of the titles dismissed with a card's close button. */
export function dismissedUrls(promptState, now) {
  return new Set(
    (promptState?.entries || [])
      .filter((e) => e.type === DISMISSED_KEY && e.until > now)
      .map((e) => canonicalUrl(e.url)),
  );
}

/** Canonical urls of the titles the cards of `plan` are about. */
export function titlesOf(plan) {
  if (!plan) return new Set();
  return new Set(
    [...plan.pinned, ...plan.inline]
      .filter((p) => p.item?.url)
      .map((p) => canonicalUrl(p.item.url)),
  );
}

/** Index drawn with probability proportional to its weight. */
function pickWeighted(weights, rng) {
  let roll = rng() * weights.reduce((sum, w) => sum + w, 0);
  for (let i = 0; i < weights.length; i += 1) {
    if (roll < weights[i]) return i;
    roll -= weights[i];
  }
  return weights.length - 1;
}

/**
 * Random order, leaning towards recent cards (weight 1 + days left in a two week window) and away
 * from titles in `shownBefore`. So the card below the hero varies between visits.
 */
function shuffleImportant(cards, now, shownBefore, rng) {
  const pool = cards.map((card) => {
    const ageDays = Math.max(0, Math.floor((now - (card.timestamp || 0)) / DAY_MS));
    const recency = 1 + Math.max(0, 14 - ageDays);
    const repeat = shownBefore.has(canonicalUrl(card.item.url)) ? SHOWN_BEFORE_WEIGHT : 1;
    return { card, weight: recency * repeat };
  });
  const out = [];
  while (pool.length > 0) {
    const [e] = pool.splice(
      pickWeighted(
        pool.map((p) => p.weight),
        rng,
      ),
      1,
    );
    out.push(e.card);
  }
  return out;
}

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

/**
 * The movie, or the whole series of an episode, a card is about. `known` (canonical url to title,
 * from the loaded rows, favorites and watchlist) supplies the full title, poster and backdrop when
 * it has the title; the progress entry only knows the episode.
 */
function toSubject(item, known = new Map()) {
  const series = isSeries(item);
  const url = subjectKey(item);
  const match = known.get(canonicalUrl(url));
  if (match) return { ...match, url, isTvShow: series || Boolean(match.isTvShow) };
  return {
    url,
    isTvShow: series,
    titlePl: (series ? item.seriesTitle : null) || item.titlePl,
    posterUrl: item.posterUrl,
  };
}

function knownTitles(titles = []) {
  const map = new Map();
  for (const t of titles) if (t?.url) map.set(canonicalUrl(t.url), t);
  return map;
}

/**
 * Titles finished recently: a movie, or a whole series whose latest watched episode was its last
 * one. A series still being watched (its latest entry in progress, or with a next episode) never
 * gets the question. Newest first.
 */
export function planDidYouLike({
  now,
  progress,
  favorites,
  dislikedKeys,
  promptState,
  known = [],
}) {
  const titles = knownTitles([...known, ...favorites]);
  const dismissed = dismissedUrls(promptState, now);
  const out = [];
  const seen = new Set();
  for (const item of distinctBySeries(progress)) {
    if (item.kind !== 'Watched') continue;
    if (now - (item.timestamp || 0) > DID_YOU_LIKE_WINDOW_MS) continue;
    if (isSeries(item) && item.hasNextEpisode) continue;
    const subject = toSubject(item, titles);
    if (seen.has(subject.url)) continue;
    if (isBlocked([subject.url, item.url], dislikedKeys)) continue;
    if (isFavoriteSubject(favorites, subject.url)) continue;
    if (isPromptSnoozed(promptState, PromptType.DID_YOU_LIKE, subject.url, now)) continue;
    if (dismissed.has(canonicalUrl(subject.url))) continue;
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
export function planFinishStarted({ now, progress, dislikedKeys, promptState, known = [] }) {
  const titles = knownTitles(known);
  const dismissed = dismissedUrls(promptState, now);
  const out = [];
  for (const item of distinctBySeries(progress)) {
    if (item.kind !== 'InProgress') continue;
    if (isSampled(item, progress)) continue;
    const pct = item.progressPercentage || 0;
    if (pct < FINISH_MIN_PROGRESS || pct > FINISH_MAX_PROGRESS) continue;
    const idle = now - (item.timestamp || 0);
    if (idle < FINISH_MIN_IDLE_MS || idle > FINISH_MAX_IDLE_MS) continue;
    const subject = toSubject(item, titles);
    if (isBlocked([subject.url, item.url], dislikedKeys)) continue;
    if (isPromptSnoozed(promptState, PromptType.FINISH_STARTED, subject.url, now)) continue;
    if (dismissed.has(canonicalUrl(subject.url))) continue;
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
function drawWeighted(items, count, genres, rng, shownBefore = new Set()) {
  const pool = items.map((item) => ({
    item,
    weight:
      (1 + 2 * genreOverlap(item, genres)) *
      (shownBefore.has(canonicalUrl(item.url)) ? SHOWN_BEFORE_WEIGHT : 1),
  }));
  const picked = [];
  while (picked.length < count && pool.length > 0) {
    const idx = pickWeighted(
      pool.map((e) => e.weight),
      rng,
    );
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
  shownBefore = new Set(),
}) {
  if (count <= 0) return [];
  const library = { favorites, watchlist, progress };
  const pool = usableCandidates(candidates, { library, dislikedKeys, exclude });
  const genres = topGenreIds(favorites, watchlist);
  return drawWeighted(pool, count, genres, rng, shownBefore).map((item) => ({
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

/**
 * Takes up to `limit` cards from `queues` (one queue per type, in priority order), so the types
 * share the slots evenly: each pick is the type used least so far, never the type of the card
 * right before it (`previousType` for the first pick) while another type is left.
 */
function mixByType({ queues, previousType, limit }) {
  const pending = queues.map((q) => [...q]);
  const used = pending.map(() => 0);
  const out = [];
  let last = previousType;
  while (out.length < limit) {
    const available = pending.map((_, i) => i).filter((i) => pending[i].length > 0);
    if (available.length === 0) break;
    const varied = available.filter((i) => pending[i][0].type !== last);
    const choices = varied.length > 0 ? varied : available;
    const pick = choices.reduce((best, i) => (used[i] < used[best] ? i : best), choices[0]);
    const card = pending[pick].shift();
    used[pick] += 1;
    out.push(card);
    last = card.type;
  }
  return out;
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
  shownBefore = new Set(),
}) {
  const known = [...candidates, ...favorites, ...watchlist];
  const found = [
    ...planDidYouLike({ now, progress, favorites, dislikedKeys, promptState, known }),
    ...planFinishStarted({ now, progress, dislikedKeys, promptState, known }),
  ];
  const important = shuffleImportant(found, now, shownBefore, rng);
  const pinnedImportant = important.slice(0, MAX_PINNED_IMPORTANT);
  const overflow = important.slice(MAX_PINNED_IMPORTANT);

  const exclude = new Set([
    ...important.map((p) => canonicalUrl(p.item.url)),
    ...dismissedUrls(promptState, now),
  ]);
  // Enough "what do you think" titles to fill every inline slot; the mix below takes what fits.
  const thinkCount = MAX_INLINE_PROMPTS;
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
    shownBefore,
  });
  // Kept cards stay at their index; freed indexes, then new ones, take fresh titles.
  const think = [...kept.map((p) => p || fresh.shift() || null), ...fresh]
    .filter(Boolean)
    .slice(0, thinkCount);

  const mixed = mixByType({
    queues: [
      overflow.filter((p) => p.type === PromptType.DID_YOU_LIKE),
      overflow.filter((p) => p.type === PromptType.FINISH_STARTED),
      think,
    ],
    previousType: pinnedImportant[0]?.type ?? null,
    limit: MAX_INLINE_PROMPTS,
  });
  const surprise = { type: PromptType.SURPRISE, id: PromptType.SURPRISE, item: null };
  const placeInline = (cards) => {
    const slots = inlineSlots(cards.length);
    return cards.map((p, i) => ({ ...p, afterRow: slots[i] }));
  };
  if (pinnedImportant.length === 0) return { pinned: [surprise], inline: placeInline(mixed) };
  return { pinned: pinnedImportant, inline: placeInline([...mixed, surprise]) };
}

/**
 * Where a card sits on Home: below the hero, or after a given row. A dismissed spot stays empty
 * for the rest of the app session.
 */
export function spotKey(prompt) {
  return prompt.afterRow == null || prompt.afterRow < 0 ? 'pinned' : `row_${prompt.afterRow}`;
}

/** The plan without the cards in `dismissedSpots`. */
export function withoutDismissed(plan, dismissedSpots) {
  if (!dismissedSpots || dismissedSpots.size === 0) return plan;
  return {
    pinned: plan.pinned.filter((p) => !dismissedSpots.has(spotKey(p))),
    inline: plan.inline.filter((p) => !dismissedSpots.has(spotKey(p))),
  };
}
