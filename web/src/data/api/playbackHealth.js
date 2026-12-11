// Decides when the active source is too slow to keep. Mirrors PlaybackHealthTracker.kt.
// Seeks are ignored because the buffering they cause is not the source's fault.
export const LOAD_TIMEOUT_MS = 10_000;
export const SLOW_HOST_LOAD_TIMEOUT_MS = 40_000;
export const STALL_TIMEOUT_MS = 12_000;
export const REBUFFER_WINDOW_MS = 60_000;
export const REBUFFER_LIMIT = 3;
const SEEK_GRACE_MS = 3_000;
const COOLDOWN_MS = 30_000;
const SLOW_START_HOSTS = ['googleusercontent.com', 'pixeldrain.', 'cloudflarestorage.com', 'r2.dev'];

// Direct multi-gigabyte files (4KHDHub, Pixeldrain, R2) need much longer than HLS to reach the
// first frame. Mirrors loadTimeoutFor in PlaybackHealthMonitor.kt.
export function loadTimeoutFor(url) {
  const lower = String(url || '').toLowerCase();
  let host = '';
  try {
    host = new URL(lower).hostname;
  } catch {
    // not an absolute URL
  }
  const slow = SLOW_START_HOSTS.some((h) => host.includes(h)) || lower.split('?')[0].endsWith('.mkv');
  return slow ? SLOW_HOST_LOAD_TIMEOUT_MS : LOAD_TIMEOUT_MS;
}

export const HealthVerdict = Object.freeze({
  OK: 'ok',
  LOAD_TIMEOUT: 'load_timeout',
  UNHEALTHY: 'unhealthy',
});

export function createPlaybackHealthTracker(startedAt, loadTimeoutMs = LOAD_TIMEOUT_MS) {
  let hasPlayed = false;
  let loadStartedAt = null;
  let bufferingSince = null;
  let lastSeekAt = -Infinity;
  let rebuffers = [];
  let quietUntil = -Infinity;

  return {
    // The load clock restarts when the browser actually begins loading the media.
    onLoadStart(now) {
      if (!hasPlayed && loadStartedAt === null) loadStartedAt = now;
    },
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
        if (now - (loadStartedAt ?? startedAt) > loadTimeoutMs) {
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
