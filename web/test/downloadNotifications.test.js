import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildDownloadNotification,
  connectDownloadNotifications,
  createProgressThrottle,
  idFromTag,
  notificationTag,
} from '../src/offline/downloadNotifications.js';
import { DownloadStatus, newDownloadRecord } from '../src/offline/downloadModel.js';

function rec(extra = {}) {
  return {
    ...newDownloadRecord({ url: 'movie_1', title: 'Film', posterUrl: 'https://image.tmdb.org/p.jpg' }),
    status: DownloadStatus.DOWNLOADING,
    media: { totalBytes: 1000, writtenBytes: 420, estimatedBytes: 0 },
    progress: { video: 0.42, speedBps: 2048, etaSec: 90 },
    ...extra,
  };
}

test('tags round-trip', () => {
  assert.equal(idFromTag(notificationTag('show_1_2_3')), 'show_1_2_3');
  assert.equal(idFromTag('other'), null);
});

test('progress notification is silent, replaces itself and offers pause and cancel', () => {
  const n = buildDownloadNotification(rec(), 'progress');
  assert.ok(n.title.includes('Film'));
  assert.ok(n.options.body.startsWith('42%'));
  assert.ok(n.options.body.includes('2.00 KB/s'));
  assert.equal(n.options.silent, true);
  assert.equal(n.options.renotify, false);
  assert.deepEqual(n.options.actions.map((a) => a.action), ['pause', 'cancel']);
  assert.equal(n.options.tag, notificationTag('movie_1'));
  const done = buildDownloadNotification(rec(), 'completed');
  assert.equal(done.options.data.open, 'play');
  assert.equal(done.options.silent, false);
  assert.equal(buildDownloadNotification(rec(), 'other'), null);
});

test('throttle: every 10 s and at least 5% further', () => {
  let t = 0;
  const th = createProgressThrottle({ now: () => t });
  assert.equal(th.shouldShow('a', 1), true);
  t = 5000;
  assert.equal(th.shouldShow('a', 20), false);
  t = 11000;
  assert.equal(th.shouldShow('a', 3), false);
  assert.equal(th.shouldShow('a', 7), true);
  th.forget('a');
  assert.equal(th.shouldShow('a', 7), true);
});

test('events map to notifications only while the app is hidden', () => {
  const listeners = [];
  const manager = { subscribe: (fn) => { listeners.push(fn); return () => {}; } };
  const records = { movie_1: rec() };
  const store = { getRecord: (id) => records[id] || null };
  const shown = [];
  const closed = [];
  let hidden = false;
  connectDownloadNotifications({
    manager,
    store,
    show: (title, options) => shown.push({ title, options }),
    close: (tag) => closed.push(tag),
    isHidden: () => hidden,
    isEnabled: () => true,
  });
  const emit = (e) => listeners.forEach((l) => l(e));
  emit({ type: 'progress', id: 'movie_1' });
  assert.equal(shown.length, 0);
  hidden = true;
  emit({ type: 'progress', id: 'movie_1' });
  emit({ type: 'progress', id: 'movie_1' });
  assert.equal(shown.length, 1, 'throttled');
  records.movie_1 = rec({ status: DownloadStatus.COMPLETED });
  emit({ type: 'completed', id: 'movie_1' });
  assert.equal(shown.length, 2);
  assert.equal(shown[1].options.data.open, 'play');
  records.movie_1 = rec({ status: DownloadStatus.QUEUED });
  emit({ type: 'failed', id: 'movie_1' });
  assert.equal(shown.length, 2, 'a retry is not reported as a failure');
  records.movie_1 = rec({ status: DownloadStatus.FAILED });
  emit({ type: 'failed', id: 'movie_1' });
  assert.equal(shown.length, 3);
  emit({ type: 'removed', id: 'movie_1', record: rec() });
  assert.ok(closed.includes(notificationTag('movie_1')));
});
