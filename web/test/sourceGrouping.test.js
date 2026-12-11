import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { pickNextSource, sourceGroupKey, mirrorPenalty, sortVideos } from '../src/data/api/videoUrlResolver.js';
import { createPlaybackHealthTracker, HealthVerdict, LOAD_TIMEOUT_MS, SLOW_HOST_LOAD_TIMEOUT_MS, STALL_TIMEOUT_MS, loadTimeoutFor } from '../src/data/api/playbackHealth.js';

const v = (serverName, url, quality = '1080p', filename = '') => ({
  serverName, url, quality, filename, sourceWebsite: 'stream_api', version: '',
});
const tenGbps = v('4KHDHub - 10Gbps Server - 1080p', 'a');
const pixel = v('4KHDHub - Pixeldrain - 1080p', 'b');
const pixel720 = v('4KHDHub - Pixeldrain - 720p', 'c', '720p');
const castle = v('CastleTV [English] | 1080p', 'd');

describe('source grouping', () => {
  it('groups 4KHDHub mirrors', () => {
    assert.equal(sourceGroupKey(tenGbps), sourceGroupKey(pixel));
    assert.notEqual(sourceGroupKey(tenGbps), sourceGroupKey(castle));
  });

  it('falls back to same provider and resolution first', () => {
    const all = [castle, pixel720, pixel, tenGbps];
    assert.equal(pickNextSource(all, tenGbps, new Set()), pixel);
    assert.equal(pickNextSource(all, tenGbps, new Set(['b'])), pixel720);
    assert.equal(pickNextSource(all, tenGbps, new Set(['b', 'c'])), castle);
    assert.equal(pickNextSource(all, tenGbps, new Set(['b', 'c']), { sameGroupOnly: true }), null);
  });

  it('penalizes large files', () => {
    assert.ok(mirrorPenalty(v('x', 'x', '1080p', '16.86 GB')) > mirrorPenalty(v('x', 'y', '1080p', '3.61 GB')));
  });

  const clayface = [
    v('4KHDHub - 10Gbps Server - 2160p', 'https://video-downloads.googleusercontent.com/1', '2160p', 'Clayface 2160p HDR DV x265.mkv\n19.16 GB'),
    v('4KHDHub - HubCloud - 2160p', 'https://a.r2.cloudflarestorage.com/hub/2', '2160p', 'Clayface 2160p x265.mkv\n12.13 GB'),
    v('4KHDHub - Pixeldrain - 1080p', 'https://pixeldrain.dev/api/file/3', '1080p', 'Clayface 1080p x265 10bit.mkv\n6.91 GB'),
    v('4KHDHub - 10Gbps Server - 1080p', 'https://video-downloads.googleusercontent.com/4', '1080p', 'Clayface 1080p x265.mkv\n2.45 GB'),
    v('4KHDHub - Pixeldrain - 1080p', 'https://pixeldrain.dev/api/file/5', '1080p', 'Clayface 1080p x265.mkv\n2.45 GB'),
  ];

  it('auto ordering ranks huge 2160p files below 1080p', () => {
    const sorted = sortVideos([...clayface], 'auto');
    assert.deepEqual(sorted.slice(0, 3).map((s) => s.quality), ['1080p', '1080p', '1080p']);
    assert.ok(sorted[0].filename.includes('2.45 GB'));
    assert.equal(sorted[3].quality, '2160p');
  });

  it('explicit 2160p preference still picks 2160p first', () => {
    assert.equal(sortVideos([...clayface], '2160p')[0].quality, '2160p');
  });

  it('keeps moderately sized 2160p files first in auto mode', () => {
    const small4k = v('4KHDHub - HubCloud - 2160p', 'z', '2160p', 'x.mkv\n9.5 GB');
    assert.equal(sortVideos([clayface[2], small4k], 'auto')[0], small4k);
  });

  it('failover avoids hosts that already failed and prefers smaller files', () => {
    const current = clayface[3];
    const failed = new Set([current.url]);
    const next = pickNextSource(clayface, current, failed);
    assert.equal(next.url, 'https://pixeldrain.dev/api/file/5');
    const afterPixel = pickNextSource(clayface, current, new Set([current.url, next.url]));
    assert.equal(afterPixel.url, 'https://pixeldrain.dev/api/file/3');
  });
});

describe('playback health', () => {
  it('times out when never ready', () => {
    const t = createPlaybackHealthTracker(0);
    assert.equal(t.evaluate(LOAD_TIMEOUT_MS), HealthVerdict.OK);
    assert.equal(t.evaluate(LOAD_TIMEOUT_MS + 1), HealthVerdict.LOAD_TIMEOUT);
  });

  it('gives slow-start hosts a longer load window', () => {
    assert.equal(loadTimeoutFor('https://video-downloads.googleusercontent.com/abc'), SLOW_HOST_LOAD_TIMEOUT_MS);
    assert.equal(loadTimeoutFor('https://pixeldrain.dev/api/file/x'), SLOW_HOST_LOAD_TIMEOUT_MS);
    assert.equal(loadTimeoutFor('https://x.r2.cloudflarestorage.com/hub/a?sig=1'), SLOW_HOST_LOAD_TIMEOUT_MS);
    assert.equal(loadTimeoutFor('https://cf.example/movies/Clayface.mkv'), SLOW_HOST_LOAD_TIMEOUT_MS);
    assert.equal(loadTimeoutFor('https://img1.example/hls/720/index.m3u8?Expires=1'), LOAD_TIMEOUT_MS);
    const t = createPlaybackHealthTracker(0, SLOW_HOST_LOAD_TIMEOUT_MS);
    assert.equal(t.evaluate(LOAD_TIMEOUT_MS + 1), HealthVerdict.OK);
    assert.equal(t.evaluate(SLOW_HOST_LOAD_TIMEOUT_MS + 1), HealthVerdict.LOAD_TIMEOUT);
  });

  it('restarts the load clock when loading begins', () => {
    const t = createPlaybackHealthTracker(0);
    t.onLoadStart(8_000);
    assert.equal(t.evaluate(8_000 + LOAD_TIMEOUT_MS), HealthVerdict.OK);
    assert.equal(t.evaluate(8_000 + LOAD_TIMEOUT_MS + 1), HealthVerdict.LOAD_TIMEOUT);
  });

  it('flags three rebuffers, ignores seeks, flags long stalls', () => {
    const t = createPlaybackHealthTracker(0);
    t.onReady();
    for (const at of [10000, 20000, 30000]) { t.onBuffering(at, true); t.onReady(); }
    assert.equal(t.evaluate(31000), HealthVerdict.UNHEALTHY);

    const s = createPlaybackHealthTracker(0);
    s.onReady();
    for (let i = 0; i < 5; i++) { s.onSeek(10000 + i * 1000); s.onBuffering(10010 + i * 1000, true); s.onReady(); }
    assert.equal(s.evaluate(20000), HealthVerdict.OK);

    const l = createPlaybackHealthTracker(0);
    l.onReady(); l.onBuffering(5000, true);
    assert.equal(l.evaluate(5000 + STALL_TIMEOUT_MS + 1), HealthVerdict.UNHEALTHY);
  });
});
