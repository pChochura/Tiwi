import { canonicalUrl, getParentKey, parseMediaRef } from '../models/mediaRef.js';
import { buildSeenSet } from './excludeSeen.js';
import { mulberry32, seededShuffle } from './rowRandom.js';
import { distinctBySeries, isSampled } from '../local/continueWatchingMapper.js';
import { isPromptSnoozed } from '../local/promptStateStore.js';

// Decides which prompt cards ("Did you like X?", "Finish what you started", "What do you think
// about this one?", "Surprise me", rewatch, similar, new season, rate, watchlist nudge and mood)
// appear on Home and the Movies, TV Shows and Kids tabs, and where. Pure: stores and an rng in,
// plain descriptors out. The Android client mirrors this file (HomeSectionPlanner.kt,
// PromptScope.kt).

export const PromptType = {
  DID_YOU_LIKE: 'did_you_like',
  FINISH_STARTED: 'finish_started',
  WHAT_THINK: 'what_think',
  SURPRISE: 'surprise',
  /** "Want to watch it again?": a finished title the user would probably like again. */
  REWATCH: 'rewatch',
  /** "Because you liked X": an unseen title that resembles a favorite. */
  SIMILAR: 'similar',
  /** "A new season is out" for a series the user finished. */
  NEW_SEASON: 'new_season',
  /** "How would you rate it?" for a title finished a few weeks ago. */
  RATE: 'rate',
  /** "Still on your list": a watchlist title nobody opened. */
  WATCHLIST_NUDGE: 'watchlist_nudge',
  /** "What are you in the mood for?": three genre buttons. */
  MOOD: 'mood',
  /** "Judge it by the trailer?": opens the trailer feed (web on mobile viewports only). */
  DISCOVER: 'discover',
};

/** Types that come first: they go right below the top section (one at a time) before anything else. */
export function isImportant(type) {
  return (
    type === PromptType.DID_YOU_LIKE ||
    type === PromptType.FINISH_STARTED ||
    type === PromptType.NEW_SEASON
  );
}

/**
 * The screen a set of prompt cards belongs to. Each tab asks only about the kind of titles it
 * shows, and "Surprise me" picks from the same kind. `maxInline` is the number of question cards
 * between the sections, `inlineSpacing` the sections between two of them.
 */
export const PromptScope = {
  HOME: { key: 'home', maxInline: 4, inlineSpacing: 3 },
  MOVIES: { key: 'movies', maxInline: 2, inlineSpacing: 3 },
  TV_SHOWS: { key: 'tv_shows', maxInline: 2, inlineSpacing: 3 },
  KIDS: { key: 'kids', maxInline: 2, inlineSpacing: 3 },
};

const GENRE_ANIMATION = 16;
const GENRE_FAMILY = 10751;
const GENRE_KIDS = 10762;
const KIDS_CERTIFICATIONS = new Set(['G', 'PG', 'TV-Y', 'TV-Y7', 'TV-G', '0', '6', '7', 'BO']);

/** A cartoon or family title, or one with a children's age rating. */
export function isKidsFriendly(item) {
  const genres = item?.genreIds || [];
  if (genres.some((g) => g === GENRE_ANIMATION || g === GENRE_FAMILY || g === GENRE_KIDS)) {
    return true;
  }
  return KIDS_CERTIFICATIONS.has(String(item?.certification ?? '').toUpperCase());
}

/** Whether a title of this kind (movie or series) belongs to the screen. */
export function acceptsMedia(scope, item) {
  switch (scope) {
    case PromptScope.MOVIES:
      return item?.isTvShow !== true;
    case PromptScope.TV_SHOWS:
      return item?.isTvShow === true;
    default:
      return true;
  }
}

/**
 * Like acceptsMedia, for titles taken from the user's library. On Kids it also needs a sign that
 * the title suits children, since library items are not filtered like the rows.
 */
export function acceptsLibrary(scope, item) {
  return acceptsMedia(scope, item) && (scope !== PromptScope.KIDS || isKidsFriendly(item));
}

/** The section indexes after which `count` inline cards go on the screen `scope`. */
export function scopeInlineSlots(scope, count) {
  return Array.from({ length: count }, (_, i) => FIRST_INLINE_AFTER_ROW + i * scope.inlineSpacing);
}

