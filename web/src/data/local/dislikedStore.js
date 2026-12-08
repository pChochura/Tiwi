import { createPersistedStore, useStore } from './createStore.js';
import { getParentKey } from '../models/mediaRef.js';
import { useMemo } from 'react';

// Titles the user asked not to see in recommendation rows ("Don't recommend").
// Synced through the `preferences` map, in the same JSON shape as the Android client.
export const DISLIKED_SYNC_PREFERENCE_KEY = 'disliked_titles';

const EMPTY_STATE = { updatedAt: 0, items: [] };

/** An episode or season counts as its whole series. */
export function dislikedKeyOf(url, isTvShow = null) {
  return getParentKey(url, isTvShow);
}

function sanitizeEntry(raw) {
  if (!raw || typeof raw.url !== 'string' || !raw.url) return null;
  return {
    url: dislikedKeyOf(raw.url, raw.isTvShow ?? null),
    titlePl: typeof raw.titlePl === 'string' ? raw.titlePl : '',
    posterUrl: typeof raw.posterUrl === 'string' ? raw.posterUrl : '',
    isTvShow: Boolean(raw.isTvShow),
    year: Number.isFinite(raw.year) ? raw.year : null,
  };
}

export function sanitizeDisliked(raw) {
  if (!raw || typeof raw !== 'object' || !Array.isArray(raw.items)) return EMPTY_STATE;
  const seen = new Set();
  const items = [];
  for (const entry of raw.items) {
    const clean = sanitizeEntry(entry);
    if (clean && !seen.has(clean.url)) {
      seen.add(clean.url);
      items.push(clean);
    }
  }
  return { updatedAt: Number(raw.updatedAt) > 0 ? Number(raw.updatedAt) : 0, items };
}

export const dislikedStore = createPersistedStore('tiwi_disliked', EMPTY_STATE, sanitizeDisliked);

export function useDisliked() {
  return useStore(dislikedStore);
}

export function useDislikedKeys() {
  const state = useDisliked();
  return useMemo(() => new Set(state.items.map((i) => i.url)), [state]);
}

export function isDisliked(url, isTvShow = null) {
  const key = dislikedKeyOf(url, isTvShow);
  return dislikedStore.get().items.some((i) => i.url === key);
}

function touch(items, previous) {
  return { updatedAt: Math.max(Date.now(), previous.updatedAt + 1), items };
}

export function dislikeTitle(movie) {
  const entry = sanitizeEntry(movie);
  if (!entry) return false;
  dislikedStore.set((prev) =>
    prev.items.some((i) => i.url === entry.url) ? prev : touch([...prev.items, entry], prev),
  );
  return true;
}

export function undoDislike(url, isTvShow = null) {
  const key = dislikedKeyOf(url, isTvShow);
  dislikedStore.set((prev) =>
    prev.items.some((i) => i.url === key)
      ? touch(prev.items.filter((i) => i.url !== key), prev)
      : prev,
  );
}

/** Value of the synced preference, or null when the user never used the feature. */
// The sync server limits a request body to 100 KB and the list shares it with the watch progress,
// so the synced copy keeps only the newest titles and no posters.
export const MAX_SYNCED_DISLIKED = 300;

export function dislikedSnapshotForSync() {
  const state = dislikedStore.get();
  if (state.updatedAt <= 0) return null;
  return JSON.stringify({
    updatedAt: state.updatedAt,
    items: state.items
      .slice(-MAX_SYNCED_DISLIKED)
      .map(({ url, titlePl, isTvShow }) => ({ url, titlePl, isTvShow })),
  });
}

/** Applies a snapshot from another device when it is newer than the local state. */
export function applyDislikedSnapshot(encoded) {
  let parsed;
  try {
    parsed = sanitizeDisliked(typeof encoded === 'string' ? JSON.parse(encoded) : encoded);
  } catch {
    return;
  }
  dislikedStore.set((prev) => (parsed.updatedAt > prev.updatedAt ? parsed : prev));
}

export function withoutDislikedItems(items, keys) {
  if (!Array.isArray(items) || !keys || keys.size === 0) return items;
  const blocked = (m) => keys.has(dislikedKeyOf(m.url, m.isTvShow ?? null));
  return items.some(blocked) ? items.filter((m) => !blocked(m)) : items;
}

/** Filters the `movies` of each section. With `dropEmpty`, sections left without titles go away. */
export function withoutDislikedSections(sections, keys, { dropEmpty = false } = {}) {
  if (!Array.isArray(sections) || !keys || keys.size === 0) return sections;
  let changed = false;
  const next = [];
  for (const section of sections) {
    const movies = withoutDislikedItems(section.movies || [], keys);
    if (movies === section.movies) {
      next.push(section);
      continue;
    }
    changed = true;
    if (dropEmpty && movies.length === 0 && !section.hasMore) continue;
    next.push({ ...section, movies });
  }
  return changed ? next : sections;
}
