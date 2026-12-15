import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { pickTimingSubtitle } from '../src/data/api/subtitleRepository.js';
import {
  NextEpisodeStage,
  computeNextEpisodeStage,
  createSubtitleTimeline,
  resolveNextEpisodeTimeline,
} from '../src/data/api/subtitleTimeline.js';

const sub = (url, label, language = '') => ({ url, label, language });

describe('pickTimingSubtitle', () => {
  it('returns null for an empty list', () => {
    assert.equal(pickTimingSubtitle([]), null);
    assert.equal(pickTimingSubtitle(undefined), null);
  });

  it('prefers Polish over English and other languages', () => {
    const picked = pickTimingSubtitle([
      sub('de', 'Deutsch', 'de'),
      sub('en', 'English', 'en'),
      sub('pl', 'Polski', 'pl'),
    ]);
    assert.equal(picked.url, 'pl');
  });

  it('prefers English over other languages when there is no Polish', () => {
    const picked = pickTimingSubtitle([sub('de', 'Deutsch', 'de'), sub('en', 'English', 'eng')]);
    assert.equal(picked.url, 'en');
  });

  it('falls back to any language', () => {
    assert.equal(pickTimingSubtitle([sub('de', 'Deutsch', 'de')]).url, 'de');
  });

  it('skips forced tracks when a full track exists, but uses them when alone', () => {
    assert.equal(
      pickTimingSubtitle([sub('plForced', 'Polish Forced', 'pl'), sub('en', 'English', 'en')]).url,
      'en',
    );
    assert.equal(pickTimingSubtitle([sub('plForced', 'Polish Forced', 'pl')]).url, 'plForced');
  });

  it('hearing-impaired tracks only lose ties within the same language', () => {
    assert.equal(
      pickTimingSubtitle([sub('plSdh', 'Polish SDH', 'pl'), sub('pl', 'Polish', 'pl')]).url,
      'pl',
    );
    assert.equal(
      pickTimingSubtitle([sub('en', 'English', 'en'), sub('plSdh', 'Polish SDH', 'pl')]).url,
      'plSdh',
    );
  });
});

describe('next-episode timeline and stage', () => {
  const durationMs = 2_700_000;
  const timing = createSubtitleTimeline([
    { index: 1, startMs: 10_000, endMs: 15_000, text: 'Hello there, how are you?' },
    { index: 2, startMs: 2_490_000, endMs: 2_500_000, text: 'This is the end of our adventure.' },
  ]);
  const earlier = createSubtitleTimeline([
    { index: 1, startMs: 10_000, endMs: 15_000, text: 'Hello there, how are you?' },
    { index: 2, startMs: 2_390_000, endMs: 2_400_000, text: 'This is the end of our adventure.' },
  ]);
  const stage = (timeline, positionMs) =>
    computeNextEpisodeStage({ timeline, durationMs, positionMs, initialDelaySec: 2, secondaryDelaySec: 15 });

  it('selected timeline wins over the timing-only one, which wins over nothing', () => {
    assert.equal(resolveNextEpisodeTimeline(earlier, timing), earlier);
    assert.equal(resolveNextEpisodeTimeline(null, timing), timing);
    assert.equal(resolveNextEpisodeTimeline(createSubtitleTimeline([]), timing), timing);
    assert.equal(resolveNextEpisodeTimeline(null, null), null);
  });

  it('initial phase starts 2s after the last spoken line', () => {
    assert.equal(stage(timing, 2_501_999), NextEpisodeStage.HIDDEN);
    assert.equal(stage(timing, 2_502_000), NextEpisodeStage.INITIAL);
  });

  it('secondary phase (countdown) starts 15s after the last spoken line', () => {
    assert.equal(stage(timing, 2_514_999), NextEpisodeStage.INITIAL);
    assert.equal(stage(timing, 2_515_000), NextEpisodeStage.SECONDARY);
  });

  it('is hidden while someone is speaking', () => {
    assert.equal(stage(timing, 2_495_000), NextEpisodeStage.HIDDEN);
  });

  it('uses the old 90s / 30s before-the-end fallback without a timeline', () => {
    assert.equal(stage(null, 2_609_999), NextEpisodeStage.HIDDEN);
    assert.equal(stage(null, 2_610_000), NextEpisodeStage.INITIAL);
    assert.equal(stage(null, 2_670_000), NextEpisodeStage.SECONDARY);
  });

  it('a selected timeline decides the thresholds, not the timing-only one', () => {
    const chosen = resolveNextEpisodeTimeline(earlier, timing);
    assert.equal(stage(chosen, 2_405_000), NextEpisodeStage.INITIAL);
    assert.equal(stage(resolveNextEpisodeTimeline(null, timing), 2_405_000), NextEpisodeStage.HIDDEN);
  });
});

describe('next episode stage with service credits', () => {
  const durationMs = 2_700_000;
  const timeline = createSubtitleTimeline([
    { index: 1, startMs: 10_000, endMs: 15_000, text: 'First spoken line.' },
    { index: 2, startMs: 2_560_000, endMs: 2_570_000, text: 'Last spoken line.' },
  ]);
  const stage = (positionMs, creditsStartMs) =>
    computeNextEpisodeStage({ timeline, durationMs, positionMs, initialDelaySec: 2, secondaryDelaySec: 15, creditsStartMs });

  it('shows the initial stage right at the credits and the secondary one later', () => {
    assert.equal(stage(2_574_000, 2_580_000), NextEpisodeStage.HIDDEN);
    assert.equal(stage(2_575_000, 2_580_000), NextEpisodeStage.INITIAL); // 5 s before the credits
    assert.equal(stage(2_587_000, 2_580_000), NextEpisodeStage.INITIAL);
    assert.equal(stage(2_588_000, 2_580_000), NextEpisodeStage.SECONDARY);
  });

  it('ignores credits that start long before the last spoken line', () => {
    assert.equal(stage(2_450_000, 2_400_000), NextEpisodeStage.HIDDEN);
    assert.equal(stage(2_571_000, null), NextEpisodeStage.HIDDEN);
    assert.equal(stage(2_573_000, null), NextEpisodeStage.INITIAL);
  });
});
