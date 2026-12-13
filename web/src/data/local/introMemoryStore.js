import { createPersistedStore, useStore } from './createStore.js';
import { pickLearnedEntry } from '../api/introMemory.js';

function sanitizeEntry(raw) {
  if (!raw || typeof raw !== 'object') return null;
  const startMs = Number(raw.startMs);
  const durationMs = Number(raw.durationMs);
  if (!Number.isFinite(startMs) || !Number.isFinite(durationMs) || startMs < 0 || durationMs <= 0) return null;
  return {
    startMs: Math.round(startMs),
    durationMs: Math.round(durationMs),
    misses: Number.isFinite(Number(raw.misses)) ? Number(raw.misses) : 0,
    confirmed: Boolean(raw.confirmed),
    updatedAt: Number.isFinite(Number(raw.updatedAt)) ? Number(raw.updatedAt) : 0,
  };
}

function sanitize(raw) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return {};
  const out = {};
  for (const [showKey, seasons] of Object.entries(raw)) {
    if (!seasons || typeof seasons !== 'object') continue;
    const clean = {};
    for (const [season, entry] of Object.entries(seasons)) {
      const e = sanitizeEntry(entry);
      if (e) clean[season] = e;
    }
    if (Object.keys(clean).length > 0) out[showKey] = clean;
  }
  return out;
}

/** Locally remembered intro skips: `{ [showKey]: { [season]: entry } }`. */
export const introMemoryStore = createPersistedStore('tiwi_intro_memory', {}, sanitize);

export function useIntroMemory() {
  return useStore(introMemoryStore);
}

export function getLearnedIntro(showKey, season) {
  if (!showKey) return null;
  return pickLearnedEntry(introMemoryStore.get()[showKey], season);
}

export function saveLearnedIntro(showKey, season, entry) {
  if (!showKey || season == null) return;
  introMemoryStore.set((prev) => {
    const seasons = { ...(prev[showKey] || {}) };
    if (entry) seasons[String(season)] = entry;
    else delete seasons[String(season)];
    const next = { ...prev };
    if (Object.keys(seasons).length > 0) next[showKey] = seasons;
    else delete next[showKey];
    return next;
  });
}

/** Forgets every remembered intro of a show (used after the user keeps ignoring the prompt). */
export function clearLearnedIntro(showKey) {
  if (!showKey) return;
  introMemoryStore.set((prev) => {
    if (!prev[showKey]) return prev;
    const next = { ...prev };
    delete next[showKey];
    return next;
  });
}
