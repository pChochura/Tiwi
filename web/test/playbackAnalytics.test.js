import test from 'node:test';
import assert from 'node:assert/strict';

const { createPlaybackAnalytics } = await import('../src/telemetry/playbackAnalytics.js');

function setup() {
  const events = [];
  const tracker = createPlaybackAnalytics({ analytics: { track: (name, data) => events.push([name, data]) } });
  const ctx = (positionMs = 0, url = 'movie_603', extra = {}) => ({
    item: { url, isTvShow: url.startsWith('show_'), ...extra },
    source: { serverName: 'vidA', quality: '1080p', url: 'https://cdn.test/v.m3u8?token=secret' },
    positionMs,
    durationMs: 100_000,
    watchMode: 'subtitles',
    lektor: false,
  });
  return { events, tracker, ctx, names: () => events.map((e) => e[0]) };
}

test('play_started once, each milestone once, completed at 95 percent', () => {
  const { tracker, ctx, names, events } = setup();
  tracker.onPlaying(ctx());
  tracker.onPlaying(ctx(1000));
  for (const s of [10, 30, 30, 60, 80, 96, 99]) tracker.onPosition(ctx(s * 1000));
  assert.deepEqual(names(), ['play_started', 'play_progress', 'play_progress', 'play_progress', 'play_progress', 'play_completed']);
  assert.deepEqual(events.filter((e) => e[0] === 'play_progress').map((e) => e[1].percent), [25, 50, 75, 90]);
  const started = events[0][1];
  assert.equal(started.content_id, 'movie_603');
  assert.equal(started.provider, 'vidA');
  assert.equal(started.resumed, false);
  assert.ok(!JSON.stringify(events).includes('cdn.test'), 'stream urls never reach analytics');
});

test('a new title resets counters and trailers are skipped', () => {
  const { tracker, ctx, names, events } = setup();
  tracker.onPlaying(ctx(0, 'movie_1', { isTrailer: true }));
  tracker.onPosition(ctx(50_000, 'movie_1', { isTrailer: true }));
  tracker.onPlaying(ctx(0, 'movie_1'));
  tracker.onPosition(ctx(30_000, 'movie_1'));
  tracker.onPlaying(ctx(40_000, 'movie_2'));
  assert.deepEqual(names(), ['play_started', 'play_progress', 'play_started']);
  assert.equal(events[2][1].resumed, true);
});

test('next episode completes the current one first', () => {
  const { tracker, ctx, names, events } = setup();
  tracker.onPlaying(ctx(0, 'show_1_1_1'));
  tracker.onNextEpisode(ctx(80_000, 'show_1_1_1'));
  assert.deepEqual(names(), ['play_started', 'play_completed', 'next_episode_played']);
  assert.equal(events[0][1].content_type, 'episode');
  assert.equal(events[0][1].content_id, 'show_1');
});
