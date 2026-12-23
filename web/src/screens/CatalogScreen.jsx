import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { t } from '../i18n/index.js';
import {
  TmdbFeed,
  fetchFeedPage,
  getMovieCategories,
  getTvCategories,
} from '../data/api/tmdbClient.js';
import {
  DEFAULT_FILTER_STATE,
  activeFilterCount,
  isFilterActive,
} from '../data/models/filterState.js';
import { buildProgressMap, useProgressItems } from '../data/local/progressStore.js';
import { extractFullyWatchedUrls } from '../data/local/continueWatchingMapper.js';
import { canonicalUrl } from '../data/models/mediaRef.js';
import { useFavorites } from '../data/local/favoritesStore.js';
import { useWatchlist } from '../data/local/watchlistStore.js';
import { useNewEpisodes } from '../data/local/newEpisodesStore.js';
import { pushFocusKey } from '../focus/focusRestoration.js';
import { createRng, getSessionSeed } from '../data/api/rowRandom.js';
import { loadRandomizedFeedCatalog } from '../data/api/randomFeedPage.js';
import { RowScope } from '../data/api/rowRecipes.js';
import { HeroScreen } from '../data/api/heroPlanner.js';
import { useInfiniteRows } from '../hooks/useInfiniteRows.js';
import { trackItemOpened } from '../telemetry/analyticsEvents.js';
import GeneratedRowsSection from '../components/sections/GeneratedRowsSection.jsx';
import { favoritesStore } from '../data/local/favoritesStore.js';
import { watchlistStore } from '../data/local/watchlistStore.js';
import { progressStore } from '../data/local/progressStore.js';
import {
  RECOMMENDATION_CONTEXT_OPTIONS,
  buildMediaContextMenu,
} from '../components/contextMenuBuilder.js';
import { useDislikedKeys, withoutDislikedItems, withoutDislikedSections } from '../data/local/dislikedStore.js';
import { useDeviceCasting } from '../hooks/useDeviceCasting.js';
import { buildFilterMenu } from '../components/filterMenuBuilder.js';
import TiwiFullscreenLoader from '../components/TiwiFullscreenLoader.jsx';
import { CatalogSkeleton } from '../components/TiwiSkeletonLoader.jsx';
import LoadingMoreFooter from '../components/LoadingMoreFooter.jsx';
import FeaturedSection from '../components/sections/FeaturedSection.jsx';
import MoviesGridSection from '../components/sections/MoviesGridSection.jsx';
import {
  EmptyFilterResultsSection,
  FilterActionRow,
} from '../components/sections/FilterBarSection.jsx';
import ErrorSection from '../components/sections/ErrorSection.jsx';
import TopTenSection from '../components/sections/TopTenSection.jsx';
import SpotlightSection from '../components/sections/SpotlightSection.jsx';
import CollectionBannerSection from '../components/sections/CollectionBannerSection.jsx';
import PromptSlot, { useSurpriseBackdrops } from '../components/PromptSlot.jsx';
import { PromptScope, collectionBannerSlot } from '../data/api/homeSectionPlanner.js';
import { useHomePrompts } from '../hooks/useHomePrompts.js';
import { useCollectionBanner } from '../hooks/useCollectionBanner.js';

/** Section layouts other than the grid (no "show more" for them). */
const SectionLayout = { TOP_TEN: 'top_ten', SPOTLIGHT: 'spotlight' };

/** Where the collection banner goes: after this section (Movies only). */
const COLLECTION_BANNER_AFTER_SECTION = 1;

/** Series with a new episode are only asked about on TV Shows; the other tabs get no list. */
const NO_NEW_EPISODES = [];

