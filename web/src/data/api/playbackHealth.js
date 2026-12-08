// Decides when the active source is too slow to keep. Mirrors PlaybackHealthTracker.kt.
// Seeks are ignored because the buffering they cause is not the source's fault.
export const LOAD_TIMEOUT_MS = 10_000;
export const STALL_TIMEOUT_MS = 12_000;
export const REBUFFER_WINDOW_MS = 60_000;
export const REBUFFER_LIMIT = 3;
const SEEK_GRACE_MS = 3_000;
const COOLDOWN_MS = 30_000;

export const HealthVerdict = Object.freeze({
  OK: 'ok',
  LOAD_TIMEOUT: 'load_timeout',
  UNHEALTHY: 'unhealthy',
});

export function createPlaybackHealthTracker(startedAt) {
  let hasPlayed = false;
  let bufferingSince = null;
  let lastSeekAt = -Infinity;
  let rebuffers = [];
  let quietUntil = -Infinity;

  return {
    onReady() {
      hasPlayed = true;
      bufferingSince = null;
    },
    onSeek(now) {
      lastSeekAt = now;
      bufferingSince = null;
    },
    onBuffering(now, isPlaying) {
      if (hasPlayed && isPlaying && bufferingSince === null && now - lastSeekAt > SEEK_GRACE_MS) {
        bufferingSince = now;
        rebuffers.push(now);
      }
    },
    evaluate(now) {
      if (now < quietUntil) return HealthVerdict.OK;
      if (!hasPlayed) {
        if (now - startedAt > LOAD_TIMEOUT_MS) {
          quietUntil = now + COOLDOWN_MS;
          return HealthVerdict.LOAD_TIMEOUT;
        }
        return HealthVerdict.OK;
      }
      rebuffers = rebuffers.filter((at) => now - at <= REBUFFER_WINDOW_MS);
      const stalled = bufferingSince !== null && now - bufferingSince > STALL_TIMEOUT_MS;
      if (stalled || rebuffers.length >= REBUFFER_LIMIT) {
        rebuffers = [];
        bufferingSince = null;
        quietUntil = now + COOLDOWN_MS;
        return HealthVerdict.UNHEALTHY;
      }
      return HealthVerdict.OK;
    },
  };
}
