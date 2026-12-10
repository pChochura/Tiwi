import test from 'node:test';
import assert from 'node:assert/strict';

const memoryStorage = new Map();
globalThis.localStorage = {
  getItem: (k) => (memoryStorage.has(k) ? memoryStorage.get(k) : null),
  setItem: (k, v) => memoryStorage.set(k, String(v)),
  removeItem: (k) => memoryStorage.delete(k),
};

const disliked = await import('../src/data/local/dislikedStore.js');
const { buildMediaContextMenu, ContextOption, DEFAULT_CONTEXT_OPTIONS } = await import(
  '../src/components/contextMenuBuilder.js'
);
const { subscribeAppToast } = await import('../src/data/local/toaster.js');

const movie = { url: 'movie_10', titlePl: 'Film', posterUrl: 'p', isTvShow: false };
const show = { url: 'show_20', titlePl: 'Serial', posterUrl: 'p', isTvShow: true };

function reset() {
  disliked.dislikedStore.set({ updatedAt: 0, items: [] });
}

test('disliking an episode hides its whole series', () => {
  reset();
  assert.equal(disliked.dislikeTitle({ ...show, url: 'show_20_1_2' }), true);
  assert.equal(disliked.isDisliked('show_20'), true);
  assert.equal(disliked.isDisliked('show_20_3_4'), true);
  assert.equal(disliked.isDisliked('movie_10'), false);
});

test('disliking the same title twice keeps one entry', () => {
  reset();
  disliked.dislikeTitle(movie);
  const stamp = disliked.dislikedStore.get().updatedAt;
  disliked.dislikeTitle(movie);
  assert.equal(disliked.dislikedStore.get().items.length, 1);
  assert.equal(disliked.dislikedStore.get().updatedAt, stamp);
});

test('undoDislike restores the title and bumps updatedAt', () => {
  reset();
  disliked.dislikeTitle(movie);
  const stamp = disliked.dislikedStore.get().updatedAt;
  disliked.undoDislike('movie_10');
  assert.equal(disliked.isDisliked('movie_10'), false);
  assert.ok(disliked.dislikedStore.get().updatedAt > stamp);
});

test('snapshot is empty until the feature is used, then applies only when newer', () => {
  reset();
  assert.equal(disliked.dislikedSnapshotForSync(), null);

  disliked.dislikeTitle(movie);
  const local = disliked.dislikedSnapshotForSync();
  assert.ok(local);

  const older = JSON.stringify({ updatedAt: 1, items: [show] });
  disliked.applyDislikedSnapshot(older);
  assert.equal(disliked.isDisliked('show_20'), false);

  const newer = JSON.stringify({ updatedAt: Date.now() + 10_000, items: [show] });
  disliked.applyDislikedSnapshot(newer);
  assert.equal(disliked.isDisliked('show_20'), true);
  assert.equal(disliked.isDisliked('movie_10'), false);

  disliked.applyDislikedSnapshot('not json');
  assert.equal(disliked.isDisliked('show_20'), true);
});

test('Android snapshot format round-trips', () => {
  reset();
  const androidSnapshot = JSON.stringify({
    updatedAt: Date.now() + 5_000,
    items: [{ url: 'movie_77', titlePl: 'Z Androida', posterUrl: '', isTvShow: false, year: 2020 }],
  });
  disliked.applyDislikedSnapshot(androidSnapshot);
  const out = JSON.parse(disliked.dislikedSnapshotForSync());
  assert.equal(out.items[0].url, 'movie_77');
  assert.equal(out.items[0].titlePl, 'Z Androida');
  assert.equal(out.items[0].year, undefined);
});

test('withoutDislikedSections filters rows and drops emptied ones when asked', () => {
  const keys = new Set(['movie_10']);
  const sections = [
    { movies: [movie, { url: 'movie_11', titlePl: 'B' }] },
    { movies: [movie], hasMore: false },
    { movies: [movie], hasMore: true },
  ];
  const kept = disliked.withoutDislikedSections(sections, keys);
  assert.equal(kept.length, 3);
  assert.deepEqual(kept[0].movies.map((m) => m.url), ['movie_11']);

  const dropped = disliked.withoutDislikedSections(sections, keys, { dropEmpty: true });
  assert.equal(dropped.length, 2);
  assert.equal(dropped[1].hasMore, true);

  const same = disliked.withoutDislikedSections(sections, new Set());
  assert.equal(same, sections);
});

test('context menu: every button has an icon and quick actions are ordered and capped at three', () => {
  reset();
  const menu = buildMediaContextMenu({
    movie,
    options: [
      ContextOption.OPEN_DETAILS,
      ContextOption.DONT_RECOMMEND,
      ContextOption.WATCHLIST,
      ContextOption.FAVORITES,
      ContextOption.MARK_AS_WATCHED,
    ],
  });
  assert.deepEqual(
    menu.quickActions.map((a) => a.id),
    ['ctx_favorites', 'ctx_watchlist', 'ctx_mark_watched'],
  );
  assert.equal(menu.items.length, 5);
  assert.ok(menu.items.every((i) => i.icon));
});

test('context menu: quick actions can be disabled', () => {
  const menu = buildMediaContextMenu({
    movie,
    options: [ContextOption.FAVORITES, ContextOption.WATCHLIST],
    useQuickActions: false,
  });
  assert.deepEqual(menu.quickActions, []);
  assert.equal(menu.items.length, 2);
});

test('context menu: a single action gets no quick row', () => {
  const menu = buildMediaContextMenu({ movie, options: [ContextOption.FAVORITES] });
  assert.deepEqual(menu.quickActions, []);
});

test('context menu: default options do not offer "don\'t recommend"', () => {
  const menu = buildMediaContextMenu({ movie, options: DEFAULT_CONTEXT_OPTIONS });
  assert.equal(menu.items.some((i) => i.id === 'ctx_dont_recommend'), false);
});

test('quick action dislikes the title, shows a toast and closes the menu', () => {
  reset();
  const toasts = [];
  const unsubscribe = subscribeAppToast((m) => toasts.push(m));
  let closed = 0;
  const menu = buildMediaContextMenu({
    movie,
    options: [ContextOption.FAVORITES, ContextOption.DONT_RECOMMEND],
    onClose: () => {
      closed += 1;
    },
  });
  menu.quickActions.find((a) => a.id === 'ctx_dont_recommend').onClick();
  unsubscribe();

  assert.equal(disliked.isDisliked('movie_10'), true);
  assert.equal(closed, 1);
  assert.equal(toasts.length, 1);
});

test('synced snapshot is capped and carries no posters', () => {
  reset();
  for (let i = 1; i <= disliked.MAX_SYNCED_DISLIKED + 20; i += 1) {
    disliked.dislikeTitle({ url: `movie_${i}`, titlePl: `T${i}`, posterUrl: 'https://x/p.jpg' });
  }
  const out = JSON.parse(disliked.dislikedSnapshotForSync());
  assert.equal(out.items.length, disliked.MAX_SYNCED_DISLIKED);
  assert.equal(out.items.at(-1).url, `movie_${disliked.MAX_SYNCED_DISLIKED + 20}`);
  assert.equal('posterUrl' in out.items[0], false);
  assert.ok(JSON.stringify(out).length < 40_000);
});
