import { useCallback, useRef } from 'react';

/**
 * Returns a function with a permanent identity that always calls the latest `fn`.
 * Lets memoised children keep their props across parent renders without stale closures.
 */
export function useStableCallback(fn) {
  const ref = useRef(fn);
  ref.current = fn;
  return useCallback((...args) => ref.current?.(...args), []);
}
