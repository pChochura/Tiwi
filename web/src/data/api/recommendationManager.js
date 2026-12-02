import { favoritesStore } from '../local/favoritesStore.js';
import { progressStore } from '../local/progressStore.js';
import { canonicalUrl, parseMediaRef } from '../models/mediaRef.js';
import { TmdbFeed, fetchFeedPage } from './tmdbClient.js';

const MAX_SEEDS = 8;
const MAX_FAV_SEEDS = 6;
const MAX_ITEMS_PER_SEED = 4;
const MIN_VOTE_COUNT = 50;
const DAY_MS = 24 * 60 * 60 * 1000;

function rotateFavorites(favRefs, count) {
  if (favRefs.length <= count) return favRefs;
  const pinned = favRefs.slice(0, 3);
  const rest = favRefs.slice(3);
  const need = count - pinned.length;
  // Rotate remaining favorites hourly so recommendations stay fresh across sessions
  const offset = Math.floor(Date.now() / (60 * 60 * 1000)) % rest.length;
  const rotated = [];
  for (let i = 0; i < Math.min(need, rest.length); i++) {
    rotated.push(rest[(offset + i) % rest.length]);
  }
  return [...pinned, ...rotated];
}

function recencyMultiplier(timestamp, nowMs) {
  if (!timestamp) return 1.0;
  const ageDays = Math.max(0, (nowMs - timestamp) / DAY_MS);
  if (ageDays <= 7) return 1.3;
  if (ageDays <= 30) return 1.0;
  return 0.7;
}

function buildProgressSeeds(progress, favSeedKeys, nowMs) {
  const byParent = new Map();
  for (const p of progress) {
    const isTv = p.season != null || String(p.parentUrl).startsWith('show_');
    const ref = parseMediaRef(p.parentUrl || p.url, isTv);
    if (!ref) continue;
    const parentRef = parseMediaRef(ref.parentKey, ref.isTvShow);
    if (!parentRef || favSeedKeys.has(parentRef.canonicalKey)) continue;

    const pct = p.progressPercentage ?? 0;
    const isCompleted = p.kind === 'Watched' || p.kind === 'NextEpisode' || pct >= 0.95;
    if (!isCompleted && pct < 0.25) continue;

    const existing = byParent.get(parentRef.canonicalKey);
    if (existing) {
      existing.count += 1;
      existing.hasCompleted = existing.hasCompleted || isCompleted;
      existing.latestTs = Math.max(existing.latestTs, p.timestamp || 0);
    } else {
      byParent.set(parentRef.canonicalKey, {
        ref: parentRef,
        count: 1,
        hasCompleted: isCompleted,
        latestTs: p.timestamp || 0,
      });
    }
  }

  return Array.from(byParent.values())
    .map((entry) => {
      const baseWeight = entry.hasCompleted || entry.count >= 2 ? 2.0 : 1.2;
      return {
        ref: entry.ref,
        weight: baseWeight * recencyMultiplier(entry.latestTs, nowMs),
      };
    })
    .sort((a, b) => b.weight - a.weight);
}

function inferTopGenreSpec(favorites, progress) {
  const genreCounts = new Map();
  let tvCount = 0;
  let movieCount = 0;

  for (const fav of favorites) {
    if (fav.isTvShow) tvCount += 1;
    else movieCount += 1;
    for (const gid of fav.genreIds || []) {
      genreCounts.set(gid, (genreCounts.get(gid) || 0) + 2);
    }
  }
  for (const p of progress) {
    if (p.season != null || String(p.parentUrl).startsWith('show_')) tvCount += 1;
    else movieCount += 1;
  }

  if (genreCounts.size === 0) return null;
  let topGenreId = null;
  let topCount = -1;
  for (const [gid, count] of genreCounts.entries()) {
    if (count > topCount) {
      topCount = count;
      topGenreId = gid;
    }
  }
  if (topGenreId === null) return null;
  return {
    type: TmdbFeed.DISCOVER_FILTERED,
    mediaType: tvCount > movieCount ? 'TV' : 'MOVIE',
    filter: {
      selectedGenreIds: [topGenreId],
      sortBy: 'POPULARITY_DESC',
      minRating: 6.5,
    },
  };
}

