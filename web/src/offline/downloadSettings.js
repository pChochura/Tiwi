import { createPersistedStore, useStore } from '../data/local/createStore.js';

// Download preferences belong to this device (its storage and connection), so they are kept apart
// from the synced settings.
export const DOWNLOAD_CONCURRENCY_OPTIONS = [1, 2, 3];
export const DELETE_WATCHED_OPTIONS = [0, 1, 7, 30];

export const DEFAULT_DOWNLOAD_SETTINGS = {
  concurrency: 1,
  notifications: true,
  deleteWatchedAfterDays: 0,
};

function sanitize(raw) {
  const s = { ...DEFAULT_DOWNLOAD_SETTINGS, ...(raw && typeof raw === 'object' ? raw : {}) };
  if (!DOWNLOAD_CONCURRENCY_OPTIONS.includes(s.concurrency)) s.concurrency = DEFAULT_DOWNLOAD_SETTINGS.concurrency;
  s.notifications = s.notifications !== false;
  if (!DELETE_WATCHED_OPTIONS.includes(s.deleteWatchedAfterDays)) s.deleteWatchedAfterDays = 0;
  return s;
}

export const downloadSettingsStore = createPersistedStore('tiwi_download_settings', DEFAULT_DOWNLOAD_SETTINGS, sanitize);

export function updateDownloadSetting(key, value) {
  downloadSettingsStore.set((prev) => ({ ...prev, [key]: value }));
}

export function useDownloadSettings() {
  return useStore(downloadSettingsStore);
}

const DAY_MS = 24 * 60 * 60 * 1000;

/**
 * Finished downloads the user has watched to the end more than `days` ago. Uses the watch history,
 * so a title marked as watched on another device counts too after a sync.
 */
export function expiredWatchedDownloads(records, progressItems, days, now = Date.now()) {
  if (!(days > 0)) return [];
  const watchedAt = new Map();
  for (const item of progressItems || []) {
    if (item.kind === 'Watched') watchedAt.set(item.url, item.timestamp || 0);
  }
  return records.filter((rec) => {
    if (rec.status !== 'completed') return false;
    const at = watchedAt.get(rec.url);
    return at !== undefined && now - at >= days * DAY_MS;
  });
}
