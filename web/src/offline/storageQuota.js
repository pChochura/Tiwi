// Browser storage accounting for downloads.

/** Keeps this much free so the browser and the app itself never run out of room. */
export const STORAGE_RESERVE_BYTES = 256 * 1024 * 1024;

export async function estimateStorage() {
  try {
    if (typeof navigator !== 'undefined' && navigator.storage?.estimate) {
      const { usage = 0, quota = 0 } = await navigator.storage.estimate();
      return { usage, quota, free: Math.max(0, quota - usage), known: quota > 0 };
    }
  } catch {
    // fall through
  }
  return { usage: 0, quota: 0, free: 0, known: false };
}

/** An unknown quota never blocks a download. */
export function fitsInStorage(bytes, estimate, reserve = STORAGE_RESERVE_BYTES) {
  if (!estimate?.known) return true;
  if (!Number.isFinite(bytes) || bytes <= 0) return true;
  return bytes + reserve <= estimate.free;
}

let persistRequested = false;

/** Asks the browser not to evict downloads under storage pressure. Safe to call repeatedly. */
export async function requestPersistentStorage() {
  if (persistRequested) return false;
  persistRequested = true;
  try {
    if (typeof navigator !== 'undefined' && navigator.storage?.persist) {
      if (await navigator.storage.persisted?.()) return true;
      return await navigator.storage.persist();
    }
  } catch {
    // not supported
  }
  return false;
}
