import React, { Suspense, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { t } from './i18n/index.js';
import {
  TMDB_API_KEY,
  getTvSummaryForEpisodeCheck,
} from './data/api/tmdbClient.js';
import { isStreamApiConfigured, wakeUpStreamApi } from './data/api/streamApiClient.js';
import { useSetting, useSettings } from './data/local/settingsStore.js';
import { useDisliked } from './data/local/dislikedStore.js';
import { useSession } from './data/local/sessionStore.js';
import { useOnboardingPending } from './data/local/onboardingStore.js';
import { checkForNewEpisodes } from './data/local/newEpisodesStore.js';
import { parseMediaRef } from './data/models/mediaRef.js';
import { triggerSync, useSyncStatus } from './data/sync/syncManager.js';
import { getPolishSystemVoices } from './player/lektor/systemLektorSpeech.js';
import { restoreSavedFocus } from './focus/focusRestoration.js';
import { installTvFocusManager } from './focus/tvFocusManager.js';
import TiwiNavigationBar from './components/TiwiNavigationBar.jsx';
import TiwiOverlayMenu from './components/TiwiOverlayMenu.jsx';
import TiwiToast from './components/TiwiToast.jsx';
import OfflineBanner from './components/OfflineBanner.jsx';
import { connectivity, useOnlineStatus } from './offline/connectivity.js';
import { isOfflineModeEnabled } from './featureFlags.js';
import { setOpenDownloadsHandler, setPlayDownloadHandler } from './offline/offlineNav.js';
import { setDownloadSourcesOpener } from './offline/downloadUi.js';
import { startDownloadEngine } from './offline/downloads.js';
import { downloadsStore } from './offline/downloadsStore.js';
import { DownloadStatus, downloadIdFor } from './offline/downloadModel.js';
import { isDownloaded, useDownloads } from './offline/downloadsStore.js';
import { useDownloadSettings } from './offline/downloadSettings.js';
import TiwiFullscreenLoader from './components/TiwiFullscreenLoader.jsx';
import {
  ActorScreen,
  CollectionScreen,
  DownloadSourcesOverlay,
  DownloadsScreen,
  FavoritesScreen,
  LoginScreen,
  MovieDetailsScreen,
  OfflineDetailsScreen,
  OfflinePlayerScreen,
  OnboardingScreen,
  PairDeviceScreen,
  PlayerScreen,
  ScreensaverOverlay,
  SearchScreen,
  WatchHistoryScreen,
  loadAppSettingsMenu,
} from './lazyScreens.js';
import { subscribeAppToast } from './data/local/toaster.js';
import { handleOverlayPopstate, resetOverlayHistory } from './components/overlayHistoryManager.js';
import HomeScreen from './screens/HomeScreen.jsx';
import { ForKidsScreen, MoviesScreen, TvShowsScreen } from './screens/CatalogScreen.jsx';
import { diag, describeNavigation, telemetry } from './telemetry/telemetry.js';
import { analytics } from './telemetry/analytics.js';
import { useDiagnosticsEnabled } from './telemetry/diagnostics.js';

const TOP_LEVEL_TABS = new Set(['search', 'home', 'movies', 'tvshows', 'forkids', 'downloads']);
const FULLSCREEN_ROUTES = new Set(['player', 'offlineplayer']);
const BACK_BAR_ROUTES = new Set(['details', 'theme', 'collection', 'actor', 'favorites', 'watchhistory', 'login', 'pair']);
const SYNC_INTERVAL_MS = 6 * 60 * 60 * 1000;

function routeToHash(route) {
  if (!route) return 'home';
  if (route.name === 'details') {
    const target = route.request?.url || route.episodeUrl || '';
    return target ? `details/${encodeURIComponent(target)}` : 'home';
  }
  if (route.name === 'actor' && route.url) {
    return `actor/${encodeURIComponent(route.url)}`;
  }
  if (route.name === 'theme' && route.category?.id) {
    return `theme/${encodeURIComponent(route.category.id)}/${encodeURIComponent(route.category.name || '')}/${encodeURIComponent(route.excludeUrl || '')}/${route.isTvShow ? 'tv' : 'movie'}`;
  }
  if (route.name === 'collection' && route.url) {
    return `collection/${encodeURIComponent(route.url)}/${encodeURIComponent(route.title || '')}`;
  }
  if (route.name === 'player' && route.url) {
    return `player/${encodeURIComponent(route.url)}`;
  }
  if (route.name === 'offlineplayer' && route.id) {
    return `offline/${encodeURIComponent(route.id)}`;
  }
  if (route.name === 'pair') {
    return route.code ? `pair?code=${encodeURIComponent(route.code)}` : 'pair';
  }
  return route.name || 'home';
}

function parseInitialStack() {
  if (typeof window === 'undefined') return [{ name: 'home' }];
  const stack = parseInitialStackRaw();
  // Offline screens exist only with the offline mode flag
  const top = stack[stack.length - 1]?.name;
  if (!isOfflineModeEnabled() && (top === 'downloads' || top === 'offlineplayer')) return [{ name: 'home' }];
  return stack;
}

function parseInitialStackRaw() {
  const path = window.location.pathname.replace(/^\/+/, '').replace(/\/+$/, '');
  const urlParams = new URLSearchParams(window.location.search);
  const codeParam = urlParams.get('code') || '';

  if (path === 'pair') {
    return [{ name: 'home' }, { name: 'pair', code: codeParam }];
  }

  const raw = window.location.hash.replace(/^#\/?/, '').trim();
  if (raw === 'pair' || raw.startsWith('pair?') || raw.startsWith('pair/')) {
    const hashQuery = raw.includes('?') ? raw.slice(raw.indexOf('?')) : '';
    const hashParams = new URLSearchParams(hashQuery);
    const code = hashParams.get('code') || codeParam;
    return [{ name: 'home' }, { name: 'pair', code }];
  }
  if (!raw || raw === 'home') return [{ name: 'home' }];
  if (TOP_LEVEL_TABS.has(raw)) return [{ name: raw }];
  if (raw === 'favorites' || raw === 'watchhistory' || raw === 'login') {
    return [{ name: 'home' }, { name: raw }];
  }
  if (raw.startsWith('details/')) {
    const id = decodeURIComponent(raw.slice('details/'.length));
    const ref = parseMediaRef(id);
    if (ref) {
      return [
        { name: 'home' },
        {
          name: 'details',
          request: { url: id, isTvShow: ref.isTvShow },
          autoPlay: false,
          episodeUrl: null,
        },
      ];
    }
  }
  if (raw.startsWith('actor/')) {
    const id = decodeURIComponent(raw.slice('actor/'.length));
    if (id) return [{ name: 'home' }, { name: 'actor', url: id }];
  }
  if (raw.startsWith('theme/')) {
    const parts = raw.slice('theme/'.length).split('/');
    const id = decodeURIComponent(parts[0] || '');
    const name = decodeURIComponent(parts[1] || '');
    if (id) {
      const excludeUrl = decodeURIComponent(parts[2] || '');
      const isTvShow = parts[3] === 'tv';
      return [{ name: 'home' }, { name: 'theme', category: { id, name }, excludeUrl, isTvShow }];
    }
  }
  if (raw.startsWith('collection/')) {
    const parts = raw.slice('collection/'.length).split('/');
    const id = decodeURIComponent(parts[0] || '');
    if (id && parseMediaRef(id)) {
      return [{ name: 'home' }, { name: 'collection', url: id, title: decodeURIComponent(parts[1] || '') }];
    }
  }
  if (raw.startsWith('player/')) {
    const id = decodeURIComponent(raw.slice('player/'.length));
    if (id) return [{ name: 'home' }, { name: 'player', url: id }];
  }
  if (raw.startsWith('offline/')) {
    const id = decodeURIComponent(raw.slice('offline/'.length));
    if (id) return [{ name: 'downloads' }, { name: 'offlineplayer', id }];
  }
  return [{ name: 'home' }];
}

/** Playing a title that is downloaded uses the local copy: it starts at once and works offline. */
function preferDownloadedPlayback(route) {
  if (route.name !== 'player' || route.isTrailer || !route.url || !isOfflineModeEnabled()) return route;
  const id = downloadIdFor(route.url, route.isTvShow ?? null);
  const record = id ? downloadsStore.getRecord(id) : null;
  if (record?.status !== DownloadStatus.COMPLETED) return route;
  return { name: 'offlineplayer', id, replace: route.replace };
}

/**
 * Owns the stores the settings menu depends on, so settings/session/sync/disliked changes
 * rebuild only this menu instead of re-rendering the whole app.
 */
function AppSettingsOverlay({
  buildMenu,
  systemVoices,
  onRefreshSystemVoices,
  onNavigate,
  onClose,
  onToast,
  onResetInactivity,
}) {
  const settings = useSettings();
  // Rebuilds the open settings menu when titles are hidden or restored
  const disliked = useDisliked();
  const session = useSession();
  const syncStatus = useSyncStatus();
  const diagnosticsEnabled = useDiagnosticsEnabled();
  // Downloads group of the menu shows live counts and device-local download preferences
  const downloads = useDownloads();
  const downloadSettings = useDownloadSettings();

  const menuData = useMemo(
    () =>
      buildMenu({
        settings,
        session,
        syncStatus,
        diagnosticsEnabled,
        systemVoices,
        onRefreshSystemVoices,
        onNavigate,
        onClose,
        onToast,
      }),
    [buildMenu, settings, disliked, session, syncStatus, diagnosticsEnabled, downloads, downloadSettings, systemVoices, onRefreshSystemVoices, onNavigate, onClose, onToast],
  );

  return <TiwiOverlayMenu menuData={menuData} onClose={onClose} onResetInactivity={onResetInactivity} />;
}

export default function App() {
  const [stack, setStack] = useState(parseInitialStack);
  const [overlayState, setOverlayState] = useState(null);
  const [toastMessage, setToastMessage] = useState(null);
  const [screensaverActive, setScreensaverActive] = useState(false);
  const [isVideoPlaying, setIsVideoPlaying] = useState(false);
  const [systemVoices, setSystemVoices] = useState(() => getPolishSystemVoices());
  const [envBannerDismissed, setEnvBannerDismissed] = useState(false);
  const [buildAppSettingsMenu, setBuildAppSettingsMenu] = useState(null);

  // Only the settings fields App itself needs; the full store is read by AppSettingsOverlay
  const appLanguage = useSetting('appLanguage');
  const screensaverEnabled = useSetting('screensaverEnabled');
  const screensaverInactivityTime = useSetting('screensaverInactivityTime');
  const screensaverSlideDuration = useSetting('screensaverSlideDuration');

  const overlayDismissRef = useRef(null);
  const inactivityTimerRef = useRef(null);
  const isInternalBackRef = useRef(false);
  const historyDepthRef = useRef(stack.length || 1);

  const current = stack[stack.length - 1] || { name: 'home' };
  const currentRef = useRef(current);
  currentRef.current = current;
  const overlayStateRef = useRef(overlayState);
  overlayStateRef.current = overlayState;
  const screensaverActiveRef = useRef(screensaverActive);
  screensaverActiveRef.current = screensaverActive;

  const showToast = useCallback((msg) => {
    if (!msg) return;
    setToastMessage(String(msg));
  }, []);

  useEffect(() => subscribeAppToast(showToast), [showToast]);

  // Navigation breadcrumbs: route names only (arguments can hold titles and URLs).
  const previousRouteNamesRef = useRef([]);
  useEffect(() => {
    const names = stack.map((r) => r.name || 'unknown');
    const action = describeNavigation(previousRouteNamesRef.current, names);
    if (action) {
      telemetry.breadcrumb('navigation', action, { screen: names[names.length - 1], depth: names.length });
    }
    telemetry.setContext('screen', names[names.length - 1]);
    const top = names[names.length - 1];
    if (top && top !== previousRouteNamesRef.current[previousRouteNamesRef.current.length - 1]) {
      analytics.screen(top);
    }
    previousRouteNamesRef.current = names;
  }, [stack]);

  const refreshSystemVoices = useCallback(() => {
    setSystemVoices(getPolishSystemVoices());
  }, []);

  useEffect(() => {
    refreshSystemVoices();
    if (typeof window === 'undefined' || !window.speechSynthesis) return undefined;
    window.speechSynthesis.addEventListener?.('voiceschanged', refreshSystemVoices);
    return () => {
      window.speechSynthesis.removeEventListener?.('voiceschanged', refreshSystemVoices);
    };
  }, [refreshSystemVoices]);

  // Seed initial history state if not yet tagged with depth
  useEffect(() => {
    if (typeof window === 'undefined') return;
    const initialHash = `#${routeToHash(current)}`;
    if (!window.history.state || typeof window.history.state.depth !== 'number') {
      window.history.replaceState({ depth: stack.length || 1 }, '', initialHash);
    }
  }, []);

  // Keep hash synchronized with current route without triggering hashchange loops
  useEffect(() => {
    if (typeof window === 'undefined') return;
    const targetHash = `#${routeToHash(current)}`;
    if (window.location.hash !== targetHash) {
      window.history.replaceState({ depth: historyDepthRef.current }, '', targetHash);
    }
  }, [current]);

  const closeOverlay = useCallback(() => {
    setOverlayState(null);
    const cb = overlayDismissRef.current;
    overlayDismissRef.current = null;
    if (cb) cb();
    setTimeout(() => restoreSavedFocus(), 40);
  }, []);

  const openCustomOverlay = useCallback((menuData, onClosedCallback = null) => {
    overlayDismissRef.current = typeof onClosedCallback === 'function' ? onClosedCallback : null;
    setOverlayState({ kind: 'custom', menuData });
  }, []);

  // Overlays that keep their own live state (the download source chooser)
  const openDownloadSourcesOverlay = useCallback((movie) => {
    if (!movie?.url) return;
    overlayDismissRef.current = null;
    setOverlayState({ kind: 'download_sources', movie });
  }, []);
  useEffect(() => setDownloadSourcesOpener(openDownloadSourcesOverlay), [openDownloadSourcesOverlay]);

  const openAppSettings = useCallback(() => {
    overlayDismissRef.current = null;
    // Load the settings menu builder on first open, then show the overlay
    loadAppSettingsMenu()
      .then((mod) => {
        setBuildAppSettingsMenu(() => mod.buildAppSettingsMenu);
        setOverlayState({ kind: 'app_settings' });
      })
      .catch((error) => diag.w('[App] Failed to load settings menu', error));
  }, []);

  const navigate = useCallback((rawRoute) => {
    if (!rawRoute?.name) return;
    const route = preferDownloadedPlayback(rawRoute);
    setScreensaverActive(false);
    resetOverlayHistory();
    setOverlayState(null);
    overlayDismissRef.current = null;

    if (typeof window !== 'undefined') {
      const targetHash = `#${routeToHash(route)}`;
      if (route.replace) {
        window.history.replaceState({ depth: historyDepthRef.current }, '', targetHash);
      } else {
        historyDepthRef.current += 1;
        window.history.pushState({ depth: historyDepthRef.current }, '', targetHash);
      }
    }

    setStack((prev) => {
      let cleaned = prev;
      // If navigating to player from a details route that had autoPlay: true,
      // clear autoPlay so returning from player later doesn't loop back!
      if (FULLSCREEN_ROUTES.has(route.name) && prev.length > 0) {
        const top = prev[prev.length - 1];
        if (top?.name === 'details' && top.autoPlay) {
          cleaned = [...prev.slice(0, -1), { ...top, autoPlay: false }];
        }
      }
      if (route.replace && cleaned.length > 0) {
        return [...cleaned.slice(0, -1), route];
      }
      if (TOP_LEVEL_TABS.has(route.name)) {
        return [{ name: route.name }];
      }
      return [...cleaned, route];
    });
    if (typeof window !== 'undefined') {
      window.scrollTo({ top: 0, behavior: 'instant' });
    }
  }, []);

  // A new account (or an interrupted onboarding) lands on the onboarding screen first
  const onboardingPending = useOnboardingPending();
  const { authToken } = useSession();
  useEffect(() => {
    if (onboardingPending && authToken && current.name !== 'onboarding') {
      navigate({ name: 'onboarding', replace: current.name === 'login' });
    }
  }, [onboardingPending, authToken, current.name, navigate]);

  const selectTopTab = useCallback((tabId) => {
    setScreensaverActive(false);
    setOverlayState(null);
    overlayDismissRef.current = null;

    if (typeof window !== 'undefined') {
      const targetHash = `#${tabId}`;
      if (window.location.hash !== targetHash) {
        historyDepthRef.current += 1;
        window.history.pushState({ depth: historyDepthRef.current }, '', targetHash);
      }
    }

    setStack([{ name: tabId }]);
    if (typeof window !== 'undefined') {
      window.scrollTo({ top: 0, behavior: 'instant' });
    }
  }, []);

  const openDownloadsTab = useCallback(() => selectTopTab('downloads'), [selectTopTab]);
  useEffect(() => setOpenDownloadsHandler(openDownloadsTab), [openDownloadsTab]);
  useEffect(() => setPlayDownloadHandler((id) => navigate({ name: 'offlineplayer', id })), [navigate]);

  const goBackInternal = useCallback(() => {
    const cur = currentRef.current;
    // When on the player screen, unconditionally close the player (never get blocked by stale overlays)
    if (FULLSCREEN_ROUTES.has(cur.name)) {
      setOverlayState(null);
      setScreensaverActive(false);
      setStack((prev) => {
        if (prev.length > 1) {
          const next = prev.slice(0, -1);
          const top = next[next.length - 1];
          if (top?.name === 'details' && top.autoPlay) {
            return [...next.slice(0, -1), { ...top, autoPlay: false }];
          }
          return next;
        }
        if (prev[0]?.name !== 'home') return [{ name: 'home' }];
        return prev;
      });
      setTimeout(() => restoreSavedFocus(), 60);
      return;
    }

    if (overlayStateRef.current) {
      closeOverlay();
      return;
    }
    if (screensaverActiveRef.current) {
      setScreensaverActive(false);
      return;
    }
    setStack((prev) => {
      if (prev.length > 1) {
        const next = prev.slice(0, -1);
        const top = next[next.length - 1];
        if (top?.name === 'details' && top.autoPlay) {
          return [...next.slice(0, -1), { ...top, autoPlay: false }];
        }
        return next;
      }
      if (prev[0]?.name !== 'home') return [{ name: 'home' }];
      return prev;
    });
    setTimeout(() => restoreSavedFocus(), 60);
  }, [closeOverlay]);

  // In-app Back trigger (Esc key, player top-bar back button, navbar back button)
  const goBack = useCallback(() => {
    if (typeof window !== 'undefined' && historyDepthRef.current > 1) {
      isInternalBackRef.current = true;
      historyDepthRef.current -= 1;
      window.history.back();
    }
    goBackInternal();
  }, [goBackInternal]);

  // Browser's back & forward buttons (popstate)
  useEffect(() => {
    if (typeof window === 'undefined') return undefined;
    const onPopState = (e) => {
      if (isInternalBackRef.current) {
        isInternalBackRef.current = false;
        return;
      }
      if (handleOverlayPopstate()) {
        return;
      }
      const targetDepth = e.state?.depth ?? Math.max(1, historyDepthRef.current - 1);
      historyDepthRef.current = Math.max(1, targetDepth);
      goBackInternal();
    };
    window.addEventListener('popstate', onPopState);
    return () => window.removeEventListener('popstate', onPopState);
  }, [goBackInternal]);

  const isAppSettingsOpen = overlayState?.kind === 'app_settings' && Boolean(buildAppSettingsMenu);
  const customMenuData = overlayState?.kind === 'custom' ? overlayState.menuData : null;
  const downloadSourcesMovie = overlayState?.kind === 'download_sources' ? overlayState.movie : null;
  const activeMenuData = isAppSettingsOpen || customMenuData || downloadSourcesMovie;

  // Install D-pad spatial focus & startup background services
  useEffect(() => {
    const uninstallFocus = installTvFocusManager();
    startDownloadEngine();
    wakeUpStreamApi();
    triggerSync();
    checkForNewEpisodes({ getTvSummaryForEpisodeCheck });

    const syncInterval = setInterval(() => {
      triggerSync();
    }, SYNC_INTERVAL_MS);

    // Whatever changed while offline is pushed as soon as the server is reachable again
    const offReconnect = connectivity.onReconnect(() => {
      triggerSync();
      wakeUpStreamApi();
    });

    return () => {
      uninstallFocus();
      clearInterval(syncInterval);
      offReconnect();
    };
  }, []);

  // Global Back (Escape / Backspace) outside Player / Overlay / Screensaver
  useEffect(() => {
    const onKeyDown = (e) => {
      if (FULLSCREEN_ROUTES.has(current.name) || activeMenuData || screensaverActive) return;
      const tag = document.activeElement?.tagName;
      const isTextInput = tag === 'INPUT' || tag === 'TEXTAREA';
      if (e.key === 'Escape' || (e.key === 'Backspace' && !isTextInput)) {
        if (current.name === 'onboarding') return;
        if (stack.length > 1 || current.name !== 'home') {
          e.preventDefault();
          e.stopPropagation();
          goBack();
        }
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [current.name, activeMenuData, screensaverActive, stack.length, goBack]);

  // Screensaver inactivity timer
  const screensaverSuppressed =
    !screensaverEnabled ||
    isVideoPlaying ||
    FULLSCREEN_ROUTES.has(current.name) ||
    current.name === 'login' ||
    current.name === 'onboarding' ||
    Boolean(activeMenuData);

  const resetInactivity = useCallback(() => {
    clearTimeout(inactivityTimerRef.current);
    if (screensaverSuppressed || screensaverActive) return;
    const delay = Math.max(30_000, screensaverInactivityTime || 120_000);
    inactivityTimerRef.current = setTimeout(() => {
      setScreensaverActive(true);
    }, delay);
  }, [screensaverSuppressed, screensaverActive, screensaverInactivityTime]);

  useEffect(() => {
    resetInactivity();
    if (screensaverSuppressed) return undefined;

    const onActivity = () => {
      if (screensaverActive) {
        setScreensaverActive(false);
      }
      resetInactivity();
    };
    const events = ['keydown', 'pointerdown', 'pointermove', 'wheel'];
    for (const evt of events) {
      window.addEventListener(evt, onActivity, { passive: true });
    }
    return () => {
      clearTimeout(inactivityTimerRef.current);
      for (const evt of events) {
        window.removeEventListener(evt, onActivity);
      }
    };
  }, [screensaverSuppressed, screensaverActive, resetInactivity]);

  const showNavigationBar = TOP_LEVEL_TABS.has(current.name);
  const showBackButton = BACK_BAR_ROUTES.has(current.name);

  const focusMainContent = useCallback(() => {
    const mainEl = document.querySelector('.tiwi-scaffold main, .filman-scaffold main');
    const first = mainEl?.querySelector('[data-focusable="true"]');
    first?.focus();
  }, []);

  const effectiveTmdbApiKey =
    (typeof window !== 'undefined' && window.__ENV__ && window.__ENV__.VITE_TMDB_API_KEY) ||
    TMDB_API_KEY;
  const effectiveStreamConfigured =
    (typeof window !== 'undefined' && window.__ENV__ && window.__ENV__.VITE_STREAM_API_CONFIGURED) ||
    isStreamApiConfigured;

  const missingEnvItems = [];
  if (!effectiveTmdbApiKey) missingEnvItems.push('TMDB_API_KEY');
  if (!effectiveStreamConfigured) missingEnvItems.push('STREAM_API_BASE_URL');

  const isOverlayOpen = Boolean(activeMenuData);
  // Offline, a downloaded title (or a series with downloaded episodes) opens from its saved copy
  const online = useOnlineStatus();
  const downloadsState = useDownloads();
  const showOfflineDetails =
    current.name === 'details' &&
    !online &&
    downloadsState.ready &&
    Boolean(current.request?.url) &&
    isDownloaded(current.request.url);

  return (
    <div className={`tiwi-scaffold ${isOverlayOpen ? 'tiwi-scaffold--overlay-active' : ''}`}>
      {!FULLSCREEN_ROUTES.has(current.name) && (
        <div
          className="tiwi-nav-container"
          inert={isOverlayOpen ? '' : undefined}
          aria-hidden={isOverlayOpen ? 'true' : undefined}
        >
          <TiwiNavigationBar
            currentRouteName={current.name}
            showNavigationBar={showNavigationBar}
            showBackButton={showBackButton}
            onSelectTab={selectTopTab}
            onBack={goBack}
            onOpenSettings={openAppSettings}
            onFocusContent={focusMainContent}
          />
        </div>
      )}

      <main
        key={appLanguage || 'default'}
        inert={isOverlayOpen ? '' : undefined}
        aria-hidden={isOverlayOpen ? 'true' : undefined}
      >
        <Suspense fallback={<TiwiFullscreenLoader />}>
        {current.name === 'home' && (
          <HomeScreen
            onNavigate={navigate}
            onOpenOverlay={openCustomOverlay}
            onCloseOverlay={closeOverlay}
            onToast={showToast}
          />
        )}
        {current.name === 'movies' && (
          <MoviesScreen
            onNavigate={navigate}
            onOpenOverlay={openCustomOverlay}
            onCloseOverlay={closeOverlay}
            onToast={showToast}
          />
        )}
        {current.name === 'tvshows' && (
          <TvShowsScreen
            onNavigate={navigate}
            onOpenOverlay={openCustomOverlay}
            onCloseOverlay={closeOverlay}
            onToast={showToast}
          />
        )}
        {current.name === 'forkids' && (
          <ForKidsScreen
            onNavigate={navigate}
            onOpenOverlay={openCustomOverlay}
            onCloseOverlay={closeOverlay}
            onToast={showToast}
          />
        )}
        {current.name === 'search' && (
          <SearchScreen
            onNavigate={navigate}
            onOpenOverlay={openCustomOverlay}
            onCloseOverlay={closeOverlay}
            onToast={showToast}
          />
        )}
        {current.name === 'theme' && (
          <SearchScreen
            initialTheme={current.category}
            excludedUrl={current.excludeUrl}
            isTvShow={Boolean(current.isTvShow)}
            onNavigate={navigate}
            onOpenOverlay={openCustomOverlay}
            onCloseOverlay={closeOverlay}
            onToast={showToast}
          />
        )}
        {current.name === 'collection' && (
          <CollectionScreen
            key={current.url}
            url={current.url}
            title={current.title}
            onNavigate={navigate}
            onOpenOverlay={openCustomOverlay}
            onCloseOverlay={closeOverlay}
            onToast={showToast}
          />
        )}
        {current.name === 'details' && showOfflineDetails && (
          <OfflineDetailsScreen
            key={`offline_${current.request?.url || ''}`}
            url={current.request?.url}
            isTvShow={current.request?.isTvShow}
            onNavigate={navigate}
            onOpenOverlay={openCustomOverlay}
          />
        )}
        {current.name === 'details' && !showOfflineDetails && (
          <MovieDetailsScreen
            key={`${current.request?.url || current.episodeUrl || ''}_${current.request?.isTvShow ? 'tv' : 'mv'}`}
            request={current.request}
            autoPlay={Boolean(current.autoPlay)}
            episodeUrl={current.episodeUrl || null}
            onNavigate={navigate}
            onOpenOverlay={openCustomOverlay}
            onCloseOverlay={closeOverlay}
            onToast={showToast}
          />
        )}
        {current.name === 'actor' && (
          <ActorScreen
            key={current.url}
            url={current.url}
            onNavigate={navigate}
            onOpenOverlay={openCustomOverlay}
            onCloseOverlay={closeOverlay}
            onToast={showToast}
          />
        )}
        {current.name === 'favorites' && (
          <FavoritesScreen
            onNavigate={navigate}
            onOpenOverlay={openCustomOverlay}
            onCloseOverlay={closeOverlay}
            onToast={showToast}
          />
        )}
        {current.name === 'watchhistory' && (
          <WatchHistoryScreen
            onNavigate={navigate}
            onOpenOverlay={openCustomOverlay}
            onCloseOverlay={closeOverlay}
            onToast={showToast}
          />
        )}
        {current.name === 'downloads' && (
          <DownloadsScreen
            onNavigate={navigate}
            onOpenOverlay={openCustomOverlay}
            onCloseOverlay={closeOverlay}
            onToast={showToast}
          />
        )}
        {current.name === 'offlineplayer' && (
          <OfflinePlayerScreen
            key={current.id}
            id={current.id}
            onBack={goBack}
            onPlaybackChange={setIsVideoPlaying}
          />
        )}
        {current.name === 'login' && (
          <LoginScreen
            onSuccess={({ isRegister } = {}) => {
              // A fresh registration continues into onboarding (see the onboarding effect)
              if (isRegister) return;
              showToast(t('overlay_menu_synced_just_now'));
              goBack();
            }}
            onBack={goBack}
          />
        )}
        {current.name === 'onboarding' && (
          <OnboardingScreen onFinish={() => navigate({ name: 'home' })} />
        )}
        {current.name === 'pair' && (
          <PairDeviceScreen
            initialCode={current.code}
            onSuccess={() => {
              showToast(t('pair_device_success'));
            }}
            onBack={goBack}
            onNavigate={navigate}
          />
        )}
        {current.name === 'player' && (
          <PlayerScreen
            url={current.url}
            title={current.title}
            description={current.description}
            isTrailer={current.isTrailer}
            onBack={goBack}
            onNavigate={navigate}
            onToast={showToast}
            onPlaybackChange={setIsVideoPlaying}
          />
        )}
        </Suspense>
      </main>

      {missingEnvItems.length > 0 && !envBannerDismissed && !FULLSCREEN_ROUTES.has(current.name) && (
        <div
          style={{
            position: 'fixed',
            bottom: 'var(--spacing-lg)',
            right: 'var(--spacing-lg)',
            zIndex: 150,
            maxWidth: '420px',
            padding: '12px 16px',
            borderRadius: 'var(--shape-medium)',
            background: 'rgba(147, 0, 10, 0.92)',
            color: 'var(--color-on-error-container)',
            border: '1px solid rgba(255, 218, 214, 0.35)',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: '12px',
          }}
        >
          <div className="type-body-small">
            <strong>{t('env_config_warning_title')}:</strong>{' '}
            {t('env_config_warning_desc')} {missingEnvItems.join(', ')}
          </div>
          <button
            type="button"
            onClick={() => setEnvBannerDismissed(true)}
            style={{
              background: 'rgba(255,255,255,0.18)',
              color: '#fff',
              borderRadius: 'var(--shape-small)',
              padding: '4px 10px',
              fontSize: '12px',
              fontWeight: 700,
              flexShrink: 0,
            }}
          >
            ✕
          </button>
        </div>
      )}

      {isAppSettingsOpen ? (
        <AppSettingsOverlay
          buildMenu={buildAppSettingsMenu}
          systemVoices={systemVoices}
          onRefreshSystemVoices={refreshSystemVoices}
          onNavigate={navigate}
          onClose={closeOverlay}
          onToast={showToast}
          onResetInactivity={resetInactivity}
        />
      ) : downloadSourcesMovie ? (
        <Suspense fallback={null}>
          <DownloadSourcesOverlay
            key={downloadSourcesMovie.url}
            movie={downloadSourcesMovie}
            onClose={closeOverlay}
            onResetInactivity={resetInactivity}
            onToast={showToast}
          />
        </Suspense>
      ) : (
        <TiwiOverlayMenu
          menuData={customMenuData}
          onClose={closeOverlay}
          onResetInactivity={resetInactivity}
        />
      )}

      {screensaverActive && (
        <Suspense fallback={null}>
        <ScreensaverOverlay
          slideDurationMs={screensaverSlideDuration}
          onDismiss={() => {
            setScreensaverActive(false);
            resetInactivity();
          }}
          onPlay={(item) => {
            setScreensaverActive(false);
            resetInactivity();
            navigate({
              name: 'details',
              request: { url: item.url, isTvShow: Boolean(item.isTvShow ?? parseMediaRef(item.url)?.isTvShow) },
              autoPlay: true,
            });
          }}
          onDetails={(item) => {
            setScreensaverActive(false);
            resetInactivity();
            navigate({
              name: 'details',
              request: { url: item.url, isTvShow: Boolean(item.isTvShow ?? parseMediaRef(item.url)?.isTvShow) },
              autoPlay: false,
            });
          }}
          onToast={showToast}
        />
        </Suspense>
      )}

      <OfflineBanner
        hidden={FULLSCREEN_ROUTES.has(current.name) || current.name === 'downloads'}
        onOpenDownloads={openDownloadsTab}
      />

      <TiwiToast message={toastMessage} onDismiss={() => setToastMessage(null)} />
    </div>
  );
}
