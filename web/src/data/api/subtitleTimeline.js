export function createSubtitleTimeline(cues = [], offsetMs = 0, fpsScale = 1.0) {
  return {
    cues,
    offsetMs,
    fpsScale,
  };
}

export function activeCuesAt(timeline, positionMs) {
  if (!timeline || !Array.isArray(timeline.cues) || timeline.cues.length === 0) {
    return [];
  }
  const scale = Math.max(0.001, timeline.fpsScale || 1.0);
  const targetCueTime = Math.trunc((positionMs - (timeline.offsetMs || 0)) / scale);
  return timeline.cues.filter(
    (cue) => targetCueTime >= cue.startMs && targetCueTime <= cue.endMs,
  );
}

const METADATA_OR_CREDITS_REGEX =
  /(?:napisy|tłumaczenie|tlumaczenie|synchro|korekta|redakcja|wersja\s+polska|dystrybucja|transkrypcja|dialogi|opensubtitles|subtitles\s+by|translated\s+by|sync(?:ed)?\s+by|ripped\s+by|encoded\s+by|created\s+by|addic7ed|podnapisi|yify|hatak|grupahatak|animesub|tvseries|dvdrip|web-dl|bluray|x264|x265|1080p|720p|https?:\/\/|www\.|\.com|\.org|\.pl|\.net)/i;

export function isDialogueCue(cue) {
  if (!cue || !cue.text) return false;
  const clean = String(cue.text)
    .replace(/<[^>]+>/g, '')
    .replace(/\{[^}]+\}/g, '')
    .replace(/[[(][^)\]]*[)\]]/g, '')
    .replace(/[♪♫#*]/g, '')
    .trim();
  if (!clean) return false;
  return !METADATA_OR_CREDITS_REGEX.test(cue.text);
}

export function getLastDialogueEndMs(timeline, durationMs) {
  if (!timeline || !Array.isArray(timeline.cues) || timeline.cues.length === 0 || durationMs <= 30000) {
    return null;
  }
  const cues = timeline.cues;
  let lastCue = null;
  for (let i = cues.length - 1; i >= 0; i--) {
    if (isDialogueCue(cues[i])) {
      lastCue = cues[i];
      break;
    }
  }
  if (!lastCue) return null;

  const scale = Math.max(0.001, timeline.fpsScale || 1.0);
  const effectiveEndMs = Math.trunc(lastCue.endMs * scale) + (timeline.offsetMs || 0);

  const minWindow = durationMs * 0.70;
  if (effectiveEndMs < minWindow || effectiveEndMs > durationMs) {
    return null;
  }

  return effectiveEndMs;
}

export function detectDialogueEndMs(timeline, durationMs) {
  const effectiveEndMs = getLastDialogueEndMs(timeline, durationMs);
  if (effectiveEndMs == null || effectiveEndMs > durationMs * 0.995) {
    return null;
  }
  return Math.min(durationMs - 1000, effectiveEndMs + 2000);
}

export function hasSpokenDialogueAt(timeline, positionMs) {
  const active = activeCuesAt(timeline, positionMs);
  return active.some(isDialogueCue);
}

export function cleanDisplayCueText(rawText) {
  if (!rawText) return '';
  return String(rawText)
    .replace(/\{[^}]+\}/g, '')
    .replace(/<br\s*\/?>/gi, '\n')
    .replace(/<[^>]+>/g, '')
    .replace(/&amp;/gi, '&')
    .replace(/&lt;/gi, '<')
    .replace(/&gt;/gi, '>')
    .replace(/&quot;/gi, '"')
    .replace(/&#39;|&apos;/gi, "'")
    .replace(/&nbsp;/gi, ' ')
    .trim();
}

/**
 * Timeline that drives the next-episode button: the selected subtitle wins, then the silently loaded
 * timing-only one (never displayed), otherwise null (old before-the-end fallback).
 */
export function resolveNextEpisodeTimeline(selectedTimeline, timingTimeline) {
  if (selectedTimeline && Array.isArray(selectedTimeline.cues) && selectedTimeline.cues.length > 0) {
    return selectedTimeline;
  }
  return timingTimeline || null;
}

export const NextEpisodeStage = Object.freeze({ HIDDEN: 'hidden', INITIAL: 'initial', SECONDARY: 'secondary' });

/** An API credits start earlier than this before the last spoken line is not trusted (wrong release or bad data). */
export const CREDITS_TRUST_MARGIN_MS = 120_000;
/** The next-episode button appears this long before the credits start reported by a service. */
export const CREDITS_SHOW_LEAD_MS = 5_000;

/** Whether a service's credits start can be believed for this stream. */
export function isCreditsStartTrusted(creditsStartMs, durationMs, lastDialogueEndMs = null) {
  return (
    Number.isFinite(creditsStartMs) &&
    creditsStartMs > 0 &&
    creditsStartMs < durationMs - 1000 &&
    (lastDialogueEndMs == null || creditsStartMs >= lastDialogueEndMs - CREDITS_TRUST_MARGIN_MS)
  );
}

/**
 * Which next-episode phase is active. When a service knows where the credits start, the initial phase
 * begins right there and the secondary one `secondaryDelaySec - initialDelaySec` later. Otherwise, with a
 * usable timeline, the phases start `initialDelaySec` and `secondaryDelaySec` after the last spoken line,
 * and without one 90s / 30s before the end.
 */
export function computeNextEpisodeStage({
  timeline,
  durationMs,
  positionMs,
  initialDelaySec,
  secondaryDelaySec,
  creditsStartMs = null,
}) {
  if (durationMs <= 10_000) return NextEpisodeStage.HIDDEN;
  const lastDialogueEndMs = timeline ? getLastDialogueEndMs(timeline, durationMs) : null;

  if (isCreditsStartTrusted(creditsStartMs, durationMs, lastDialogueEndMs)) {
    const initialThreshold = Math.max(0, Math.min(durationMs - 1000, creditsStartMs) - CREDITS_SHOW_LEAD_MS);
    const secondaryThreshold = Math.max(
      0,
      Math.min(
        durationMs - 2000,
        creditsStartMs + Math.max(0, secondaryDelaySec - initialDelaySec) * 1000,
      ) - CREDITS_SHOW_LEAD_MS,
    );
    if (positionMs >= secondaryThreshold) return NextEpisodeStage.SECONDARY;
    if (positionMs >= initialThreshold) return NextEpisodeStage.INITIAL;
    return NextEpisodeStage.HIDDEN;
  }

  if (timeline && hasSpokenDialogueAt(timeline, positionMs)) return NextEpisodeStage.HIDDEN;

  let isSecondary;
  let isInitial;
  if (lastDialogueEndMs != null) {
    const secondaryThreshold = Math.min(durationMs - 2000, lastDialogueEndMs + secondaryDelaySec * 1000);
    const initialThreshold = Math.min(durationMs - 1000, lastDialogueEndMs + initialDelaySec * 1000);
    isSecondary = positionMs >= secondaryThreshold;
    isInitial = positionMs >= initialThreshold;
  } else {
    const remainingMs = Math.max(0, durationMs - positionMs);
    isSecondary = remainingMs <= Math.min(30_000, durationMs / 2);
    isInitial = remainingMs <= Math.min(90_000, durationMs / 2);
  }
  if (isSecondary) return NextEpisodeStage.SECONDARY;
  if (isInitial) return NextEpisodeStage.INITIAL;
  return NextEpisodeStage.HIDDEN;
}
