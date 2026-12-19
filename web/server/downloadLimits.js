// Per-user limits for proxied offline downloads (requests flagged with download=1).
// Counters live in memory and reset on restart, which is enough for a self-hosted server.

const DAY_MS = 24 * 60 * 60 * 1000;
const GB = 1024 ** 3;

function readNumber(value, fallback) {
  const n = Number(value);
  return Number.isFinite(n) && n >= 0 ? n : fallback;
}

export function downloadLimitsFromEnv(env = process.env) {
  return {
    enabled: String(env.DOWNLOADS_ENABLED ?? 'true').toLowerCase() !== 'false',
    maxConcurrent: readNumber(env.DOWNLOAD_MAX_CONCURRENT, 6),
    dailyBytes: readNumber(env.DOWNLOAD_DAILY_BYTES_CAP, 50 * GB),
  };
}

/**
 * Rolling 24 h byte budget kept as hourly buckets, plus a cap on simultaneous requests.
 * `dailyBytes = 0` disables the byte cap, `maxConcurrent = 0` the request cap.
 */
export function createDownloadLimiter({ maxConcurrent = 6, dailyBytes = 50 * GB, now = () => Date.now() } = {}) {
  const users = new Map(); // key -> { active, buckets: Map(hourStart -> bytes) }

  function entry(key) {
    let e = users.get(key);
    if (!e) {
      e = { active: 0, buckets: new Map() };
      users.set(key, e);
    }
    return e;
  }

  function prune(e, t) {
    for (const hour of e.buckets.keys()) {
      if (hour + DAY_MS <= t) e.buckets.delete(hour);
    }
  }

  function usedBytes(key) {
    const e = users.get(key);
    if (!e) return 0;
    prune(e, now());
    let sum = 0;
    for (const v of e.buckets.values()) sum += v;
    return sum;
  }

  /** Seconds until the oldest bucket leaves the window: when budget frees up again. */
  function secondsUntilBudget(e, t) {
    let oldest = Infinity;
    for (const hour of e.buckets.keys()) oldest = Math.min(oldest, hour);
    return Number.isFinite(oldest) ? Math.max(60, Math.ceil((oldest + DAY_MS - t) / 1000)) : 3600;
  }

  return {
    /** @returns {{ ok: true, release: () => void, addBytes: (n:number) => void } | { ok: false, reason: string, retryAfterSec: number }} */
    acquire(key) {
      const t = now();
      const e = entry(key);
      prune(e, t);
      if (maxConcurrent > 0 && e.active >= maxConcurrent) {
        return { ok: false, reason: 'concurrency', retryAfterSec: 5 };
      }
      if (dailyBytes > 0 && usedBytes(key) >= dailyBytes) {
        return { ok: false, reason: 'daily_cap', retryAfterSec: secondsUntilBudget(e, t) };
      }
      e.active += 1;
      let released = false;
      return {
        ok: true,
        release() {
          if (released) return;
          released = true;
          e.active = Math.max(0, e.active - 1);
        },
        addBytes(n) {
          if (!(n > 0)) return;
          const hour = Math.floor(now() / 3_600_000) * 3_600_000;
          e.buckets.set(hour, (e.buckets.get(hour) || 0) + n);
        },
      };
    },
    usedBytes,
    activeCount: (key) => users.get(key)?.active || 0,
  };
}

/** Who a download is billed to: the signed-in user, else the client address. */
export function downloadUserKey(req) {
  if (req?.authUser) return `user:${req.authUser}`;
  const forwarded = String(req?.headers?.['x-forwarded-for'] || '').split(',')[0].trim();
  return `ip:${forwarded || req?.socket?.remoteAddress || 'unknown'}`;
}
