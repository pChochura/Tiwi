// The app's download engine: real dependencies wired into the manager. Import for side effects
// (start) or for the command functions.
import { downloadsStore } from './downloadsStore.js';
import { createDownloadManager } from './downloadManager.js';
import { fileEngine } from './mp4Downloader.js';
import { hlsEngine } from './hlsDownloader.js';
import { probeSource } from './sourceProbe.js';
import { runWorkerJob } from './workerRunner.js';
import { deleteDownloadedFile, isDownloadSupported, listDownloadedFiles } from './opfs.js';
import { connectivity } from './connectivity.js';
import { requestPersistentStorage } from './storageQuota.js';
import { hasIndexedDb, idbDelete, idbDeleteByFirstKey } from './db.js';
import { removeSnapshotsFor, saveSnapshotsFor } from './metadataSnapshot.js';
import { getMediaDetails } from '../data/api/tmdbClient.js';
import { connectDownloadNotifications } from './downloadNotifications.js';
import { openDownloads, playDownload } from './offlineNav.js';
import {
  closeSystemNotification,
  isDocumentHidden,
  onNotificationAction,
  requestNotificationPermission,
  showSystemNotification,
} from './notificationsClient.js';

const engines = { file: fileEngine, hls: hlsEngine };
let concurrency = () => 1;
let notificationsEnabled = () => true;

function acquireEngineLock(fn) {
  if (typeof navigator !== 'undefined' && navigator.locks?.request) {
    navigator.locks.request('tiwi-download-engine', fn).catch(() => {});
  } else {
    fn();
  }
}

export const downloadManager = createDownloadManager({
  store: downloadsStore,
  engines,
  probe: probeSource,
  runWorker: runWorkerJob,
  deleteFile: deleteDownloadedFile,
  listFiles: listDownloadedFiles,
  isOnline: () => connectivity.isOnline(),
  getConcurrency: () => concurrency(),
  acquireLock: acquireEngineLock,
});

/** Later phases plug in protocol engines (HLS) and settings. */
export function registerDownloadEngine(protocol, engine) {
  engines[protocol] = engine;
}

export function setConcurrencyProvider(fn) {
  concurrency = fn;
}

export function setNotificationsEnabledProvider(fn) {
  notificationsEnabled = fn;
}

// Metadata for offline details is saved as soon as a title is queued, while the network is there
downloadManager.onEnqueue(async (record) => {
  const saved = await saveSnapshotsFor(record, getMediaDetails);
  const snap = saved?.snapshot;
  if (!snap) return;
  const current = downloadsStore.getRecord(record.id);
  if (!current) return;
  await downloadsStore.patch(record.id, {
    title: current.title || snap.titlePl,
    showTitle: current.showTitle || snap.seriesTitle || null,
    episodeTitle: current.episodeTitle || snap.episodeTitle || null,
    posterUrl: current.posterUrl || snap.posterUrl,
    rating: current.rating ?? snap.tiwiRating ?? snap.imdbRating ?? null,
    year: snap.year ?? null,
  });
});

/** Stores holding per-download data keyed by the download id ([id, ...] for compound keys). */
const PER_DOWNLOAD_STORES = ['hlsIndex', 'introSegments'];
const PER_DOWNLOAD_COMPOUND_STORES = ['subtitles', 'lektorPacks'];
const removalHooks = [];

/** Later phases remove their own files (voice-over clips) when a download goes. */
export function addRemovalHook(hook) {
  removalHooks.push(hook);
}

downloadManager.subscribe(async (event) => {
  if (event.type !== 'removed' || !event.record) return;
  const record = event.record;
  try {
    if (hasIndexedDb()) {
      await Promise.all([
        ...PER_DOWNLOAD_STORES.map((store) => idbDelete(store, record.id)),
        ...PER_DOWNLOAD_COMPOUND_STORES.map((store) => idbDeleteByFirstKey(store, record.id)),
      ]);
    }
    await removeSnapshotsFor(record, downloadsStore.list());
    for (const hook of removalHooks) await hook(record);
  } catch {
    // leftovers are cleaned on the next removal
  }
});

// Subtitles, then the voice-over that reads them. Loaded on first use: they pull in the subtitle
// search and the Lektor text pipeline, which the first paint does not need.
const loadExtras = () => import('./downloadExtras.js');
downloadManager.addExtraProcessor(async (record, ctx) => (await loadExtras()).subtitleProcessor(record, ctx));
downloadManager.addExtraProcessor(async (record, ctx) => (await loadExtras()).lektorProcessor(record, ctx));
addRemovalHook(async (record) => (await loadExtras()).deleteLektorClips(record));

/** Re-runs subtitles and voice-over of a finished download (after a failure or a new voice). */
export function retryDownloadExtras(id, patch = null) {
  return (patch ? downloadsStore.patch(id, patch) : Promise.resolve()).then(() => downloadManager.retryExtras(id));
}

let started = false;
export function startDownloadEngine() {
  if (started || typeof window === 'undefined') return;
  started = true;
  downloadManager.start();
  connectivity.onReconnect(() => downloadManager.onReconnect());
  connectDownloadNotifications({
    manager: downloadManager,
    store: downloadsStore,
    show: showSystemNotification,
    close: closeSystemNotification,
    // Only the tab running the engine reports, so several open tabs do not repeat notifications
    isHidden: () => isDocumentHidden() && downloadManager.isEngine(),
    isEnabled: () => notificationsEnabled(),
  });
  onNotificationAction((msg) => {
    if (msg.action === 'pause' && msg.id) downloadManager.pause(msg.id);
    else if (msg.action === 'cancel' && msg.id) downloadManager.remove(msg.id);
    else if (msg.action === 'open' && msg.hash?.startsWith('offline/')) playDownload(decodeURIComponent(msg.hash.slice('offline/'.length)));
    else if (msg.action === 'open') openDownloads();
  });
}

export async function startDownload(params) {
  requestPersistentStorage();
  if (notificationsEnabled()) requestNotificationPermission();
  return downloadManager.enqueue(params);
}

export const pauseDownload = (id) => downloadManager.pause(id);
export const resumeDownload = (id) => downloadManager.resume(id);
export const retryDownload = (id) => downloadManager.retry(id);
export const removeDownload = (id) => downloadManager.remove(id);

export async function removeAllDownloads() {
  for (const rec of downloadsStore.list()) await downloadManager.remove(rec.id);
}

export { isDownloadSupported };
