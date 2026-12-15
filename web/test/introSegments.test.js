import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  IntroSource,
  fetchIntroSegment,
  isConfirmedNoIntro,
  isValidIntroRange,
  parseIntroDb,
  parseSkipDb,
  parseTheIntroDb,
  selectIntroSegment,
} from '../src/data/api/introSegments.js';

const EPISODE_MS = 2_820_000;

describe('intro service parsers', () => {
  it('parses TheIntroDB arrays, null starts and rejects zero confidence', () => {
    const json = {
      intro: [
        { start_ms: null, end_ms: 90_000, confidence: 0.85 },
        { start_ms: 100_000, end_ms: 160_000, confidence: 0 },
        { start_ms: 200_000, end_ms: null },
      ],
    };
    const out = parseTheIntroDb(json, EPISODE_MS);
    assert.equal(out.length, 1);
    assert.deepEqual([out[0].startMs, out[0].endMs, out[0].tier], [0, 90_000, 1]);
  });

  it('ranks weak TheIntroDB confidence in the last tier', () => {
    const out = parseTheIntroDb({ intro: [{ start_ms: 1000, end_ms: 61_000, confidence: 0.3 }] }, EPISODE_MS);
    assert.equal(out[0].tier, 4);
  });

  it('rejects a TheIntroDB release group that is far from the playing duration', () => {
    const json = { group_duration_ms: 2_400_000, intro: [{ start_ms: 1000, end_ms: 61_000 }] };
    assert.deepEqual(parseTheIntroDb(json, EPISODE_MS), []);
    assert.equal(parseTheIntroDb(json, 2_410_000).length, 1);
    assert.equal(parseTheIntroDb(json, 0).length, 1);
  });

  it('shifts TheIntroDB earlier when the playing stream is shorter than the release group', () => {
    const json = { group_duration_ms: 2_830_000, intro: [{ start_ms: 60_000, end_ms: 120_000 }] };
    const out = parseTheIntroDb(json, 2_820_000);
    assert.deepEqual([out[0].startMs, out[0].endMs], [50_000, 110_000]);
    const longer = parseTheIntroDb(json, 2_840_000);
    assert.deepEqual([longer[0].startMs, longer[0].endMs], [60_000, 120_000]);
  });

  it('parses IntroDB and reads the no_intro flag', () => {
    const json = { intro: { start_ms: 2500, end_ms: 58_000, confidence: 0.92 }, no_intro: false };
    assert.equal(parseIntroDb(json, EPISODE_MS)[0].tier, 2);
    assert.deepEqual(parseIntroDb({ intro: null, no_intro: true }), []);
    assert.equal(isConfirmedNoIntro({ no_intro: true }), true);
    assert.equal(isConfirmedNoIntro({ no_intro: false }), false);
  });

  it('accepts SkipDB only for exact or shifted matches with confidence >= 0.8', () => {
    const seg = (match, confidence) => ({ segments: { intro: { start_ms: 61_000, end_ms: 91_000, match, confidence } } });
    assert.equal(parseSkipDb(seg('exact', 0.93), EPISODE_MS).length, 1);
    assert.equal(parseSkipDb(seg('shifted', 0.8), EPISODE_MS).length, 1);
    assert.equal(parseSkipDb(seg('out-of-range', 0.6), EPISODE_MS).length, 0);
    assert.equal(parseSkipDb(seg('agnostic', 0.95), EPISODE_MS).length, 0);
    assert.equal(parseSkipDb(seg('exact', 0.79), EPISODE_MS).length, 0);
  });

  it('validates range sanity', () => {
    assert.equal(isValidIntroRange(0, 4000), false);
    assert.equal(isValidIntroRange(10_000, 5000), false);
    assert.equal(isValidIntroRange(0, 400_000), false);
    assert.equal(isValidIntroRange(0, 60_000, 100_000), false);
    assert.equal(isValidIntroRange(2_800_000, 2_830_000, EPISODE_MS), false);
    assert.equal(isValidIntroRange(61_000, 91_000, EPISODE_MS), true);
  });
});

