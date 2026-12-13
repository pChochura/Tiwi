import { createRng, seededShuffle } from './rowRandom.js';
import { makeRecipe } from './rowRecipes.js';
import { canonicalUrl } from '../models/mediaRef.js';

const DEFAULT_MIN_ITEMS = 6;
const DEFAULT_MAX_ATTEMPTS = 8;
const MAX_ROW_ITEMS = 20;

function keyOf(item) {
  try {
    return canonicalUrl(item.url);
  } catch {
    return item.url;
  }
}

/**
 * Endless, deterministic stream of discovery rows.
 *
 *  - Every attempt derives its own RNG from (seed, scope, attempt index), so the same seed
 *    replays the same sequence.
 *  - A recipe signature is never used twice.
 *  - A title shown in one row is never shown in another row.
 *  - Rows with fewer than `minItems` usable titles are dropped and the next recipe is tried.
 *
 * `fetchPage(spec, page)` must resolve to { movies, hasMore, page }.
 * `filterItems(items)` removes titles the user already knows.
 */
export function createRowGenerator({
  scope,
  seed,
  ctx = {},
  fetchPage,
  filterItems = (items) => items,
  minItems = DEFAULT_MIN_ITEMS,
  maxAttempts = DEFAULT_MAX_ATTEMPTS,
}) {
  const used = new Set();
  const shown = new Set();
  let attempt = 0;
  let produced = 0;
  let previousKind = null;
  let exhausted = false;
  const fullCtx = { ...ctx, scope };

  const claim = (items) => {
    const out = [];
    for (const item of items) {
      const key = keyOf(item);
      if (shown.has(key)) continue;
      shown.add(key);
      out.push(item);
    }
    return out;
  };

  const unclaimed = (items) => items.filter((item) => !shown.has(keyOf(item)));

  async function buildRow(recipe, rng) {
    if (recipe.staticItems) {
      const unique = [];
      const seenHere = new Set();
      for (const item of recipe.staticItems) {
        const key = keyOf(item);
        if (seenHere.has(key)) continue;
        seenHere.add(key);
        unique.push(item);
      }
      const usable = unclaimed(filterItems(unique));
      return { movies: usable, hasMore: false, page: 1 };
    }

    let page = recipe.page;
    let result = await fetchPage(recipe.spec, page);
    if ((!result?.movies || result.movies.length === 0) && page > 1) {
      page = 1;
      result = await fetchPage(recipe.spec, page);
    }
    const usable = unclaimed(filterItems(result?.movies || []));
    return { movies: usable, hasMore: Boolean(result?.hasMore), page: result?.page || page };
  }

  return {
    markShown(items) {
      for (const item of items || []) shown.add(keyOf(item));
    },

    isExhausted() {
      return exhausted;
    },

    get producedCount() {
      return produced;
    },

    async next() {
      if (exhausted) return null;
      const firstAttempt = attempt;
      for (let i = 0; i < maxAttempts; i += 1) {
        const rng = createRng(seed, scope, attempt);
        attempt += 1;
        const recipe = makeRecipe(fullCtx, rng, previousKind);
        if (!recipe || used.has(recipe.signature)) continue;
        used.add(recipe.signature);

        let built;
        try {
          built = await buildRow(recipe, rng);
        } catch {
          continue;
        }
        if (built.movies.length < minItems) continue;

        previousKind = recipe.kind;
        const movies = claim(seededShuffle(built.movies, rng).slice(0, MAX_ROW_ITEMS));
        produced += 1;
        return {
          rowId: `gen_${recipe.signature}`,
          titleKey: recipe.titleKey,
          titleArgs: recipe.titleArgs,
          mediaType: recipe.mediaType,
          movies,
          feed: recipe.spec,
          page: built.page,
          hasMore: built.hasMore,
          kind: recipe.kind,
          attempts: attempt - firstAttempt,
        };
      }
      exhausted = true;
      return null;
    },
  };
}

export function formatRowTitle(row, translate, mixedMedia = false) {
  const base = translate(row.titleKey, ...(row.titleArgs || []));
  if (!mixedMedia || !row.mediaType) return base;
  const suffix = row.mediaType === 'TV' ? translate('common_tab_series') : translate('common_tab_movies');
  return `${base} · ${suffix}`;
}
