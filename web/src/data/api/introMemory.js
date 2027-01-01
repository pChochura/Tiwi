import { isDialogueCue } from './subtitleTimeline.js';
import { IntroSource, MAX_INTRO_MS, MIN_INTRO_MS } from './introSegments.js';

/**
 * Fallback for episodes no service knows: remember the jump the user made to skip an intro and offer
 * the same jump near the same timestamp in the next episodes. The Kotlin twin lives in
 * core/data/.../data/intro/IntroMemory.kt; keep both in lockstep.
 */
export const LEARN_MIN_JUMP_MS = 15_000;
export const LEARN_MAX_JUMP_MS = 180_000;
/** The intro must have started in the first part of the episode, never near the credits. */
export const LEARN_MAX_START_FRACTION = 0.5;
export const MAX_LEARNED_MISSES = 2;
export const SHOW_LEAD_MS = 10_000;
/** The skip button appears this long before an intro reported by a service or snapped to subtitles. */
export const SERVICE_SHOW_LEAD_MS = 5_000;
export const SNAP_LENGTH_TOLERANCE_MS = 10_000;
export const SNAP_END_LEAD_MS = 500;
const MIN_TOLERANCE_MS = 45_000;
const MAX_TOLERANCE_MS = 120_000;
const TOLERANCE_FRACTION = 0.15;
const MIN_SNAP_FRACTION = 0.6;
export const ALIGN_EDGE_TOLERANCE_MS = 8_000;

/** A forward seek that looks like skipping an intro: 15 s to 3 min, starting in the first half. */
export function isIntroSeekCandidate({ fromMs, toMs, durationMs }) {
  if (![fromMs, toMs].every(Number.isFinite)) return false;
  const jump = toMs - fromMs;
  if (jump < LEARN_MIN_JUMP_MS || jump > LEARN_MAX_JUMP_MS) return false;
  if (fromMs < 0) return false;
  if (durationMs > 0 && fromMs > durationMs * LEARN_MAX_START_FRACTION) return false;
  return true;
}

/** How far the intro may drift from the remembered start: 45 s, or 15% of the start, at most 2 min. */
export function learnedToleranceMs(startMs) {
  return Math.min(MAX_TOLERANCE_MS, Math.max(MIN_TOLERANCE_MS, Math.round(startMs * TOLERANCE_FRACTION)));
}

export function createLearnedEntry({ fromMs, toMs, now = Date.now() }) {
  return {
    startMs: Math.max(0, Math.round(fromMs)),
    durationMs: Math.round(toMs - fromMs),
    misses: 0,
    confirmed: false,
    updatedAt: now,
  };
}

/** Whether a seek is close enough to a remembered entry to count as a correction of it. */
export function isNearLearnedEntry(entry, fromMs) {
  return Boolean(entry) && Math.abs(fromMs - entry.startMs) <= learnedToleranceMs(entry.startMs);
}

function effectiveCueRange(timeline, cue) {
  const scale = Math.max(0.001, timeline.fpsScale || 1.0);
  const offset = timeline.offsetMs || 0;
  return [Math.trunc(cue.startMs * scale) + offset, Math.trunc(cue.endMs * scale) + offset];
}

/** Spoken lines as sorted `[start, end]` pairs in effective playback time. */
export function dialogueRanges(timeline) {
  if (!timeline || !Array.isArray(timeline.cues)) return [];
  return timeline.cues
    .filter(isDialogueCue)
    .map((cue) => effectiveCueRange(timeline, cue))
    .sort((a, b) => a[0] - b[0]);
}

/** Stretches between spoken lines (and before the first one), in effective playback time. */
export function dialogueGaps(timeline) {
  const gaps = [];
  let previousEnd = 0;
  for (const [start, end] of dialogueRanges(timeline)) {
    if (start > previousEnd) gaps.push([previousEnd, start]);
    previousEnd = Math.max(previousEnd, end);
  }
  return gaps;
}

/**
 * Looks for a stretch without spoken lines (music over the title sequence) that starts near the
 * remembered start and is about as long as the remembered duration. Returns its bounds or null.
 */
