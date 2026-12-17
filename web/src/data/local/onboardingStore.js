import { createPersistedStore, useStore } from './createStore.js';

// `pending` is set right after a successful registration and cleared when the user finishes
// or skips the onboarding (or logs out), so an interrupted onboarding resumes on next launch.
export const onboardingStore = createPersistedStore(
  'tiwi_onboarding',
  { pending: false },
  (raw) => ({ pending: Boolean(raw && raw.pending) }),
);

export function useOnboardingPending() {
  return useStore(onboardingStore).pending;
}

export function isOnboardingPending() {
  return onboardingStore.get().pending;
}

export function setOnboardingPending(pending) {
  onboardingStore.set({ pending: Boolean(pending) });
}
