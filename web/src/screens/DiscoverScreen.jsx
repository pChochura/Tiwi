import React, { useCallback, useEffect, useLayoutEffect, useRef, useState, useSyncExternalStore } from 'react';
import { t } from '../i18n/index.js';
import { getTrailer } from '../data/api/trailerClient.js';
import { useStore } from '../data/local/createStore.js';
import { discoverMutedStore } from '../data/local/discoverSoundStore.js';
import { dislikeTitle, dislikedKeyOf, undoDislike, useDislikedKeys } from '../data/local/dislikedStore.js';
import { toggleFavorite, useFavorites } from '../data/local/favoritesStore.js';
import { toggleWatchlist, useWatchlist } from '../data/local/watchlistStore.js';
import { showAppToast } from '../data/local/toaster.js';
import { canonicalUrl } from '../data/models/mediaRef.js';
import { useDiscoverFeed } from '../hooks/useDiscoverFeed.js';
import { useStableCallback } from '../hooks/useStableCallback.js';
import { analytics } from '../telemetry/analytics.js';
import { AnalyticsEvent, contentData, trackItemOpened } from '../telemetry/analyticsEvents.js';
import DiscoverSlide from '../components/DiscoverSlide.jsx';
import ErrorSection from '../components/sections/ErrorSection.jsx';
import { IconBack, IconVolumeOff, IconVolumeOn } from '../components/Icons.jsx';

/** Whether the app is in the background, where trailers must not play on. */
function usePageHidden() {
  return useSyncExternalStore(
    (listener) => {
      document.addEventListener('visibilitychange', listener);
      return () => document.removeEventListener('visibilitychange', listener);
    },
    () => document.hidden,
  );
}

/**
 * The trailer feed: one title per screen, swiped vertically, with its trailer filling the
 * screen. Opened from its question card on Home (mobile layout only).
 */
