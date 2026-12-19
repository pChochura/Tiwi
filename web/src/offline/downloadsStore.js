import { useMemo, useSyncExternalStore } from 'react';
import { hasIndexedDb, idbDelete, idbGetAll, idbPut } from './db.js';
import { badgeKeyFor, parseBadgeKey, summarizeDownloads } from './downloadModel.js';
import { isOfflineModeEnabled } from '../featureFlags.js';

const STORE_NAME = 'downloads';
const CHANNEL_NAME = 'tiwi-downloads';

function indexedDbPersistence() {
  return {
    getAll: () => (hasIndexedDb() ? idbGetAll(STORE_NAME) : Promise.resolve([])),
    put: (record) => (hasIndexedDb() ? idbPut(STORE_NAME, record) : Promise.resolve()),
    delete: (id) => (hasIndexedDb() ? idbDelete(STORE_NAME, id) : Promise.resolve()),
  };
}

function broadcastChannel() {
  try {
    if (typeof BroadcastChannel === 'undefined') return null;
    const channel = new BroadcastChannel(CHANNEL_NAME);
    // Never keep a non-browser process (tests, tooling) alive just for this channel
    channel.unref?.();
    return channel;
  } catch {
    return null;
  }
}

/**
 * In-memory mirror of the `downloads` object store. Cards read this synchronously; the download
 * engine writes through it, so IndexedDB and other tabs follow.
 */
export function createDownloadsStore({ persistence = indexedDbPersistence(), channel = broadcastChannel() } = {}) {
  let state = { ready: false, byId: {} };
  const listeners = new Set();
  let hydrating = null;

  const emit = () => listeners.forEach((l) => l());
  const setState = (next) => {
    state = next;
    emit();
  };

  function applyUpsert(record) {
    setState({ ...state, byId: { ...state.byId, [record.id]: record } });
  }

  function applyRemove(id) {
    if (!(id in state.byId)) return;
    const byId = { ...state.byId };
    delete byId[id];
    setState({ ...state, byId });
  }

  if (channel) {
    channel.onmessage = (event) => {
      const msg = event.data || {};
      if (msg.type === 'upsert' && msg.record?.id) applyUpsert(msg.record);
      else if (msg.type === 'remove' && msg.id) applyRemove(msg.id);
    };
  }

  const post = (msg) => {
    try {
      channel?.postMessage(msg);
    } catch {
      // closed channel: other tabs refresh on next load
    }
  };

  return {
    get: () => state,
    subscribe(listener) {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    hydrate() {
      if (hydrating) return hydrating;
      hydrating = (async () => {
        let records = [];
        try {
          records = await persistence.getAll();
        } catch {
          records = [];
        }
        const byId = { ...state.byId };
        for (const rec of records) if (!(rec.id in byId)) byId[rec.id] = rec;
        setState({ ready: true, byId });
      })();
      return hydrating;
    },
    getRecord: (id) => state.byId[id] || null,
    list: () => Object.values(state.byId),
    /** Replaces a record. `persist: false` is for high frequency progress ticks. */
    async upsert(record, { persist = true } = {}) {
      applyUpsert(record);
      post({ type: 'upsert', record });
      if (persist) await persistence.put(record);
    },
    /** Shallow merge with one level of nested objects (progress, media, error, ...). */
    async patch(id, patch, options = {}) {
      const current = state.byId[id];
      if (!current) return null;
      const next = { ...current };
      for (const [key, value] of Object.entries(patch)) {
        const isObject = value && typeof value === 'object' && !Array.isArray(value);
        next[key] = isObject && current[key] && typeof current[key] === 'object' ? { ...current[key], ...value } : value;
      }
      await this.upsert(next, options);
      return next;
    },
    async remove(id) {
      applyRemove(id);
      post({ type: 'remove', id });
      await persistence.delete(id);
    },
  };
}

export const downloadsStore = createDownloadsStore();
if (typeof window !== 'undefined' && isOfflineModeEnabled()) downloadsStore.hydrate();

const subscribe = downloadsStore.subscribe;
const getState = downloadsStore.get;

export function useDownloads() {
  return useSyncExternalStore(subscribe, getState, getState);
}

/** Records as a list, newest first. Re-renders on every change; use the badge hooks for cards. */
export function useDownloadList() {
  const { byId } = useDownloads();
  return useMemo(() => Object.values(byId).sort((a, b) => b.createdAt - a.createdAt), [byId]);
}

/** The badge of one title: re-renders only when its visible state changes. */
export function useDownloadBadge(url) {
  const key = useSyncExternalStore(
    subscribe,
    () => (url ? badgeKeyFor(getState().byId, url) : ''),
    () => '',
  );
  return useMemo(() => parseBadgeKey(key), [key]);
}

export function useDownloadRecord(url) {
  return useSyncExternalStore(
    subscribe,
    () => (url ? getState().byId[url] || null : null),
    () => null,
  );
}

export function useDownloadSummary() {
  const { byId } = useDownloads();
  return useMemo(() => summarizeDownloads(byId), [byId]);
}

/** True when the title (or, for a series, any of its episodes) is available offline. */
export function isDownloaded(url) {
  const key = badgeKeyFor(getState().byId, url);
  return key === 'done' || key.startsWith('done:');
}
