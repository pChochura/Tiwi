import { lazy } from 'react';
import { createLoader } from './createLoader.js';

// Screens that are not needed for the first paint are split into their own chunks.
export const loadMovieDetailsScreen = createLoader(() => import('./screens/MovieDetailsScreen.jsx'));
export const loadPlayerScreen = createLoader(() => import('./screens/PlayerScreen.jsx'));
export const loadSearchScreen = createLoader(() => import('./screens/SearchScreen.jsx'));
export const loadCollectionScreen = createLoader(() => import('./screens/CollectionScreen.jsx'));
export const loadActorScreen = createLoader(() => import('./screens/ActorScreen.jsx'));
export const loadFavoritesScreen = createLoader(() => import('./screens/FavoritesScreen.jsx'));
export const loadWatchHistoryScreen = createLoader(() => import('./screens/WatchHistoryScreen.jsx'));
export const loadLoginScreen = createLoader(() => import('./screens/LoginScreen.jsx'));
export const loadOnboardingScreen = createLoader(() => import('./screens/OnboardingScreen.jsx'));
export const loadPairDeviceScreen = createLoader(() => import('./screens/PairDeviceScreen.jsx'));
export const loadScreensaverOverlay = createLoader(() => import('./screens/ScreensaverOverlay.jsx'));
export const loadDownloadsScreen = createLoader(() => import('./screens/DownloadsScreen.jsx'));
export const loadOfflinePlayerScreen = createLoader(() => import('./screens/OfflinePlayerScreen.jsx'));
export const loadOfflineDetailsScreen = createLoader(() => import('./screens/OfflineDetailsScreen.jsx'));
export const loadDownloadSourcesOverlay = createLoader(() => import('./components/DownloadSourcesOverlay.jsx'));
export const loadAppSettingsMenu = createLoader(() => import('./menus/appSettingsMenu.js'));

export const MovieDetailsScreen = lazy(loadMovieDetailsScreen);
export const PlayerScreen = lazy(loadPlayerScreen);
export const SearchScreen = lazy(loadSearchScreen);
export const CollectionScreen = lazy(loadCollectionScreen);
export const ActorScreen = lazy(loadActorScreen);
export const FavoritesScreen = lazy(loadFavoritesScreen);
export const WatchHistoryScreen = lazy(loadWatchHistoryScreen);
export const LoginScreen = lazy(loadLoginScreen);
export const OnboardingScreen = lazy(loadOnboardingScreen);
export const PairDeviceScreen = lazy(loadPairDeviceScreen);
export const ScreensaverOverlay = lazy(loadScreensaverOverlay);
export const DownloadsScreen = lazy(loadDownloadsScreen);
export const OfflinePlayerScreen = lazy(loadOfflinePlayerScreen);
export const OfflineDetailsScreen = lazy(loadOfflineDetailsScreen);
export const DownloadSourcesOverlay = lazy(loadDownloadSourcesOverlay);

/** Idempotent: safe to call on every focus/hover. Errors are swallowed (prefetch only). */
export function preloadDetails() {
  loadMovieDetailsScreen().catch(() => {});
}

export function preloadPlayer() {
  loadPlayerScreen().catch(() => {});
}