function qualityTieBreaker(item) {
  const rating = typeof item.tiwiRating === 'number' ? item.tiwiRating : 6.0;
  const votes = typeof item.voteCount === 'number' ? item.voteCount : 100;
  return (rating / 10.0) * 0.8 + Math.min(Math.log1p(votes) / 10.0, 0.5);
}

export async function getPersonalizedRecommendations(page = 1) {
  const favorites = favoritesStore.get();
  const progress = progressStore.get();
  const nowMs = Date.now();

  const favRefs = favorites
    .map((m) => parseMediaRef(m.url, m.isTvShow)?.parentKey)
    .filter(Boolean)
    .map((k) => parseMediaRef(k));
  const allFavKeys = new Set(favRefs.map((r) => r.canonicalKey));

  const rotatedFavs = rotateFavorites(favRefs, MAX_FAV_SEEDS);
  const progressSeeds = buildProgressSeeds(progress, allFavKeys, nowMs);

  const seedEntries = [];
  const seenSeedKeys = new Set();
  for (const ref of rotatedFavs) {
    if (!seenSeedKeys.has(ref.canonicalKey)) {
      seenSeedKeys.add(ref.canonicalKey);
      seedEntries.push({ ref, weight: 3.5 });
    }
  }
  for (const entry of progressSeeds) {
    if (seedEntries.length >= MAX_SEEDS) break;
    if (!seenSeedKeys.has(entry.ref.canonicalKey)) {
      seenSeedKeys.add(entry.ref.canonicalKey);
      seedEntries.push(entry);
    }
  }

  if (seedEntries.length === 0) {
    return { movies: [], hasMore: false };
  }

  const excludedKeys = new Set(allFavKeys);
  for (const s of seedEntries) excludedKeys.add(s.ref.canonicalKey);
  for (const p of progress) {
    if (p.url) excludedKeys.add(canonicalUrl(p.url));
    if (p.parentUrl) excludedKeys.add(canonicalUrl(p.parentUrl));
  }

  const discoverSpec = inferTopGenreSpec(favorites, progress);
  const [seedPages, discoverRes] = await Promise.all([
    Promise.all(
      seedEntries.map(async ({ ref, weight }) => {
        try {
          const res = await fetchFeedPage({ type: TmdbFeed.RECOMMENDATIONS, ref }, page);
          return { weight, res };
        } catch {
          return { weight, res: null };
        }
      }),
    ),
    discoverSpec
      ? fetchFeedPage(discoverSpec, page).catch(() => null)
      : Promise.resolve(null),
  ]);

  const hasMore = seedPages.some((p) => p.res && p.res.hasMore);
  const scores = new Map();
  const candidatesByKey = new Map();

  for (const { weight, res } of seedPages) {
    if (!res || !Array.isArray(res.movies)) continue;
    let addedFromSeed = 0;
    for (const item of res.movies) {
      if (!item.posterUrl || excludedKeys.has(item.url)) continue;
      if (typeof item.voteCount === 'number' && item.voteCount < MIN_VOTE_COUNT) continue;
      if (addedFromSeed >= MAX_ITEMS_PER_SEED) break;
      addedFromSeed += 1;

      if (!candidatesByKey.has(item.url)) {
        candidatesByKey.set(item.url, item);
      }
      scores.set(item.url, (scores.get(item.url) || 0) + weight);
    }
  }

  if (discoverRes && Array.isArray(discoverRes.movies)) {
    let addedFromDiscover = 0;
    for (const item of discoverRes.movies) {
      if (!item.posterUrl || excludedKeys.has(item.url)) continue;
      if (addedFromDiscover >= MAX_ITEMS_PER_SEED) break;
      addedFromDiscover += 1;

      if (!candidatesByKey.has(item.url)) {
        candidatesByKey.set(item.url, item);
      }
      scores.set(item.url, (scores.get(item.url) || 0) + 1.0);
    }
  }

  if (candidatesByKey.size === 0) {
    return { movies: [], hasMore: false };
  }

  const top = Array.from(candidatesByKey.values())
    .sort((a, b) => {
      const scoreB = (scores.get(b.url) || 0) + qualityTieBreaker(b);
      const scoreA = (scores.get(a.url) || 0) + qualityTieBreaker(a);
      return scoreB - scoreA;
    })
    .slice(0, 15);

  return { movies: top, hasMore };
}
