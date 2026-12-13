import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { preloadPlayer } from '../lazyScreens.js';
import { t } from '../i18n/index.js';
import { getMediaDetails } from '../data/api/tmdbClient.js';
import {
  resolveStreamsWithUpdates,
  prefetchStreamsForMediaUrl,
} from '../data/api/videoUrlResolver.js';
import {
  MARK_AS_WATCHED_PROGRESS_THRESHOLD,
  buildProgressMap,
  markAsWatched,
  useProgressItems,
} from '../data/local/progressStore.js';
import { useFavorites } from '../data/local/favoritesStore.js';
import { useWatchlist } from '../data/local/watchlistStore.js';
import { parseMediaRef } from '../data/models/mediaRef.js';
import { analytics } from '../telemetry/analytics.js';
import { AnalyticsEvent, contentData } from '../telemetry/analyticsEvents.js';
import { WatchTargetKind, pickSeriesWatchTarget } from '../data/models/watchTargetResolver.js';
import { SectionFocusPrefix, pushFocusKey } from '../focus/focusRestoration.js';
import {
  ContextOption,
  buildMediaContextMenu,
} from '../components/contextMenuBuilder.js';
import { useDeviceCasting } from '../hooks/useDeviceCasting.js';
import TiwiFullscreenLoader from '../components/TiwiFullscreenLoader.jsx';
import { DetailsSkeleton } from '../components/TiwiSkeletonLoader.jsx';
import PosterSection from '../components/sections/PosterSection.jsx';
import EpisodesRowSection from '../components/sections/EpisodesRowSection.jsx';
import MoviesRowSection from '../components/sections/MoviesRowSection.jsx';
import MovieDetailsSection from '../components/sections/MovieDetailsSection.jsx';
import ThemeCardsSection from '../components/sections/ThemeCardsSection.jsx';
import ErrorSection from '../components/sections/ErrorSection.jsx';
import { localizeKeywordName } from '../data/models/keywordLabels.js';
import { isPolish } from '../i18n/locale.js';

function computeWatchButtonState({
  detailedMedia,
  movieStreams,
  isExtractingLinks,
  progressItems,
}) {
  const base = detailedMedia?.baseItem;
  if (!base) {
    return { label: t('details_unavailable'), enabled: false, isLoading: false, url: '' };
  }

  const mostRecent = progressItems.find((p) => p.parentUrl === base.url) || null;

  if (!base.isTvShow) {
    if (movieStreams.length === 0 && isExtractingLinks) {
      return { label: t('common_loading'), enabled: false, isLoading: true, url: '' };
    }
    if (movieStreams.length === 0 && !isExtractingLinks) {
      return { label: t('details_unavailable'), enabled: false, isLoading: false, url: '' };
    }
    if (mostRecent?.kind === 'InProgress') {
      return { label: t('details_continue'), enabled: true, isLoading: false, url: base.url };
    }
    if (mostRecent?.kind === 'Watched') {
      return { label: t('details_watch_again'), enabled: true, isLoading: false, url: base.url };
    }
    return { label: t('details_watch_now'), enabled: true, isLoading: false, url: base.url };
  }

  const flatEpisodes = [];
  for (const s of base.seasons || []) {
    for (const ep of s.episodes || []) {
      flatEpisodes.push(ep);
    }
  }
  if (flatEpisodes.length === 0) {
    return { label: t('details_unavailable'), enabled: false, isLoading: false, url: '' };
  }

  const target = pickSeriesWatchTarget(flatEpisodes, progressItems, base.url);
  const ep = target.episode;
  switch (target.kind) {
    case WatchTargetKind.CONTINUE:
      return {
        label: t('details_continue_episode', ep.seasonNumber, ep.episodeNumber),
        enabled: true,
        isLoading: false,
        url: ep.url,
      };
    case WatchTargetKind.NEXT:
      return {
        label: t('details_watch_next_episode', ep.seasonNumber, ep.episodeNumber),
        enabled: true,
        isLoading: false,
        url: ep.url,
      };
    case WatchTargetKind.WATCH_AGAIN:
      return { label: t('details_watch_again'), enabled: true, isLoading: false, url: ep.url };
    default:
      return { label: t('details_watch_now'), enabled: true, isLoading: false, url: ep.url };
  }
}

