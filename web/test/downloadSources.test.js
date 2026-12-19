import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildDownloadSourcesMenu,
  sourceBytes,
  sourceItemId,
  sourceSnapshot,
  sourcesToProbe,
} from '../src/offline/downloadSources.js';
import { ProbeState } from '../src/offline/sourceProbe.js';

const a = { url: 'https://cdn/a.mp4', serverName: 'Alpha', quality: '1080p', version: 'Lektor', filename: 'a 2.0 GB' };
const b = { url: 'https://cdn/b.mp4', serverName: 'Beta', quality: '720p' };
const c = { url: 'https://cdn/c.mp4', serverName: 'Gamma', quality: '480p' };

const rows = (menu) => menu.items.filter((i) => i.type === 'button' && i.id.startsWith('dl_src_'));

test('menu ids are stable per url so focus survives re-sorting', () => {
  assert.equal(sourceItemId(a), sourceItemId({ ...a, serverName: 'x' }));
  assert.notEqual(sourceItemId(a), sourceItemId(b));
});

test('rows follow the given order and grow as sources arrive', () => {
  const first = buildDownloadSourcesMenu({ title: 'T', status: 'PARTIAL', sources: [a] });
  assert.equal(rows(first).length, 1);
  assert.ok(first.items[0].label.includes('1'));
  const second = buildDownloadSourcesMenu({ title: 'T', status: 'PARTIAL', sources: [b, a] });
  assert.deepEqual(rows(second).map((r) => r.label), ['Beta', 'Alpha']);
  assert.equal(second.title, first.title, 'title stays so the overlay updates in place');
});

test('recommended row is the best probed source that fits', () => {
  const probes = {
    [a.url]: { state: ProbeState.UNSUPPORTED, reason: 'streaming_only' },
    [b.url]: { state: ProbeState.OK, totalBytes: 1024 ** 3 },
    [c.url]: { state: ProbeState.OK, totalBytes: 10 },
  };
  const menu = buildDownloadSourcesMenu({ title: 'T', status: 'READY', sources: [a, b, c], probes });
  const rec = menu.items.find((i) => i.id === 'dl_recommended');
  assert.ok(rec.label.includes('Beta'));
  const alpha = rows(menu).find((r) => r.label === 'Alpha');
  assert.equal(alpha.disabled, true);
  assert.ok(alpha.value.includes('Streaming only') || alpha.value.length > 0);
  const beta = rows(menu).find((r) => r.label === 'Beta');
  assert.ok(beta.value.includes('1.00 GB'));
});

test('sources that do not fit in storage are disabled', () => {
  const probes = { [b.url]: { state: ProbeState.OK, totalBytes: 5 * 1024 ** 3 } };
  const menu = buildDownloadSourcesMenu({
    title: 'T', status: 'READY', sources: [b], probes, storage: { known: true, free: 1024 ** 3 },
  });
  assert.equal(rows(menu)[0].disabled, true);
  assert.equal(menu.items.find((i) => i.id === 'dl_recommended'), undefined);
});

test('new sources are marked for a moment', () => {
  const menu = buildDownloadSourcesMenu({
    title: 'T', status: 'PARTIAL', sources: [a, b], firstSeenAt: { [a.url]: 1, [b.url]: 10_000 }, now: 11_000,
  });
  const [ra, rb] = rows(menu);
  assert.ok(!ra.value.startsWith('New'));
  assert.ok(rb.value.startsWith('New'));
});

test('errors offer a retry, offline shows a notice', () => {
  let retried = false;
  const err = buildDownloadSourcesMenu({ title: 'T', status: 'ERROR', sources: [], onRetry: () => { retried = true; } });
  err.items.find((i) => i.id === 'dl_retry').onClick();
  assert.equal(retried, true);
  const off = buildDownloadSourcesMenu({ title: 'T', status: 'READY', sources: [a], online: false });
  assert.equal(off.items.length, 1);
});

test('picking passes the source and its probe', () => {
  let picked = null;
  const probes = { [a.url]: { state: ProbeState.OK, totalBytes: 5 } };
  const menu = buildDownloadSourcesMenu({ title: 'T', status: 'READY', sources: [a], probes, onPick: (s, p) => { picked = [s, p]; } });
  rows(menu)[0].onClick();
  assert.equal(picked[0], a);
  assert.equal(picked[1].totalBytes, 5);
});

test('probing is limited and skips known sources', () => {
  assert.deepEqual(sourcesToProbe([a, b, c], {}, 0, 2), [a, b]);
  assert.deepEqual(sourcesToProbe([a, b, c], { [a.url]: {} }, 1, 2), [b]);
  assert.deepEqual(sourcesToProbe([a, b, c], {}, 3, 3), []);
});

test('size and snapshot helpers', () => {
  assert.equal(sourceBytes(a, null), 2 * 1024 ** 3);
  assert.equal(sourceBytes(a, { totalBytes: 7 }), 7);
  assert.equal(sourceBytes(b, null), 0);
  const snap = sourceSnapshot({ ...a, extra: () => {} });
  assert.equal(snap.extra, undefined);
  assert.equal(snap.serverName, 'Alpha');
});