describe('selectIntroSegment', () => {
  const c = (source, tier, startMs, endMs, confidence = null) => ({ source, tier, startMs, endMs, confidence });

  it('returns null without candidates', () => {
    assert.equal(selectIntroSegment([]), null);
  });

  it('prefers the lowest tier, then confidence, then the earliest start', () => {
    const picked = selectIntroSegment([
      c(IntroSource.SKIP_DB, 3, 1000, 61_000, 0.95),
      c(IntroSource.INTRO_DB, 2, 2000, 62_000, 0.5),
      c(IntroSource.THE_INTRO_DB, 4, 3000, 63_000, 0.3),
    ]);
    assert.equal(picked.source, IntroSource.INTRO_DB);
    // Weak candidates never widen a better one, the others do.
    assert.deepEqual([picked.startMs, picked.endMs], [1000, 62_000]);
    const sameTier = selectIntroSegment([
      c(IntroSource.THE_INTRO_DB, 1, 5000, 65_000, 0.6),
      c(IntroSource.THE_INTRO_DB, 1, 9000, 69_000, 0.9),
    ]);
    assert.deepEqual([sameTier.startMs, sameTier.endMs], [5000, 69_000]);
  });
});

function fakeFetch(routes) {
  const calls = [];
  const impl = async (url) => {
    calls.push(url);
    for (const [fragment, body] of Object.entries(routes)) {
      if (url.includes(fragment)) {
        if (body instanceof Error) throw body;
        return { ok: true, json: async () => body };
      }
    }
    return { ok: false, json: async () => ({}) };
  };
  return { impl, calls };
}

describe('fetchIntroSegment', () => {
  it('asks all three services and falls back through the tiers', async () => {
    const { impl, calls } = fakeFetch({
      'api.theintrodb.org': { intro: [] },
      '/api/introdb': { intro: { start_ms: 3000, end_ms: 63_000 }, no_intro: false },
      'api.skipdb.tv': { segments: { intro: { start_ms: 4000, end_ms: 64_000, match: 'exact', confidence: 0.9 } } },
    });
    const result = await fetchIntroSegment({
      tmdbId: 1396, imdbId: 'tt0903747', season: 1, episode: 1, durationMs: EPISODE_MS, fetchImpl: impl,
    });
    assert.equal(calls.length, 3);
    assert.ok(calls.some((u) => u.includes('tmdb_id=1396')));
    assert.ok(calls.some((u) => u.includes('imdb_id=tt0903747') && u.includes('duration=2820.0')));
    assert.equal(result.segment.source, IntroSource.INTRO_DB);
    assert.equal(result.confirmedNone, false);
  });

  it('survives a failing service and reports progressive updates', async () => {
    const { impl } = fakeFetch({
      'api.theintrodb.org': new Error('network down'),
      '/api/introdb': { intro: null, no_intro: true },
      'api.skipdb.tv': { segments: { intro: { start_ms: 4000, end_ms: 64_000, match: 'shifted', confidence: 0.85 } } },
    });
    const updates = [];
    const result = await fetchIntroSegment({
      tmdbId: 1, imdbId: 'tt0000001', season: 2, episode: 3, durationMs: EPISODE_MS, fetchImpl: impl,
      onUpdate: (r) => updates.push(r),
    });
    assert.equal(result.segment.source, IntroSource.SKIP_DB);
    assert.ok(updates.length >= 2);
  });

  it('reports a confirmed absence only when no service has an intro', async () => {
    const { impl } = fakeFetch({
      'api.theintrodb.org': {},
      '/api/introdb': { intro: null, no_intro: true },
      'api.skipdb.tv': { segments: { intro: null } },
    });
    const result = await fetchIntroSegment({
      tmdbId: 9, imdbId: 'tt0000009', season: 1, episode: 1, durationMs: EPISODE_MS, fetchImpl: impl,
    });
    assert.equal(result.segment, null);
    assert.equal(result.confirmedNone, true);
  });

  it('skips SkipDB without a duration and returns nothing without episode info', async () => {
    const { impl, calls } = fakeFetch({ 'api.theintrodb.org': {}, '/api/introdb': {} });
    await fetchIntroSegment({ tmdbId: 5, imdbId: 'tt0000005', season: 1, episode: 2, durationMs: 0, fetchImpl: impl });
    assert.ok(!calls.some((u) => u.includes('skipdb')));
    const none = await fetchIntroSegment({ tmdbId: 5, season: null, episode: null, fetchImpl: impl });
    assert.deepEqual(none, { segment: null, credits: null, confirmedNone: false });
  });
});

import { SegmentKind, isValidCreditsRange } from '../src/data/api/introSegments.js';

