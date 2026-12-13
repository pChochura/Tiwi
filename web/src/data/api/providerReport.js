import { dropProviderFromCache } from './streamApiClient.js';

// Reports a stream that does not play so the server can disable failing providers.
// Fire and forget: never awaited on the playback path, no retries, errors are swallowed.

const REPORT_ENDPOINT = '/api/providers/report';
const reported = new Set();
const disabledListeners = new Set();

export function reportKey(provider, url) {
  return `${provider}\n${url}`;
}

export function canReportSource(source) {
  return Boolean(source?.reportProvider && source?.reportUrl);
}

export function subscribeProviderDisabled(listener) {
  disabledListeners.add(listener);
  return () => disabledListeners.delete(listener);
}

function isOffline() {
  return typeof navigator !== 'undefined' && navigator.onLine === false;
}

/**
 * Reports `source` once per session. Resolves with { sent } and never rejects.
 * With `skipWhenOffline` (automatic reports) nothing is sent or remembered while the browser is offline.
 */
export async function reportBrokenStream(source, { skipWhenOffline = false, fetchImpl = globalThis.fetch } = {}) {
  if (!canReportSource(source)) return { sent: false };
  if (skipWhenOffline && isOffline()) return { sent: false };
  const key = reportKey(source.reportProvider, source.reportUrl);
  if (reported.has(key)) return { sent: false, duplicate: true };
  reported.add(key);
  try {
    const res = await fetchImpl(REPORT_ENDPOINT, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        provider: source.reportProvider,
        url: source.reportUrl,
        timestamp: new Date().toISOString(),
      }),
    });
    if (res?.ok) {
      const body = await res.json().catch(() => null);
      if (body?.disabled) {
        dropProviderFromCache(source.reportProvider);
        for (const listener of disabledListeners) {
          try {
            listener(source.reportProvider);
          } catch {
            // ignore listener errors
          }
        }
      }
    }
  } catch {
    // network errors are ignored on purpose
  }
  return { sent: true };
}

export function resetReportedForTests() {
  reported.clear();
}