/**
 * The mood buttons of the "What are you in the mood for?" card, with the TMDB genre of each. A
 * card shows MOODS_PER_CARD of them, a different set each visit; `kidsFriendly` ones are the only
 * ones on Kids.
 */
export const Mood = {
  LAUGH: { key: 'laugh', movieGenreId: 35, tvGenreId: 35, kidsFriendly: true },
  THRILL: { key: 'thrill', movieGenreId: 53, tvGenreId: 9648, kidsFriendly: false },
  RELAX: { key: 'relax', movieGenreId: 10751, tvGenreId: 10751, kidsFriendly: true },
  CRY: { key: 'cry', movieGenreId: 18, tvGenreId: 18, kidsFriendly: false },
  ADVENTURE: { key: 'adventure', movieGenreId: 12, tvGenreId: 10759, kidsFriendly: true },
  ESCAPE: { key: 'escape', movieGenreId: 14, tvGenreId: 10765, kidsFriendly: true },
  LEARN: { key: 'learn', movieGenreId: 99, tvGenreId: 99, kidsFriendly: true },
  ACTION: { key: 'action', movieGenreId: 28, tvGenreId: 10759, kidsFriendly: false },
  PUZZLE: { key: 'puzzle', movieGenreId: 80, tvGenreId: 80, kidsFriendly: false },
  SPACE_OUT: { key: 'space_out', movieGenreId: 878, tvGenreId: 10765, kidsFriendly: true },
};

export const MOODS_PER_CARD = 3;

/** Three different moods for a card of `scope`. */
export function pickMoods(scope, rng) {
  const pool = Object.values(Mood).filter((m) => scope !== PromptScope.KIDS || m.kidsFriendly);
  return seededShuffle(pool, rng).slice(0, MOODS_PER_CARD);
}

const DAY_MS = 24 * 60 * 60 * 1000;
export const DID_YOU_LIKE_WINDOW_MS = 14 * DAY_MS;
export const RATE_WINDOW_MS = 60 * DAY_MS;
export const REWATCH_MIN_AGE_MS = 90 * DAY_MS;
export const FINISH_MIN_IDLE_MS = 3 * DAY_MS;
export const FINISH_MAX_IDLE_MS = 180 * DAY_MS;
export const FINISH_MIN_PROGRESS = 0.05;
export const FINISH_MAX_PROGRESS = 0.85;
/** Important cards (did you like / finish) shown right below the hero. */
export const MAX_PINNED_IMPORTANT = 1;
/** Prompt cards mixed between the rows while scrolling (Home; see PromptScope for the tabs). */
export const MAX_INLINE_PROMPTS = 4;
/** Cards of one of the optional types (rewatch, similar, rate, watchlist) per plan. */
const MAX_PER_TYPE = 2;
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
 * Finished titles whose age (now minus the finish time) is in [minAgeMs, maxAgeMs]: a movie, or
 * a whole series whose latest watched episode was its last one. A series still being watched
 * (its latest entry in progress, or with a next episode) never qualifies. Newest first.
 * `alsoAnsweredBy` is a second type whose answer hides the title too.
 */
function planFinished({
  type,
  minAgeMs,
  maxAgeMs,
  now,
  progress,
  favorites,
  dislikedKeys,
  promptState,
  known,
  alsoAnsweredBy = null,
}) {
  const titles = knownTitles([...known, ...favorites]);
  const dismissed = dismissedUrls(promptState, now);
  const out = [];
  const seen = new Set();
  for (const item of distinctBySeries(progress)) {
    if (item.kind !== 'Watched') continue;
    const age = now - (item.timestamp || 0);
    if (age < minAgeMs || age > maxAgeMs) continue;
    if (isSeries(item) && item.hasNextEpisode) continue;
    const subject = toSubject(item, titles);
    if (seen.has(subject.url)) continue;
    if (isBlocked([subject.url, item.url], dislikedKeys)) continue;
    if (isFavoriteSubject(favorites, subject.url)) continue;
    if (isPromptSnoozed(promptState, type, subject.url, now)) continue;
    if (alsoAnsweredBy && isPromptSnoozed(promptState, alsoAnsweredBy, subject.url, now)) continue;
    if (dismissed.has(canonicalUrl(subject.url))) continue;
    seen.add(subject.url);
    out.push({
      type,
      id: `${type}:${subject.url}`,
      item: subject,
      daysAgo: Math.max(0, Math.floor(age / DAY_MS)),
      timestamp: item.timestamp || 0,
    });
  }
  return out.sort((a, b) => b.timestamp - a.timestamp);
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
  return planFinished({
    type: PromptType.DID_YOU_LIKE,
    minAgeMs: 0,
    maxAgeMs: DID_YOU_LIKE_WINDOW_MS,
    now,
    progress,
    favorites,
    dislikedKeys,
    promptState,
    known,
  });
}

