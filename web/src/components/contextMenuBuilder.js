import { t } from '../i18n/index.js';
import { analytics } from '../telemetry/analytics.js';
import { AnalyticsEvent, contentData } from '../telemetry/analyticsEvents.js';
import { dislikeTitle } from '../data/local/dislikedStore.js';
import { showAppToast } from '../data/local/toaster.js';
import { isFavorite, toggleFavorite } from '../data/local/favoritesStore.js';
import { isInWatchlist, toggleWatchlist } from '../data/local/watchlistStore.js';
import {
  MARK_AS_WATCHED_PROGRESS_THRESHOLD,
  markAsNotWatched,
  markAsWatched,
  removeProgress,
} from '../data/local/progressStore.js';
import { parseMediaRef } from '../data/models/mediaRef.js';
import { downloadsStore } from '../offline/downloadsStore.js';
import { DownloadStatus, downloadIdFor } from '../offline/downloadModel.js';
import { isDownloadSupported, removeDownload } from '../offline/downloads.js';
import { openDownloadSources } from '../offline/downloadUi.js';
import { openDownloads } from '../offline/offlineNav.js';
import { isOffline } from '../offline/connectivity.js';

export const ContextOption = {
  PLAY_ON_TV: 'PLAY_ON_TV',
  REMOVE_FROM_CONTINUE_WATCHING: 'REMOVE_FROM_CONTINUE_WATCHING',
  OPEN_DETAILS: 'OPEN_DETAILS',
  MARK_AS_NOT_WATCHED: 'MARK_AS_NOT_WATCHED',
  MARK_AS_WATCHED: 'MARK_AS_WATCHED',
  MARK_PREVIOUS_AS_WATCHED: 'MARK_PREVIOUS_AS_WATCHED',
  FAVORITES: 'FAVORITES',
  WATCHLIST: 'WATCHLIST',
  DONT_RECOMMEND: 'DONT_RECOMMEND',
  DOWNLOAD: 'DOWNLOAD',
};

export const DEFAULT_CONTEXT_OPTIONS = [
  ContextOption.PLAY_ON_TV,
  ContextOption.FAVORITES,
  ContextOption.WATCHLIST,
  ContextOption.MARK_AS_WATCHED,
  ContextOption.MARK_AS_NOT_WATCHED,
  ContextOption.DOWNLOAD,
];

/** Options of screens that show recommendation rows, where a title can be hidden for good. */
export const RECOMMENDATION_CONTEXT_OPTIONS = [
  ...DEFAULT_CONTEXT_OPTIONS,
  ContextOption.DONT_RECOMMEND,
];

/** At most this many shortcuts are shown before the "More" button. */
export const MAX_QUICK_ACTIONS = 3;