const MOVIES_SPECS = [
  {
    feed: TmdbFeed.MOVIES_NOW_PLAYING,
    titleKey: 'movies_now_playing',
    includeInFeatured: true,
    layout: SectionLayout.SPOTLIGHT,
  },
  {
    feed: TmdbFeed.MOVIES_POPULAR,
    titleKey: 'common_most_viewed',
    includeInFeatured: true,
    randomPageMax: 10,
    layout: SectionLayout.TOP_TEN,
  },
  { feed: TmdbFeed.MOVIES_TOP_RATED, titleKey: 'common_highest_rating', includeInFeatured: true, randomPageMax: 15 },
  { feed: TmdbFeed.MOVIES_NEW_RELEASES, titleKey: 'common_recently_added', includeInFeatured: false },
];

const TV_SPECS = [
  {
    feed: TmdbFeed.TV_ON_THE_AIR,
    titleKey: 'tvshows_new_episodes',
    includeInFeatured: true,
    layout: SectionLayout.SPOTLIGHT,
  },
  {
    feed: TmdbFeed.TV_POPULAR,
    titleKey: 'common_most_viewed',
    includeInFeatured: true,
    randomPageMax: 10,
    layout: SectionLayout.TOP_TEN,
  },
  { feed: TmdbFeed.TV_TOP_RATED, titleKey: 'common_highest_rating', includeInFeatured: true, randomPageMax: 15 },
  { feed: TmdbFeed.TV_NEW_RELEASES, titleKey: 'common_recently_added', includeInFeatured: false },
];

const KIDS_SPECS = [
  { feed: TmdbFeed.KIDS_POPULAR_MOVIES, titleKey: 'kids_popular_movies', includeInFeatured: true, randomPageMax: 8 },
  { feed: TmdbFeed.KIDS_TV_SHOWS, titleKey: 'kids_tv_shows', includeInFeatured: true, randomPageMax: 6 },
  { feed: TmdbFeed.KIDS_TOP_RATED_FAMILY, titleKey: 'kids_top_rated_family', includeInFeatured: false, randomPageMax: 5 },
  { feed: TmdbFeed.KIDS_DISNEY_PIXAR, titleKey: 'kids_disney_pixar', includeInFeatured: false, randomPageMax: 6 },
  { feed: TmdbFeed.KIDS_DREAMWORKS_GHIBLI, titleKey: 'kids_dreamworks_ghibli', includeInFeatured: false, randomPageMax: 4 },
];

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

