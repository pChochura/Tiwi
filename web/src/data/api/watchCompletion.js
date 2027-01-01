import { getLastDialogueEndMs } from './subtitleTimeline.js';

/**
 * Decides whether the viewer has finished an episode or movie when playback is saved. The Kotlin twin
 * lives in core/data/.../data/intro/WatchCompletion.kt; keep both in lockstep.
 *
 * In order of preference:
 *   1. the credits start reported by the services: finished from 30 s before the credits;
 *   2. the end of the last spoken subtitle line: finished from 30 s before it;
 *   3. the plain share of the runtime (95%).
 * Within 15 s of the end the video always counts as finished.
 */
export const FINISH_PROXIMITY_MS = 30_000;
export const END_REACHED_MS = 15_000;
export const FALLBACK_FINISH_FRACTION = 0.95;

export const FinishBasis = Object.freeze({
  END: 'end',
  CREDITS: 'credits',
  DIALOGUE: 'dialogue',
  PERCENTAGE: 'percentage',
});

/**
 * `creditsStartMs` is the result of resolveCreditsStart (creditsStart.js).
 *
 * @returns {{ finished: boolean, basis: string } | null} null when the runtime is unknown.
 */
export function resolvePlaybackFinished({ positionMs, durationMs, creditsStartMs = null, timeline = null }) {
  if (!(durationMs > 0) || !Number.isFinite(positionMs)) return null;
  if (positionMs >= durationMs - END_REACHED_MS) return { finished: true, basis: FinishBasis.END };

  if (creditsStartMs != null) {
    return { finished: positionMs >= creditsStartMs - FINISH_PROXIMITY_MS, basis: FinishBasis.CREDITS };
  }
  const lastDialogueEndMs = timeline ? getLastDialogueEndMs(timeline, durationMs) : null;
  if (lastDialogueEndMs != null) {
    return { finished: positionMs >= lastDialogueEndMs - FINISH_PROXIMITY_MS, basis: FinishBasis.DIALOGUE };
  }
  return {
    finished: positionMs / durationMs >= FALLBACK_FINISH_FRACTION,
    basis: FinishBasis.PERCENTAGE,
  };
}
