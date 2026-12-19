import test from 'node:test';
import assert from 'node:assert/strict';
import {
  contiguousEnd,
  createSpeedMeter,
  etaSeconds,
  extensionFor,
  parseContentRange,
  parseRangeHeader,
  planChunks,
} from '../src/offline/chunkPlanner.js';
import { FailureAction, MAX_NETWORK_RETRIES, decideOnFailure } from '../src/offline/downloadPolicy.js';
import { buildDownloadUrl, mapProbeResponse } from '../src/offline/sourceProbe.js';
import { fileJobFor } from '../src/offline/mp4Downloader.js';
import { opfsNameFor } from '../src/offline/opfs.js';
import { createDownloadsStore } from '../src/offline/downloadsStore.js';
import { createDownloadManager } from '../src/offline/downloadManager.js';
import { DownloadStatus } from '../src/offline/downloadModel.js';
import { createDownloadLimiter, downloadLimitsFromEnv, downloadUserKey } from '../server/downloadLimits.js';

test('chunks cover the file from the resume point', () => {
  assert.deepEqual(planChunks(25, 0, 10), [[0, 9], [10, 19], [20, 24]]);
  assert.deepEqual(planChunks(25, 12, 10), [[12, 21], [22, 24]]);
  assert.deepEqual(planChunks(0, 0, 10), []);
});

test('resume point stops at the first gap', () => {
  assert.equal(contiguousEnd(0, [[10, 19], [0, 9]]), 20);
  assert.equal(contiguousEnd(0, [[10, 19]]), 0);
  assert.equal(contiguousEnd(5, [[5, 9], [20, 29]]), 10);
});

test('range headers', () => {
  assert.deepEqual(parseContentRange('bytes 0-0/1000'), { start: 0, end: 0, total: 1000 });
  assert.equal(parseContentRange('bytes 0-0/*').total, null);
  assert.equal(parseContentRange('nope'), null);
  assert.deepEqual(parseRangeHeader('bytes=10-', 100), { start: 10, end: 99 });
  assert.deepEqual(parseRangeHeader('bytes=10-20', 100), { start: 10, end: 20 });
  assert.deepEqual(parseRangeHeader('bytes=-10', 100), { start: 90, end: 99 });
  assert.equal(parseRangeHeader('bytes=200-', 100), null);
});

test('speed, eta and file naming', () => {
  let t = 0;
  const meter = createSpeedMeter({ now: () => t });
  meter.add(1000);
  t = 2000;
  meter.add(1000);
  assert.equal(meter.bytesPerSecond(), 1000);
  assert.equal(etaSeconds(5000, 1000), 5);
  assert.equal(etaSeconds(0, 1000), null);
  assert.equal(extensionFor('video/webm'), 'webm');
  assert.equal(extensionFor('', 'https://x/a.mkv?t=1'), 'mkv');
  assert.equal(extensionFor('application/octet-stream', 'https://x/a'), 'mp4');
  assert.equal(opfsNameFor('show_1_2_3', 'mp4'), 'show_1_2_3.mp4');
  assert.equal(opfsNameFor('../evil', 'mp4/../'), '___evil.mp4');
});

test('failure policy', () => {
  assert.equal(decideOnFailure({ status: 403 }).action, FailureAction.NEEDS_SOURCE);
  assert.equal(decideOnFailure({ status: 410 }).action, FailureAction.NEEDS_SOURCE);
  const wait = decideOnFailure({ status: 429, retryAfterSec: 120, code: 'daily_cap' });
  assert.equal(wait.action, FailureAction.WAIT);
  assert.equal(wait.code, 'server_cap');
  assert.equal(wait.delayMs, 120000);
  assert.equal(decideOnFailure({ name: 'QuotaExceededError' }).code, 'quota');
  assert.equal(decideOnFailure({ status: 0 }, { online: false }).code, 'offline');
  assert.equal(decideOnFailure({ status: 502 }).action, FailureAction.RETRY);
  assert.equal(decideOnFailure({ status: 502 }, { attempt: MAX_NETWORK_RETRIES }).action, FailureAction.FAIL);
});

