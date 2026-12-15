import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { t } from '../i18n/index.js';
import { getMediaDetails } from '../data/api/tmdbClient.js';
import { collectionScreenParts, collectionScreenTitle } from '../data/api/collectionScreen.js';
import { buildProgressMap, useProgressItems } from '../data/local/progressStore.js';
import { useFavorites } from '../data/local/favoritesStore.js';
import { useWatchlist } from '../data/local/watchlistStore.js';
import { pushFocusKey } from '../focus/focusRestoration.js';
import { buildMediaContextMenu } from '../components/contextMenuBuilder.js';
import { useDeviceCasting } from '../hooks/useDeviceCasting.js';
import TiwiFullscreenLoader from '../components/TiwiFullscreenLoader.jsx';
import MoviesGridSection from '../components/sections/MoviesGridSection.jsx';
import ErrorSection from '../components/sections/ErrorSection.jsx';

const FOCUS_PREFIX = 'collection_part_';

/** All titles of a movie's collection as a grid. `url` is the movie whose collection is shown. */
export default function CollectionScreen({ url, title, onNavigate, onOpenOverlay, onCloseOverlay, onToast }) {
  const [isLoading, setIsLoading] = useState(true);
  const [errorMessage, setErrorMessage] = useState(null);
  const [details, setDetails] = useState(null);

  const progressItems = useProgressItems();
  useFavorites();
  useWatchlist();
  const progressMap = useMemo(() => buildProgressMap(progressItems), [progressItems]);
  const { buildContextMenuProps } = useDeviceCasting({ onToast, onCloseOverlay });

  const load = useCallback(async () => {
    setIsLoading(true);
    setErrorMessage(null);
    try {
      const result = await getMediaDetails({ url, isTvShow: false });
      if (!result) setErrorMessage(t('error_media_not_found'));
      else setDetails(result);
    } catch (err) {
      setErrorMessage(err?.message || t('common_couldnt_load_movies'));
    } finally {
      setIsLoading(false);
    }
  }, [url]);

  useEffect(() => {
    load();
  }, [load]);

  const parts = useMemo(() => collectionScreenParts(details), [details]);
  const heading = collectionScreenTitle(title, details, (name) => t('common_collection_title', name));

  const openDetails = (movie, focusKey) => {
    if (focusKey) pushFocusKey(focusKey);
    onNavigate?.({
      name: 'details',
      request: movie.detailsRequest || { url: movie.url, isTvShow: movie.isTvShow },
      autoPlay: false,
      episodeUrl: null,
    });
  };

  const openContextMenu = (movie, focusKey) => {
    if (focusKey) pushFocusKey(focusKey);
    onOpenOverlay?.(buildMediaContextMenu(buildContextMenuProps(movie, undefined, { progressMap })));
  };

  if (isLoading) return <TiwiFullscreenLoader />;
  if (errorMessage || parts.length === 0) {
    return (
      <div className="screen-content">
        <div className="screen-top-spacer" />
        <ErrorSection message={errorMessage || t('error_media_not_found')} onRetry={load} />
      </div>
    );
  }

  return (
    <div className="screen-content">
      <div className="screen-top-spacer" />
      <MoviesGridSection
        title={heading}
        items={parts}
        progressMap={progressMap}
        hasMore={false}
        showLoadMoreButton={false}
        focusPrefix={FOCUS_PREFIX}
        onItemClick={(m) => openDetails(m, `${FOCUS_PREFIX}${m.url}`)}
        onItemLongClick={(m) => openContextMenu(m, `${FOCUS_PREFIX}${m.url}`)}
      />
    </div>
  );
}
