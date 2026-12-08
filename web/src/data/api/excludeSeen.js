import { canonicalUrl } from '../models/mediaRef.js';

function addCanonical(set, raw) {
  if (!raw) return;
  try {
    set.add(canonicalUrl(raw));
  } catch {
    set.add(String(raw));
  }
}

export function buildSeenSet({ favorites = [], watchlist = [], progress = [] } = {}) {
  const seen = new Set();
  for (const item of favorites) addCanonical(seen, item?.url);
  for (const item of watchlist) addCanonical(seen, item?.url);
  for (const item of progress) {
    addCanonical(seen, item?.url);
    addCanonical(seen, item?.parentUrl);
  }
  return seen;
}

/**
 * Drops titles the user already knows (favorites, watch later, anything with progress).
 * Pure so it can be unit tested and reused by every tab.
 */
export function excludeSeen(items, library) {
  const seen = library instanceof Set ? library : buildSeenSet(library);
  return (items || []).filter((item) => {
    if (!item?.url) return false;
    try {
      return !seen.has(canonicalUrl(item.url));
    } catch {
      return !seen.has(item.url);
    }
  });
}