function collectEpisodesUpTo(detailedMedia, targetSeasonNum, targetEpisodeNum) {
  const base = detailedMedia?.baseItem;
  if (!base?.seasons) return [];
  const flat = [];
  for (const s of base.seasons) {
    for (const ep of s.episodes || []) {
      flat.push(ep);
    }
  }
  const collected = [];
  for (const s of base.seasons) {
    if (s.seasonNumber < targetSeasonNum) {
      for (const ep of s.episodes || []) collected.push(ep);
    } else if (s.seasonNumber === targetSeasonNum) {
      for (const ep of s.episodes || []) {
        if (ep.episodeNumber <= targetEpisodeNum) collected.push(ep);
      }
      break;
    }
  }
  return collected.map((ep) => {
    const idx = flat.findIndex((f) => f.url === ep.url);
    const nextEp = idx !== -1 ? flat[idx + 1] : null;
    return {
      url: ep.url,
      seriesUrl: base.url,
      posterUrl: base.posterUrl,
      titlePl: `${base.titlePl} - S${ep.seasonNumber}E${ep.episodeNumber}`,
      seriesTitle: base.seriesTitle || base.titlePl,
      episodeTitle: ep.title,
      seasonNumber: ep.seasonNumber,
      episodeNumber: ep.episodeNumber,
      hasNextEpisode: Boolean(nextEp),
      nextEpisodeUrl: nextEp?.url || null,
      isTvShow: true,
    };
  });
}

