// Page side of the service worker: registration and the few messages the worker understands.

export function registerServiceWorker() {
  if (typeof navigator === 'undefined' || !('serviceWorker' in navigator)) return;
  window.addEventListener('load', () => {
    navigator.serviceWorker.register('/sw.js').catch(() => {});
  });
}

function postToWorker(message) {
  try {
    if (typeof navigator === 'undefined' || !navigator.serviceWorker) return;
    navigator.serviceWorker.controller?.postMessage(message);
  } catch {
    // no worker, nothing to tell
  }
}

/** Logout: the cached index.html and env.js must not outlive the session. */
export function clearSessionShell() {
  postToWorker({ type: 'CLEAR_SESSION_SHELL' });
}

/** Login: store a fresh copy of the user specific shell files. */
export function refreshShell() {
  postToWorker({ type: 'REFRESH_SHELL' });
}
