import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { preloadPlayer } from '../lazyScreens.js';
import { t } from '../i18n/index.js';
import { getActorDetails, getMediaDetails } from '../data/api/tmdbClient.js';
import {
  resolveStreamsWithUpdates,
  prefetchStreamsForMediaUrl,
} from '../data/api/videoUrlResolver.js';
import {
  MARK_AS_WATCHED_PROGRESS_THRESHOLD,
  buildProgressMap,
  progressStore,
  markAsWatched,
  useProgressItems,
} from '../data/local/progressStore.js';
import { favoritesStore, isFavorite, toggleFavorite, useFavorites } from '../data/local/favoritesStore.js';
import { useWatchlist, watchlistStore } from '../data/local/watchlistStore.js';
import { dislikeTitle, dislikedKeyOf, dislikedStore, useDisliked } from '../data/local/dislikedStore.js';
import { DISMISSED_KEY, PromptScope, PromptType } from '../data/api/homeSectionPlanner.js';
import { snoozePrompt, usePromptState } from '../data/local/promptStateStore.js';
import { showAppToast } from '../data/local/toaster.js';
import { chooseSurpriseTitle, surpriseRoute, surpriseSource } from '../data/api/surprisePool.js';
import { createRng } from '../data/api/rowRandom.js';
import {
  collageBackdrops,
  directorRow,
  firstWithRole,
  collectionSeenKeys,
  hasCollection,
  shouldAskDidYouLike,
  similarRowTitle,
  spotlightSlides,
  surpriseExtraPool,
  surpriseGenres,
  trimRow,
} from '../data/api/detailsSections.js';
import { canonicalUrl, parseMediaRef } from '../data/models/mediaRef.js';
import { analytics } from '../telemetry/analytics.js';
import { AnalyticsEvent, contentData } from '../telemetry/analyticsEvents.js';
import { WatchTargetKind, pickSeriesWatchTarget } from '../data/models/watchTargetResolver.js';
import { SectionFocusPrefix, promptFocusKey, pushFocusKey } from '../focus/focusRestoration.js';
import {
  ContextOption,
  buildMediaContextMenu,
} from '../components/contextMenuBuilder.js';
import { useDeviceCasting } from '../hooks/useDeviceCasting.js';
import TiwiFullscreenLoader from '../components/TiwiFullscreenLoader.jsx';
import { DetailsSkeleton } from '../components/TiwiSkeletonLoader.jsx';
import { useFollowedIds } from '../data/local/followedPeopleStore.js';
import { buildPersonMenu } from '../components/personMenu.js';
import PosterSection from '../components/sections/PosterSection.jsx';
import EpisodesRowSection from '../components/sections/EpisodesRowSection.jsx';
import MoviesRowSection from '../components/sections/MoviesRowSection.jsx';
import MovieDetailsSection from '../components/sections/MovieDetailsSection.jsx';
import SpotlightSection from '../components/sections/SpotlightSection.jsx';
import CollectionBannerSection from '../components/sections/CollectionBannerSection.jsx';
import PromptCard from '../components/PromptCard.jsx';
import { IconBlock, IconDice, IconFavorite } from '../components/Icons.jsx';
import ThemeCardsSection from '../components/sections/ThemeCardsSection.jsx';
import ErrorSection from '../components/sections/ErrorSection.jsx';
import DownloadButton from '../components/DownloadButton.jsx';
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
    // Always playable: the player resolves the sources itself and shows its own loading.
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
    return { label: t('details_watch_now'), enabled: true, isLoading: false, url: base.url };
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

/** What the download chooser needs for the movie itself or for one episode of a series. */
export function downloadTargetFor(base, targetUrl) {
  if (!base) return null;
  if (!base.isTvShow) return { ...base, downloadTitle: base.titlePl };
  const ref = parseMediaRef(targetUrl, true);
  if (!ref?.isEpisode) return null;
  let episode = null;
  for (const s of base.seasons || []) {
    episode = (s.episodes || []).find((e) => e.url === ref.canonicalKey) || episode;
  }
  return {
    url: ref.canonicalKey,
    isTvShow: true,
    seriesUrl: base.url,
    posterUrl: base.posterUrl,
    titlePl: `${base.titlePl} - S${ref.season}E${ref.episode}`,
    downloadTitle: base.titlePl,
    seriesTitle: base.titlePl,
    episodeTitle: episode?.title || null,
    seasonNumber: ref.season,
    episodeNumber: ref.episode,
    tiwiRating: base.tiwiRating ?? null,
  };
}

