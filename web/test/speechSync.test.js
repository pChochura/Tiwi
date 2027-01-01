import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { createSpeechSync } from '../src/data/api/speechSync.js';

// The same cases run in core/player/.../lektor/alignment/SpeechSyncTest.kt

function randomFrom(seed) {
  let state = seed;
  return () => {
    state = (state * 1103515245 + 12345) % 2147483648;
    return state / 2147483648;
  };
}

const random = randomFrom(7);
/** Lines of 1-4 s with pauses of 0.5-6 s, as they are spoken in the video. */
const spoken = [];
for (let at = 2_000; at < 20 * 60_000; ) {
  const endMs = at + 1_000 + random() * 3_000;
  spoken.push({ startMs: at, endMs });
  at = endMs + 500 + random() * 5_500;
}

function hear(sync, fromMs, toMs) {
  for (let ms = fromMs; ms < toMs; ms += 50) {
    const isSpeech = spoken.some((line) => ms >= line.startMs && ms <= line.endMs);
    sync.add(ms + 25, (isSpeech ? -25 : -40) + random() * 12);
  }
}

const file = (offsetMs, scale = 1) =>
  spoken.map((line) => ({ startMs: (line.startMs - offsetMs) / scale, endMs: (line.endMs - offsetMs) / scale }));

function syncWith(lines, offsetMs = 0) {
  const sync = createSpeechSync();
  hear(sync, 300_000, 460_000);
  assert.equal(sync.align(lines, offsetMs, 1), null, 'one estimate is not enough');
  hear(sync, 460_000, 480_000);
  return sync.align(lines, offsetMs, 1);
}

const near = (actual, expected, tolerance = 100) =>
  assert.ok(Math.abs(actual - expected) <= tolerance, `${actual} instead of ${expected}`);

describe('speech sync', () => {
  it('finds how far the subtitle is off', () => {
    for (const offset of [700, -1_800, 14_000]) {
      const timing = syncWith(file(offset));
      near(timing.offsetMs, offset);
      assert.equal(timing.fpsScale, 1);
    }
  });

  it('searches around the timing in use', () => {
    near(syncWith(file(50_000), 45_000).offsetMs, 50_000);
  });

  it('recognizes a subtitle made for another frame rate', () => {
    const timing = syncWith(file(300, 25 / 23.976));
    assert.equal(timing.fpsScale, 25 / 23.976);
    near(timing.offsetMs, 300, 150);
  });

  it('stays silent before enough sound, for a foreign subtitle and for silence', () => {
    const early = createSpeechSync();
    hear(early, 0, 100_000);
    assert.equal(early.align(spoken, 0, 1), null);

    const other = randomFrom(99);
    const foreign = Array.from({ length: 200 }, (_, i) => ({
      startMs: i * 6_000 + other() * 3_000,
      endMs: i * 6_000 + 3_000 + other() * 2_000,
    }));
    assert.equal(syncWith(foreign), null);

    const silent = createSpeechSync();
    for (let ms = 0; ms < 200_000; ms += 50) silent.add(ms, -70);
    assert.equal(silent.align(spoken, 0, 1), null);
  });

  it('needs new sound for the second estimate', () => {
    const sync = createSpeechSync();
    const lines = file(700);
    hear(sync, 300_000, 460_000);
    assert.equal(sync.align(lines, 0, 1), null);
    assert.equal(sync.align(lines, 0, 1), null);
    hear(sync, 460_000, 480_000);
    near(sync.align(lines, 0, 1).offsetMs, 700);
  });
});
