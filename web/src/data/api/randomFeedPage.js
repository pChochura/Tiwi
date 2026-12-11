import { fetchFeedPage } from './tmdbClient.js';
import { HERO_LIMIT, loadHero } from './heroPlanner.js';
import { excludeSeen } from './excludeSeen.js';
import { randomPage, seededShuffle } from './rowRandom.js';

const MIN_ROW_ITEMS = 6;

/**
 * Fetches a random page of a feed. Falls back to page 1 when the random page is empty or fails,
 * so a row is never lost because of an unlucky page number.
 */
export async function fetchRandomFeedPage(feed, rng, maxPage, fetchPage = fetchFeedPage) {
  const page = randomPage(rng, maxPage);
  const res = await fetchPage(feed, page);
  if (page > 1 && (!res.movies || res.movies.length === 0)) {
    return fetchPage(feed, 1);
  }
  return res;
}

/**
 * Removes titles the user already knows and titles shown in earlier rows, then shuffles.
 * If that leaves too little, the seen filter is relaxed (but duplicates between rows are not).
 * Mutates `shown` so following rows skip the titles used here.
 */
export function prepareRowItems(items, { library, shown, rng, minItems = MIN_ROW_ITEMS }) {
  const fresh = (list) => list.filter((item) => !shown.has(item.url));
  let usable = fresh(excludeSeen(items, library));
  if (usable.length < minItems) usable = fresh(items);
  const result = seededShuffle(usable, rng);
  for (const item of result) shown.add(item.url);
  return result;
}

/**
 * Catalog loader for the Movies, TV and Kids tabs.
 *
 * Each spec may set `randomPageMax`; the row then starts at a random page (stable for the
 * session seed). The hero is always built from page 1 of the `includeInFeatured` feeds so its
 * quality does not depend on the random page.
 */
export async function loadRandomizedFeedCatalog(specs, { rng, library, fetchPage = fetchFeedPage, heroScreen = null }) {
  // The screen's own hero (heroPlanner.js); the specs' includeInFeatured is only its fallback.
  const heroPromise = heroScreen ? loadHero(heroScreen, fetchPage).catch(() => []) : Promise.resolve([]);
  const plans = specs.map((spec) => ({
    spec,
    page: spec.randomPageMax && spec.randomPageMax > 1 ? randomPage(rng, spec.randomPageMax) : 1,
  }));

  const loaded = await Promise.all(
    plans.map(async ({ spec, page }) => {
      let result = await fetchPage(spec.feed, page);
      if (page > 1 && (!result.movies || result.movies.length === 0)) {
        result = await fetchPage(spec.feed, 1);
      }
      let heroSource = result;
      if (spec.includeInFeatured && result.page !== 1) {
        heroSource = await fetchPage(spec.feed, 1);
      }
      return { spec, result, heroSource };
    }),
  );

  const planned = await heroPromise;
  const featuredSeen = new Set(planned.map((m) => m.url));
  const featuredItems = [...planned];
  for (const { spec, heroSource } of planned.length > 0 ? [] : loaded) {
    if (!spec.includeInFeatured) continue;
    for (const item of heroSource.featuredItems || []) {
      if (!featuredSeen.has(item.url)) {
        featuredSeen.add(item.url);
        featuredItems.push(item);
      }
      if (featuredItems.length >= HERO_LIMIT) break;
    }
    if (featuredItems.length >= HERO_LIMIT) break;
  }

  const shown = new Set(featuredSeen);
  const entries = loaded.map(({ spec, result }) => ({
    spec,
    result: { ...result, movies: prepareRowItems(result.movies || [], { library, shown, rng }) },
  }));

  return { entries, featuredItems, shown };
}
