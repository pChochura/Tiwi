import { hasIndexedDb, idbClear, idbCount, idbDelete, idbGet, idbOldestKeys, idbPut } from './db.js';
import { isOfflineModeEnabled } from '../featureFlags.js';

// Last known TMDB responses, kept across restarts. The in-memory TTL caches stay in charge while
// online; this layer only answers when the network is unreachable.

export const API_CACHE_STORE = 'apiCache';
export const API_CACHE_MAX_ENTRIES = 600;
const PRUNE_EVERY_WRITES = 40;
let writesSincePrune = 0;

/** The key never contains the API key, so rotating it does not orphan the cache. */
export function apiCacheKey(url) {
  return String(url).replace(/([?&])api_key=[^&]*&?/, '$1').replace(/[?&]$/, '');
}

export async function saveLastKnown(url, data) {
  if (!hasIndexedDb() || !isOfflineModeEnabled()) return;
  try {
    await idbPut(API_CACHE_STORE, { key: apiCacheKey(url), savedAt: Date.now(), data });
    writesSincePrune += 1;
    if (writesSincePrune >= PRUNE_EVERY_WRITES) {
      writesSincePrune = 0;
      await pruneApiCache();
    }
  } catch {
    // storage errors only cost offline availability
  }
}

export async function loadLastKnown(url) {
  if (!hasIndexedDb() || !isOfflineModeEnabled()) return null;
  try {
    const record = await idbGet(API_CACHE_STORE, apiCacheKey(url));
    return record ? record.data : null;
  } catch {
    return null;
  }
}

export async function pruneApiCache(max = API_CACHE_MAX_ENTRIES) {
  const count = await idbCount(API_CACHE_STORE);
  if (count <= max) return 0;
  const keys = await idbOldestKeys(API_CACHE_STORE, 'savedAt', count - max);
  await Promise.all(keys.map((key) => idbDelete(API_CACHE_STORE, key)));
  return keys.length;
}

export async function clearApiCache() {
  if (!hasIndexedDb()) return;
  try {
    await idbClear(API_CACHE_STORE);
  } catch {
    // ignore
  }
}

/** True for failures that mean "no network" rather than an HTTP error. */
export function isNetworkFailure(error) {
  return error instanceof TypeError || error?.name === 'TypeError';
}