test('probe results', () => {
  const h = (map) => (name) => map[name] ?? null;
  const ranged = mapProbeResponse(206, h({ 'Content-Range': 'bytes 0-0/5000', 'Content-Type': 'video/mp4' }));
  assert.deepEqual([ranged.ok, ranged.totalBytes, ranged.acceptsRanges, ranged.protocol], [true, 5000, true, 'file']);
  const whole = mapProbeResponse(200, h({ 'Content-Length': '900', 'Content-Type': 'video/mp4' }));
  assert.deepEqual([whole.totalBytes, whole.acceptsRanges], [900, false]);
  assert.equal(mapProbeResponse(200, h({ 'Content-Type': 'application/vnd.apple.mpegurl' })).protocol, 'hls');
  assert.equal(mapProbeResponse(200, h({ 'Content-Type': 'text/html' })).reason, 'not_media');
  assert.equal(mapProbeResponse(404, h({})).reason, 'unreachable');
  assert.equal(mapProbeResponse(403, h({ 'X-Download-Error': 'disabled' })).reason, 'disabled');
  assert.ok(buildDownloadUrl('https://a/b.mp4', { Referer: 'x' }).endsWith('&download=1'));
});

test('file job is ranged only when the size and ranges are known', () => {
  const rec = { media: { acceptsRanges: true, totalBytes: 100, writtenBytes: 40, downloadUrl: '/u', opfsName: 'f.mp4' } };
  assert.equal(fileJobFor(rec).mode, 'ranged');
  assert.equal(fileJobFor(rec).from, 40);
  assert.equal(fileJobFor({ media: { ...rec.media, acceptsRanges: false } }).mode, 'stream');
  assert.equal(fileJobFor({ media: { ...rec.media, acceptsRanges: false } }).from, 0);
});

function memoryStore() {
  const rows = new Map();
  return createDownloadsStore({
    channel: null,
    persistence: {
      getAll: async () => [...rows.values()],
      put: async (r) => { rows.set(r.id, r); },
      delete: async (id) => { rows.delete(id); },
    },
  });
}

const flush = () => new Promise((r) => setTimeout(r, 0));
async function settle(times = 20) {
  for (let i = 0; i < times; i += 1) await flush();
}

function makeManager(overrides = {}) {
  const store = memoryStore();
  const deleted = [];
  const calls = [];
  let behaviour = async (message, { onEvent }) => {
    onEvent({ type: 'progress', contiguous: message.total, total: message.total, bytesDelta: message.total });
  };
  const manager = createDownloadManager({
    store,
    engines: {
      file: {
        prepare: (rec) => (rec.media.opfsName ? null : { media: { opfsName: `${rec.id}.mp4` } }),
        download: (rec, ctx) => ctx.runWorker({ total: rec.media.totalBytes }, (e) => ctx.progress({ writtenBytes: e.contiguous, totalBytes: e.total, bytesDelta: e.bytesDelta })),
      },
    },
    probe: async () => ({ ok: true, protocol: 'file', totalBytes: 1000, acceptsRanges: true, mime: 'video/mp4', downloadUrl: '/api/proxy?x' }),
    runWorker: (message, opts) => {
      calls.push(message);
      return behaviour(message, opts);
    },
    deleteFile: async (name) => { if (name) deleted.push(name); },
    setTimer: () => 1,
    clearTimer: () => {},
    ...overrides,
  });
  return { store, manager, deleted, calls, setBehaviour: (fn) => { behaviour = fn; } };
}

test('a queued download probes, downloads and completes', async () => {
  const { store, manager } = makeManager();
  const events = [];
  manager.subscribe((e) => events.push(e.type));
  await manager.start();
  await manager.enqueue({ url: 'movie_7', title: 'Seven', source: { url: 'https://cdn/x.mp4' } });
  await settle();
  const rec = store.getRecord('movie_7');
  assert.equal(rec.status, DownloadStatus.COMPLETED);
  assert.equal(rec.media.totalBytes, 1000);
  assert.equal(rec.media.writtenBytes, 1000);
  assert.equal(rec.media.opfsName, 'movie_7.mp4');
  assert.ok(events.includes('completed'));
});

test('expired links ask for a new source, server limits wait', async () => {
  const { store, manager, setBehaviour } = makeManager();
  setBehaviour(async () => {
    const e = new Error('HTTP 403');
    e.failure = { status: 403 };
    throw e;
  });
  await manager.start();
  await manager.enqueue({ url: 'movie_8', source: { url: 'https://cdn/x.mp4' } });
  await settle();
  assert.equal(store.getRecord('movie_8').status, DownloadStatus.NEEDS_SOURCE);

  setBehaviour(async () => {
    const e = new Error('HTTP 429');
    e.failure = { status: 429, retryAfterSec: 60, code: 'daily_cap' };
    throw e;
  });
  await manager.enqueue({ url: 'movie_9', source: { url: 'https://cdn/y.mp4' } });
  await settle();
  const waiting = store.getRecord('movie_9');
  assert.equal(waiting.status, DownloadStatus.QUEUED);
  assert.equal(waiting.error.code, 'server_cap');
  assert.ok(waiting.error.retryAt > Date.now());
});

