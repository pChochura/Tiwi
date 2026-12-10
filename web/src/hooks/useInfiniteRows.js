import { useStableCallback } from './useStableCallback.js';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { fetchFeedPage } from '../data/api/tmdbClient.js';
import { createRowGenerator } from '../data/api/rowGenerator.js';
import { buildRowContext } from '../data/api/rowContext.js';
import { excludeSeen } from '../data/api/excludeSeen.js';
import { getSessionSeed } from '../data/api/rowRandom.js';
import { favoritesStore } from '../data/local/favoritesStore.js';
import { watchlistStore } from '../data/local/watchlistStore.js';
import { progressStore } from '../data/local/progressStore.js';
import { useDislikedKeys, withoutDislikedSections } from '../data/local/dislikedStore.js';

const INITIAL_ROWS = 2;
const MAX_GENERATED_ROWS = 40;

/**
 * Appends generated discovery rows while the user scrolls. Attach `sentinelRef` to an element
 * rendered below the last row; the next row is generated when it comes near the viewport.
 *
 * `enabled` should turn true once the screen's fixed rows are on screen. `initialItems` are the
 * titles already visible, so generated rows do not repeat them.
 */
export function useInfiniteRows({ scope, enabled, initialItems = [], resetToken = 0 }) {
  const [rows, setRows] = useState([]);
  const dislikedKeys = useDislikedKeys();
  const visibleRows = useMemo(
    () => withoutDislikedSections(rows, dislikedKeys, { dropEmpty: true }),
    [rows, dislikedKeys],
  );
  const [isLoading, setIsLoading] = useState(false);
  const [done, setDone] = useState(false);
  const [ready, setReady] = useState(false);
  const generatorRef = useRef(null);
  const busyRef = useRef(false);
  const tokenRef = useRef(0);
  const countRef = useRef(0);
  const initialItemsRef = useRef(initialItems);
  initialItemsRef.current = initialItems;
  const sentinelRef = useRef(null);

  const loadNext = useCallback(async (token) => {
    const generator = generatorRef.current;
    if (!generator || busyRef.current) return;
    if (countRef.current >= MAX_GENERATED_ROWS) {
      setDone(true);
      return;
    }
    busyRef.current = true;
    setIsLoading(true);
    try {
      const row = await generator.next();
      if (token !== tokenRef.current) return;
      if (row) {
        countRef.current += 1;
        setRows((prev) => [...prev, row]);
      } else {
        setDone(true);
      }
    } finally {
      if (token === tokenRef.current) {
        busyRef.current = false;
        setIsLoading(false);
      }
    }
  }, []);

  useEffect(() => {
    if (!enabled) return undefined;
    const token = ++tokenRef.current;
    generatorRef.current = null;
    busyRef.current = false;
    countRef.current = 0;
    setRows([]);
    setDone(false);
    setReady(false);

    (async () => {
      const seed = getSessionSeed();
      const ctx = await buildRowContext({
        scope,
        seed,
        favorites: favoritesStore.get(),
        progress: progressStore.get(),
      });
      if (token !== tokenRef.current) return;
      const generator = createRowGenerator({
        scope,
        seed,
        ctx,
        fetchPage: fetchFeedPage,
        filterItems: (items) =>
          excludeSeen(items, {
            favorites: favoritesStore.get(),
            watchlist: watchlistStore.get(),
            progress: progressStore.get(),
          }),
      });
      generator.markShown(initialItemsRef.current);
      generatorRef.current = generator;
      setReady(true);
      for (let i = 0; i < INITIAL_ROWS; i += 1) {
        if (token !== tokenRef.current) return;
        // eslint-disable-next-line no-await-in-loop
        await loadNext(token);
      }
    })();

    return () => {
      tokenRef.current += 1;
    };
  }, [enabled, scope, resetToken, loadNext]);

  useEffect(() => {
    if (!ready || done || isLoading) return undefined;
    const node = sentinelRef.current;
    if (!node || typeof IntersectionObserver === 'undefined') return undefined;
    const token = tokenRef.current;
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((e) => e.isIntersecting)) loadNext(token);
      },
      { rootMargin: '600px' },
    );
    observer.observe(node);
    return () => observer.disconnect();
  }, [ready, done, isLoading, rows.length, loadNext]);

  const loadMoreInRow = useStableCallback(async (rowId, loadingSetter) => {
    const row = rows.find((r) => r.rowId === rowId);
    if (!row || !row.hasMore || !row.feed) return;
    loadingSetter?.(rowId);
    try {
      const next = await fetchFeedPage(row.feed, row.page + 1);
      setRows((prev) =>
        prev.map((r) => {
          if (r.rowId !== rowId) return r;
          const seen = new Set(r.movies.map((m) => m.url));
          const added = next.movies.filter((m) => !seen.has(m.url));
          return { ...r, movies: [...r.movies, ...added], page: r.page + 1, hasMore: next.hasMore };
        }),
      );
    } finally {
      loadingSetter?.(null);
    }
  });

  return { rows: visibleRows, isLoading, done, sentinelRef, loadMoreInRow };
}