export default function DiscoverScreen({ feedId, onBack, onNavigate }) {
  const { items, index, setIndex, drop, failed, retry } = useDiscoverFeed(feedId);
  const current = items[index] || null;
  const mutedPreference = useStore(discoverMutedStore);
  // The browser refused sound for now; the preference stays.
  const [soundBlocked, setSoundBlocked] = useState(false);
  const muted = mutedPreference || soundBlocked;
  const audioRef = useRef(null);
  const [userPaused, setUserPaused] = useState(false);
  const pageHidden = usePageHidden();
  const paused = userPaused || pageHidden;

  const favorites = useFavorites();
  const watchlist = useWatchlist();
  const dislikedKeys = useDislikedKeys();
  const has = (list, item) => list.some((m) => m.url === canonicalUrl(item.url));

  const scrollerRef = useRef(null);
  const deepest = useRef(index);
  deepest.current = Math.max(deepest.current, index);

  // The page in view: `index`, or the page after the last title (loading or retry).
  const pageRef = useRef(index);
  // Back from a title returns to it; turning the phone keeps the title in view.
  const latestIndex = useRef(index);
  latestIndex.current = index;
  useLayoutEffect(() => {
    const scroller = scrollerRef.current;
    let height = 0;
    const align = () => {
      if (scroller.clientHeight === height) return;
      height = scroller.clientHeight;
      scroller.scrollTop = pageRef.current * height;
    };
    align();
    const observer = new ResizeObserver(align);
    observer.observe(scroller);
    return () => observer.disconnect();
  }, []);

  // The browser keeps the page it snapped to in view. When that is the loading page, new titles would
  // push it (and the user) past them, so the first new title takes its place instead.
  const knownCount = useRef(items.length);
  useLayoutEffect(() => {
    const previous = knownCount.current;
    knownCount.current = items.length;
    if (items.length === previous || pageRef.current < previous) return;
    const scroller = scrollerRef.current;
    scroller.scrollTop = previous * scroller.clientHeight;
    pageRef.current = previous;
    setIndex(previous);
  }, [items.length, setIndex]);

  const handleScroll = () => {
    const { scrollTop, clientHeight } = scrollerRef.current;
    if (!clientHeight) return;
    pageRef.current = Math.max(0, Math.round(scrollTop / clientHeight));
    if (items.length === 0) return;
    // On the page after the last title, that title stays current.
    const next = Math.min(items.length - 1, pageRef.current);
    if (next === index) return;
    setUserPaused(false);
    setIndex(next);
  };

  const goTo = useStableCallback((target) => {
    const scroller = scrollerRef.current;
    const reduced = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
    scroller.scrollTo({
      top: Math.max(0, target) * scroller.clientHeight,
      behavior: reduced ? 'auto' : 'smooth',
    });
  });

  useEffect(() => {
    analytics.track(AnalyticsEvent.DISCOVER_OPENED);
    return () => analytics.track(AnalyticsEvent.DISCOVER_CLOSED, { swipe_depth: deepest.current + 1 });
  }, []);

  // The slides next to the current one load their trailers. The one after them is looked up already,
  // so it starts at once, or is left out when it turns out to have no playable trailer.
  const upcoming = items[index + 2];
  useEffect(() => {
    if (!upcoming) return;
    getTrailer(upcoming).then(
      (trailer) => {
        if (!trailer && latestIndex.current < items.indexOf(upcoming)) drop(upcoming);
      },
      () => {},
    );
  }, [upcoming, items, drop]);

  const togglePlay = useCallback(() => setUserPaused((v) => !v), []);

  const toggleMuted = useStableCallback(() => {
    setSoundBlocked(false);
    discoverMutedStore.set(!muted);
  });

  useEffect(() => {
    const onKeyDown = (e) => {
      const actions = {
        Escape: onBack,
        Backspace: onBack,
        ArrowDown: () => goTo(latestIndex.current + 1),
        ArrowUp: () => goTo(latestIndex.current - 1),
        m: toggleMuted,
      };
      const action = actions[e.key];
      if (!action) return;
      e.preventDefault();
      e.stopPropagation();
      action();
    };
    window.addEventListener('keydown', onKeyDown, true);
    return () => window.removeEventListener('keydown', onKeyDown, true);
  }, [onBack, goTo, toggleMuted]);

  const open = useCallback(
    (item, autoPlay) => {
      trackItemOpened('discover', item, { source: 'discover_feed', position: latestIndex.current + 1 });
      onNavigate({
        name: 'details',
        request: { url: item.url, isTvShow: item.isTvShow },
        autoPlay,
        episodeUrl: null,
      });
    },
    [onNavigate],
  );
  const handleWatch = useCallback((item) => open(item, true), [open]);
  const handleDetails = useCallback((item) => open(item, false), [open]);

  const handleToggleSaved = useCallback((item) => {
    const added = toggleWatchlist(item);
    analytics.track(
      added ? AnalyticsEvent.WATCHLIST_ADDED : AnalyticsEvent.WATCHLIST_REMOVED,
      contentData(item.url, item.isTvShow),
    );
    showAppToast(t(added ? 'toast_added_to_watchlist' : 'toast_removed_from_watchlist'));
  }, []);

  const handleToggleFavorite = useCallback((item) => {
    const added = toggleFavorite(item);
    analytics.track(
      added ? AnalyticsEvent.FAVORITE_ADDED : AnalyticsEvent.FAVORITE_REMOVED,
      contentData(item.url, item.isTvShow),
    );
    showAppToast(t(added ? 'toast_added_to_favorites' : 'toast_removed_from_favorites'));
  }, []);

  const handleToggleDisliked = useCallback(
    (item, wasDisliked) => {
      if (wasDisliked) {
        undoDislike(item.url, item.isTvShow);
        showAppToast(t('toast_recommend_again'));
        return;
      }
      if (!dislikeTitle(item)) return;
      analytics.track(AnalyticsEvent.DONT_RECOMMEND, contentData(item.url, item.isTvShow));
      showAppToast(t('toast_dont_recommend'));
      goTo(latestIndex.current + 1);
    },
    [goTo],
  );

  const handleSoundBlocked = useCallback(() => setSoundBlocked(true), []);
  const handleAutoplayBlocked = useCallback(() => setUserPaused(true), []);
  const handleTrailerFailed = useCallback(
    (item) => analytics.track(AnalyticsEvent.TRAILER_FAILED, contentData(item.url, item.isTvShow)),
    [],
  );

  return (
    <div className="discover" role="region" aria-label={t('discover_title')}>
      <div className="discover__scroller" ref={scrollerRef} onScroll={handleScroll}>
        {items.map((item, i) =>
          // The pages next to the current one load ahead; the others only keep their place.
          Math.abs(i - index) > 1 ? (
            <div key={item.url} className="discover-slide" />
          ) : (
            <DiscoverSlide
              key={item.url}
              item={item}
              active={i === index}
              next={i === index + 1}
              paused={i === index ? paused : pageHidden}
              muted={muted}
              audioRef={audioRef}
              isSaved={has(watchlist, item)}
              isFavorite={has(favorites, item)}
              isDisliked={dislikedKeys.has(dislikedKeyOf(item.url, item.isTvShow))}
              onTogglePlay={togglePlay}
              onSoundBlocked={handleSoundBlocked}
              onAutoplayBlocked={handleAutoplayBlocked}
              onTrailerFailed={handleTrailerFailed}
              onWatch={handleWatch}
              onDetails={handleDetails}
              onToggleSaved={handleToggleSaved}
              onToggleFavorite={handleToggleFavorite}
              onToggleDisliked={handleToggleDisliked}
            />
          ),
        )}
        <div className="discover-slide discover-slide--status">
          {failed ? (
            <ErrorSection message={t('discover_load_failed')} onRetry={retry} />
          ) : (
            <span className="spinner" />
          )}
        </div>
      </div>
      <audio ref={audioRef} preload="auto" />
      <div className="discover__top">
        <button
          type="button"
          className="discover__top-btn"
          aria-label={t('common_back')}
          onClick={onBack}
          data-focusable="true"
        >
          <IconBack size={26} />
        </button>
        {current && (
          <button
            type="button"
            className="discover__top-btn"
            aria-label={t(muted ? 'discover_unmute' : 'discover_mute')}
            onClick={toggleMuted}
            data-focusable="true"
          >
            {muted ? <IconVolumeOff size={24} /> : <IconVolumeOn size={24} />}
            {muted && <span>{t('discover_unmute')}</span>}
          </button>
        )}
      </div>
    </div>
  );
}
