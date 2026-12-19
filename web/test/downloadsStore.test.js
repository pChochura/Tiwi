import test from 'node:test';
import assert from 'node:assert/strict';
import {
  DownloadStatus,
  badgeKeyFor,
  downloadIdFor,
  newDownloadRecord,
  parseBadgeKey,
  percentOf,
  summarizeDownloads,
} from '../src/offline/downloadModel.js';
import { createDownloadsStore } from '../src/offline/downloadsStore.js';
import { formatBytes, formatEta, formatSpeed } from '../src/offline/format.js';
import { fitsInStorage } from '../src/offline/storageQuota.js';
import { MIGRATIONS } from '../src/offline/db.js';

function memoryPersistence(initial = []) {
  const rows = new Map(initial.map((r) => [r.id, r]));
  return {
    rows,
    getAll: async () => [...rows.values()],
    put: async (r) => { rows.set(r.id, r); },
    delete: async (id) => { rows.delete(id); },
  };
}

test('records are keyed by canonical app url', () => {
  assert.equal(downloadIdFor('movie_12'), 'movie_12');
  assert.equal(downloadIdFor('show_5_1_2'), 'show_5_1_2');
  const rec = newDownloadRecord({ url: 'show_5_1_2', title: 'Pilot' });
  assert.equal(rec.showUrl, 'show_5');
  assert.equal(rec.season, 1);
  assert.equal(rec.status, DownloadStatus.QUEUED);
  assert.throws(() => newDownloadRecord({ url: 'https://example.com' }));
});

test('store hydrates, upserts, patches nested objects and removes', async () => {
  const existing = newDownloadRecord({ url: 'movie_1', title: 'A' });
  const persistence = memoryPersistence([existing]);
  const store = createDownloadsStore({ persistence, channel: null });
  assert.equal(store.get().ready, false);
  await store.hydrate();
  assert.equal(store.get().ready, true);
  assert.equal(store.getRecord('movie_1').title, 'A');

  let notified = 0;
  store.subscribe(() => { notified += 1; });
  await store.patch('movie_1', { status: DownloadStatus.DOWNLOADING, media: { totalBytes: 200, writtenBytes: 50 } });
  const rec = store.getRecord('movie_1');
  assert.equal(rec.media.totalBytes, 200);
  assert.equal(rec.media.mime, '', 'untouched nested fields survive');
  assert.equal(persistence.rows.get('movie_1').status, DownloadStatus.DOWNLOADING);
  assert.equal(percentOf(rec), 25);

  await store.patch('movie_1', { progress: { video: 0.9 } }, { persist: false });
  assert.equal(persistence.rows.get('movie_1').progress.video, 0, 'ticks are not persisted');
  assert.ok(notified >= 2);

  await store.remove('movie_1');
  assert.equal(store.getRecord('movie_1'), null);
  assert.equal(persistence.rows.size, 0);
  assert.equal(await store.patch('missing', { status: 'x' }), null);
});

test('other tabs update the mirror through the channel', async () => {
  const channel = { postMessage() {}, onmessage: null };
  const store = createDownloadsStore({ persistence: memoryPersistence(), channel });
  await store.hydrate();
  const rec = newDownloadRecord({ url: 'movie_9', title: 'B' });
  channel.onmessage({ data: { type: 'upsert', record: rec } });
  assert.equal(store.getRecord('movie_9').title, 'B');
  channel.onmessage({ data: { type: 'remove', id: 'movie_9' } });
  assert.equal(store.getRecord('movie_9'), null);
});

test('badge keys summarise a title and its episodes', () => {
  const done = { ...newDownloadRecord({ url: 'show_5_1_1' }), status: DownloadStatus.COMPLETED };
  const done2 = { ...newDownloadRecord({ url: 'show_5_1_2' }), status: DownloadStatus.COMPLETED };
  const active = { ...newDownloadRecord({ url: 'movie_2' }), status: DownloadStatus.DOWNLOADING, media: { totalBytes: 100, writtenBytes: 40 } };
  const failed = { ...newDownloadRecord({ url: 'movie_3' }), status: DownloadStatus.FAILED };
  const byId = { [done.id]: done, [done2.id]: done2, [active.id]: active, [failed.id]: failed };
  assert.equal(badgeKeyFor(byId, 'show_5'), 'done:2');
  assert.equal(badgeKeyFor(byId, 'show_5_1_1'), 'done');
  assert.equal(badgeKeyFor(byId, 'movie_2'), 'active:40');
  assert.equal(badgeKeyFor(byId, 'movie_3'), 'failed');
  assert.equal(badgeKeyFor(byId, 'movie_4'), '');
  assert.equal(badgeKeyFor(byId, 'show_6'), '');
  assert.deepEqual(parseBadgeKey('active:40'), { state: 'active', percent: 40, count: 0 });
  assert.deepEqual(parseBadgeKey('done:2'), { state: 'done', percent: 100, count: 2 });
  assert.equal(parseBadgeKey('').state, 'none');
  assert.deepEqual(summarizeDownloads(byId), { total: 4, completed: 2, active: 1, attention: 1, bytes: 40 });
});

test('size and time formatting', () => {
  assert.equal(formatBytes(0), '0 B');
  assert.equal(formatBytes(1536), '1.50 KB');
  assert.equal(formatBytes(5 * 1024 ** 3), '5.00 GB');
  assert.equal(formatSpeed(0), '');
  assert.equal(formatSpeed(2 * 1024 ** 2), '2.00 MB/s');
  assert.equal(formatEta(45), '45s');
  assert.equal(formatEta(125), '2m 5s');
  assert.equal(formatEta(3725), '1h 2m');
  assert.equal(formatEta(null), '');
});

test('storage fit keeps a reserve and trusts unknown quotas', () => {
  const est = { known: true, free: 1000 * 1024 * 1024 };
  assert.equal(fitsInStorage(500 * 1024 * 1024, est), true);
  assert.equal(fitsInStorage(900 * 1024 * 1024, est), false);
  assert.equal(fitsInStorage(10 ** 12, { known: false }), true);
  assert.equal(fitsInStorage(0, est), true);
});

test('database migrations only grow', () => {
  assert.ok(MIGRATIONS.length >= 2);
  const created = [];
  const fakeDb = { createObjectStore: (name) => { created.push(name); return { createIndex() {} }; } };
  MIGRATIONS.forEach((m) => m(fakeDb));
  for (const store of ['apiCache', 'downloads', 'details', 'shows', 'hlsIndex', 'subtitles', 'lektorPacks', 'introSegments']) {
    assert.ok(created.includes(store), store);
  }
});