export default function MovieDetailsScreen({
  request,
  autoPlay = false,
  episodeUrl = null,
  // Where this title was drawn from; null when it was not picked at random
  surprise = null,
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
  const followedIds = useFollowedIds();
  const favorites = useFavorites();
  useWatchlist();
  const disliked = useDisliked();
  const promptState = usePromptState();
  const progressMap = useMemo(() => buildProgressMap(progressItems), [progressItems]);
  const [actorTitles, setActorTitles] = useState([]);
  const [directorTitles, setDirectorTitles] = useState([]);
  const [surpriseDismissedFor, setSurpriseDismissedFor] = useState(null);
  const [isSurpriseBusy, setIsSurpriseBusy] = useState(false);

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

  // Filmographies of the lead actor and the director, loaded after the details are shown.
  useEffect(() => {
    setActorTitles([]);
    setDirectorTitles([]);
    const people = detailedMedia?.actors || [];
    const actor = firstWithRole(people, 'ACTOR');
    const director = firstWithRole(people, 'DIRECTOR');
    if (!actor && !director) return undefined;
    let cancelled = false;
    const requests = new Map();
    const load = (person) => {
      if (!requests.has(person.id)) {
        requests.set(person.id, getActorDetails(person.id).catch(() => null));
      }
      return requests.get(person.id);
    };
    if (actor) {
      load(actor).then((d) => {
        if (!cancelled && d) setActorTitles(d.moviesCast || []);
      });
    }
    if (director) {
      load(director).then((d) => {
        if (!cancelled && d) setDirectorTitles(d.moviesDirector || []);
      });
    }
    return () => {
      cancelled = true;
    };
  }, [detailedMedia]);

  const sections = useMemo(() => {
    const base = detailedMedia?.baseItem;
    if (!base) return null;
    const progress = progressMap[base.url] ?? 0;
    const people = detailedMedia.actors || [];
    const collectionParts = hasCollection(detailedMedia.collectionMovies)
      ? detailedMedia.collectionMovies
      : [];
    const seen = collectionSeenKeys(collectionParts);
    const claim = (items) => items.forEach((m) => seen.add(canonicalUrl(m.url)));

    const recommendations = trimRow(detailedMedia.recommendations, base.url, {
      seen,
      max: Infinity,
    });
    const slides = spotlightSlides(recommendations);
    claim(slides || recommendations);
    const actorRow = trimRow(actorTitles, base.url, { seen });
    claim(actorRow);
    const directorItems = directorRow(directorTitles, base.url, seen);
    claim(directorItems);
    const similar = trimRow(detailedMedia.similarMovies, base.url, { seen, max: Infinity });

    return {
      progress,
      collectionParts,
      recommendations,
      slides,
      actor: firstWithRole(people, 'ACTOR'),
      actorRow,
      director: firstWithRole(people, 'DIRECTOR'),
      directorItems,
      similar,
    };
  }, [detailedMedia, progressMap, actorTitles, directorTitles]);

  /** Opens a random title drawn from `source`; `replace` puts it in place of this page. */
  const openRandom = async (source, { extra = [], replace = false, focusKey = null } = {}) => {
    if (isSurpriseBusy) return;
    setIsSurpriseBusy(true);
    try {
      const pick = await chooseSurpriseTitle({
        favorites: favoritesStore.get(),
        watchlist: watchlistStore.get(),
        progress: progressStore.get(),
        dislikedKeys: dislikedStore.get().items.map((i) => i.url),
        rng: createRng((Math.random() * 4294967296) >>> 0, 'details_surprise'),
        extra,
        source,
      });
      if (pick) {
        pushFocusKey(focusKey);
        onNavigate?.({ ...surpriseRoute(pick, source), replace });
      } else {
        showAppToast(t('home_prompt_surprise_failed'));
      }
    } finally {
      setIsSurpriseBusy(false);
    }
  };

  const pickSimilar = () => {
    const base = detailedMedia.baseItem;
    const loaded = [detailedMedia.recommendations || [], detailedMedia.similarMovies || []];
    openRandom(
      surpriseSource({
        scope: base.isTvShow ? PromptScope.TV_SHOWS : PromptScope.MOVIES,
        genreIds: surpriseGenres(base.genreIds, loaded.flat()),
        shown: [dislikedKeyOf(base.url, base.isTvShow)],
      }),
      { extra: surpriseExtraPool(loaded, base.url), focusKey: promptFocusKey('details_surprise') },
    );
  };

  const likeIt = () => {
    const base = detailedMedia.baseItem;
    if (!isFavorite(base.url)) {
      toggleFavorite(base);
      analytics.track(AnalyticsEvent.FAVORITE_ADDED, contentData(base.url, base.isTvShow));
      showAppToast(t('toast_added_to_favorites'));
    }
    snoozePrompt(PromptType.DID_YOU_LIKE, base.url);
  };

  const dontRecommend = () => {
    const base = detailedMedia.baseItem;
    if (dislikeTitle({ ...base, url: dislikedKeyOf(base.url, base.isTvShow) })) {
      analytics.track(AnalyticsEvent.DONT_RECOMMEND, contentData(base.url, base.isTvShow));
      showAppToast(t('toast_dont_recommend'));
    }
    snoozePrompt(PromptType.DID_YOU_LIKE, base.url);
  };

  const openCollectionScreen = () => {
    pushFocusKey('collection_banner');
    onNavigate?.({
      name: 'collection',
      url: detailedMedia.baseItem.url,
      title: t('common_collection_title', detailedMedia.baseItem.titlePl),
    });
  };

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

  const openStandardContextMenu = (movie, focusKey, { useQuickActions = true, canDislike = true } = {}) => {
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
            ContextOption.DOWNLOAD,
            ...(canDislike ? [ContextOption.DONT_RECOMMEND] : []),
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
      downloadTitle: base.titlePl,
    };

    pushFocusKey(`${SectionFocusPrefix.EPISODES}${ep.url}`);
    onOpenOverlay?.(
      buildMediaContextMenu(
        buildContextMenuProps(
          epMovie,
          isWatched
            ? [ContextOption.PLAY_ON_TV, ContextOption.MARK_AS_NOT_WATCHED, ContextOption.DOWNLOAD]
            : [ContextOption.PLAY_ON_TV, ContextOption.MARK_AS_WATCHED, ContextOption.MARK_PREVIOUS_AS_WATCHED, ContextOption.DOWNLOAD],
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

  const renderRow = (title, items) => (
    <MoviesRowSection
      title={title}
      items={items}
      progressMap={progressMap}
      onItemClick={(m) => openDetails(m, `${SectionFocusPrefix.moviesRowPrefix(title)}${m.url}`)}
      onItemLongClick={(m) => openStandardContextMenu(m, `${SectionFocusPrefix.moviesRowPrefix(title)}${m.url}`)}
    />
  );
  const askDidYouLike = shouldAskDidYouLike({
    progress: sections.progress,
    isFavorite: favorites.some((f) => f.url === canonicalUrl(detailedMedia.baseItem.url)),
    isDisliked: disliked.items.some(
      (i) => i.url === dislikedKeyOf(detailedMedia.baseItem.url, detailedMedia.baseItem.isTvShow),
    ),
    promptState,
    url: detailedMedia.baseItem.url,
  });

  return (
    <div className="screen-content">
      <PosterSection
        detailedMedia={detailedMedia}
        watchButtonState={watchButtonState}
        trailerUrl={detailedMedia.trailerUrl}
        watchButtonRef={watchButtonRef}
        downloadAction={
          <DownloadButton
            movie={downloadTargetFor(detailedMedia.baseItem, watchButtonState.url)}
            label={
              detailedMedia.baseItem.isTvShow && parseMediaRef(watchButtonState.url, true)?.isEpisode
                ? t('download_episode_action', parseMediaRef(watchButtonState.url, true).season, parseMediaRef(watchButtonState.url, true).episode)
                : null
            }
            focusKey={`${SectionFocusPrefix.FEATURED}download`}
          />
        }
        onNextRandomClick={surprise ? () => openRandom(surprise, { replace: true }) : null}
        isNextRandomBusy={isSurpriseBusy}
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

      {sections.collectionParts.length > 0 && (
        <CollectionBannerSection
          movie={detailedMedia.baseItem}
          parts={sections.collectionParts}
          onOpen={openCollectionScreen}
        />
      )}

      {sections.slides ? (
        <SpotlightSection
          title={t('details_recommended')}
          items={sections.slides}
          focusPrefix="details_recommended_"
          onItemClick={(m) => openDetails(m, `details_recommended_${m.url}`)}
          onItemLongClick={(m) => openStandardContextMenu(m, `details_recommended_${m.url}`)}
        />
      ) : (
        <MoviesRowSection
          title={t('details_recommended')}
          items={sections.recommendations}
          progressMap={progressMap}
          onItemClick={(m) => openDetails(m, `${SectionFocusPrefix.moviesRowPrefix(t('details_recommended'))}${m.url}`)}
          onItemLongClick={(m) => openStandardContextMenu(m, `${SectionFocusPrefix.moviesRowPrefix(t('details_recommended'))}${m.url}`)}
        />
      )}

      {(detailedMedia.actors || []).length > 0 && (
        <MovieDetailsSection
          actors={detailedMedia.actors || []}
          onActorClick={(actorId) => {
            pushFocusKey(`${SectionFocusPrefix.CREW}${actorId}`);
            onNavigate?.({ name: 'actor', url: actorId });
          }}
          onActorLongClick={(person, focusKey) => {
            pushFocusKey(focusKey);
            onOpenOverlay?.(buildPersonMenu(person, onCloseOverlay));
          }}
          followedIds={followedIds}
        />
      )}

      {sections.actor && renderRow(t('details_known_for', sections.actor.name), sections.actorRow)}
      {sections.director &&
        renderRow(t('details_same_director', sections.director.name), sections.directorItems)}
      {renderRow(
        similarRowTitle(sections.progress, {
          becauseWatched: t('details_because_watched'),
          similar: t('details_similar'),
        }),
        sections.similar,
      )}

      {askDidYouLike && (
        <PromptCard
          id="details_did_you_like"
          title={t('home_prompt_did_you_like_title')}
          subtitle={[
            detailedMedia.baseItem.titlePl,
            detailedMedia.baseItem.year ? `(${detailedMedia.baseItem.year})` : '',
          ]
            .filter(Boolean)
            .join(' ')}
          imageUrl={detailedMedia.baseItem.backgroundUrl || detailedMedia.baseItem.posterUrl || ''}
          backgroundUrls={
            detailedMedia.baseItem.backgroundUrl ? [detailedMedia.baseItem.backgroundUrl] : []
          }
          primaryLabel={t('home_prompt_like_it')}
          primaryIcon={<IconFavorite size={18} />}
          secondaryLabel={t('common_dont_recommend')}
          secondaryIcon={<IconBlock size={18} />}
          onPrimary={likeIt}
          onSecondary={dontRecommend}
          onDismiss={() =>
            snoozePrompt(DISMISSED_KEY, canonicalUrl(detailedMedia.baseItem.url))
          }
        />
      )}

      {surpriseDismissedFor !== detailedMedia.baseItem.url && (
        <PromptCard
          id="details_surprise"
          centered
          title={t('details_surprise_title')}
          description={t('details_surprise_desc')}
          backgroundUrls={collageBackdrops([
            detailedMedia.recommendations,
            detailedMedia.similarMovies,
          ])}
          primaryLabel={t('home_prompt_surprise_button')}
          primaryIcon={<IconDice size={18} />}
          isBusy={isSurpriseBusy}
          onPrimary={pickSimilar}
          onDismiss={() => setSurpriseDismissedFor(detailedMedia.baseItem.url)}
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
