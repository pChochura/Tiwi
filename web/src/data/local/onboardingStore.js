import { createPersistedStore, useStore } from './createStore.js';

// `pending` is set right after a successful registration and cleared when the user finishes
// or skips the onboarding, so an interrupted onboarding resumes on next launch. The state is
// synced with the account (newest `updatedAt` wins), so it also resumes on another device.
export const ONBOARDING_SYNC_PREFERENCE_KEY = 'onboarding';

const EMPTY_STATE = { pending: false, updatedAt: 0 };

function sanitizeOnboarding(raw) {
  return {
    pending: Boolean(raw && raw.pending),
    updatedAt: Number(raw?.updatedAt) > 0 ? Number(raw.updatedAt) : 0,
  };
}

export const onboardingStore = createPersistedStore('tiwi_onboarding', EMPTY_STATE, sanitizeOnboarding);

export function useOnboardingPending() {
  return useStore(onboardingStore).pending;
}

export function isOnboardingPending() {
  return onboardingStore.get().pending;
}

export function setOnboardingPending(pending, now = Date.now()) {
  onboardingStore.set((prev) => ({
    pending: Boolean(pending),
    updatedAt: Math.max(now, prev.updatedAt + 1),
  }));
}

/** Forgets the onboarding state without marking it as changed (used on logout). */
export function resetOnboarding() {
  onboardingStore.set(EMPTY_STATE);
}

/** Value of the synced preference, or null when onboarding never started for this account. */
export function onboardingSnapshotForSync() {
  const state = onboardingStore.get();
  if (state.updatedAt <= 0) return null;
  return JSON.stringify(state);
}

/** Applies a snapshot from another device when it is newer than the local state. */
export function applyOnboardingSnapshot(encoded) {
  let parsed;
  try {
    parsed = sanitizeOnboarding(typeof encoded === 'string' ? JSON.parse(encoded) : encoded);
  } catch {
    return;
  }
  onboardingStore.set((prev) => (parsed.updatedAt > prev.updatedAt ? parsed : prev));
}