/**
 * "How would you rate it?": the titles finished after the "Did you like it?" window and before
 * RATE_WINDOW_MS, that question not answered. Newest first.
 */
export function planRate({ now, progress, favorites, dislikedKeys, promptState, known = [] }) {
  return planFinished({
    type: PromptType.RATE,
    minAgeMs: DID_YOU_LIKE_WINDOW_MS,
    maxAgeMs: RATE_WINDOW_MS,
    now,
    progress,
    favorites,
    dislikedKeys,
    promptState,
    known,
    alsoAnsweredBy: PromptType.DID_YOU_LIKE,
  });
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

function sharedGenres(a, b) {
  const other = b.genreIds || [];
  return (a.genreIds || []).filter((g) => other.includes(g)).length;
}

function usableCandidates(candidates, { seen, dislikedKeys, exclude = new Set() }) {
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
  const seen = buildSeenSet({ favorites, watchlist, progress });
  const pool = usableCandidates(candidates, { seen, dislikedKeys, exclude });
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
  const seen = buildSeenSet({ favorites, watchlist, progress });
  let usable = usableCandidates(pool, { seen, dislikedKeys });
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
 * "Want to watch it again?": titles finished long ago that the user probably liked, because
 * they are a favorite or share genres with favorites. Best match first.
 */
export function planRewatch({
  now,
  progress,
  favorites,
  dislikedKeys,
  promptState,
  known = [],
}) {
  const titles = knownTitles([...known, ...favorites]);
  const dismissed = dismissedUrls(promptState, now);
  const genres = topGenreIds(favorites, []);
  const seen = new Set();
  const scored = [];
  for (const item of distinctBySeries(progress)) {
    if (item.kind !== 'Watched') continue;
    if (now - (item.timestamp || 0) < REWATCH_MIN_AGE_MS) continue;
    if (isSeries(item) && item.hasNextEpisode) continue;
    const subject = toSubject(item, titles);
    const key = canonicalUrl(subject.url);
    if (seen.has(subject.url)) continue;
    seen.add(subject.url);
    if (isBlocked([subject.url, item.url], dislikedKeys)) continue;
    if (isPromptSnoozed(promptState, PromptType.REWATCH, subject.url, now)) continue;
    if (dismissed.has(key)) continue;
    const liked = isFavoriteSubject(favorites, subject.url);
    let related = null;
    for (const fav of favorites) {
      if (canonicalUrl(fav.url) === key || sharedGenres(fav, subject) === 0) continue;
      if (!related || sharedGenres(fav, subject) > sharedGenres(related, subject)) related = fav;
    }
    if (!liked && !related) continue;
    const score = (liked ? 3 : 0) + genreOverlap(subject, genres) + (related ? 1 : 0);
    scored.push({
      score,
      prompt: {
        type: PromptType.REWATCH,
        id: `${PromptType.REWATCH}:${subject.url}`,
        item: subject,
        relatedTitle: related?.titlePl ?? null,
        daysAgo: Math.max(0, Math.floor((now - (item.timestamp || 0)) / DAY_MS)),
        timestamp: item.timestamp || 0,
      },
    });
  }
  return scored
    .sort((a, b) => b.score - a.score || b.prompt.timestamp - a.prompt.timestamp)
    .map((e) => e.prompt);
}

/**
 * "Because you liked X": unseen titles from `candidates` that share genres with a favorite, the
 * ones sharing more genres more likely. At most `count`, each about a different title.
 */
export function planSimilar({
  now,
  candidates,
  favorites,
  watchlist,
  progress,
  dislikedKeys,
  promptState,
  rng,
  count,
  exclude = new Set(),
  shownBefore = new Set(),
}) {
  const anchors = favorites.filter((f) => (f.genreIds || []).length > 0);
  if (count <= 0 || anchors.length === 0) return [];
  const seen = buildSeenSet({ favorites, watchlist, progress });
  const pool = usableCandidates(candidates, {
    seen,
    dislikedKeys,
    exclude: new Set([...exclude, ...dismissedUrls(promptState, now)]),
  }).filter((c) => !isPromptSnoozed(promptState, PromptType.SIMILAR, c.url, now));
  const matches = [];
  for (const candidate of pool) {
    let anchor = anchors[0];
    for (const a of anchors) {
      if (sharedGenres(a, candidate) > sharedGenres(anchor, candidate)) anchor = a;
    }
    const shared = sharedGenres(anchor, candidate);
    if (shared > 0 && shared >= Math.min(2, anchor.genreIds.length)) {
      matches.push({ candidate, anchor, shared });
    }
  }
  const out = [];
  const usedAnchors = new Set();
  while (out.length < count && matches.length > 0) {
    const weights = matches.map(({ candidate, anchor, shared }) => {
      const repeat = shownBefore.has(canonicalUrl(candidate.url)) ? SHOWN_BEFORE_WEIGHT : 1;
      const fresh = usedAnchors.has(anchor.url) ? 0.2 : 1;
      return shared * repeat * fresh;
    });
    const [{ candidate, anchor }] = matches.splice(pickWeighted(weights, rng), 1);
    usedAnchors.add(anchor.url);
    out.push({
      type: PromptType.SIMILAR,
      id: `${PromptType.SIMILAR}:${candidate.url}`,
      item: candidate,
      relatedTitle: anchor.titlePl ?? null,
    });
  }
  return out;
}

/**
 * "A new season is out": a new first episode of season 2 or later of a series the user has
 * watched an earlier season of, and not started this one.
 */
export function planNewSeason({
  now,
  newEpisodes = [],
  progress,
  dislikedKeys,
  promptState,
  known = [],
}) {
  const titles = knownTitles(known);
  const dismissed = dismissedUrls(promptState, now);
  const out = [];
  const ids = new Set();
  for (const episode of newEpisodes) {
    const ref = parseMediaRef(episode.url, true);
    if (!ref || ref.season == null) continue;
    const season = ref.season;
    if (!ref.isEpisode || ref.episode !== 1 || season < 2) continue;
    const seriesUrl = episode.seriesUrl;
    if (!seriesUrl) continue;
    const seriesKey = canonicalUrl(seriesUrl);
    const watched = progress.filter((p) => canonicalUrl(p.parentUrl || p.url) === seriesKey);
    if (!watched.some((p) => (p.season || 0) >= 1 && (p.season || 0) < season)) continue;
    if (watched.some((p) => (p.season || 0) >= season)) continue;
    if (isBlocked([seriesUrl, episode.url], dislikedKeys)) continue;
    if (isPromptSnoozed(promptState, PromptType.NEW_SEASON, seriesUrl, now)) continue;
    if (dismissed.has(seriesKey)) continue;
    const match = titles.get(seriesKey);
    const subject = match
      ? { ...match, url: seriesUrl, isTvShow: true }
      : {
          url: seriesUrl,
          titlePl: String(episode.titlePl || '').split(' - ')[0],
          posterUrl: episode.posterUrl,
          isTvShow: true,
        };
    const id = `${PromptType.NEW_SEASON}:${seriesUrl}`;
    if (ids.has(id)) continue;
    ids.add(id);
    out.push({
      type: PromptType.NEW_SEASON,
      id,
      item: subject,
      season,
      episodeUrl: episode.url,
      timestamp: now,
    });
  }
  return out;
}

/** "Still on your list": watchlist titles that were never started, leaning towards favorite genres. */
export function planWatchlistNudge({
  now,
  watchlist,
  favorites,
  progress,
  dislikedKeys,
  promptState,
  rng,
  count,
  shownBefore = new Set(),
}) {
  if (count <= 0) return [];
  const started = new Set();
  for (const item of progress) {
    started.add(canonicalUrl(item.url));
    if (item.parentUrl) started.add(canonicalUrl(item.parentUrl));
  }
  const dismissed = dismissedUrls(promptState, now);
  const pool = watchlist.filter((item) => {
    if (!item.url || !item.posterUrl) return false;
    const key = canonicalUrl(item.url);
    return (
      !started.has(key) &&
      !dismissed.has(key) &&
      !isBlocked([item.url], dislikedKeys) &&
      !isPromptSnoozed(promptState, PromptType.WATCHLIST_NUDGE, item.url, now)
    );
  });
  return drawWeighted(pool, count, topGenreIds(favorites, []), rng, shownBefore).map((item) => ({
    type: PromptType.WATCHLIST_NUDGE,
    id: `${PromptType.WATCHLIST_NUDGE}:${item.url}`,
    item,
  }));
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

/** Row indexes (zero-based, among the sections the plan covers) after which an inline card goes. */
export function inlineSlots(count, scope = PromptScope.HOME) {
  return scopeInlineSlots(scope, count);
}

/**
 * The section index after which the collection banner goes: the first one from `defaultAfter` on
 * that no inline question card follows, so the banner never sits right next to a question. -1
 * when every such section is followed by one (no banner then).
 */
export function collectionBannerSlot(defaultAfter, sectionCount, inlinePrompts = []) {
  const taken = new Set((inlinePrompts || []).map((p) => p.afterRow));
  for (let i = defaultAfter; i < sectionCount; i += 1) {
    if (!taken.has(i)) return i;
  }
  return -1;
}

/** A generator of its own, seeded from `rng`, so each part of a plan draws independently. */
function subRng(rng) {
  return mulberry32(Math.floor(rng() * 4294967296));
}

/**
 * @returns {{ pinned: object[], inline: object[] }} `pinned` goes right below the top section:
 * one important card, or "Surprise me" once there are none left. `inline` cards carry `afterRow`,
 * the index of the section they follow. While an important card holds the pinned slot, "Surprise
 * me" takes the inline slot after the last question card, so the questions keep their count and
 * spacing. "Surprise me" is always shown.
 *
 * `scope` is the screen: its cards are only about that kind of title (Movies: movies, TV Shows:
 * series, Kids: children's titles), and it has as many inline cards as the screen has room for.
 * `newEpisodes` are the series with a new episode out (Home and TV Shows).
 *
 * `previous` is the plan on screen. Its "what do you think" cards that are still valid keep their
 * place; only answered or no longer valid ones get a new title, drawn into the same place. So
 * dismissing one card never reshuffles the others, and focus can move to the card that took its
 * place.
 *
 * Important cards come in a random order leaning towards recent ones, and the other types share
 * the slots in a random order too. `shownBefore` holds the titles of the previous visit; they are
 * drawn less often, so each visit shows new questions.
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
  scope = PromptScope.HOME,
  newEpisodes = [],
}) {
  // One generator per part, taken up front, so a part's draws do not move when another part's
  // pool changes (answering a card must not reshuffle the others).
  const importantRng = subRng(rng);
  const orderRng = subRng(rng);
  const nudgeRng = subRng(rng);
  const similarRng = subRng(rng);
  const thinkRng = subRng(rng);
  const moodRng = subRng(rng);
  const known = [...candidates, ...favorites, ...watchlist];
  const inLibrary = (prompt) => acceptsLibrary(scope, prompt.item);
  const found = [
    ...planDidYouLike({ now, progress, favorites, dislikedKeys, promptState, known }),
    ...planFinishStarted({ now, progress, dislikedKeys, promptState, known }),
    ...planNewSeason({ now, newEpisodes, progress, dislikedKeys, promptState, known }),
  ].filter(inLibrary);
  const important = shuffleImportant(found, now, shownBefore, importantRng);
  const pinnedImportant = important.slice(0, MAX_PINNED_IMPORTANT);
  const overflow = important.slice(MAX_PINNED_IMPORTANT);

  const taken = new Set([
    ...important.map((p) => canonicalUrl(p.item.url)),
    ...dismissedUrls(promptState, now),
  ]);
  const untaken = (cards) => {
    const out = cards.filter((p) => !p.item?.url || !taken.has(canonicalUrl(p.item.url)));
    out.forEach((p) => p.item?.url && taken.add(canonicalUrl(p.item.url)));
    return out;
  };

  const rewatch = untaken(
    planRewatch({ now, progress, favorites, dislikedKeys, promptState, known }).filter(inLibrary),
  ).slice(0, MAX_PER_TYPE);
  const rate = untaken(
    planRate({ now, progress, favorites, dislikedKeys, promptState, known }).filter(inLibrary),
  ).slice(0, MAX_PER_TYPE);
  const nudge = untaken(
    planWatchlistNudge({
      now,
      watchlist,
      favorites,
      progress,
      dislikedKeys,
      promptState,
      rng: nudgeRng,
      count: MAX_PER_TYPE,
      shownBefore,
    }).filter(inLibrary),
  );

  const candidatePool = candidates.filter((c) => acceptsMedia(scope, c));
  const seen = buildSeenSet({ favorites, watchlist, progress });
  // Enough "what do you think" titles to fill every inline slot; the mix below takes what fits.
  const thinkCount = scope.maxInline;
  const kept = (previous?.inline || [])
    .filter((p) => p.type === PromptType.WHAT_THINK)
    .slice(0, thinkCount)
    .map((p) =>
      p.item && usableCandidates([p.item], { seen, dislikedKeys, exclude: taken }).length > 0
        ? p
        : null,
    );
  const keptUrls = kept.filter(Boolean).map((p) => canonicalUrl(p.item.url));
  keptUrls.forEach((u) => taken.add(u));
  const similar = untaken(
    planSimilar({
      now,
      candidates: candidatePool,
      favorites,
      watchlist,
      progress,
      dislikedKeys,
      promptState,
      rng: similarRng,
      count: MAX_PER_TYPE,
      exclude: taken,
      shownBefore,
    }),
  );
  const fresh = planWhatThink({
    candidates: candidatePool,
    favorites,
    watchlist,
    progress,
    dislikedKeys,
    rng: thinkRng,
    count: thinkCount - keptUrls.length,
    exclude: taken,
    shownBefore,
  });
  // Kept cards stay at their index; freed indexes, then new ones, take fresh titles.
  const think = [...kept.map((p) => p || fresh.shift() || null), ...fresh]
    .filter(Boolean)
    .slice(0, thinkCount);

  const mood = {
    type: PromptType.MOOD, id: PromptType.MOOD,
    item: null,
    moods: pickMoods(scope, moodRng),
  };
  const optional = seededShuffle([think, rewatch, similar, rate, nudge, [mood]], orderRng);
  const mixed = mixByType({
    queues: [
      overflow.filter((p) => p.type === PromptType.DID_YOU_LIKE),
      overflow.filter((p) => p.type === PromptType.FINISH_STARTED),
      overflow.filter((p) => p.type === PromptType.NEW_SEASON),
      ...optional,
    ],
    previousType: pinnedImportant[0]?.type ?? null,
    limit: scope.maxInline,
  });
  const surprise = { type: PromptType.SURPRISE, id: PromptType.SURPRISE, item: null };
  const placeInline = (cards) => {
    const slots = inlineSlots(cards.length, scope);
    return cards.map((p, i) => ({ ...p, afterRow: slots[i] }));
  };
  if (pinnedImportant.length === 0) return { pinned: [surprise], inline: placeInline(mixed) };
  return { pinned: pinnedImportant, inline: placeInline([...mixed, surprise]) };
}

/**
 * The plan with the trailer feed card after the first section, a slot the question cards never
 * use. Kept out of planHomePrompts, which Android mirrors.
 */
export function withDiscoverPrompt(plan) {
  const discover = { type: PromptType.DISCOVER, id: PromptType.DISCOVER, item: null, afterRow: 0 };
  return { ...plan, inline: [discover, ...plan.inline] };
}

/**
 * Where a card sits on a screen: below the top section, or after a given section. A dismissed
 * spot stays empty for the rest of the visit.
 */
export function spotKey(prompt) {
  return prompt.afterRow == null || prompt.afterRow < 0 ? 'pinned' : `row_${prompt.afterRow}`;
}

/** `spotKey` of the screen `scope`, as kept in the session dismissals. */
export function scopedSpotKey(prompt, scope = PromptScope.HOME) {
  return `${scope.key}:${spotKey(prompt)}`;
}

/** The plan without the cards in `dismissedSpots` (keys from `scopedSpotKey`). */
export function withoutDismissed(plan, dismissedSpots, scope = PromptScope.HOME) {
  if (!dismissedSpots || dismissedSpots.size === 0) return plan;
  return {
    pinned: plan.pinned.filter((p) => !dismissedSpots.has(scopedSpotKey(p, scope))),
    inline: plan.inline.filter((p) => !dismissedSpots.has(scopedSpotKey(p, scope))),
  };
}
