import { canonicalUrl, parseMediaRef } from '../models/mediaRef.js';
import { createRng, seededShuffle } from './rowRandom.js';
import { getProfileDetails } from './tmdbClient.js';

const MAX_PROFILE_ENTRIES = 8;
const FETCH_CONCURRENCY = 6;

function collectSeedRefs(favorites, progress) {
  const refs = new Map();
  const add = (raw, isTvHint) => {
    const ref = parseMediaRef(raw, isTvHint);
    if (!ref) return;
    const parent = parseMediaRef(ref.parentKey, ref.isTvShow);
    if (parent && !refs.has(parent.canonicalKey)) refs.set(parent.canonicalKey, parent);
  };
  for (const fav of favorites) add(fav.url, fav.isTvShow);
  for (const p of progress) {
    const pct = p.progressPercentage ?? 0;
    const completed = p.kind === 'Watched' || p.kind === 'NextEpisode' || pct >= 0.95;
    if (!completed && pct < 0.25) continue;
    add(p.parentUrl || p.url, p.season != null || String(p.parentUrl).startsWith('show_'));
  }
  return [...refs.values()];
}

async function mapWithConcurrency(items, limit, fn) {
  const results = new Array(items.length);
  let cursor = 0;
  const workers = Array.from({ length: Math.min(limit, items.length) }, async () => {
    while (cursor < items.length) {
      const idx = cursor;
      cursor += 1;
      results[idx] = await fn(items[idx]).catch(() => null);
    }
  });
  await Promise.all(workers);
  return results;
}

/**
 * Samples a few titles the user cares about (favorites, watched, in progress) and loads their
 * keywords, director, cast, recommendations and similar titles with ONE request each
 * (append_to_response). The sample changes with the seed, so profile based rows vary per launch.
 */
export async function buildTasteProfile({
  favorites = [],
  progress = [],
  seed,
  max = MAX_PROFILE_ENTRIES,
  loadDetails = getProfileDetails,
} = {}) {
  const refs = collectSeedRefs(favorites, progress);
  if (refs.length === 0) return { entries: [] };

  const rng = createRng(seed, 'taste-profile');
  const sample = seededShuffle(refs, rng).slice(0, max);
  const loaded = await mapWithConcurrency(sample, FETCH_CONCURRENCY, (ref) => loadDetails({ url: ref.canonicalKey, isTvShow: ref.isTvShow }));
  const entries = loaded.filter(Boolean);
  return { entries, knownKeys: new Set(refs.map((r) => canonicalUrl(r.canonicalKey))) };
}
