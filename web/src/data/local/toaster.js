// App-wide entry point for short confirmations. App.jsx listens and renders them with TiwiToast,
// so stores and menu builders can post a toast without owning screen UI.
const listeners = new Set();

export function showAppToast(message) {
  if (!message) return;
  for (const listener of listeners) listener(message);
}

export function subscribeAppToast(listener) {
  listeners.add(listener);
  return () => listeners.delete(listener);
}
