import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  createLearnedEntry,
  isIntroButtonVisible,
  isIntroSeekCandidate,
  isNearLearnedEntry,
  learnedToleranceMs,
  pickLearnedEntry,
  registerLearnedAccept,
  registerLearnedMiss,
  resolveLearnedSegment,
  snapToSubtitleGap,
} from '../src/data/api/introMemory.js';
import { createSubtitleTimeline } from '../src/data/api/subtitleTimeline.js';
import { IntroSource } from '../src/data/api/introSegments.js';

const DURATION = 2_700_000;

const cue = (startMs, endMs, text = 'Some spoken line here.') => ({ startMs, endMs, text });

describe('intro seek detection', () => {
  it('accepts a forward jump of 15 s to 3 min early in the episode', () => {
    assert.equal(isIntroSeekCandidate({ fromMs: 60_000, toMs: 120_000, durationMs: DURATION }), true);
    assert.equal(isIntroSeekCandidate({ fromMs: 400_000, toMs: 470_000, durationMs: DURATION }), true);
  });

  it('rejects short, long, backward and late jumps', () => {
    assert.equal(isIntroSeekCandidate({ fromMs: 60_000, toMs: 70_000, durationMs: DURATION }), false);
    assert.equal(isIntroSeekCandidate({ fromMs: 60_000, toMs: 300_000, durationMs: DURATION }), false);
    assert.equal(isIntroSeekCandidate({ fromMs: 120_000, toMs: 60_000, durationMs: DURATION }), false);
    assert.equal(isIntroSeekCandidate({ fromMs: 2_000_000, toMs: 2_060_000, durationMs: DURATION }), false);
    assert.equal(isIntroSeekCandidate({ fromMs: Number.NaN, toMs: 1, durationMs: DURATION }), false);
  });
});

describe('learned tolerance and entries', () => {
  it('uses 45 s, or 15% of the start, capped at 2 min', () => {
    assert.equal(learnedToleranceMs(0), 45_000);
    assert.equal(learnedToleranceMs(200_000), 45_000);
    assert.equal(learnedToleranceMs(400_000), 60_000);
    assert.equal(learnedToleranceMs(2_000_000), 120_000);
  });

  it('recognises a seek near an entry', () => {
    const entry = createLearnedEntry({ fromMs: 100_000, toMs: 160_000 });
    assert.equal(entry.durationMs, 60_000);
    assert.equal(isNearLearnedEntry(entry, 130_000), true);
    assert.equal(isNearLearnedEntry(entry, 400_000), false);
  });

  it('forgets an entry after two ignored prompts and resets on accept', () => {
    const entry = createLearnedEntry({ fromMs: 100_000, toMs: 160_000 });
    const once = registerLearnedMiss(entry);
    assert.equal(once.misses, 1);
    assert.equal(registerLearnedMiss(once), null);
    const accepted = registerLearnedAccept(once, 5);
    assert.deepEqual([accepted.misses, accepted.confirmed], [0, true]);
  });

  it('falls back to the latest entry of another season', () => {
    const entries = {
      1: { startMs: 100, durationMs: 60_000, updatedAt: 1 },
      2: { startMs: 200, durationMs: 60_000, updatedAt: 9 },
    };
    assert.equal(pickLearnedEntry(entries, 1).startMs, 100);
    assert.equal(pickLearnedEntry(entries, 3).startMs, 200);
    assert.equal(pickLearnedEntry(undefined, 1), null);
  });
});