export function buildMediaContextMenu({
  movie,
  progressMap = {},
  options = DEFAULT_CONTEXT_OPTIONS,
  connectedDevices = [],
  isLoadingDevices = false,
  isLoggedIn = false,
  useQuickActions = true,
  onCastToDevice,
  onOpenDetails,
  onMarkPreviousAsWatched,
  onAfterMutate,
  onClose,
}) {
  if (!movie) return null;
  const progress = progressMap[movie.url] ?? 0;
  const isWatched = progress >= MARK_AS_WATCHED_PROGRESS_THRESHOLD;
  const fav = isFavorite(movie.url);
  const inWatchlist = isInWatchlist(movie.url);

  // Actions that can also be a shortcut in the quick action row (`quickOrder`) and always close the menu
  const actions = [];

  if (options.includes(ContextOption.REMOVE_FROM_CONTINUE_WATCHING)) {
    actions.push({
      id: 'ctx_remove_continue',
      icon: 'visibility_off',
      label: t('common_remove_from_continue_watching'),
      quickOrder: -1,
      run: () => {
        removeProgress(movie.url);
        analytics.track(AnalyticsEvent.HISTORY_ITEM_REMOVED, contentData(movie.url, movie.isTvShow));
        showAppToast(t('toast_removed_from_continue_watching'));
        onAfterMutate?.('remove_continue', movie);
      },
    });
  }

  if (options.includes(ContextOption.OPEN_DETAILS)) {
    actions.push({
      id: 'ctx_open_details',
      icon: 'info',
      label: t('common_open_details'),
      quickOrder: 5,
      closeFirst: true,
      run: () => onOpenDetails?.(movie),
    });
  }

  if (options.includes(ContextOption.MARK_AS_NOT_WATCHED) && isWatched) {
    actions.push({
      id: 'ctx_mark_not_watched',
      icon: 'replay',
      label: t('common_mark_as_not_watched'),
      quickOrder: 2,
      run: () => {
        markAsNotWatched(movie.url);
        showAppToast(t('toast_progress_reset'));
        onAfterMutate?.('mark_not_watched', movie);
      },
    });
  }

  if (options.includes(ContextOption.MARK_AS_WATCHED) && !isWatched) {
    actions.push({
      id: 'ctx_mark_watched',
      icon: 'check',
      label: t('common_mark_as_watched'),
      quickOrder: 2,
      run: () => {
        markAsWatched(movie);
        showAppToast(t('toast_marked_as_watched'));
        onAfterMutate?.('mark_watched', movie);
      },
    });
  }

  if (options.includes(ContextOption.MARK_PREVIOUS_AS_WATCHED) && !isWatched) {
    actions.push({
      id: 'ctx_mark_prev_watched',
      icon: 'check',
      label: t('common_mark_previous_as_watched'),
      closeFirst: true,
      run: () => onMarkPreviousAsWatched?.(movie),
    });
  }

  if (options.includes(ContextOption.FAVORITES)) {
    actions.push({
      id: 'ctx_favorites',
      icon: fav ? 'favorite' : 'favorite_border',
      label: fav ? t('common_remove_from_favorites') : t('common_add_to_favorites'),
      quickOrder: 0,
      run: () => {
        toggleFavorite(movie);
        analytics.track(fav ? AnalyticsEvent.FAVORITE_REMOVED : AnalyticsEvent.FAVORITE_ADDED, contentData(movie.url, movie.isTvShow));
        showAppToast(t(fav ? 'toast_removed_from_favorites' : 'toast_added_to_favorites'));
        onAfterMutate?.('toggle_favorite', movie);
      },
    });
  }

  if (options.includes(ContextOption.WATCHLIST)) {
    actions.push({
      id: 'ctx_watchlist',
      icon: inWatchlist ? 'bookmark' : 'bookmark_border',
      label: inWatchlist ? t('common_remove_from_watchlist') : t('common_add_to_watchlist'),
      quickOrder: 1,
      run: () => {
        toggleWatchlist(movie);
        analytics.track(
          inWatchlist ? AnalyticsEvent.WATCHLIST_REMOVED : AnalyticsEvent.WATCHLIST_ADDED,
          contentData(movie.url, movie.isTvShow),
        );
        showAppToast(t(inWatchlist ? 'toast_removed_from_watchlist' : 'toast_added_to_watchlist'));
        onAfterMutate?.('toggle_watchlist', movie);
      },
    });
  }

  if (options.includes(ContextOption.DOWNLOAD)) {
    const download = buildDownloadAction(movie, onAfterMutate);
    if (download) actions.push(download);
  }

  if (options.includes(ContextOption.DONT_RECOMMEND)) {
    actions.push({
      id: 'ctx_dont_recommend',
      icon: 'block',
      label: t('common_dont_recommend'),
      quickOrder: 4,
      run: () => {
        if (dislikeTitle(movie)) {
          analytics.track(AnalyticsEvent.DONT_RECOMMEND, contentData(movie.url, movie.isTvShow));
          showAppToast(t('toast_dont_recommend'));
        }
        onAfterMutate?.('dont_recommend', movie);
      },
    });
  }

  const runAction = (action) => {
    if (action.closeFirst) {
      onClose?.();
      action.run();
    } else {
      action.run();
      onClose?.();
    }
  };

  const items = [];
  const castItem = buildCastItem({
    movie,
    options,
    connectedDevices,
    isLoadingDevices,
    isLoggedIn,
    onCastToDevice,
    onClose,
  });
  if (castItem) items.push(castItem);

  // Same order as before: continue watching first, details, then the rest of the list
  for (const action of actions) {
    items.push({
      id: action.id,
      type: 'button',
      icon: action.icon,
      label: action.label,
      onClick: () => runAction(action),
    });
  }

  const quickActions = actions
    .filter((a) => a.quickOrder != null)
    .sort((a, b) => a.quickOrder - b.quickOrder)
    .slice(0, MAX_QUICK_ACTIONS)
    .map((a) => ({ id: a.id, icon: a.icon, label: a.label, onClick: () => runAction(a) }));

  return {
    title: movie.titlePl || '',
    items,
    // A single icon is no shortcut: open the regular menu instead
    quickActions: useQuickActions && quickActions.length >= 2 ? quickActions : [],
  };
}

