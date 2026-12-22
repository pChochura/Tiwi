import { useSyncExternalStore } from 'react';

/** The width below which the app shows its mobile layout (bottom navigation); see index.css. */
const QUERY = '(max-width: 768px)';

const query = () => (typeof window === 'undefined' ? null : window.matchMedia?.(QUERY));

function subscribe(listener) {
  const mql = query();
  mql?.addEventListener('change', listener);
  return () => mql?.removeEventListener('change', listener);
}

const getSnapshot = () => Boolean(query()?.matches);

/** Whether the app is in its mobile layout; follows window size changes. */
export function useMobileViewport() {
  return useSyncExternalStore(subscribe, getSnapshot, () => false);
}
