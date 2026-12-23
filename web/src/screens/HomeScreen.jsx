import React, { memo, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { t } from '../i18n/index.js';
import { useStableCallback } from '../hooks/useStableCallback.js';
import { excludeSeen } from '../data/api/excludeSeen.js';
import { loadHomeSnapshot, saveHomeSnapshot } from '../data/local/homeSnapshot.js';
import { TmdbFeed, fetchFeedPage, getHeroEnrichment } from '../data/api/tmdbClient.js';
import { createRng, getSessionSeed } from '../data/api/rowRandom.js';
import { fetchRandomFeedPage, prepareRowItems } from '../data/api/randomFeedPage.js';
import { RowScope } from '../data/api/rowRecipes.js';
import { useInfiniteRows } from '../hooks/useInfiniteRows.js';
import { trackItemOpened } from '../telemetry/analyticsEvents.js';
import GeneratedRowsSection from '../components/sections/GeneratedRowsSection.jsx';
import { getPersonalizedRecommendations } from '../data/api/recommendationManager.js';
import { favoritesStore, useFavorites } from '../data/local/favoritesStore.js';
import { useWatchlist, watchlistStore } from '../data/local/watchlistStore.js';
import { buildProgressMap, progressStore, useProgressItems } from '../data/local/progressStore.js';
import { clearNewEpisode, useNewEpisodes } from '../data/local/newEpisodesStore.js';
import {
  distinctBySeries,
  filterUnwatchedNewEpisodes,
  filterUnwatchedWatchlist,
  toActiveContinueWatchingItems,
  toJumpBackInItems,
} from '../data/local/continueWatchingMapper.js';
import {
  SectionFocusPrefix,
  computeNeighborFallbackKey,
  focusElementByKey,
  pushFocusKey,
} from '../focus/focusRestoration.js';
import {
  ContextOption,
  RECOMMENDATION_CONTEXT_OPTIONS,
  buildMediaContextMenu,
} from '../components/contextMenuBuilder.js';
import { useDeviceCasting } from '../hooks/useDeviceCasting.js';
import { useDislikedKeys, withoutDislikedItems, withoutDislikedSections } from '../data/local/dislikedStore.js';
import { prefetchStreamsForMediaUrl } from '../data/api/videoUrlResolver.js';
import TiwiFullscreenLoader from '../components/TiwiFullscreenLoader.jsx';
import { CatalogSkeleton } from '../components/TiwiSkeletonLoader.jsx';
import { HeroScreen, planHeroes } from '../data/api/heroPlanner.js';
import FeaturedSection from '../components/sections/FeaturedSection.jsx';
import ContinueWatchingSection from '../components/sections/ContinueWatchingSection.jsx';
import MoviesRowSection from '../components/sections/MoviesRowSection.jsx';
import MoviesGridSection from '../components/sections/MoviesGridSection.jsx';
import ErrorSection from '../components/sections/ErrorSection.jsx';
import TopTenSection from '../components/sections/TopTenSection.jsx';
import SpotlightSection from '../components/sections/SpotlightSection.jsx';
import CollectionBannerSection from '../components/sections/CollectionBannerSection.jsx';
import PromptSlot, { useSurpriseBackdrops } from '../components/PromptSlot.jsx';
import { PromptScope, collectionBannerSlot } from '../data/api/homeSectionPlanner.js';
import { useHomePrompts } from '../hooks/useHomePrompts.js';
import { useMobileViewport } from '../hooks/useMobileViewport.js';
import { useFollowedReleases } from '../hooks/useFollowedReleases.js';
import { releaseBadge, releaseCredits } from '../components/releaseLabels.js';
import { ReleaseStatus } from '../data/models/releaseInfo.js';
import { useCollectionBanner } from '../hooks/useCollectionBanner.js';

function appendUniqueMovies(existing, incoming) {
  const seen = new Set(existing.map((m) => m.url));
  const out = [...existing];
  for (const item of incoming) {
    if (!seen.has(item.url)) {
      seen.add(item.url);
      out.push(item);
    }
  }
  return out;
}

/** Sections shown in another layout than the grid: no "show more", the same data. */
const TOP_TEN_SECTION = 'home_trending_today';
const SPOTLIGHT_SECTION = 'home_trending_series';

const releaseBadgeOf = (item) => releaseBadge(item.release.status, item.release.date);
const releaseCreditsOf = (item) => releaseCredits(item.release.people);

/** The collection banner follows the third section. */
const COLLECTION_BANNER_AFTER_SECTION = 2;

const HomeGridSection = memo(function HomeGridSection({
  sec,
  progressMap,
  isLoadingMore,
  onOpen,
  onMenu,
  onLoadMore,
}) {
  const prefix = `home_${sec.titleKey}_`;
  const handleClick = useCallback(
    (m) => {
      trackItemOpened('home', m, {
        source: 'fixed_row',
        row_id: sec.titleKey,
        position: sec.movies.indexOf(m) + 1,
      });
      onOpen(m.detailsRequest || { url: m.url, isTvShow: m.isTvShow }, false, null, `${prefix}${m.url}`);
    },
    [onOpen, prefix, sec],
  );
  const handleLoadNext = useCallback(() => onLoadMore(sec.titleKey), [onLoadMore, sec.titleKey]);
  const handleLong = useCallback((m) => onMenu(m, `${prefix}${m.url}`), [onMenu, prefix]);
  if (sec.titleKey === TOP_TEN_SECTION) {
    return (
      <TopTenSection
        title={t(sec.titleKey)}
        items={sec.movies}
        progressMap={progressMap}
        focusPrefix={prefix}
        onItemClick={handleClick}
        onItemLongClick={handleLong}
      />
    );
  }
  if (sec.titleKey === SPOTLIGHT_SECTION) {
    return (
      <SpotlightSection
        title={t(sec.titleKey)}
        items={sec.movies}
        focusPrefix={prefix}
        onItemClick={handleClick}
        onItemLongClick={handleLong}
      />
    );
  }
  return (
    <MoviesGridSection
      title={t(sec.titleKey)}
      items={sec.movies}
      progressMap={progressMap}
      hasMore={sec.hasMore}
      isLoadingMore={isLoadingMore}
      showLoadMoreButton={true}
      focusPrefix={prefix}
      onItemClick={handleClick}
      onItemLongClick={handleLong}
      onLoadNextPage={handleLoadNext}
    />
  );
});

export default function HomeScreen({ onNavigate, onOpenOverlay, onCloseOverlay, onToast }) {
  // Last successful catalog from this session: shown instantly while fresh data loads.
  const [snapshot] = useState(() => loadHomeSnapshot());
  const fromSnapshotRef = useRef(Boolean(snapshot));
  const [isFromSnapshot, setIsFromSnapshot] = useState(Boolean(snapshot));
  const [isLoading, setIsLoading] = useState(!snapshot);
  const [errorMessage, setErrorMessage] = useState(null);
  const [rawFeaturedItems, setFeaturedItems] = useState(() => snapshot?.featuredItems || []);
  const [rawSections, setSections] = useState(() => snapshot?.sections || []);
  const [loadingMoreKey, setLoadingMoreKey] = useState(null);
  const [initialShown, setInitialShown] = useState([]);

  // Titles hidden with "Don't recommend" never show up in the recommendation rows
  const dislikedKeys = useDislikedKeys();
  const featuredItems = useMemo(
    () => withoutDislikedItems(rawFeaturedItems, dislikedKeys),
    [rawFeaturedItems, dislikedKeys],
  );
  const favorites = useFavorites();
  const watchlist = useWatchlist();
  const progressItems = useProgressItems();
  const sections = useMemo(() => {
    // Fresh rows are already stripped of known titles; do the same for a restored snapshot.
    const base = isFromSnapshot
      ? rawSections.map((sec) => ({
          ...sec,
          movies: excludeSeen(sec.movies, { favorites, watchlist, progress: progressItems }),
        }))
      : rawSections;
    return withoutDislikedSections(base, dislikedKeys);
  }, [rawSections, dislikedKeys, isFromSnapshot, favorites, watchlist, progressItems]);
  const newEpisodes = useNewEpisodes();
  const { buildContextMenuProps } = useDeviceCasting({ onToast, onCloseOverlay });

  const loadTokenRef = useRef(0);
  const firstFavEffectRef = useRef(true);

  const progressMap = useMemo(() => buildProgressMap(progressItems), [progressItems]);
  const distinctProgress = useMemo(() => distinctBySeries(progressItems), [progressItems]);
  const continueWatching = useMemo(
    () => toActiveContinueWatchingItems(distinctProgress, Date.now(), progressItems),
    [distinctProgress, progressItems],
  );

  // Idle prefetch first continue-watching item
  useEffect(() => {
    if (!continueWatching || continueWatching.length === 0) return undefined;
    const first = continueWatching[0];
    const timer = setTimeout(() => {
      prefetchStreamsForMediaUrl(first.url);
    }, 2500);
    return () => clearTimeout(timer);
  }, [continueWatching]);
  const jumpBackIn = useMemo(
    () => toJumpBackInItems(distinctProgress, Date.now(), progressItems),
    [distinctProgress, progressItems],
  );
  const filteredWatchlist = useMemo(
    () => filterUnwatchedWatchlist(watchlist, progressItems),
    [watchlist, progressItems],
  );
  const filteredNewEpisodes = useMemo(
    () => filterUnwatchedNewEpisodes(newEpisodes, progressItems),
    [newEpisodes, progressItems],
  );

  const followedReleases = useFollowedReleases();
  const visibleFollowedReleases = useMemo(
    () => withoutDislikedItems(filterUnwatchedWatchlist(followedReleases, progressItems), dislikedKeys),
    [followedReleases, progressItems, dislikedKeys],
  );

  const loadHomeData = useCallback(async () => {
    const token = ++loadTokenRef.current;
    if (!fromSnapshotRef.current) setIsLoading(true);
    setErrorMessage(null);

    try {
      const seed = getSessionSeed();
      const rng = createRng(seed, 'home', 'fixed-rows');
      const library = {
        favorites: favoritesStore.get(),
        watchlist: watchlistStore.get(),
        progress: progressStore.get(),
      };

      // The hero always uses page 1 of trending; the rows below use a random page so
      // the same top titles do not greet the user on every launch.
      const [trendingToday, trendingRowRaw, popularMovies, trendingTv, forYou] = await Promise.all([
        fetchFeedPage(TmdbFeed.TRENDING_ALL_DAY, 1),
        fetchRandomFeedPage(TmdbFeed.TRENDING_ALL_DAY, rng, 3),
        fetchRandomFeedPage(TmdbFeed.MOVIES_POPULAR, rng, 10),
        fetchRandomFeedPage(TmdbFeed.TRENDING_TV_WEEK, rng, 5),
        getPersonalizedRecommendations(1),
      ]);

      if (token !== loadTokenRef.current) return;

      const tmdbFeeds = [trendingToday, popularMovies, trendingTv];
      const allEmpty = tmdbFeeds.every((f) => f.movies.length === 0);
      const firstErr = tmdbFeeds.find((f) => f.errorMessage)?.errorMessage;
      if (allEmpty && firstErr) {
        if (!fromSnapshotRef.current) setErrorMessage(firstErr);
        return;
      }

      // Same pick as loadHero(HOME): Home claims first, so the other screens skip these.
      const heroItems = planHeroes({ [HeroScreen.HOME]: [trendingToday.movies || []] })[HeroScreen.HOME];
      const hero = heroItems.length > 0 ? heroItems : popularMovies.featuredItems;
      setFeaturedItems(hero);

      const shown = new Set([...hero.map((m) => m.url), ...forYou.movies.map((m) => m.url)]);
      const trendingRow = { ...trendingRowRaw, movies: prepareRowItems(trendingRowRaw.movies, { library, shown, rng }) };
      const popularRow = { ...popularMovies, movies: prepareRowItems(popularMovies.movies, { library, shown, rng }) };
      const trendingTvRow = { ...trendingTv, movies: prepareRowItems(trendingTv.movies, { library, shown, rng }) };
      setInitialShown([...shown].map((url) => ({ url })));

      const built = [];
      if (forYou.movies.length > 0) {
        built.push({
          titleKey: 'home_for_you',
          feed: TmdbFeed.PERSONALIZED_FOR_YOU,
          movies: forYou.movies,
          page: 1,
          hasMore: forYou.hasMore,
        });
      }
      if (trendingRow.movies.length > 0) {
        built.push({
          titleKey: 'home_trending_today',
          feed: TmdbFeed.TRENDING_ALL_DAY,
          movies: trendingRow.movies,
          page: trendingRow.page,
          hasMore: trendingRow.hasMore,
        });
      }
      if (popularRow.movies.length > 0) {
        built.push({
          titleKey: 'home_recommended',
          feed: TmdbFeed.MOVIES_POPULAR,
          movies: popularRow.movies,
          page: popularRow.page,
          hasMore: popularRow.hasMore,
        });
      }
      if (trendingTvRow.movies.length > 0) {
        built.push({
          titleKey: 'home_trending_series',
          feed: TmdbFeed.TRENDING_TV_WEEK,
          movies: trendingTvRow.movies,
          page: trendingTvRow.page,
          hasMore: trendingTvRow.hasMore,
        });
      }
      setSections(built);
      fromSnapshotRef.current = false;
      setIsFromSnapshot(false);
      saveHomeSnapshot({ featuredItems: hero, sections: built });
    } catch (err) {
      if (token === loadTokenRef.current && !fromSnapshotRef.current) {
        setErrorMessage(err?.message || t('common_couldnt_load_movies'));
      }
    } finally {
      if (token === loadTokenRef.current) {
        setIsLoading(false);
      }
    }
  }, []);

  useEffect(() => {
    loadHomeData();
  }, [loadHomeData]);

  // Endless discovery rows below the fixed ones, generated while scrolling.
  const infinite = useInfiniteRows({
    scope: RowScope.HOME,
    enabled: !isLoading && !errorMessage && initialShown.length > 0,
    initialItems: initialShown,
  });

  // Hero extras (title logo, age rating) come from one append_to_response request per title.
  useEffect(() => {
    if (featuredItems.length === 0) return undefined;
    if (featuredItems.every((i) => 'logoUrl' in i)) return undefined;
    let cancelled = false;
    Promise.all(
      featuredItems.map((item) =>
        getHeroEnrichment(item.detailsRequest || { url: item.url, isTvShow: item.isTvShow }).catch(() => null),
      ),
    ).then((extras) => {
      if (cancelled) return;
      setFeaturedItems((prev) =>
        prev.map((item, idx) => {
          const extra = extras[idx];
          return extra ? { ...item, logoUrl: extra.logoUrl, certification: extra.certification } : item;
        }),
      );
    });
    return () => {
      cancelled = true;
    };
  }, [featuredItems]);

  // Live-update "For You" 500ms after favorites change
  const favKeySignature = useMemo(() => favorites.map((f) => f.url).join(','), [favorites]);
  useEffect(() => {
    if (firstFavEffectRef.current) {
      firstFavEffectRef.current = false;
      return undefined;
    }
    const timer = setTimeout(async () => {
      const res = await getPersonalizedRecommendations(1);
      setSections((prev) => {
        const withoutForYou = prev.filter((s) => s.titleKey !== 'home_for_you');
        if (res.movies.length === 0) return withoutForYou;
        return [
          {
            titleKey: 'home_for_you',
            feed: TmdbFeed.PERSONALIZED_FOR_YOU,
            movies: res.movies,
            page: 1,
            hasMore: res.hasMore,
          },
          ...withoutForYou,
        ];
      });
    }, 500);
    return () => clearTimeout(timer);
  }, [favKeySignature]);

  const handleLoadMoreSection = useStableCallback(async (titleKey) => {
    if (loadingMoreKey) return;
    const sec = sections.find((s) => s.titleKey === titleKey);
    if (!sec || !sec.hasMore) return;

    setLoadingMoreKey(titleKey);
    try {
      const next =
        sec.feed === TmdbFeed.PERSONALIZED_FOR_YOU
          ? await getPersonalizedRecommendations(sec.page + 1)
          : await fetchFeedPage(sec.feed, sec.page + 1);
      setSections((prev) =>
        prev.map((s) =>
          s.titleKey === titleKey
            ? {
                ...s,
                movies: appendUniqueMovies(s.movies, next.movies),
                page: s.page + 1,
                hasMore: next.hasMore,
              }
            : s,
        ),
      );
    } finally {
      setLoadingMoreKey(null);
    }
  });

  const openDetails = useStableCallback((request, autoPlay = false, episodeUrl = null, focusKey = null) => {
    if (focusKey) pushFocusKey(focusKey);
    onNavigate?.({
      name: 'details',
      request,
      autoPlay,
      episodeUrl,
    });
  });

  const openProgressItem = useStableCallback((item, focusKey) => {
    const isEp = item.parentUrl && item.parentUrl !== item.url;
    const targetUrl = isEp ? item.parentUrl : item.url;
    const epUrl = isEp && item.kind !== 'NextEpisode' ? item.url : null;
    openDetails(
      { url: targetUrl, isTvShow: Boolean(isEp) },
      true,
      epUrl,
      focusKey,
    );
  });

  const handleContinueWatchingClick = useStableCallback((item, prefix) =>
    openProgressItem(item, `${prefix}${item.url}`),
  );

  const openStandardContextMenu = useStableCallback((movie, focusKey) => {
    if (focusKey) pushFocusKey(focusKey);
    onOpenOverlay?.(
      buildMediaContextMenu(
        buildContextMenuProps(movie, RECOMMENDATION_CONTEXT_OPTIONS, { progressMap })
      ),
    );
  });

  const openContinueContextMenu = useStableCallback((item, prefix, itemsList) => {
    const isMovie = !item.parentUrl || item.parentUrl === item.url;
    const movie = {
      url: item.url,
      seriesUrl: item.parentUrl,
      titlePl: item.titlePl,
      posterUrl: item.posterUrl,
      seasonNumber: item.season,
      episodeNumber: item.episode,
      seriesTitle: item.seriesTitle,
      episodeTitle: item.episodeTitle,
      hasNextEpisode: item.hasNextEpisode,
      isTvShow: !isMovie,
    };
    const options = isMovie
      ? [
          ContextOption.PLAY_ON_TV,
          ContextOption.OPEN_DETAILS,
          ContextOption.REMOVE_FROM_CONTINUE_WATCHING,
          ContextOption.MARK_AS_WATCHED,
          ContextOption.MARK_AS_NOT_WATCHED,
          ContextOption.FAVORITES,
          ContextOption.WATCHLIST,
        ]
      : [
          ContextOption.PLAY_ON_TV,
          ContextOption.OPEN_DETAILS,
          ContextOption.REMOVE_FROM_CONTINUE_WATCHING,
          ContextOption.MARK_AS_WATCHED,
          ContextOption.MARK_AS_NOT_WATCHED,
        ];

    const focusKey = `${prefix}${item.url}`;
    pushFocusKey(focusKey);

    const lastFeaturedKey =
      featuredItems.length > 0
        ? `${SectionFocusPrefix.FEATURED}${featuredItems[featuredItems.length - 1].url}`
        : null;

    onOpenOverlay?.(
      buildMediaContextMenu(
        buildContextMenuProps(movie, options, {
          progressMap,
          onOpenDetails: (m) =>
            openDetails({ url: m.seriesUrl || m.url, isTvShow: m.isTvShow }, false, null),
          onAfterMutate: (action) => {
            if (action === 'remove_continue' || action === 'mark_watched') {
              const fallback = computeNeighborFallbackKey(itemsList, item.url, prefix, lastFeaturedKey);
              if (fallback) setTimeout(() => focusElementByKey(fallback), 80);
            }
          },
        }),
      ),
    );
  });

  const handleFeaturedClick = useStableCallback((item) => {
    trackItemOpened('home', item, { source: 'featured' });
    return openDetails(
      item.detailsRequest || { url: item.url, isTvShow: item.isTvShow },
      false,
      null,
      `${SectionFocusPrefix.FEATURED}${item.url}`,
    );
  });
  const handleFeaturedLong = useStableCallback((item) =>
    openStandardContextMenu(item, `${SectionFocusPrefix.FEATURED}${item.url}`),
  );
  const handleContinueClick = useStableCallback((item) => {
    trackItemOpened('home', item, { source: 'continue_watching' });
    return handleContinueWatchingClick(item, SectionFocusPrefix.CONTINUE_WATCHING);
  });
  const handleContinueLong = useStableCallback((item) =>
    openContinueContextMenu(item, SectionFocusPrefix.CONTINUE_WATCHING, continueWatching),
  );
  const handleNewEpisodeClick = useStableCallback((item) => {
    trackItemOpened('home', item, { source: 'new_episodes' });
    clearNewEpisode(item.url);
    openDetails(
      item.detailsRequest || { url: item.seriesUrl || item.url, isTvShow: true },
      true,
      item.url,
    );
  });
  const handleNewEpisodeLong = useStableCallback((item) =>
    openStandardContextMenu(
      item,
      `${SectionFocusPrefix.moviesRowPrefix(t('common_new_episodes'))}${item.url}`,
    ),
  );
  const followedFocusKey = (item) =>
    `${SectionFocusPrefix.moviesRowPrefix(t('home_followed_releases'))}${item.url}`;
  const handleFollowedClick = useStableCallback(({ release, ...movie }) => {
    if (release.status !== ReleaseStatus.UPCOMING) {
      trackItemOpened('home', movie, { source: 'followed_releases' });
      openDetails(movie.detailsRequest, false, null, followedFocusKey(movie));
      return;
    }
    // Nothing to play yet: the quick actions start with "Add to watchlist".
    pushFocusKey(followedFocusKey(movie));
    onOpenOverlay?.(
      buildMediaContextMenu(
        buildContextMenuProps(movie, [ContextOption.WATCHLIST, ContextOption.OPEN_DETAILS], {
          progressMap,
          onOpenDetails: (m) => openDetails(m.detailsRequest),
        }),
      ),
    );
  });
  const handleFollowedLong = useStableCallback(({ release, ...movie }) =>
    openStandardContextMenu(movie, followedFocusKey(movie)),
  );
  const handleWatchlistClick = useStableCallback((item) => {
    trackItemOpened('home', item, { source: 'watchlist' });
    return openDetails(
      item.detailsRequest || { url: item.url, isTvShow: item.isTvShow },
      false,
      null,
      `${SectionFocusPrefix.moviesRowPrefix(t('common_watchlist'))}${item.url}`,
    );
  });
  const handleWatchlistLong = useStableCallback((item) =>
    openStandardContextMenu(
      item,
      `${SectionFocusPrefix.moviesRowPrefix(t('common_watchlist'))}${item.url}`,
    ),
  );
  const handleJumpClick = useStableCallback((item) => {
    trackItemOpened('home', item, { source: 'jump_back_in' });
    return handleContinueWatchingClick(item, SectionFocusPrefix.JUMP_BACK_IN);
  });
  const handleJumpLong = useStableCallback((item) =>
    openContinueContextMenu(item, SectionFocusPrefix.JUMP_BACK_IN, jumpBackIn),
  );
  const handleGeneratedClick = useStableCallback((m, focusKey) => {
    trackItemOpened('home', m, infinite.describeItem(m.url) || { source: 'generated_row' });
    return openDetails(m.detailsRequest || { url: m.url, isTvShow: m.isTvShow }, false, null, focusKey);
  });
  const handleGeneratedLong = useStableCallback((m, focusKey) => openStandardContextMenu(m, focusKey));

  // Prompt cards ask about titles from the fixed rows only, so scrolling never reshuffles them.
  const promptCandidates = useMemo(() => sections.flatMap((sec) => sec.movies), [sections]);
  // The trailer feed is made for swiping, so only the mobile layout offers it.
  const isMobileViewport = useMobileViewport();
  const handleOpenDiscover = useStableCallback(() => {
    pushFocusKey('prompt_discover_primary');
    onNavigate?.({ name: 'discover', feedId: Date.now() });
  });
  const prompts = useHomePrompts({
    scope: PromptScope.HOME,
    candidates: promptCandidates,
    newEpisodes,
    progressItems,
    favorites,
    watchlist,
    dislikedKeys,
    onOpenDetails: openDetails,
    onNavigate,
    onResume: openProgressItem,
    onOpenDiscover: isMobileViewport ? handleOpenDiscover : null,
  });
  const backdropTitles = useMemo(
    () => [...featuredItems, ...promptCandidates],
    [featuredItems, promptCandidates],
  );
  const surpriseBackdrops = useSurpriseBackdrops(PromptScope.HOME.key, backdropTitles);
  const renderPrompt = (prompt) => (
    <PromptSlot key={prompt.id} prompt={prompt} prompts={prompts} backdrops={surpriseBackdrops} />
  );
  // A movie of the user's with a collection of three or more parts gets a banner.
  const collection = useCollectionBanner({
    enabled: !isLoading && !errorMessage,
    favorites,
    progress: progressItems,
  });
  const handleCollectionOpen = useStableCallback((movie) => {
    pushFocusKey('collection_banner');
    onNavigate?.({
      name: 'collection',
      url: movie.url,
      title: t('common_collection_title', movie.titlePl),
    });
  });
  const collectionSlot = collectionBannerSlot(
    COLLECTION_BANNER_AFTER_SECTION,
    sections.length,
    prompts.inline,
  );
  const inlineAfter = (rowIndex) =>
    prompts.inline.filter((p) => p.afterRow === rowIndex).map(renderPrompt);

  if (isLoading) return <CatalogSkeleton />;
  if (errorMessage) {
    return (
      <div className="screen-content">
        <div className="screen-top-spacer" />
        <ErrorSection message={errorMessage} onRetry={loadHomeData} />
      </div>
    );
  }

  return (
    <div className="screen-content">
      {featuredItems.length > 0 ? (
        <FeaturedSection
          items={featuredItems}
          progressMap={progressMap}
          onItemClick={handleFeaturedClick}
          onItemLongClick={handleFeaturedLong}
        />
      ) : (
        <div className="screen-top-spacer" />
      )}

      {prompts.pinned.map(renderPrompt)}

      <ContinueWatchingSection
        title={t('common_continue_watching')}
        items={continueWatching}
        sectionPrefix={SectionFocusPrefix.CONTINUE_WATCHING}
        onItemClick={handleContinueClick}
        onItemLongClick={handleContinueLong}
      />

      <MoviesRowSection
        title={t('common_new_episodes')}
        items={filteredNewEpisodes}
        progressMap={progressMap}
        onItemClick={handleNewEpisodeClick}
        onItemLongClick={handleNewEpisodeLong}
      />

      <MoviesRowSection
        title={t('home_followed_releases')}
        items={visibleFollowedReleases}
        badgeFor={releaseCreditsOf}
        pillFor={releaseBadgeOf}
        progressMap={progressMap}
        onItemClick={handleFollowedClick}
        onItemLongClick={handleFollowedLong}
      />

      <MoviesRowSection
        title={t('common_watchlist')}
        items={filteredWatchlist}
        progressMap={progressMap}
        onItemClick={handleWatchlistClick}
        onItemLongClick={handleWatchlistLong}
      />

      <ContinueWatchingSection
        title={t('common_jump_back_in')}
        items={jumpBackIn}
        sectionPrefix={SectionFocusPrefix.JUMP_BACK_IN}
        onItemClick={handleJumpClick}
        onItemLongClick={handleJumpLong}
      />

      {sections.map((sec, index) => (
        <React.Fragment key={sec.titleKey}>
          <HomeGridSection
            sec={sec}
            progressMap={progressMap}
            isLoadingMore={loadingMoreKey === sec.titleKey}
            onOpen={openDetails}
            onMenu={openStandardContextMenu}
            onLoadMore={handleLoadMoreSection}
          />
          {inlineAfter(index)}
          {collection && index === collectionSlot && (
            <CollectionBannerSection
              movie={collection.movie}
              parts={collection.parts}
              onOpen={handleCollectionOpen}
            />
          )}
        </React.Fragment>
      ))}

      <GeneratedRowsSection
        rows={infinite.rows}
        isLoading={infinite.isLoading}
        done={infinite.done}
        sentinelRef={infinite.sentinelRef}
        mixedMedia
        focusScope="home_gen"
        progressMap={progressMap}
        onItemClick={handleGeneratedClick}
        onItemLongClick={handleGeneratedLong}
        onLoadMoreInRow={infinite.loadMoreInRow}
        renderAfterRow={(rowIndex) => inlineAfter(sections.length + rowIndex)}
      />
    </div>
  );
}