describe('subtitle gap snapping', () => {
  // Spoken lines, then ~65 s of music (no lines) starting at 98 s, then speech again.
  const timeline = createSubtitleTimeline([
    cue(5_000, 8_000),
    cue(90_000, 98_000),
    cue(163_000, 166_000),
    cue(170_000, 174_000),
  ]);
  const entry = createLearnedEntry({ fromMs: 100_000, toMs: 160_000 });

  it('snaps to the matching music gap', () => {
    const snapped = snapToSubtitleGap(timeline, entry);
    assert.deepEqual(snapped, { startMs: 98_000, endMs: 162_500 });
  });

  it('ignores music, credit and metadata cues when looking for gaps', () => {
    const withMusic = createSubtitleTimeline([
      cue(90_000, 98_000),
      cue(110_000, 120_000, '♪♪'),
      cue(163_000, 166_000),
    ]);
    assert.deepEqual(snapToSubtitleGap(withMusic, entry), { startMs: 98_000, endMs: 162_500 });
  });

  it('does not snap when the gap length differs by more than 10 s', () => {
    const tooLong = createSubtitleTimeline([cue(90_000, 98_000), cue(190_000, 195_000)]);
    assert.equal(snapToSubtitleGap(tooLong, entry), null);
  });

  it('does not snap to a gap far from the remembered start', () => {
    const farAway = createSubtitleTimeline([cue(1_000, 2_000), cue(800_000, 810_000), cue(865_000, 870_000)]);
    assert.equal(snapToSubtitleGap(farAway, entry), null);
  });

  it('honours the timeline offset', () => {
    const shifted = createSubtitleTimeline(
      [cue(80_000, 88_000), cue(153_000, 156_000)],
      10_000,
      1.0,
    );
    assert.deepEqual(snapToSubtitleGap(shifted, entry), { startMs: 98_000, endMs: 162_500 });
  });

  it('resolves to the raw remembered range without subtitles', () => {
    const raw = resolveLearnedSegment(entry, null, DURATION);
    assert.deepEqual(
      [raw.startMs, raw.endMs, raw.snapped, raw.source],
      [100_000, 160_000, false, IntroSource.LEARNED],
    );
    const snapped = resolveLearnedSegment(entry, timeline, DURATION);
    assert.equal(snapped.snapped, true);
    assert.equal(resolveLearnedSegment(entry, null, 150_000), null);
  });
});

describe('button visibility', () => {
  it('shows service segments from their start until just before the end', () => {
    const seg = { startMs: 60_000, endMs: 120_000, source: IntroSource.INTRO_DB };
    assert.equal(isIntroButtonVisible(seg, 54_000), false);
    assert.equal(isIntroButtonVisible(seg, 55_500), true);
    assert.equal(isIntroButtonVisible(seg, 100_000), true);
    assert.equal(isIntroButtonVisible(seg, 118_500), false);
    assert.equal(isIntroButtonVisible(null, 100_000), false);
  });

  it('shows an unsnapped remembered intro only shortly before the remembered start', () => {
    const seg = { startMs: 100_000, endMs: 160_000, source: IntroSource.LEARNED, snapped: false };
    assert.equal(isIntroButtonVisible(seg, 80_000), false);
    assert.equal(isIntroButtonVisible(seg, 90_500), true);
    assert.equal(isIntroButtonVisible({ ...seg, snapped: true }, 90_500), false);
  });
});

import { alignSegmentToSubtitles } from '../src/data/api/introMemory.js';

describe('aligning service timestamps to subtitles', () => {
  // Cold open speech until 40 s, then music until 104 s, then speech.
  const timeline = createSubtitleTimeline([cue(30_000, 40_000), cue(104_000, 108_000), cue(112_000, 115_000)]);

  it('moves both edges onto the gap that holds the intro', () => {
    const aligned = alignSegmentToSubtitles({ startMs: 43_000, endMs: 100_500, source: 'theintrodb' }, timeline);
    assert.deepEqual([aligned.startMs, aligned.endMs, aligned.aligned], [40_000, 103_500, true]);
    assert.equal(aligned.source, 'theintrodb');
  });

  it('keeps an edge that is farther than 8 s from the gap edge', () => {
    const aligned = alignSegmentToSubtitles({ startMs: 52_000, endMs: 100_500, source: 'introdb' }, timeline);
    assert.deepEqual([aligned.startMs, aligned.endMs], [52_000, 103_500]);
  });

  it('only shortens the end inside a long cold-open gap', () => {
    const longGap = createSubtitleTimeline([cue(1_000, 2_000), cue(250_000, 255_000)]);
    const aligned = alignSegmentToSubtitles({ startMs: 228_000, endMs: 246_000, source: 'x' }, longGap);
    assert.deepEqual([aligned.startMs, aligned.endMs], [228_000, 249_500]);
  });

  it('returns the segment untouched without a usable timeline', () => {
    const seg = { startMs: 43_000, endMs: 100_500, source: 'x' };
    assert.equal(alignSegmentToSubtitles(seg, null), seg);
    assert.equal(alignSegmentToSubtitles(seg, createSubtitleTimeline([cue(1000, 2000)])), seg);
  });
});