export function CatalogScreen({
  specs,
  mediaType = null,
  scope = RowScope.MOVIES,
  promptScope = PromptScope.MOVIES,
  showCollectionBanner = false,
  hasFilters = false,
  showLoadMoreButton = true,
  heroScreen = null,
  onNavigate,
  onOpenOverlay,
  onCloseOverlay,
  onToast,
}) {
  const [isLoading, setIsLoading] = useState(true);
  const [errorMessage, setErrorMessage] = useState(null);
  const [rawFeaturedItems, setFeaturedItems] = useState([]);
  const [sections, setSections] = useState([]);
  const [availableGenres, setAvailableGenres] = useState([]);
  const [filterState, setFilterState] = useState(DEFAULT_FILTER_STATE);
  const [filteredSection, setFilteredSection] = useState(null);
  const [isFiltering, setIsFiltering] = useState(false);
  const [filterError, setFilterError] = useState(null);
  const [loadingMoreKey, setLoadingMoreKey] = useState(null);
  const [isFilterOverlayOpen, setIsFilterOverlayOpen] = useState(false);
  const [initialShown, setInitialShown] = useState([]);

  const progressItems = useProgressItems();
  const favorites = useFavorites();
  const watchlist = useWatchlist();
  const progressMap = buildProgressMap(progressItems);
  const fullyWatchedUrls = useMemo(() => extractFullyWatchedUrls(progressItems), [progressItems]);
  // Titles hidden with "Don't recommend" never show up in the recommendation rows
  const dislikedKeys = useDislikedKeys();
  const featuredItems = useMemo(
    () => withoutDislikedItems(rawFeaturedItems, dislikedKeys),
    [rawFeaturedItems, dislikedKeys],
  );
  const visibleSections = useMemo(
    () =>
      withoutDislikedSections(
        sections.map((s) =>
          s.titleKey === 'tvshows_new_episodes'
            ? { ...s, movies: s.movies.filter((m) => !fullyWatchedUrls.has(canonicalUrl(m.url))) }
            : s,
        ),
        dislikedKeys,
      ),
    [sections, fullyWatchedUrls, dislikedKeys],
  );
  const { buildContextMenuProps } = useDeviceCasting({ onToast, onCloseOverlay });

  const loadTokenRef = useRef(0);

  const loadInitial = useCallback(async () => {
    const token = ++loadTokenRef.current;
    setIsLoading(true);
    setErrorMessage(null);

    try {
      const [catalog, genres] = await Promise.all([
        loadRandomizedFeedCatalog(specs, {
          heroScreen,
          rng: createRng(getSessionSeed(), scope, 'fixed-rows'),
          library: {
            favorites: favoritesStore.get(),
            watchlist: watchlistStore.get(),
            progress: progressStore.get(),
          },
        }),
        hasFilters
          ? mediaType === 'TV'
            ? getTvCategories()
            : getMovieCategories()
          : Promise.resolve([]),
      ]);
      if (token !== loadTokenRef.current) return;

      const builtSections = catalog.entries.map(({ spec, result }) => ({
        titleKey: spec.titleKey,
        layout: spec.layout || null,
        feed: spec.feed,
        movies: result.movies,
        page: result.page,
        hasMore: result.hasMore,
        errorMessage: result.errorMessage,
      }));

      const allEmpty = builtSections.every((s) => s.movies.length === 0);
      const firstErr = builtSections.find((s) => s.errorMessage)?.errorMessage;
      if (allEmpty && firstErr) {
        setErrorMessage(firstErr);
      } else {
        setFeaturedItems(catalog.featuredItems);
        setSections(builtSections);
        setInitialShown([...catalog.shown].map((url) => ({ url })));
        setAvailableGenres(genres);
      }
    } catch (err) {
      if (token === loadTokenRef.current) {
        setErrorMessage(err?.message || t('common_couldnt_load_movies'));
      }
    } finally {
      if (token === loadTokenRef.current) {
        setIsLoading(false);
      }
    }
  }, [specs, hasFilters, mediaType, scope, heroScreen]);

  useEffect(() => {
    loadInitial();
  }, [loadInitial]);

  const infinite = useInfiniteRows({
    scope,
    enabled: !isLoading && !errorMessage && initialShown.length > 0,
    initialItems: initialShown,
  });

  // Run filtered discover when filterState becomes active
  useEffect(() => {
    if (!hasFilters) return;
    if (!isFilterActive(filterState)) {
      setFilteredSection(null);
      setFilterError(null);
      setIsFiltering(false);
      return;
    }

    let cancelled = false;
    setIsFiltering(true);
    setFilterError(null);

    const feed = { type: TmdbFeed.DISCOVER_FILTERED, mediaType, filter: filterState };
    fetchFeedPage(feed, 1).then((res) => {
      if (cancelled) return;
      if (res.errorMessage && res.movies.length === 0) {
        setFilterError(res.errorMessage);
        setFilteredSection(null);
      } else {
        setFilteredSection({
          titleKey: 'filter_results_title',
          feed,
          movies: res.movies,
          page: res.page,
          hasMore: res.hasMore,
        });
      }
      setIsFiltering(false);
    });

    return () => {
      cancelled = true;
    };
  }, [hasFilters, mediaType, filterState]);

  const openContextMenu = useCallback(
    (movie, focusKey) => {
      if (focusKey) pushFocusKey(focusKey);
      onOpenOverlay?.(
        buildMediaContextMenu(
          buildContextMenuProps(movie, RECOMMENDATION_CONTEXT_OPTIONS, { progressMap })
        ),
      );
    },
    [buildContextMenuProps, progressMap, onOpenOverlay],
  );

  // Rebuild live filter menu when filterState updates while overlay is open
  useEffect(() => {
    if (!isFilterOverlayOpen || !hasFilters) return;
    onOpenOverlay?.(
      buildFilterMenu({
        filterState,
        availableGenres,
        showMediaTypeFilter: false,
        onSetSortOption: (sortBy) => setFilterState((prev) => ({ ...prev, sortBy })),
        onToggleGenre: (genreId) =>
          setFilterState((prev) => {
            const exists = prev.selectedGenreIds.includes(genreId);
            return {
              ...prev,
              selectedGenreIds: exists
                ? prev.selectedGenreIds.filter((id) => id !== genreId)
                : [...prev.selectedGenreIds, genreId],
            };
          }),
        onClearGenres: () => setFilterState((prev) => ({ ...prev, selectedGenreIds: [] })),
        onSetDecade: (decade) => setFilterState((prev) => ({ ...prev, decade })),
        onSetMinRating: (minRating) => setFilterState((prev) => ({ ...prev, minRating })),
        onResetFilters: () => setFilterState(DEFAULT_FILTER_STATE),
      }),
      () => setIsFilterOverlayOpen(false),
    );
  }, [isFilterOverlayOpen, filterState, availableGenres, hasFilters, onOpenOverlay]);

  const handleLoadMoreSection = async (sectionTitleKey) => {
    if (loadingMoreKey) return;
    const sec = sections.find((s) => s.titleKey === sectionTitleKey);
    if (!sec || !sec.hasMore) return;

    setLoadingMoreKey(sectionTitleKey);
    try {
      const next = await fetchFeedPage(sec.feed, sec.page + 1);
      setSections((prev) =>
        prev.map((s) =>
          s.titleKey === sectionTitleKey
            ? {
                ...s,
                movies: appendUniqueMovies(s.movies, next.movies),
                page: next.page,
                hasMore: next.hasMore,
              }
            : s,
        ),
      );
    } finally {
      setLoadingMoreKey(null);
    }
  };

  const handleLoadMoreFiltered = async () => {
    if (!filteredSection || !filteredSection.hasMore || loadingMoreKey) return;
    setLoadingMoreKey('filtered');
    try {
      const next = await fetchFeedPage(filteredSection.feed, filteredSection.page + 1);
      setFilteredSection((prev) =>
        prev
          ? {
              ...prev,
              movies: appendUniqueMovies(prev.movies, next.movies),
              page: next.page,
              hasMore: next.hasMore,
            }
          : null,
      );
    } finally {
      setLoadingMoreKey(null);
    }
  };

  const handleItemClick = (movie, focusKey, source) => {
    trackItemOpened(
      String(scope).toLowerCase(),
      movie,
      source || infinite.describeItem(movie.url) || { source: 'catalog' },
    );
    if (focusKey) pushFocusKey(focusKey);
    onNavigate?.({
      name: 'details',
      request: movie.detailsRequest || { url: movie.url, isTvShow: movie.isTvShow },
      autoPlay: false,
      episodeUrl: null,
    });
  };

  const openDetails = (request, autoPlay = false, episodeUrl = null, focusKey = null) => {
    if (focusKey) pushFocusKey(focusKey);
    onNavigate?.({ name: 'details', request, autoPlay, episodeUrl });
  };

  // Prompt cards ask about titles from the fixed rows only, so scrolling never reshuffles them.
  const promptCandidates = useMemo(() => visibleSections.flatMap((sec) => sec.movies), [visibleSections]);
  const allNewEpisodes = useNewEpisodes();
  const newEpisodes = promptScope === PromptScope.TV_SHOWS ? allNewEpisodes : NO_NEW_EPISODES;
  const handlePromptResume = (item, focusKey) => {
    const isEpisode = item.parentUrl && item.parentUrl !== item.url;
    openDetails(
      { url: isEpisode ? item.parentUrl : item.url, isTvShow: Boolean(isEpisode) },
      true,
      isEpisode && item.kind !== 'NextEpisode' ? item.url : null,
      focusKey,
    );
  };
  const prompts = useHomePrompts({
    scope: promptScope,
    candidates: promptCandidates,
    newEpisodes,
    progressItems,
    favorites,
    watchlist,
    dislikedKeys,
    onOpenDetails: openDetails,
    onNavigate,
    onResume: handlePromptResume,
  });
  const backdropTitles = useMemo(
    () => [...featuredItems, ...promptCandidates],
    [featuredItems, promptCandidates],
  );
  const surpriseBackdrops = useSurpriseBackdrops(promptScope.key, backdropTitles);
  const renderPrompt = (prompt) => (
    <PromptSlot key={prompt.id} prompt={prompt} prompts={prompts} backdrops={surpriseBackdrops} />
  );
  const collectionSlot = collectionBannerSlot(
    COLLECTION_BANNER_AFTER_SECTION,
    visibleSections.length,
    prompts.inline,
  );
  const inlineAfter = (sectionIndex) =>
    prompts.inline.filter((p) => p.afterRow === sectionIndex).map(renderPrompt);
  const collection = useCollectionBanner({
    enabled: showCollectionBanner && !isLoading && !errorMessage,
    favorites,
    progress: progressItems,
  });

  if (isLoading) return <CatalogSkeleton />;
  if (errorMessage) {
    return (
      <div className="screen-content">
        <div className="screen-top-spacer" />
        <ErrorSection message={errorMessage} onRetry={loadInitial} />
      </div>
    );
  }

  const filtersActive = hasFilters && isFilterActive(filterState);

  return (
    <div className="screen-content">
      {!filtersActive && featuredItems.length > 0 ? (
        <FeaturedSection
          items={featuredItems}
          progressMap={progressMap}
          onItemClick={(item) => handleItemClick(item, `featured_${item.url}`, { source: 'featured' })}
          onItemLongClick={(item) => openContextMenu(item, `featured_${item.url}`)}
        />
      ) : (
        <div className="screen-top-spacer" />
      )}

      {!filtersActive && prompts.pinned.map(renderPrompt)}

      {filtersActive ? (
        <>
          {isFiltering && <LoadingMoreFooter />}
          {!isFiltering && filterError && (
            <ErrorSection
              message={filterError}
              onRetry={() => setFilterState((prev) => ({ ...prev }))}
            />
          )}
          {!isFiltering &&
            !filterError &&
            (!filteredSection || filteredSection.movies.length === 0) && (
              <EmptyFilterResultsSection onReset={() => setFilterState(DEFAULT_FILTER_STATE)} />
            )}
          {!isFiltering && filteredSection && filteredSection.movies.length > 0 && (
            <MoviesGridSection
              title={t('filter_results_title')}
              headerAction={
                <FilterActionRow
                  activeFilterCount={activeFilterCount(filterState)}
                  onOpenFilterMenu={() => setIsFilterOverlayOpen(true)}
                  onResetFilters={() => setFilterState(DEFAULT_FILTER_STATE)}
                />
              }
              items={filteredSection.movies}
              progressMap={progressMap}
              hasMore={filteredSection.hasMore}
              isLoadingMore={loadingMoreKey === 'filtered'}
              showLoadMoreButton={showLoadMoreButton}
              focusPrefix="filtered_"
              onItemClick={(m) => handleItemClick(m, `filtered_${m.url}`, { source: 'filtered' })}
              onItemLongClick={(m) => openContextMenu(m, `filtered_${m.url}`)}
              onLoadNextPage={handleLoadMoreFiltered}
            />
          )}
        </>
      ) : (
        visibleSections.map((sec, idx) => {
          const headerAction =
            idx === 0 && hasFilters ? (
              <FilterActionRow
                activeFilterCount={activeFilterCount(filterState)}
                onOpenFilterMenu={() => setIsFilterOverlayOpen(true)}
                onResetFilters={() => setFilterState(DEFAULT_FILTER_STATE)}
              />
            ) : null;
          const focusPrefix = `grid_${sec.titleKey}_`;
          const handleClick = (m) =>
            handleItemClick(m, `${focusPrefix}${m.url}`, {
              source: 'fixed_row',
              row_id: sec.titleKey,
              row_index: idx + 1,
              position: sec.movies.indexOf(m) + 1,
            });
          const handleLong = (m) => openContextMenu(m, `${focusPrefix}${m.url}`);
          return (
            <React.Fragment key={sec.titleKey}>
              {sec.layout === SectionLayout.TOP_TEN ? (
                <TopTenSection
                  title={t(sec.titleKey)}
                  headerAction={headerAction}
                  items={sec.movies}
                  progressMap={progressMap}
                  focusPrefix={focusPrefix}
                  onItemClick={handleClick}
                  onItemLongClick={handleLong}
                />
              ) : sec.layout === SectionLayout.SPOTLIGHT ? (
                <SpotlightSection
                  title={t(sec.titleKey)}
                  headerAction={headerAction}
                  items={sec.movies}
                  focusPrefix={focusPrefix}
                  onItemClick={handleClick}
                  onItemLongClick={handleLong}
                />
              ) : (
                <MoviesGridSection
                  title={t(sec.titleKey)}
                  headerAction={headerAction}
                  items={sec.movies}
                  progressMap={progressMap}
                  hasMore={sec.hasMore}
                  isLoadingMore={loadingMoreKey === sec.titleKey}
                  showLoadMoreButton={showLoadMoreButton}
                  focusPrefix={focusPrefix}
                  onItemClick={handleClick}
                  onItemLongClick={handleLong}
                  onLoadNextPage={() => handleLoadMoreSection(sec.titleKey)}
                />
              )}
              {inlineAfter(idx)}
              {collection &&
                idx === collectionSlot && (
                  <CollectionBannerSection
                    movie={collection.movie}
                    parts={collection.parts}
                    onOpen={(movie) => {
                      pushFocusKey('collection_banner');
                      onNavigate?.({
                        name: 'collection',
                        url: movie.url,
                        title: t('common_collection_title', movie.titlePl),
                      });
                    }}
                  />
                )}
            </React.Fragment>
          );
        })
      )}

      {!filtersActive && (
        <GeneratedRowsSection
          rows={infinite.rows}
          isLoading={infinite.isLoading}
          done={infinite.done}
          sentinelRef={infinite.sentinelRef}
          mixedMedia={scope === RowScope.KIDS}
          focusScope={`${scope}_gen`}
          progressMap={progressMap}
          onItemClick={handleItemClick}
          onItemLongClick={openContextMenu}
          onLoadMoreInRow={infinite.loadMoreInRow}
          renderAfterRow={(rowIndex) => inlineAfter(visibleSections.length + rowIndex)}
        />
      )}
    </div>
  );
}

export function MoviesScreen(props) {
  return (
    <CatalogScreen
      {...props}
      specs={MOVIES_SPECS}
      heroScreen={HeroScreen.MOVIES}
      mediaType="MOVIE"
      scope={RowScope.MOVIES}
      promptScope={PromptScope.MOVIES}
      showCollectionBanner={true}
      hasFilters={true}
      showLoadMoreButton={true}
    />
  );
}

export function TvShowsScreen(props) {
  return (
    <CatalogScreen
      {...props}
      specs={TV_SPECS}
      heroScreen={HeroScreen.TV_SHOWS}
      mediaType="TV"
      scope={RowScope.TV}
      promptScope={PromptScope.TV_SHOWS}
      hasFilters={true}
      showLoadMoreButton={true}
    />
  );
}

export function ForKidsScreen(props) {
  return (
    <CatalogScreen
      {...props}
      specs={KIDS_SPECS}
      heroScreen={HeroScreen.KIDS}
      mediaType={null}
      scope={RowScope.KIDS}
      promptScope={PromptScope.KIDS}
      hasFilters={false}
      showLoadMoreButton={false}
    />
  );
}
