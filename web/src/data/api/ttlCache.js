/**
 * Small TTL + LRU cache with in-flight de-duplication.
 * Mirrors the Android feed-page cache (TTL, bounded size, errors not cached).
 */
export function createTtlCache({ maxEntries = 100, ttlMs = 600000, now = () => Date.now() } = {}) {
  const entries = new Map(); // key -> { value, expiresAt }; insertion order = recency
  const inFlight = new Map();

  function get(key) {
    const entry = entries.get(key);
    if (!entry) return undefined;
    if (entry.expiresAt <= now()) {
      entries.delete(key);
      return undefined;
    }
    entries.delete(key);
    entries.set(key, entry);
    return entry.value;
  }

  function set(key, value) {
    entries.delete(key);
    entries.set(key, { value, expiresAt: now() + ttlMs });
    while (entries.size > maxEntries) {
      entries.delete(entries.keys().next().value);
    }
  }

  function remove(key) {
    inFlight.delete(key);
    return entries.delete(key);
  }

  function clear() {
    entries.clear();
    inFlight.clear();
  }

  /**
   * @param loader async () => value
   * @param shouldCache optional (value) => boolean; false skips caching.
   */
  function getOrLoad(key, loader, shouldCache = () => true) {
    const hit = get(key);
    if (hit !== undefined) return Promise.resolve(hit);
    const pending = inFlight.get(key);
    if (pending) return pending;
    const promise = (async () => {
      try {
        const value = await loader();
        if (inFlight.get(key) === promise && shouldCache(value)) set(key, value);
        return value;
      } finally {
        if (inFlight.get(key) === promise) inFlight.delete(key);
      }
    })();
    inFlight.set(key, promise);
    return promise;
  }

  return {
    get,
    set,
    delete: remove,
    clear,
    getOrLoad,
    get size() {
      return entries.size;
    },
  };
}
