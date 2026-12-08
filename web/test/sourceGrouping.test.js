import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { pickNextSource, sourceGroupKey, mirrorPenalty } from '../src/data/api/videoUrlResolver.js';
import { createPlaybackHealthTracker, HealthVerdict, LOAD_TIMEOUT_MS, STALL_TIMEOUT_MS } from '../src/data/api/playbackHealth.js';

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
});

describe('playback health', () => {
  it('times out when never ready', () => {
    const t = createPlaybackHealthTracker(0);
    assert.equal(t.evaluate(LOAD_TIMEOUT_MS), HealthVerdict.OK);
    assert.equal(t.evaluate(LOAD_TIMEOUT_MS + 1), HealthVerdict.LOAD_TIMEOUT);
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
