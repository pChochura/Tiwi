import { getMovieCategories, getTvCategories } from './tmdbClient.js';
import { buildTasteProfile } from './tasteProfile.js';
import { RowScope } from './rowRecipes.js';

function toNameMap(categories) {
  const map = new Map();
  for (const c of categories || []) map.set(Number(c.id), c.name);
  return map;
}

/**
 * Collects everything a row generator needs: localized genre names and (for personal tabs)
 * the taste profile. Kids never uses the taste profile.
 */
export async function buildRowContext({ scope, seed, favorites = [], progress = [] }) {
  const [movieGenres, tvGenres] = await Promise.all([
    getMovieCategories().catch(() => []),
    getTvCategories().catch(() => []),
  ]);
  const ctx = {
    scope,
    genreNames: { movie: toNameMap(movieGenres), tv: toNameMap(tvGenres) },
    profile: { entries: [] },
  };
  if (scope !== RowScope.KIDS) {
    ctx.profile = await buildTasteProfile({ favorites, progress, seed }).catch(() => ({ entries: [] }));
  }
  return ctx;
}
