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

const engines = { file: fileEngine, hls: hlsEngine };
let concurrency = () => 1;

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

let started = false;
export function startDownloadEngine() {
  if (started || typeof window === 'undefined') return;
  started = true;
  downloadManager.start();
  connectivity.onReconnect(() => downloadManager.onReconnect());
}

export async function startDownload(params) {
  requestPersistentStorage();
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