describe('credits segments', () => {
  it('validates credits ranges', () => {
    assert.equal(isValidCreditsRange(2_500_000, null, EPISODE_MS), true);
    assert.equal(isValidCreditsRange(2_500_000, 2_800_000, EPISODE_MS), true);
    assert.equal(isValidCreditsRange(0, null, EPISODE_MS), false);
    assert.equal(isValidCreditsRange(600_000, null, EPISODE_MS), false); // starts in the first half
    assert.equal(isValidCreditsRange(2_818_000, null, EPISODE_MS), false); // nothing left
    assert.equal(isValidCreditsRange(2_500_000, 2_400_000, EPISODE_MS), false);
  });

  it('parses credits from all three services', () => {
    const tidb = parseTheIntroDb({ credits: [{ start_ms: 2_600_000, end_ms: null, confidence: 0.85 }] }, EPISODE_MS, SegmentKind.CREDITS);
    assert.deepEqual([tidb[0].startMs, tidb[0].endMs], [2_600_000, null]);
    const idb = parseIntroDb({ outro: { start_ms: 2_610_000, end_ms: 2_820_000 } }, EPISODE_MS, SegmentKind.CREDITS);
    assert.equal(idb[0].startMs, 2_610_000);
    const sk = parseSkipDb(
      { segments: { outro: { start_ms: 2_620_000, end_ms: 2_820_000, match: 'exact', confidence: 0.9 } } },
      EPISODE_MS,
      SegmentKind.CREDITS,
    );
    assert.equal(sk[0].startMs, 2_620_000);
    assert.deepEqual(parseTheIntroDb({ credits: [{ start_ms: 100_000, end_ms: null }] }, EPISODE_MS), []);
  });

  it('fetchIntroSegment returns the credits next to the intro', async () => {
    const impl = async (url) => ({
      ok: true,
      json: async () =>
        url.includes('theintrodb')
          ? { intro: [{ start_ms: 3000, end_ms: 63_000 }], credits: [{ start_ms: 2_600_000, end_ms: null }] }
          : { intro: null },
    });
    const result = await fetchIntroSegment({ tmdbId: 7, season: 1, episode: 1, durationMs: EPISODE_MS, fetchImpl: impl });
    assert.equal(result.segment.startMs, 3000);
    assert.equal(result.credits.startMs, 2_600_000);
  });
});

describe('merging sources', () => {
  const c = (source, tier, startMs, endMs, confidence = null) => ({ source, tier, startMs, endMs, confidence });

  it('takes the earliest start and the latest end of overlapping sources', () => {
    const merged = selectIntroSegment([
      c(IntroSource.THE_INTRO_DB, 1, 228_000, 246_500, 0.85),
      c(IntroSource.INTRO_DB, 2, 226_500, 245_000),
      c(IntroSource.SKIP_DB, 3, 229_500, 248_000, 0.9),
    ]);
    assert.deepEqual([merged.startMs, merged.endMs, merged.source], [226_500, 248_000, IntroSource.THE_INTRO_DB]);
  });

  it('ignores sources that describe another part of the episode', () => {
    const merged = selectIntroSegment([
      c(IntroSource.THE_INTRO_DB, 1, 228_000, 246_000),
      c(IntroSource.INTRO_DB, 2, 900_000, 960_000),
    ]);
    assert.deepEqual([merged.startMs, merged.endMs], [228_000, 246_000]);
  });

  it('keeps an open end for credits and uses the earliest start', () => {
    const merged = selectIntroSegment([
      c(IntroSource.THE_INTRO_DB, 1, 2_600_000, null),
      c(IntroSource.INTRO_DB, 2, 2_590_000, 2_820_000),
    ]);
    assert.deepEqual([merged.startMs, merged.endMs], [2_590_000, null]);
  });

  it('does not widen past the maximum length', () => {
    const merged = selectIntroSegment(
      [c(IntroSource.THE_INTRO_DB, 1, 100_000, 300_000), c(IntroSource.INTRO_DB, 2, 90_000, 400_000)],
      { maxLengthMs: 300_000 },
    );
    assert.deepEqual([merged.startMs, merged.endMs], [100_000, 300_000]);
  });
});

describe('movie lookups', () => {
  it('asks the services for a movie without season and episode', async () => {
    const calls = [];
    const impl = async (url) => {
      calls.push(url);
      return { ok: true, json: async () => ({ credits: [{ start_ms: 2_600_000, end_ms: null }], outro: null }) };
    };
    const result = await fetchIntroSegment({
      tmdbId: 603, imdbId: 'tt0133093', isMovie: true, durationMs: EPISODE_MS, fetchImpl: impl,
    });
    assert.equal(result.credits.startMs, 2_600_000);
    assert.ok(calls.some((u) => u.includes('theintrodb') && u.includes('type=movie') && !u.includes('season')));
    assert.ok(calls.some((u) => u.includes('/api/introdb') && u.includes('is_movie=true') && !u.includes('season')));
    assert.ok(calls.some((u) => u.includes('skipdb') && !u.includes('season')));
    const none = await fetchIntroSegment({ tmdbId: 5, season: null, episode: null, fetchImpl: impl });
    assert.equal(none.credits, null);
  });
});
