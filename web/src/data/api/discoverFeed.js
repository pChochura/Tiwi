import { canonicalUrl } from '../models/mediaRef.js';
import { getPersonalizedRecommendations } from './recommendationManager.js';
import { pickSurprise } from './homeSectionPlanner.js';
import { loadSurprisePool } from './surprisePool.js';
import { getHeroEnrichment } from './tmdbClient.js';
import { extractYoutubeVideoId } from './videoUrlResolver.js';

// Titles of the trailer feed (web on mobile viewports only): the same taste-weighted, unseen picks
// as "Surprise me", limited to titles with a trailer.

/** Titles looked up per round; the ones without a trailer are dropped. */
export const DISCOVER_LOOKUPS = 10;
/** A batch smaller than this triggers another round. */
export const DISCOVER_MIN_BATCH = 4;
const MAX_ROUNDS = 3;

/**
 * The next titles of the feed, each with `youtubeId`, `logoUrl`, `certification`, `genres` and
 * `duration`. `shown` holds the canonical urls already looked up and is extended here. Empty when
 * nothing could be loaded. `page` is the page of the personal recommendations.
 */
export async function loadDiscoverBatch({
  favorites,
  watchlist,
  progress,
  dislikedKeys,
  rng,
  shown,
  page = 1,
  loadPool = loadSurprisePool,
  recommend = getPersonalizedRecommendations,
  enrich = getHeroEnrichment,
}) {
  const batch = [];
  for (let round = 0; round < MAX_ROUNDS && batch.length < DISCOVER_MIN_BATCH; round += 1) {
    const [recommended, popular] = await Promise.all([
      round === 0 ? Promise.resolve(recommend(page)).catch(() => null) : null,
      loadPool({ favorites, watchlist, rng }),
    ]);
    let pool = [...(recommended?.movies || []), ...popular].filter(
      (item) => item.backgroundUrl && !shown.has(canonicalUrl(item.url)),
    );
    const picks = [];
    while (picks.length < DISCOVER_LOOKUPS) {
      const pick = pickSurprise({ pool, favorites, watchlist, progress, dislikedKeys, rng });
      if (!pick) break;
      picks.push(pick);
      pool = pool.filter((item) => item.url !== pick.url);
    }
    const extras = await Promise.all(
      picks.map((item) =>
        Promise.resolve(enrich({ url: item.url, isTvShow: item.isTvShow })).catch(() => null),
      ),
    );
    picks.forEach((item, i) => {
      // A failed lookup may work later, so the title is not used up.
      if (!extras[i]) return;
      shown.add(canonicalUrl(item.url));
      const { trailerUrl, ...details } = extras[i];
      const youtubeId = extractYoutubeVideoId(trailerUrl);
      if (youtubeId) batch.push({ ...item, ...details, youtubeId });
    });
  }
  return batch;
}
