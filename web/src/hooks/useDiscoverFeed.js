import { useCallback, useEffect, useRef, useState } from 'react';
import { loadDiscoverBatch } from '../data/api/discoverFeed.js';
import { createRng } from '../data/api/rowRandom.js';
import { dislikedStore } from '../data/local/dislikedStore.js';
import { favoritesStore } from '../data/local/favoritesStore.js';
import { progressStore } from '../data/local/progressStore.js';
import { watchlistStore } from '../data/local/watchlistStore.js';

/** More titles are requested when this many are left below the current one. */
const LOAD_AHEAD = 4;

function newSession(id) {
  return {
    id,
    items: [],
    index: 0,
    page: 0,
    shown: new Set(),
    rng: createRng((Math.random() * 4294967296) >>> 0, 'discover'),
    loading: null,
  };
}

/** The open feed. Kept outside the screen, so Back from a title returns to the same place. */
let session = newSession(null);

/** Loads the next batch into `target`; resolves to whether it brought any title. */
function loadMore(target) {
  if (!target.loading) {
    target.page += 1;
    target.loading = loadDiscoverBatch({
      favorites: favoritesStore.get(),
      watchlist: watchlistStore.get(),
      progress: progressStore.get(),
      dislikedKeys: new Set(dislikedStore.get().items.map((i) => i.url)),
      rng: target.rng,
      shown: target.shown,
      page: target.page,
    })
      .catch(() => [])
      .then((batch) => {
        target.items = [...target.items, ...batch];
        target.loading = null;
        return batch.length > 0;
      });
  }
  return target.loading;
}

/** The trailer feed with id `feedId`; a new id starts a new feed. */
export function useDiscoverFeed(feedId) {
  const [feed] = useState(() => {
    if (session.id !== feedId) session = newSession(feedId);
    return session;
  });
  const [items, setItems] = useState(feed.items);
  const [index, setIndexState] = useState(feed.index);
  const [failed, setFailed] = useState(false);
  const mounted = useRef(false);

  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  const load = useCallback(async () => {
    setFailed(false);
    const loaded = await loadMore(feed);
    if (!mounted.current) return;
    setItems(feed.items);
    setFailed(!loaded);
  }, [feed]);

  const setIndex = useCallback(
    (next) => {
      feed.index = next;
      setIndexState(next);
    },
    [feed],
  );

  /** Takes a title below the current one out of the feed. */
  const drop = useCallback(
    (item) => {
      feed.items = feed.items.filter((other) => other !== item);
      setItems(feed.items);
    },
    [feed],
  );

  const needsMore = index >= items.length - LOAD_AHEAD;
  useEffect(() => {
    if (needsMore && !failed) load();
  }, [needsMore, failed, load, items.length]);

  return { items, index, setIndex, drop, failed, retry: load };
}
