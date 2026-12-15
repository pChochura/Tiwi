import { useEffect, useMemo, useState } from 'react';
import { getMediaDetails } from '../data/api/tmdbClient.js';
import { canonicalUrl } from '../data/models/mediaRef.js';

/** A collection needs at least this many parts to get a banner. */
export const MIN_COLLECTION_PARTS = 3;
/** Movies looked up (one details request each) before giving up. */
const MAX_LOOKUPS = 6;

/** Lookups by canonical movie url, kept for the session: a collection (or null) per movie. */
const lookups = new Map();

/** The movie and its collection when it has at least MIN_COLLECTION_PARTS parts, else null. */
async function lookupCollection(movie, fetchDetails) {
  const key = canonicalUrl(movie.url);
  if (lookups.has(key)) return lookups.get(key);
  let found = null;
  try {
    const details = await fetchDetails({ url: movie.url, isTvShow: false });
    const parts = details?.collectionMovies || [];
    if (parts.length >= MIN_COLLECTION_PARTS) {
      found = {
        movie: { ...movie, ...details.baseItem, url: movie.url },
        parts,
      };
    }
  } catch {
    // A failed lookup is not cached, so a later visit can try again.
    return null;
  }
  lookups.set(key, found);
  return found;
}

/**
 * Favorite and finished movies, in that order, without duplicates: the titles whose collection
 * the banner can show.
 */
export function collectionCandidates(favorites, progress) {
  const seen = new Set();
  const out = [];
  const add = (item) => {
    if (!item?.url || item.isTvShow) return;
    const key = canonicalUrl(item.url);
    if (seen.has(key) || !key.startsWith('movie_')) return;
    seen.add(key);
    out.push(item);
  };
  favorites.forEach(add);
  progress
    .filter((p) => p.kind === 'Watched' && (!p.parentUrl || p.parentUrl === p.url))
    .forEach((p) => add({ url: p.url, titlePl: p.titlePl, posterUrl: p.posterUrl, isTvShow: false }));
  return out;
}

/**
 * The banner of the first favorite or finished movie that belongs to a collection of at least
 * three parts: `{ movie, parts }`, or null while looking or when there is none. Looked up once
 * per session and movie. Mirrors the Android collection banner.
 */
export function useCollectionBanner({ enabled, favorites, progress, fetchDetails = getMediaDetails }) {
  const candidates = useMemo(
    () => (enabled ? collectionCandidates(favorites, progress).slice(0, MAX_LOOKUPS) : []),
    [enabled, favorites, progress],
  );
  const signature = candidates.map((c) => c.url).join(',');
  const [banner, setBanner] = useState(null);

  useEffect(() => {
    let cancelled = false;
    (async () => {
      for (const candidate of candidates) {
        const found = await lookupCollection(candidate, fetchDetails);
        if (cancelled) return;
        if (found) {
          setBanner(found);
          return;
        }
      }
      if (!cancelled) setBanner(null);
    })();
    return () => {
      cancelled = true;
    };
    // `signature` stands for `candidates`: their identity changes with every store update.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [signature, fetchDetails]);

  return banner;
}
