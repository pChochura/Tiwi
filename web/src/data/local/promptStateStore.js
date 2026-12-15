import { createPersistedStore, useStore } from './createStore.js';

// Answered and snoozed Home prompt cards ("Did you like...?", "Finish what you started", ...).
// Synced through the `preferences` map, in the same JSON shape as the Android client.
export const PROMPT_STATE_SYNC_PREFERENCE_KEY = 'prompt_state';

const DAY_MS = 24 * 60 * 60 * 1000;
export const MAX_PROMPT_ENTRIES = 200;

/** How long an answered prompt stays hidden, per prompt type. */
export const PROMPT_SNOOZE_MS = {
  did_you_like: 365 * DAY_MS,
  finish_started: 14 * DAY_MS,
  what_think: 30 * DAY_MS,
  rewatch: 60 * DAY_MS,
  similar: 30 * DAY_MS,
  new_season: 60 * DAY_MS,
  rate: 365 * DAY_MS,
  watchlist_nudge: 14 * DAY_MS,
  // Closed with a card's × button: no prompt card about the title for a while.
  dismissed: 30 * DAY_MS,
};

const EMPTY_STATE = { updatedAt: 0, entries: [] };

function sanitizeEntry(raw, now) {
  if (!raw || typeof raw.type !== 'string' || typeof raw.url !== 'string' || !raw.url) return null;
  const until = Number(raw.until);
  if (!Number.isFinite(until) || until <= now) return null;
  return { type: raw.type, url: raw.url, until };
}

export function sanitizePromptState(raw, now = Date.now()) {
  if (!raw || typeof raw !== 'object' || !Array.isArray(raw.entries)) return EMPTY_STATE;
  const seen = new Set();
  const entries = [];
  for (const entry of raw.entries) {
    const clean = sanitizeEntry(entry, now);
    const key = clean && `${clean.type}:${clean.url}`;
    if (clean && !seen.has(key)) {
      seen.add(key);
      entries.push(clean);
    }
  }
  return {
    updatedAt: Number(raw.updatedAt) > 0 ? Number(raw.updatedAt) : 0,
    entries: entries.slice(-MAX_PROMPT_ENTRIES),
  };
}

export const promptStateStore = createPersistedStore('tiwi_prompt_state', EMPTY_STATE, sanitizePromptState);

export function usePromptState() {
  return useStore(promptStateStore);
}

export function isPromptSnoozed(state, type, url, now = Date.now()) {
  return (state?.entries || []).some((e) => e.type === type && e.url === url && e.until > now);
}

/** Hides a prompt for `durationMs` (defaults to the type's window). */
export function snoozePrompt(type, url, durationMs = PROMPT_SNOOZE_MS[type] ?? 30 * DAY_MS, now = Date.now()) {
  promptStateStore.set((prev) => {
    const entries = prev.entries.filter((e) => !(e.type === type && e.url === url) && e.until > now);
    entries.push({ type, url, until: now + durationMs });
    return {
      updatedAt: Math.max(now, prev.updatedAt + 1),
      entries: entries.slice(-MAX_PROMPT_ENTRIES),
    };
  });
}

export function promptStateSnapshotForSync() {
  const state = promptStateStore.get();
  if (state.updatedAt <= 0) return null;
  return JSON.stringify(state);
}

/** Applies a snapshot from another device when it is newer than the local state. */
export function applyPromptStateSnapshot(encoded) {
  let parsed;
  try {
    parsed = sanitizePromptState(typeof encoded === 'string' ? JSON.parse(encoded) : encoded);
  } catch {
    return;
  }
  promptStateStore.set((prev) => (parsed.updatedAt > prev.updatedAt ? parsed : prev));
}
