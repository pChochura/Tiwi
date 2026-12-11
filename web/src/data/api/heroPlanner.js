import { fetchFeedPage, TmdbFeed } from './tmdbClient.js';
import { canonicalUrl } from '../models/mediaRef.js';

/**
 * The screens with a featured hero, in the order they claim titles: a screen never repeats a title
 * already featured by a screen before it. Each one has its own sources (page 1 only, so the hero
 * always shows the strongest titles), combined in turns. Mirrors HeroPlanner.kt.
 */
export const HeroScreen = {
  HOME: 'HOME',
  MOVIES: 'MOVIES',
  TV_SHOWS: 'TV_SHOWS',
  KIDS: 'KIDS',
};

const ORDER = [HeroScreen.HOME, HeroScreen.MOVIES, HeroScreen.TV_SHOWS, HeroScreen.KIDS];

export const HERO_SOURCES = {
  [HeroScreen.HOME]: [TmdbFeed.TRENDING_ALL_DAY],
  [HeroScreen.MOVIES]: [TmdbFeed.MOVIES_NOW_PLAYING, TmdbFeed.MOVIES_POPULAR],
  [HeroScreen.TV_SHOWS]: [TmdbFeed.TV_AIRING_TODAY, TmdbFeed.TV_ON_THE_AIR],
  [HeroScreen.KIDS]: [TmdbFeed.KIDS_POPULAR_MOVIES, TmdbFeed.KIDS_TV_SHOWS],
};

export const HERO_LIMIT = 10;

/**
 * Picks the hero of every screen in `feeds` ({ [screen]: [sourceMovies, ...] }), in screen order.
 * Only titles with a backdrop qualify; sources are interleaved; titles claimed by an earlier screen
 * are skipped.
 */
export function planHeroes(feeds, limit = HERO_LIMIT) {
  const claimed = new Set();
  const result = {};
  for (const screen of ORDER) {
    if (!feeds[screen]) continue;
    const candidates = feeds[screen].map((source) =>
      (source || []).filter((m) => Boolean(m.backgroundUrl) && !claimed.has(canonicalUrl(m.url))),
    );
    const picked = [];
    const pickedKeys = new Set();
    const longest = Math.max(0, ...candidates.map((c) => c.length));
    for (let i = 0; i < longest && picked.length < limit; i += 1) {
      for (const source of candidates) {
        if (picked.length >= limit) break;
        const item = source[i];
        if (!item) continue;
        const key = canonicalUrl(item.url);
        if (pickedKeys.has(key)) continue;
        pickedKeys.add(key);
        picked.push(item);
      }
    }
    pickedKeys.forEach((k) => claimed.add(k));
    result[screen] = picked;
  }
  return result;
}

/**
 * The hero of `screen`. Loads page 1 of its sources and of every screen before it (the feed cache
 * shares these requests), so the result does not depend on which screens were opened first.
 */
export async function loadHero(screen, fetchPage = fetchFeedPage) {
  const screens = ORDER.slice(0, ORDER.indexOf(screen) + 1);
  const entries = await Promise.all(
    screens.map(async (s) => [
      s,
      await Promise.all(HERO_SOURCES[s].map(async (feed) => (await fetchPage(feed, 1)).movies || [])),
    ]),
  );
  return planHeroes(Object.fromEntries(entries))[screen] || [];
}