export function snapToSubtitleGap(timeline, entry) {
  const tolerance = learnedToleranceMs(entry.startMs);
  let best = null;
  for (const [gapStart, gapEnd] of dialogueGaps(timeline)) {
    const length = gapEnd - gapStart;
    if (length < entry.durationMs * MIN_SNAP_FRACTION) continue;
    if (Math.abs(gapStart - entry.startMs) > tolerance) continue;
    const lengthError = Math.abs(length - entry.durationMs);
    if (lengthError > SNAP_LENGTH_TOLERANCE_MS) continue;
    if (!best || lengthError < best.lengthError) {
      best = { startMs: gapStart, endMs: gapEnd - SNAP_END_LEAD_MS, lengthError };
    }
  }
  return best ? { startMs: best.startMs, endMs: best.endMs } : null;
}

/**
 * Aligns a service timestamp to the playing stream. The (already aligned) subtitle timeline is the
 * reference: nobody speaks during the intro, so when the segment runs up to 8 s into the lines next to the
 * matching gap, the whole segment moves into the gap. A segment that already fits is left alone: silence
 * around the intro belongs to the scenes, not to the intro.
 */
export function alignSegmentToSubtitles(segment, timeline) {
  if (!segment) return segment;
  const length = segment.endMs - segment.startMs;
  let best = null;
  for (const [gapStart, gapEnd] of dialogueGaps(timeline)) {
    if (gapEnd - gapStart < length * MIN_SNAP_FRACTION) continue;
    const overlap = Math.min(gapEnd, segment.endMs) - Math.max(gapStart, segment.startMs);
    if (overlap < length * MIN_SNAP_FRACTION) continue;
    if (!best || overlap > best.overlap) best = { gapStart, gapEnd, overlap };
  }
  if (!best) return segment;
  const gapStartMs = best.gapStart;
  const gapEndMs = best.gapEnd - SNAP_END_LEAD_MS;
  const early = gapStartMs - segment.startMs;
  const late = segment.endMs - gapEndMs;
  let { startMs, endMs } = segment;
  if (early > 0 && early <= ALIGN_EDGE_TOLERANCE_MS) {
    startMs = gapStartMs;
    if (late <= 0) endMs = Math.min(segment.endMs + early, gapEndMs);
  }
  if (late > 0 && late <= ALIGN_EDGE_TOLERANCE_MS) {
    endMs = gapEndMs;
    if (early <= 0) startMs = Math.max(segment.startMs - late, gapStartMs);
  }
  if (endMs - startMs < MIN_INTRO_MS) return segment;
  if (startMs === segment.startMs && endMs === segment.endMs) return segment;
  return { ...segment, startMs, endMs, aligned: true };
}

/**
 * Turns a remembered entry into the segment to offer in this episode. With a subtitle timeline the
 * bounds snap to the matching gap; otherwise the raw remembered jump is used and the button only
 * appears shortly before the remembered start.
 */
export function resolveLearnedSegment(entry, timeline, durationMs = 0) {
  if (!entry || entry.durationMs < MIN_INTRO_MS || entry.durationMs > MAX_INTRO_MS) return null;
  const snapped = snapToSubtitleGap(timeline, entry);
  const startMs = snapped ? snapped.startMs : entry.startMs;
  const endMs = snapped ? snapped.endMs : entry.startMs + entry.durationMs;
  if (durationMs > 0 && endMs > durationMs) return null;
  return {
    startMs,
    endMs,
    source: IntroSource.LEARNED,
    snapped: Boolean(snapped),
    confidence: null,
  };
}

/** Whether the skip button is shown at [positionMs] for [segment]. */
export function isIntroButtonVisible(segment, positionMs) {
  if (!segment) return false;
  const lead = segment.source === IntroSource.LEARNED && !segment.snapped ? SHOW_LEAD_MS : SERVICE_SHOW_LEAD_MS;
  return positionMs >= segment.startMs - lead && positionMs < segment.endMs - 2_000;
}

/** Entry after the user ignored the prompt; null once it has been ignored too often. */
export function registerLearnedMiss(entry) {
  if (!entry) return null;
  const misses = (entry.misses || 0) + 1;
  return misses >= MAX_LEARNED_MISSES ? null : { ...entry, misses };
}

export function registerLearnedAccept(entry, now = Date.now()) {
  if (!entry) return null;
  return { ...entry, misses: 0, confirmed: true, updatedAt: now };
}

/** The entry for [season], or the most recently used entry of another season of the same show. */
export function pickLearnedEntry(showEntries, season) {
  if (!showEntries || typeof showEntries !== 'object') return null;
  const own = showEntries[String(season)];
  if (own) return own;
  const others = Object.values(showEntries).filter((e) => e && typeof e === 'object');
  if (others.length === 0) return null;
  return others.sort((a, b) => (b.updatedAt || 0) - (a.updatedAt || 0))[0];
}
