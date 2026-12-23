import { favoritesStore, deletedFavoritesStore } from './favoritesStore.js';
import { watchlistStore, deletedWatchlistStore } from './watchlistStore.js';
import { progressStore } from './progressStore.js';
import { dislikedStore } from './dislikedStore.js';
import { followedPeopleStore } from './followedPeopleStore.js';
import { followedReleasesStore } from '../api/followedReleases.js';
import { promptStateStore } from './promptStateStore.js';
import { newEpisodesStore } from './newEpisodesStore.js';
import { tvShowSettingsStore } from './tvShowSettingsStore.js';
import { searchHistoryStore } from './searchHistoryStore.js';
import { introMemoryStore } from './introMemoryStore.js';
import { resetOnboarding } from './onboardingStore.js';
import { HOME_SNAPSHOT_KEY } from './homeSnapshot.js';

/**
 * Wipes every user-owned library/history store (watch history, favorites, watchlist, dislikes,
 * followed people, prompt state, new episodes, per-show source settings, search history, learned intros).
 * Device preferences (language, quality, ...) and the session are intentionally left alone.
 */
export function clearAllLocalData() {
  progressStore.set([]);
  favoritesStore.set([]);
  deletedFavoritesStore.set([]);
  watchlistStore.set([]);
  deletedWatchlistStore.set([]);
  dislikedStore.set({ updatedAt: 0, items: [] });
  followedPeopleStore.set({ people: [] });
  followedReleasesStore.set({});
  promptStateStore.set({ updatedAt: 0, entries: [] });
  newEpisodesStore.set([]);
  tvShowSettingsStore.set({});
  searchHistoryStore.set([]);
  introMemoryStore.set({});
  resetOnboarding();
  try {
    if (typeof localStorage !== 'undefined') localStorage.removeItem(HOME_SNAPSHOT_KEY);
    if (typeof sessionStorage !== 'undefined') sessionStorage.removeItem(HOME_SNAPSHOT_KEY);
  } catch {
    // ignore storage errors
  }
}
