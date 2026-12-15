import test from 'node:test';
import assert from 'node:assert/strict';

const memoryStorage = new Map();
if (typeof globalThis.localStorage === 'undefined') {
  globalThis.localStorage = {
    getItem: (k) => (memoryStorage.has(k) ? memoryStorage.get(k) : null),
    setItem: (k, v) => memoryStorage.set(k, String(v)),
    removeItem: (k) => memoryStorage.delete(k),
  };
}

const { resolvePlaybackFinished, FinishBasis } = await import('../src/data/api/watchCompletion.js');
const { createSubtitleTimeline } = await import('../src/data/api/subtitleTimeline.js');
const { savePlaybackProgress, getProgressForUrl, progressStore } = await import('../src/data/local/progressStore.js');
const { makeEpisodeKey } = await import('../src/data/models/mediaRef.js');

const DURATION = 2_700_000;
const timeline = createSubtitleTimeline([
  { startMs: 10_000, endMs: 15_000, text: 'First spoken line.' },
  { startMs: 2_400_000, endMs: 2_450_000, text: 'Last spoken line.' },
]);

test('with service credits, finished starts 30 s before them', () => {
  const at = (positionMs) => resolvePlaybackFinished({ positionMs, durationMs: DURATION, creditsStartMs: 2_600_000 });
  assert.deepEqual(at(2_560_000), { finished: false, basis: FinishBasis.CREDITS });
  assert.deepEqual(at(2_570_000), { finished: true, basis: FinishBasis.CREDITS });
});

test('a pause past 95% is not finished when the credits start later', () => {
  // 95% of 2_700_000 is 2_565_000
  const verdict = resolvePlaybackFinished({ positionMs: 2_600_000, durationMs: DURATION, creditsStartMs: 2_680_000 });
  assert.equal(verdict.finished, false);
});

test('credits well before the last spoken line are not trusted', () => {
  const verdict = resolvePlaybackFinished({
    positionMs: 2_000_000, durationMs: DURATION, creditsStartMs: 1_900_000, timeline,
  });
  assert.equal(verdict.basis, FinishBasis.DIALOGUE);
  assert.equal(verdict.finished, false);
});

test('without credits the last spoken line decides, then the percentage', () => {
  const dialogue = (positionMs) => resolvePlaybackFinished({ positionMs, durationMs: DURATION, timeline });
  assert.equal(dialogue(2_410_000).finished, false);
  assert.equal(dialogue(2_425_000).finished, true);
  assert.equal(dialogue(2_425_000).basis, FinishBasis.DIALOGUE);
  const plain = (positionMs) => resolvePlaybackFinished({ positionMs, durationMs: DURATION });
  assert.equal(plain(2_500_000).finished, false);
  assert.equal(plain(2_570_000).finished, true);
  assert.equal(plain(2_570_000).basis, FinishBasis.PERCENTAGE);
});

test('the end of the video always counts and an unknown runtime gives no verdict', () => {
  assert.deepEqual(
    resolvePlaybackFinished({ positionMs: 2_690_000, durationMs: DURATION, creditsStartMs: 2_699_000 }),
    { finished: true, basis: FinishBasis.END },
  );
  assert.equal(resolvePlaybackFinished({ positionMs: 100, durationMs: 0 }), null);
});

test('savePlaybackProgress keeps an unfinished item in progress past 95% and marks finished ones watched', () => {
  progressStore.set([]);
  const episode = { url: makeEpisodeKey(1396, 1, 1), isTvShow: true, seasonNumber: 1, episodeNumber: 1, titlePl: 'x' };
  savePlaybackProgress(episode, 2_600_000, DURATION, false);
  let saved = getProgressForUrl(episode.url);
  assert.equal(saved.kind, 'InProgress');
  assert.ok(saved.progressPercentage < 0.95);
  assert.equal(saved.progressMs, 2_600_000);

  savePlaybackProgress(episode, 2_600_000, DURATION, true);
  assert.equal(getProgressForUrl(episode.url).kind, 'Watched');

  progressStore.set([]);
  savePlaybackProgress(episode, 2_600_000, DURATION, null);
  assert.equal(getProgressForUrl(episode.url).kind, 'Watched');
});
