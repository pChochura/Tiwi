import test from 'node:test';
import assert from 'node:assert/strict';

const { WatchTargetKind, pickSeriesWatchTarget } = await import('../src/data/models/watchTargetResolver.js');

const SHOW = 'show_100';
const ep = (s, e) => ({ url: `show_100_${s}_${e}`, seasonNumber: s, episodeNumber: e });
const episodes = [ep(1, 1), ep(1, 2), ep(1, 3), ep(1, 4), ep(1, 5), ep(2, 1), ep(2, 2)];
const prog = (kind, s, e, timestamp) => ({
  kind,
  url: `show_100_${s}_${e}`,
  parentUrl: SHOW,
  season: s,
  episode: e,
  timestamp,
});

test('in-progress S1E4 beats furthest-ahead S2 entry stored first', () => {
  const items = [prog('Watched', 2, 1, 100), prog('InProgress', 1, 4, 200)];
  const r = pickSeriesWatchTarget(episodes, items, SHOW);
  assert.equal(r.kind, WatchTargetKind.CONTINUE);
  assert.equal(r.episode.url, 'show_100_1_4');
});

test('watched episode offers the next one even if it is already watched', () => {
  const items = [prog('Watched', 1, 5, 100), prog('Watched', 1, 4, 200)];
  const r = pickSeriesWatchTarget(episodes, items, SHOW);
  assert.equal(r.kind, WatchTargetKind.NEXT);
  assert.equal(r.episode.url, 'show_100_1_5');
});

test('last episode watched gives watch again from the first episode', () => {
  const items = [prog('Watched', 2, 2, 300)];
  const r = pickSeriesWatchTarget(episodes, items, SHOW);
  assert.equal(r.kind, WatchTargetKind.WATCH_AGAIN);
  assert.equal(r.episode.url, 'show_100_1_1');
});

test('timestamp ties go to the highest season and episode', () => {
  const items = [prog('Watched', 1, 2, 500), prog('Watched', 1, 3, 500), prog('Watched', 1, 1, 500)];
  const r = pickSeriesWatchTarget(episodes, items, SHOW);
  assert.equal(r.kind, WatchTargetKind.NEXT);
  assert.equal(r.episode.url, 'show_100_1_4');
});

test('no progress gives default with the first episode', () => {
  const r = pickSeriesWatchTarget(episodes, [], SHOW);
  assert.equal(r.kind, WatchTargetKind.DEFAULT);
  assert.equal(r.episode.url, 'show_100_1_1');
});

test('progress for another show is ignored', () => {
  const other = { ...prog('InProgress', 1, 3, 900), parentUrl: 'show_200', url: 'show_200_1_3' };
  const r = pickSeriesWatchTarget(episodes, [other], SHOW);
  assert.equal(r.kind, WatchTargetKind.DEFAULT);
});

test('entry missing from the episode list gives default', () => {
  const r = pickSeriesWatchTarget(episodes, [prog('InProgress', 9, 9, 100)], SHOW);
  assert.equal(r.kind, WatchTargetKind.DEFAULT);
  assert.equal(r.episode.url, 'show_100_1_1');
});

test('NextEpisode entry continues that episode', () => {
  const r = pickSeriesWatchTarget(episodes, [prog('NextEpisode', 1, 5, 100)], SHOW);
  assert.equal(r.kind, WatchTargetKind.CONTINUE);
  assert.equal(r.episode.url, 'show_100_1_5');
});