test('pausing aborts the running job and resume continues', async () => {
  const { store, manager, setBehaviour, calls } = makeManager();
  let release;
  setBehaviour((message, { signal }) => new Promise((resolve, reject) => {
    release = resolve;
    signal.addEventListener('abort', () => {
      const e = new Error('Aborted');
      e.name = 'AbortError';
      reject(e);
    });
  }));
  await manager.start();
  await manager.enqueue({ url: 'movie_10', source: { url: 'https://cdn/x.mp4' } });
  await settle();
  assert.equal(store.getRecord('movie_10').status, DownloadStatus.DOWNLOADING);
  await manager.pause('movie_10');
  await settle();
  assert.equal(store.getRecord('movie_10').status, DownloadStatus.PAUSED);
  assert.equal(manager._runningCount(), 0);
  await manager.resume('movie_10');
  await settle();
  assert.equal(calls.length, 2);
  release();
  await settle();
  assert.equal(store.getRecord('movie_10').status, DownloadStatus.COMPLETED);
});

test('removing deletes the file and records', async () => {
  const { store, manager, deleted } = makeManager();
  await manager.start();
  await manager.enqueue({ url: 'movie_11', source: { url: 'https://cdn/x.mp4' } });
  await settle();
  await manager.remove('movie_11');
  assert.equal(store.getRecord('movie_11'), null);
  assert.deepEqual(deleted, ['movie_11.mp4']);
});

test('only one download runs at a time by default, and offline ones wait', async () => {
  let online = false;
  const { store, manager, setBehaviour } = makeManager({ isOnline: () => online });
  setBehaviour(() => new Promise(() => {}));
  await manager.start();
  await manager.enqueue({ url: 'movie_1', source: { url: 'a' } });
  await manager.enqueue({ url: 'movie_2', source: { url: 'b' } });
  await settle();
  assert.equal(manager._runningCount(), 0);
  online = true;
  await manager.onReconnect();
  await settle();
  assert.equal(manager._runningCount(), 1);
  assert.equal(store.getRecord('movie_2').status, DownloadStatus.QUEUED);
});

test('extra processors run after the video and never fail it', async () => {
  const { store, manager } = makeManager();
  const seen = [];
  manager.addExtraProcessor(async (rec) => { seen.push(rec.id); throw new Error('boom'); });
  manager.addExtraProcessor(async (rec, ctx) => { await ctx.patch({ progress: { subtitles: 1 } }); });
  await manager.start();
  await manager.enqueue({ url: 'movie_12', source: { url: 'x' } });
  await settle();
  assert.deepEqual(seen, ['movie_12']);
  assert.equal(store.getRecord('movie_12').status, DownloadStatus.COMPLETED);
  assert.equal(store.getRecord('movie_12').progress.subtitles, 1);
});

test('server download limiter caps parallel requests and daily bytes', () => {
  let t = 1_000_000_000;
  const limiter = createDownloadLimiter({ maxConcurrent: 2, dailyBytes: 1000, now: () => t });
  const a = limiter.acquire('u');
  const b = limiter.acquire('u');
  assert.equal(limiter.acquire('u').reason, 'concurrency');
  a.addBytes(600);
  a.release();
  a.release();
  assert.equal(limiter.activeCount('u'), 1);
  b.addBytes(500);
  b.release();
  const capped = limiter.acquire('u');
  assert.equal(capped.reason, 'daily_cap');
  assert.ok(capped.retryAfterSec >= 60);
  assert.equal(limiter.acquire('other').ok, true);
  t += 25 * 60 * 60 * 1000;
  assert.equal(limiter.acquire('u').ok, true);
  assert.equal(downloadLimitsFromEnv({ DOWNLOADS_ENABLED: 'false' }).enabled, false);
  assert.equal(downloadLimitsFromEnv({}).dailyBytes, 50 * 1024 ** 3);
  assert.equal(downloadUserKey({ authUser: 'bob' }), 'user:bob');
  assert.equal(downloadUserKey({ headers: { 'x-forwarded-for': '1.2.3.4, 5' } }), 'ip:1.2.3.4');
});
