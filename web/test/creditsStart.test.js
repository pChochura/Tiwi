import test from 'node:test';
import assert from 'node:assert/strict';
import { recommendationsStartMs, resolveCreditsStart } from '../src/data/api/creditsStart.js';
import { createSubtitleTimeline } from '../src/data/api/subtitleTimeline.js';
import { IntroSource } from '../src/data/api/introSegments.js';

// Mirrors core/data/.../intro/CreditsStartTest.kt.
const DURATION = 4_099_000;
const line = (startMs, endMs, text = 'A spoken line.') => ({ startMs, endMs, text });
const resolve = (startMs, cues, { source = IntroSource.THE_INTRO_DB, confidence = 0.94 } = {}) =>
  resolveCreditsStart({ startMs, endMs: null, source, confidence }, cues && createSubtitleTimeline(cues), DURATION);

test('without subtitles the reported start is used, an impossible one is not', () => {
  assert.equal(resolve(4_026_810, null), 4_026_810);
  assert.equal(resolve(DURATION - 500, null), null);
  assert.equal(resolveCreditsStart(null, null, DURATION), null);
});

test('waits for the last lines when the credits are reported slightly early', () => {
  assert.equal(resolve(4_023_000, [line(4_020_000, 4_024_000), line(4_026_000, 4_029_000)]), 4_029_000);
});

test('lyrics over the credits do not move an agreed start', () => {
  const lyrics = Array.from({ length: 15 }, (_, i) => line(3_900_000 + i * 12_000, 3_908_000 + i * 12_000));
  assert.equal(resolve(3_899_000, lyrics), 3_899_000);
});

test('a start far before the last line needs several viewers to agree', () => {
  const cues = [line(3_799_000, 3_800_000), line(4_010_000, 4_020_000)];
  assert.equal(resolve(3_800_000, cues), 3_800_000);
  assert.equal(resolve(3_800_000, cues, { confidence: 0.6 }), null);
  assert.equal(resolve(3_800_000, cues, { source: IntroSource.SKIP_DB }), null);
  assert.equal(resolve(3_950_000, cues, { source: IntroSource.SKIP_DB }), 3_950_000);
});

test('recommendations start at the credits, after the last line, or near the end', () => {
  const timeline = createSubtitleTimeline([line(4_010_000, 4_020_000)]);
  const at = (creditsStartMs, tl, durationMs = DURATION) =>
    recommendationsStartMs({ creditsStartMs, timeline: tl, durationMs });
  assert.equal(at(4_026_810, timeline), 4_026_810);
  assert.equal(at(null, timeline), 4_022_000);
  assert.equal(at(null, null, 6_000_000), 5_760_000);
  assert.equal(at(null, null, 1_200_000), 1_080_000);
  assert.equal(at(null, null, 100_000), 50_000);
});
