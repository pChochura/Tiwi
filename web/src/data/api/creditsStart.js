import { dialogueRanges } from './introMemory.js';
import { IntroSource } from './introSegments.js';
import { getLastDialogueEndMs } from './subtitleTimeline.js';

/**
 * The one place that decides where the end credits start. The result is a fixed time, never a question
 * about the line spoken right now, so nothing that depends on it can flicker between subtitles. The
 * Kotlin twin lives in core/data/.../data/intro/CreditsStart.kt; keep both in lockstep.
 */

/** Credits starting earlier than this before the last spoken line are not trusted (wrong release or bad data). */
export const TRUST_MARGIN_MS = 120_000;
/** TheIntroDB is matched to the runtime; from this confidence on several viewers agreed (one alone gives 0.6). */
export const AGREED_CONFIDENCE = 0.65;
/** A reported start may move this far to let the last lines before the credits finish. */
export const ALIGN_TOLERANCE_MS = 15_000;
const QUIET_MS = 10_000;

const MOVIE_DIALOGUE_DELAY_MS = 2_000;
const MOVIE_FALLBACK_REMAINING_MS = 120_000;
const MOVIE_FALLBACK_FRACTION = 0.96;

/** End of the lines running at [startMs] when a quiet stretch follows soon, otherwise [startMs]. */
function afterLastLines(startMs, ranges) {
  let quietFrom = startMs;
  for (const [start, end] of ranges) {
    if (end <= quietFrom) continue;
    if (start >= quietFrom + QUIET_MS) break;
    quietFrom = end;
    if (quietFrom - startMs > ALIGN_TOLERANCE_MS) return startMs;
  }
  return quietFrom;
}

/**
 * The credits start reported by a service, adjusted to the playing stream, or null when it cannot be
 * believed. Lines after an agreed start are lyrics or a post-credits scene, so they do not refute it.
 */
export function resolveCreditsStart(credits, timeline, durationMs) {
  const reported = credits?.startMs;
  if (!Number.isFinite(reported) || reported <= 0 || reported >= durationMs - 1000) return null;
  const lastDialogueEndMs = getLastDialogueEndMs(timeline, durationMs);
  if (lastDialogueEndMs == null) return reported;
  const startMs = afterLastLines(reported, dialogueRanges(timeline));
  const isAgreed = credits.source === IntroSource.THE_INTRO_DB && (credits.confidence ?? 0) >= AGREED_CONFIDENCE;
  if (!isAgreed && startMs < lastDialogueEndMs - TRUST_MARGIN_MS) return null;
  return Math.min(startMs, durationMs - 1000);
}

/**
 * When the recommendations replace the credits of a title without a next episode. `creditsStartMs` is the
 * result of [resolveCreditsStart].
 */
export function recommendationsStartMs({ creditsStartMs, timeline, durationMs }) {
  if (creditsStartMs != null) return creditsStartMs;
  const lastDialogueEndMs = getLastDialogueEndMs(timeline, durationMs);
  if (lastDialogueEndMs != null) return Math.min(durationMs - 1000, lastDialogueEndMs + MOVIE_DIALOGUE_DELAY_MS);
  return Math.max(
    durationMs / 2,
    Math.min(durationMs - MOVIE_FALLBACK_REMAINING_MS, durationMs * MOVIE_FALLBACK_FRACTION),
  );
}