function buildCastItem({
  movie,
  options,
  connectedDevices,
  isLoadingDevices,
  isLoggedIn,
  onCastToDevice,
  onClose,
}) {
  if (
    !options.includes(ContextOption.PLAY_ON_TV) ||
    !isLoggedIn ||
    !(isLoadingDevices || (connectedDevices && connectedDevices.length > 0))
  ) {
    return null;
  }

  const deviceItems = [];
  if (isLoadingDevices) {
    deviceItems.push({
      id: 'ctx_dev_loading',
      type: 'button',
      label: t('player_devices_loading'),
      disabled: true,
    });
  } else if (!connectedDevices || connectedDevices.length === 0) {
    deviceItems.push({
      id: 'ctx_dev_empty',
      type: 'button',
      label: t('player_devices_empty'),
      disabled: true,
    });
  } else {
    for (const dev of connectedDevices) {
      deviceItems.push({
        id: `ctx_dev_${dev.deviceId}`,
        type: 'button',
        label: dev.deviceName || 'Android TV',
        value: t('player_devices_active_now'),
        onClick: () => {
          onClose?.();
          onCastToDevice?.(dev, movie);
        },
      });
    }
  }

  return {
    id: 'ctx_cast_device',
    type: 'nested',
    label: t('player_menu_play_on_tv'),
    value: connectedDevices?.length ? `${connectedDevices.length}` : null,
    items: deviceItems,
  };
}

/** Movies and single episodes can be downloaded; a whole series cannot (episodes go one by one). */
function buildDownloadAction(movie, onAfterMutate) {
  const ref = parseMediaRef(movie.url, movie.isTvShow);
  if (!ref || (ref.isTvShow && !ref.isEpisode)) return null;
  const id = downloadIdFor(movie.url, movie.isTvShow);
  const record = id ? downloadsStore.getRecord(id) : null;

  if (record?.status === DownloadStatus.COMPLETED) {
    return {
      id: 'ctx_download_remove',
      icon: 'delete',
      label: t('downloads_remove'),
      run: () => {
        removeDownload(id);
        showAppToast(t('downloads_removed'));
        onAfterMutate?.('download_removed', movie);
      },
    };
  }
  if (record) {
    return {
      id: 'ctx_download_open',
      icon: 'download',
      label: t('download_open_progress'),
      closeFirst: true,
      run: () => openDownloads(),
    };
  }
  if (!isDownloadSupported() || isOffline()) return null;
  return {
    id: 'ctx_download',
    icon: 'download',
    label: t('download_action'),
    quickOrder: 3,
    closeFirst: true,
    run: () => openDownloadSources(movie),
  };
}
