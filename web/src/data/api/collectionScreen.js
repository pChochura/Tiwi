/** Pure data rules of the standalone Collection screen. Mirrors the Android collection screen. */

/** All titles of the movie's collection, in the order the API returns them (empty when none). */
export function collectionScreenParts(details) {
  const parts = details?.collectionMovies;
  return Array.isArray(parts) ? parts.filter((p) => p?.url) : [];
}

/** The screen heading: the title given by the route, else built from the movie's own title. */
export function collectionScreenTitle(routeTitle, details, format) {
  if (routeTitle) return routeTitle;
  const name = details?.baseItem?.titlePl;
  return name ? format(name) : '';
}
