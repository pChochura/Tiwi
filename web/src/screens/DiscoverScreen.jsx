import React, { memo, useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { t } from '../i18n/index.js';
import { backdropImageProps } from '../data/api/imageUrls.js';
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
import DiscoverPlayer from '../components/DiscoverPlayer.jsx';
import TiwiButton from '../components/TiwiButton.jsx';
import TiwiIconButton from '../components/TiwiIconButton.jsx';
import ErrorSection from '../components/sections/ErrorSection.jsx';
import {
  IconBack,
  IconBlock,
  IconBookmark,
  IconBookmarkBorder,
  IconFavorite,
  IconFavoriteBorder,
  IconInfo,
  IconPlay,
  IconStar,
  IconVolumeOff,
  IconVolumeOn,
} from '../components/Icons.jsx';

function SlideAction({ icon, label, pressed, onClick }) {
  return (
    <button
      type="button"
      className="discover-action selectable-pulse"
      aria-pressed={pressed}
      onClick={onClick}
      data-focusable="true"
    >
      {icon}
      <span>{label}</span>
    </button>
  );
}

/** One title: room for the trailer on top (its image until the trailer plays), details below. */
const DiscoverSlide = memo(function DiscoverSlide({
  item,
  active,
  paused,
  trailerFailed,
  isSaved,
  isFavorite,
  isDisliked,
  onTogglePlay,
  onWatch,
  onDetails,
  onToggleSaved,
  onToggleFavorite,
  onToggleDisliked,
}) {
  const [expanded, setExpanded] = useState(false);
  const rating = item.tiwiRating;
  const meta = [item.year, item.certification, item.duration].filter(Boolean);
  return (
    <article className="discover-slide" aria-label={item.titlePl} inert={active ? undefined : ''}>
      <div className="discover-slide__media">
        <img
          src={item.backgroundUrl}
          alt=""
          className="discover-slide__img"
          {...backdropImageProps(item.backgroundUrl)}
        />
      </div>
      <button
        type="button"
        className="discover-slide__tap"
        onClick={onTogglePlay}
        disabled={trailerFailed}
        aria-label={paused ? t('player_play') : t('player_pause')}
      >
        {active && paused && !trailerFailed && (
          <span className="discover-slide__paused">
            <IconPlay size={32} />
          </span>
        )}
        {active && trailerFailed && (
          <span className="discover-slide__failed type-body-medium">
            {t('discover_trailer_unavailable')}
          </span>
        )}
      </button>
      <div className="discover-slide__details">
        {item.logoUrl ? (
          <h2 className="discover-slide__title">
            <img src={item.logoUrl} alt={item.titlePl} className="discover-slide__logo" />
          </h2>
        ) : (
          <h2 className="discover-slide__title type-headline-medium">{item.titlePl}</h2>
        )}
        <p className="discover-slide__meta type-body-medium">
          {rating > 0 && (
            <span className="discover-slide__rating">
              <IconStar size={14} /> {rating.toFixed(1)}
            </span>
          )}
          {meta.map((value) => (
            <span key={value}>{value}</span>
          ))}
        </p>
        {item.genres.length > 0 && (
          <p className="discover-slide__genres type-body-medium">
            {item.genres.slice(0, 3).join(' · ')}
          </p>
        )}
        {item.description && (
          <button
            type="button"
            className={`discover-slide__desc type-body-medium ${expanded ? 'discover-slide__desc--expanded' : ''}`}
            aria-expanded={expanded}
            onClick={() => setExpanded((v) => !v)}
          >
            <span>{item.description}</span>
          </button>
        )}
        <div className="discover-slide__buttons">
          {/* A series has to be opened to choose an episode */}
          {!item.isTvShow && (
            <TiwiButton
              text={t('common_watch_now')}
              icon={<IconPlay size={18} />}
              onClick={() => onWatch(item)}
            />
          )}
          <TiwiButton
            text={t('common_open_details')}
            icon={<IconInfo size={18} />}
            variant={item.isTvShow ? 'default' : 'secondary'}
            onClick={() => onDetails(item)}
          />
        </div>
        <div className="discover-slide__actions">
          <SlideAction
            icon={isSaved ? <IconBookmark size={24} /> : <IconBookmarkBorder size={24} />}
            label={t('common_watchlist')}
            pressed={isSaved}
            onClick={() => onToggleSaved(item)}
          />
          <SlideAction
            icon={isFavorite ? <IconFavorite size={24} /> : <IconFavoriteBorder size={24} />}
            label={t('home_prompt_like_it')}
            pressed={isFavorite}
            onClick={() => onToggleFavorite(item)}
          />
          <SlideAction
            icon={<IconBlock size={24} />}
            label={t('home_prompt_not_interested')}
            pressed={isDisliked}
            onClick={() => onToggleDisliked(item, isDisliked)}
          />
        </div>
      </div>
    </article>
  );
});

/**
 * The trailer feed: one title per screen, swiped vertically, with its trailer playing on top and
 * the details below. Opened from its question card on Home (mobile layout only).
 */
export default function DiscoverScreen({ feedId, onBack, onNavigate }) {
  const { items, index, setIndex, failed, retry } = useDiscoverFeed(feedId);
  const current = items[index] || null;
  const mutedPreference = useStore(discoverMutedStore);
  // The browser refused sound for now; the preference stays.
  const [soundBlocked, setSoundBlocked] = useState(false);
  const muted = mutedPreference || soundBlocked;
  const [pausedId, setPausedId] = useState(null);
  const paused = Boolean(current) && pausedId === current.youtubeId;
  const [failedIds, setFailedIds] = useState(() => new Set());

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
    setPausedId(null);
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

  const togglePlay = useStableCallback(() => {
    if (current) setPausedId(paused ? null : current.youtubeId);
  });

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
  const handleAutoplayBlocked = useStableCallback(() => setPausedId(current?.youtubeId ?? null));
  const handleFailed = useStableCallback((youtubeId) => {
    setFailedIds((prev) => new Set(prev).add(youtubeId));
    if (current) {
      analytics.track(AnalyticsEvent.TRAILER_FAILED, contentData(current.url, current.isTvShow));
    }
  });

  return (
    <div className="discover" role="region" aria-label={t('discover_title')}>
      <div className="discover__scroller" ref={scrollerRef} onScroll={handleScroll}>
        {current && (
          <div className="discover__player" style={{ top: `${index * 100}%` }}>
            <DiscoverPlayer
              videoId={current.youtubeId}
              muted={muted}
              paused={paused}
              onSoundBlocked={handleSoundBlocked}
              onAutoplayBlocked={handleAutoplayBlocked}
              onFailed={handleFailed}
            />
          </div>
        )}
        {items.map((item, i) =>
          // Pages far from the current one only keep their place.
          Math.abs(i - index) > 2 ? (
            <div key={item.url} className="discover-slide" />
          ) : (
            <DiscoverSlide
              key={item.url}
              item={item}
              active={i === index}
              paused={i === index && paused}
              trailerFailed={failedIds.has(item.youtubeId)}
              isSaved={has(watchlist, item)}
              isFavorite={has(favorites, item)}
              isDisliked={dislikedKeys.has(dislikedKeyOf(item.url, item.isTvShow))}
              onTogglePlay={togglePlay}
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
      <div className="discover__top">
        <TiwiIconButton
          icon={<IconBack size={20} />}
          tooltip={t('common_back')}
          tooltipPosition="below"
          variant="surface"
          onClick={onBack}
        />
        {current && (
          <TiwiIconButton
            icon={muted ? <IconVolumeOff size={20} /> : <IconVolumeOn size={20} />}
            tooltip={t(muted ? 'discover_unmute' : 'discover_mute')}
            tooltipPosition="below"
            variant="surface"
            onClick={toggleMuted}
          />
        )}
      </div>
    </div>
  );
}
