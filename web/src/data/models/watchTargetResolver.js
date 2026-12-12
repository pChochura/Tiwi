// Episode the series Watch button should open. Mirrors the series branch of
// feature/details/.../MovieDetailsStateExt.kt (pickSeriesWatchTarget).
import { canonicalUrl } from './mediaRef.js';

export const WatchTargetKind = {
  DEFAULT: 'default',
  CONTINUE: 'continue',
  NEXT: 'next',
  WATCH_AGAIN: 'watchAgain',
};

// The progress list keeps the furthest-ahead episode first, so the entry touched last is found by timestamp.
// Ties (e.g. "mark previous as watched" batches) go to the highest season/episode.
export function pickCurrentProgress(progressItems, showUrl) {
  const parent = canonicalUrl(showUrl, true);
  let best = null;
  for (const item of progressItems || []) {
    if (canonicalUrl(item.parentUrl, true) !== parent) continue;
    if (!best || isMoreRecent(item, best)) best = item;
  }
  return best;
}

function isMoreRecent(a, b) {
  const ta = a.timestamp || 0;
  const tb = b.timestamp || 0;
  if (ta !== tb) return ta > tb;
  const sa = a.season ?? 0;
  const sb = b.season ?? 0;
  if (sa !== sb) return sa > sb;
  return (a.episode ?? 0) > (b.episode ?? 0);
}

// `flatEpisodes` is every episode in playing order. Returns { kind, episode } where episode is one of them.
export function pickSeriesWatchTarget(flatEpisodes, progressItems, showUrl) {
  const first = flatEpisodes[0] || null;
  const current = pickCurrentProgress(progressItems, showUrl);
  if (!current) return { kind: WatchTargetKind.DEFAULT, episode: first };

  const currentUrl = canonicalUrl(current.url, true);
  const idx = flatEpisodes.findIndex((e) => canonicalUrl(e.url, true) === currentUrl);
  if (idx === -1) return { kind: WatchTargetKind.DEFAULT, episode: first };

  if (current.kind === 'Watched') {
    const next = flatEpisodes[idx + 1];
    if (next) return { kind: WatchTargetKind.NEXT, episode: next };
    return { kind: WatchTargetKind.WATCH_AGAIN, episode: first };
  }
  return { kind: WatchTargetKind.CONTINUE, episode: flatEpisodes[idx] };
}