export default function MovieDetailsScreen({
  request,
  autoPlay = false,
  episodeUrl = null,
  onNavigate,
  onOpenOverlay,
  onCloseOverlay,
  onToast,
}) {
  const [isLoading, setIsLoading] = useState(true);
  const [errorMessage, setErrorMessage] = useState(null);
  const [detailedMedia, setDetailedMedia] = useState(null);
  const [movieStreams, setMovieStreams] = useState([]);
  const [isExtractingLinks, setIsExtractingLinks] = useState(false);

  const progressItems = useProgressItems();
  useFavorites();
  useWatchlist();
  const progressMap = useMemo(() => buildProgressMap(progressItems), [progressItems]);

  const watchButtonRef = useRef(null);
  const hasAutoPlayedRef = useRef(false);

  const loadDetails = useCallback(async () => {
    setIsLoading(true);
    setErrorMessage(null);
    setMovieStreams([]);
    setIsExtractingLinks(false);
    hasAutoPlayedRef.current = false;

    try {
      const details = await getMediaDetails(request);
      if (!details) {
        setErrorMessage(t('error_media_not_found'));
        setIsLoading(false);
        return;
      }

      setDetailedMedia(details);
    } catch (err) {
      setErrorMessage(err?.message || t('common_couldnt_load_movies'));
    } finally {
      setIsLoading(false);
    }
  }, [request]);

  // Warm the player chunk (incl. hls.js is fetched by the player itself)
  useEffect(() => {
    preloadPlayer();
  }, []);

  useEffect(() => {
    loadDetails();
  }, [loadDetails]);

  const requestUrl = typeof request === 'string' ? request : request?.url;
  const requestIsTv = typeof request === 'string' ? null : (request?.isTvShow ?? null);
  useEffect(() => {
    if (requestUrl) analytics.track(AnalyticsEvent.DETAILS_OPENED, contentData(requestUrl, requestIsTv));
  }, [requestUrl, requestIsTv]);

  // Prewarm movie streams live
  useEffect(() => {
    if (!detailedMedia || detailedMedia.baseItem.isTvShow) return undefined;
    setIsExtractingLinks(true);
    const unsubscribe = resolveStreamsWithUpdates({
      mediaUrl: detailedMedia.baseItem.url,
      onSourcesUpdate: (sources) => {
        setMovieStreams(sources);
        if (sources.length > 0) setIsExtractingLinks(false);
      },
      onSettled: () => {
        setIsExtractingLinks(false);
      },
    });
    return unsubscribe;
  }, [detailedMedia]);

  const watchButtonState = useMemo(
    () =>
      computeWatchButtonState({
        detailedMedia,
        movieStreams,
        isExtractingLinks,
        progressItems,
      }),
    [detailedMedia, movieStreams, isExtractingLinks, progressItems],
  );

  // Prefetch TV show target episode
  useEffect(() => {
    if (!detailedMedia || !detailedMedia.baseItem.isTvShow || !watchButtonState?.url) return undefined;
    const timer = setTimeout(() => {
      prefetchStreamsForMediaUrl(watchButtonState.url);
    }, 600);
    return () => clearTimeout(timer);
  }, [detailedMedia, watchButtonState?.url]);

  const { buildContextMenuProps, handleCastToDevice } = useDeviceCasting({
    onToast,
    onCloseOverlay,
    detailedMedia,
    watchButtonUrl: watchButtonState?.url,
  });

  // Auto-play support when coming from Continue Watching / New Episodes
  useEffect(() => {
    if (!autoPlay || hasAutoPlayedRef.current || isLoading || !detailedMedia) return;
    const targetUrl =
      episodeUrl ||
      watchButtonState.url ||
      (!detailedMedia.baseItem.isTvShow ? detailedMedia.baseItem.url : '');
    if (!targetUrl) return;
    hasAutoPlayedRef.current = true;
    onNavigate?.({ name: 'player', url: targetUrl });
  }, [autoPlay, episodeUrl, isLoading, detailedMedia, watchButtonState.url, onNavigate]);

  const openDetails = (movie, focusKey) => {
    if (focusKey) pushFocusKey(focusKey);
    onNavigate?.({
      name: 'details',
      request: movie.detailsRequest || { url: movie.url, isTvShow: movie.isTvShow },
      autoPlay: false,
      episodeUrl: null,
    });
  };

  const openStandardContextMenu = (movie, focusKey, { useQuickActions = true } = {}) => {
    if (focusKey) pushFocusKey(focusKey);
    onOpenOverlay?.(
      buildMediaContextMenu(
        buildContextMenuProps(
          movie,
          [
            ContextOption.PLAY_ON_TV,
            ContextOption.MARK_AS_WATCHED,
            ContextOption.MARK_AS_NOT_WATCHED,
            ContextOption.FAVORITES,
            ContextOption.WATCHLIST,
          ],
          { progressMap, useQuickActions },
        ),
      ),
    );
  };

  const openEpisodeContextMenu = (ep) => {
    const base = detailedMedia.baseItem;
    const progress = progressMap[ep.url] ?? 0;
    const isWatched = progress >= MARK_AS_WATCHED_PROGRESS_THRESHOLD;
    const allEps = [];
    for (const s of base.seasons || []) {
      for (const e of s.episodes || []) allEps.push(e);
    }
    const idx = allEps.findIndex((e) => e.url === ep.url);
    const hasNext = idx !== -1 && idx + 1 < allEps.length;

    const epMovie = {
      url: ep.url,
      seriesUrl: base.url,
      posterUrl: base.posterUrl,
      titlePl: `${base.titlePl} - S${ep.seasonNumber}E${ep.episodeNumber}`,
      seriesTitle: base.seriesTitle || base.titlePl,
      episodeTitle: ep.title,
      seasonNumber: ep.seasonNumber,
      episodeNumber: ep.episodeNumber,
      hasNextEpisode: hasNext,
      isTvShow: true,
    };

    pushFocusKey(`${SectionFocusPrefix.EPISODES}${ep.url}`);
    onOpenOverlay?.(
      buildMediaContextMenu(
        buildContextMenuProps(
          epMovie,
          isWatched
            ? [ContextOption.PLAY_ON_TV, ContextOption.MARK_AS_NOT_WATCHED]
            : [ContextOption.PLAY_ON_TV, ContextOption.MARK_AS_WATCHED, ContextOption.MARK_PREVIOUS_AS_WATCHED],
          {
            progressMap,
            onMarkPreviousAsWatched: () => {
              const batch = collectEpisodesUpTo(detailedMedia, ep.seasonNumber, ep.episodeNumber);
              if (batch.length > 0) markAsWatched(batch);
            },
          },
        ),
      ),
    );
  };

  if (isLoading) return <DetailsSkeleton />;
  if (errorMessage || !detailedMedia) {
    return (
      <div className="screen-content">
        <div className="screen-top-spacer" />
        <ErrorSection message={errorMessage} onRetry={loadDetails} />
      </div>
    );
  }

  return (
    <div className="screen-content">
      <PosterSection
        detailedMedia={detailedMedia}
        watchButtonState={watchButtonState}
        trailerUrl={detailedMedia.trailerUrl}
        watchButtonRef={watchButtonRef}
        onPlayClick={(targetUrl) => onNavigate?.({ name: 'player', url: targetUrl })}
        onWatchTrailerClick={(trailerUrl) =>
          onNavigate?.({
            name: 'player',
            url: trailerUrl,
            title: detailedMedia.baseItem?.titlePl || detailedMedia.baseItem?.titleEn || '',
            description: detailedMedia.baseItem?.description || '',
            isTrailer: true,
          })
        }
        onMoreOptionsClick={() =>
          openStandardContextMenu(
            detailedMedia.baseItem,
            `${SectionFocusPrefix.FEATURED}more`,
            { useQuickActions: false },
          )
        }
      />

      {detailedMedia.baseItem.seasons && (
        <EpisodesRowSection
          seasons={detailedMedia.baseItem.seasons || []}
          showPosterUrl={detailedMedia.baseItem.posterUrl}
          progressMap={progressMap}
          onEpisodeClick={(ep) => onNavigate?.({ name: 'player', url: ep.url })}
          onEpisodeLongClick={openEpisodeContextMenu}
        />
      )}

      {(detailedMedia.collectionMovies || []).length > 1 && (
        <MoviesRowSection
          title={t('details_collection')}
          items={detailedMedia.collectionMovies || []}
          progressMap={progressMap}
          onItemClick={(m) => openDetails(m, `${SectionFocusPrefix.moviesRowPrefix(t('details_collection'))}${m.url}`)}
          onItemLongClick={(m) => openStandardContextMenu(m, `${SectionFocusPrefix.moviesRowPrefix(t('details_collection'))}${m.url}`)}
        />
      )}

      {(detailedMedia.actors || []).length > 0 && (
        <MovieDetailsSection
          actors={detailedMedia.actors || []}
          onActorClick={(actorId) => {
            pushFocusKey(`${SectionFocusPrefix.CREW}${actorId}`);
            onNavigate?.({ name: 'actor', url: actorId });
          }}
        />
      )}

      {(detailedMedia.recommendations || []).length > 0 && (
        <MoviesRowSection
          title={t('details_recommended')}
          items={detailedMedia.recommendations || []}
          progressMap={progressMap}
          onItemClick={(m) => openDetails(m, `${SectionFocusPrefix.moviesRowPrefix(t('details_recommended'))}${m.url}`)}
          onItemLongClick={(m) => openStandardContextMenu(m, `${SectionFocusPrefix.moviesRowPrefix(t('details_recommended'))}${m.url}`)}
        />
      )}

      {(detailedMedia.similarMovies || []).length > 0 && (
        <MoviesRowSection
          title={t('details_similar')}
          items={detailedMedia.similarMovies || []}
          progressMap={progressMap}
          onItemClick={(m) => openDetails(m, `${SectionFocusPrefix.moviesRowPrefix(t('details_similar'))}${m.url}`)}
          onItemLongClick={(m) => openStandardContextMenu(m, `${SectionFocusPrefix.moviesRowPrefix(t('details_similar'))}${m.url}`)}
        />
      )}

      {(detailedMedia.tags || []).length > 0 && (
        <ThemeCardsSection
          title={t('details_themes')}
          themes={(detailedMedia.tags || []).map((theme) => ({
            ...theme,
            name: localizeKeywordName(theme.id, theme.name, isPolish()),
          }))}
          onThemeClick={(theme) =>
            onNavigate?.({
              name: 'theme',
              category: theme,
              excludeUrl: detailedMedia.baseItem.url,
              isTvShow: Boolean(detailedMedia.baseItem.isTvShow),
            })
          }
        />
      )}
    </div>
  );
}
