// What the engine does after a failed request. Pure, so retries are predictable and testable.

export const MAX_NETWORK_RETRIES = 5;

export const FailureAction = {
  RETRY: 'retry',
  WAIT: 'wait',
  NEEDS_SOURCE: 'needs_source',
  PAUSE: 'pause',
  FAIL: 'fail',
};

export function backoffMs(attempt) {
  return Math.min(5 * 60_000, 2000 * 2 ** Math.max(0, attempt));
}

/**
 * @param failure { status?, code?, name?, retryAfterSec? }
 * @returns { action, code, delayMs? }
 */
export function decideOnFailure(failure, { attempt = 0, online = true } = {}) {
  const status = Number(failure?.status) || 0;
  const name = failure?.name || '';
  const code = failure?.code || '';

  if (name === 'QuotaExceededError' || code === 'quota') return { action: FailureAction.PAUSE, code: 'quota' };
  if (!online) return { action: FailureAction.PAUSE, code: 'offline' };
  if (code === 'disabled') return { action: FailureAction.FAIL, code: 'disabled' };
  if (code === 'size_changed') return { action: FailureAction.NEEDS_SOURCE, code };
  if (status === 429) {
    const delayMs = Math.max(5000, (Number(failure.retryAfterSec) || 30) * 1000);
    return { action: FailureAction.WAIT, code: code === 'daily_cap' ? 'server_cap' : 'rate_limited', delayMs };
  }
  if (status === 401 || status === 403 || status === 404 || status === 410 || status === 451) {
    return { action: FailureAction.NEEDS_SOURCE, code: 'link_expired' };
  }
  if (status === 416) return { action: FailureAction.NEEDS_SOURCE, code: 'size_changed' };
  if (code === 'unsupported') return { action: FailureAction.FAIL, code: 'unsupported' };
  if (attempt >= MAX_NETWORK_RETRIES) return { action: FailureAction.FAIL, code: status ? `http_${status}` : 'network' };
  return { action: FailureAction.RETRY, code: status ? `http_${status}` : 'network', delayMs: backoffMs(attempt) };
}
