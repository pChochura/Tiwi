import { useSyncExternalStore } from 'react';

// Connectivity as the app experiences it. `navigator.onLine` only says whether a network interface
// is up, so a failed request triggers a probe of the server before the app goes offline.

export const PROBE_TIMEOUT_MS = 3000;
export const OFFLINE_RECHECK_MS = 15000;
export const FAILURE_PROBE_COOLDOWN_MS = 5000;

export function createConnectivity({
  probe,
  initialOnline = true,
  now = () => Date.now(),
  setTimer = (fn, ms) => setTimeout(fn, ms),
  clearTimer = (id) => clearTimeout(id),
} = {}) {
  let online = initialOnline;
  let lastFailureProbeAt = -Infinity;
  let recheckTimer = null;
  const listeners = new Set();
  const reconnectListeners = new Set();

  const emit = () => listeners.forEach((l) => l());

  function stopRecheck() {
    if (recheckTimer !== null) {
      clearTimer(recheckTimer);
      recheckTimer = null;
    }
  }

  function setOnline(next) {
    if (next === online) return;
    online = next;
    if (online) {
      stopRecheck();
      reconnectListeners.forEach((l) => l());
    } else if (recheckTimer === null) {
      scheduleRecheck();
    }
    emit();
  }

  function scheduleRecheck() {
    recheckTimer = setTimer(async () => {
      recheckTimer = null;
      await check();
      if (!online && recheckTimer === null) scheduleRecheck();
    }, OFFLINE_RECHECK_MS);
  }

  async function check() {
    let reachable = false;
    try {
      reachable = Boolean(await probe());
    } catch {
      reachable = false;
    }
    setOnline(reachable);
    return reachable;
  }

  if (!online) scheduleRecheck();

  return {
    isOnline: () => online,
    subscribe(listener) {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    onReconnect(listener) {
      reconnectListeners.add(listener);
      return () => reconnectListeners.delete(listener);
    },
    check,
    /** Browser said the interface went down. Trusted at once. */
    markOffline() {
      setOnline(false);
    },
    /** Browser says the interface is back: verify before trusting it. */
    browserOnline() {
      return check();
    },
    /** A request failed with a network error. Probes at most once per cooldown. */
    reportNetworkFailure() {
      if (!online) return Promise.resolve(false);
      const t = now();
      if (t - lastFailureProbeAt < FAILURE_PROBE_COOLDOWN_MS) return Promise.resolve(true);
      lastFailureProbeAt = t;
      return check();
    },
    /** Any successful network response proves we are online. */
    reportNetworkSuccess() {
      if (!online) setOnline(true);
    },
    dispose: stopRecheck,
  };
}

async function probeServer() {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), PROBE_TIMEOUT_MS);
  try {
    // Any HTTP answer (even 401) proves the server is reachable
    await fetch(`/health?t=${Date.now()}`, { cache: 'no-store', signal: controller.signal });
    return true;
  } catch {
    return false;
  } finally {
    clearTimeout(timer);
  }
}

export const connectivity = createConnectivity({
  probe: probeServer,
  initialOnline: typeof navigator === 'undefined' || navigator.onLine !== false,
});

if (typeof window !== 'undefined' && typeof window.addEventListener === 'function') {
  window.addEventListener('offline', () => connectivity.markOffline());
  window.addEventListener('online', () => connectivity.browserOnline());
}

export function isOffline() {
  return !connectivity.isOnline();
}

export function useOnlineStatus() {
  return useSyncExternalStore(connectivity.subscribe, connectivity.isOnline, () => true);
}
