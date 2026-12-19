// IndexedDB access for everything the app keeps for offline use.
// Stores are added through numbered migrations; never edit an existing migration.

export const OFFLINE_DB_NAME = 'tiwi-offline';

export const MIGRATIONS = [
  // v1: last known API responses
  (db) => {
    const store = db.createObjectStore('apiCache', { keyPath: 'key' });
    store.createIndex('savedAt', 'savedAt');
  },
  // v2: downloaded titles
  (db) => {
    db.createObjectStore('downloads', { keyPath: 'id' });
    db.createObjectStore('details', { keyPath: 'id' });
    db.createObjectStore('shows', { keyPath: 'id' });
    db.createObjectStore('hlsIndex', { keyPath: 'downloadId' });
    db.createObjectStore('subtitles', { keyPath: ['downloadId', 'lang'] });
    db.createObjectStore('lektorPacks', { keyPath: ['downloadId', 'voiceName'] });
    db.createObjectStore('introSegments', { keyPath: 'downloadId' });
  },
];

export const DB_VERSION = MIGRATIONS.length;

export function hasIndexedDb() {
  return typeof indexedDB !== 'undefined' && indexedDB !== null;
}

let dbPromise = null;

export function openOfflineDb() {
  if (!hasIndexedDb()) return Promise.reject(new Error('IndexedDB is not available'));
  if (dbPromise) return dbPromise;
  dbPromise = new Promise((resolve, reject) => {
    const request = indexedDB.open(OFFLINE_DB_NAME, DB_VERSION);
    request.onupgradeneeded = (event) => {
      const db = request.result;
      for (let v = event.oldVersion; v < MIGRATIONS.length; v += 1) {
        MIGRATIONS[v](db, request.transaction);
      }
    };
    request.onsuccess = () => {
      const db = request.result;
      db.onversionchange = () => {
        db.close();
        dbPromise = null;
      };
      resolve(db);
    };
    request.onerror = () => {
      dbPromise = null;
      reject(request.error);
    };
    request.onblocked = () => reject(new Error('IndexedDB upgrade blocked'));
  });
  return dbPromise;
}

function wrap(request) {
  return new Promise((resolve, reject) => {
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  });
}

async function withStore(storeName, mode, fn) {
  const db = await openOfflineDb();
  const tx = db.transaction(storeName, mode);
  const done = new Promise((resolve, reject) => {
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
    tx.onabort = () => reject(tx.error || new Error('Transaction aborted'));
  });
  const result = await fn(tx.objectStore(storeName));
  if (mode === 'readwrite') await done;
  return result;
}

export const idbGet = (store, key) => withStore(store, 'readonly', (s) => wrap(s.get(key)));
export const idbGetAll = (store) => withStore(store, 'readonly', (s) => wrap(s.getAll()));
export const idbPut = (store, value) => withStore(store, 'readwrite', (s) => wrap(s.put(value)));
export const idbDelete = (store, key) => withStore(store, 'readwrite', (s) => wrap(s.delete(key)));
export const idbClear = (store) => withStore(store, 'readwrite', (s) => wrap(s.clear()));
export const idbCount = (store) => withStore(store, 'readonly', (s) => wrap(s.count()));

/** Keys of the oldest records of an index, oldest first. */
export function idbOldestKeys(store, indexName, limit) {
  return withStore(store, 'readonly', (s) => new Promise((resolve, reject) => {
    const keys = [];
    const request = s.index(indexName).openCursor();
    request.onsuccess = () => {
      const cursor = request.result;
      if (!cursor || keys.length >= limit) {
        resolve(keys);
        return;
      }
      keys.push(cursor.primaryKey);
      cursor.continue();
    };
    request.onerror = () => reject(request.error);
  }));
}

/** Deletes every record whose compound key starts with `first` (for [downloadId, ...] keys). */
export function idbDeleteByFirstKey(store, first) {
  const range = IDBKeyRange.bound([first], [first, []]);
  return withStore(store, 'readwrite', (s) => wrap(s.delete(range)));
}

/** Every record whose compound key starts with `first`. */
export function idbGetByFirstKey(store, first) {
  const range = IDBKeyRange.bound([first], [first, []]);
  return withStore(store, 'readonly', (s) => wrap(s.getAll(range)));
}
