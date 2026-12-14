import test from 'node:test';
import assert from 'node:assert/strict';

const {
  PromptType,
  planHomePrompts,
  planDidYouLike,
  planFinishStarted,
  pickSurprise,
  topGenreIds,
  inlineSlots,
  MAX_INLINE_PROMPTS,
  MAX_PINNED_IMPORTANT,
  DISMISSED_KEY,
  spotKey,
  withoutDismissed,
} = await import('../src/data/api/homeSectionPlanner.js');
const { sanitizePromptState, isPromptSnoozed, PROMPT_SNOOZE_MS } =
  await import('../src/data/local/promptStateStore.js');
const { createRng } = await import('../src/data/api/rowRandom.js');

const DAY = 24 * 60 * 60 * 1000;
const NOW = 1_800_000_000_000;
const rng = () => createRng(7, 'prompts');

const movie = (id, extra = {}) => ({
  url: `movie_${id}`,
  titlePl: `Movie ${id}`,
  posterUrl: `poster_${id}`,
  isTvShow: false,
  genreIds: [],
  voteCount: 1000,
  ...extra,
});
const watched = (id, daysAgo) => ({
  kind: 'Watched',
  url: `movie_${id}`,
  parentUrl: `movie_${id}`,
  titlePl: `Movie ${id}`,
  posterUrl: `poster_${id}`,
  progressPercentage: 1,
  progressMs: 1,
  timestamp: NOW - daysAgo * DAY,
});
const inProgress = (id, pct, daysAgo) => ({
  kind: 'InProgress',
  url: `movie_${id}`,
  parentUrl: `movie_${id}`,
  titlePl: `Movie ${id}`,
  posterUrl: `poster_${id}`,
  progressPercentage: pct,
  progressMs: 600_000,
  timestamp: NOW - daysAgo * DAY,
});

test('did you like: recently finished movies only, newest first', () => {
  const plan = planDidYouLike({
    now: NOW,
    progress: [watched(1, 10), watched(2, 1), watched(3, 30)],
    favorites: [],
    dislikedKeys: new Set(),
    promptState: null,
  });
  assert.deepEqual(
    plan.map((p) => p.item.url),
    ['movie_2', 'movie_1'],
  );
  assert.equal(plan[0].daysAgo, 1);
});

test('did you like: skips favorites, disliked and answered titles', () => {
  const plan = planDidYouLike({
    now: NOW,
    progress: [watched(1, 1), watched(2, 1), watched(3, 1), watched(4, 1)],
    favorites: [movie(1)],
    dislikedKeys: new Set(['movie_2']),
    promptState: { entries: [{ type: PromptType.DID_YOU_LIKE, url: 'movie_3', until: NOW + DAY }] },
  });
  assert.deepEqual(
    plan.map((p) => p.item.url),
    ['movie_4'],
  );
});

test('did you like: a series counts only after its last episode', () => {
  const ep = (hasNext) => ({
    ...watched(9, 1),
    url: 'show_9_1_2',
    parentUrl: 'show_9',
    seriesTitle: 'Show',
    season: 1,
    episode: 2,
    hasNextEpisode: hasNext,
  });
  const base = { now: NOW, favorites: [], dislikedKeys: new Set(), promptState: null };
  assert.equal(planDidYouLike({ ...base, progress: [ep(true)] }).length, 0);
  const plan = planDidYouLike({ ...base, progress: [ep(false)] });
  assert.equal(plan.length, 1);
  assert.equal(plan[0].item.url, 'show_9');
  assert.equal(plan[0].item.titlePl, 'Show');
  assert.equal(plan[0].item.isTvShow, true);
});

test('finish started: progress and idle windows', () => {
  const plan = planFinishStarted({
    now: NOW,
    progress: [
      inProgress(1, 0.4, 5), // ok
      inProgress(2, 0.4, 1), // too recent: still in Continue Watching
      inProgress(3, 0.95, 5), // almost done
      inProgress(4, 0.5, 400), // too old
      inProgress(5, 0.5, 4), // ok
    ],
    dislikedKeys: new Set(),
    promptState: null,
  });
  assert.deepEqual(
    plan.map((p) => p.item.url),
    ['movie_5', 'movie_1'],
  );
  assert.equal(plan[1].percent, 40);
});

test('finish started: skips disliked and snoozed titles', () => {
  const plan = planFinishStarted({
    now: NOW,
    progress: [inProgress(1, 0.4, 5), inProgress(2, 0.4, 5), inProgress(3, 0.4, 5)],
    dislikedKeys: new Set(['movie_1']),
    promptState: {
      entries: [{ type: PromptType.FINISH_STARTED, url: 'movie_2', until: NOW + DAY }],
    },
  });
  assert.deepEqual(
    plan.map((p) => p.item.url),
    ['movie_3'],
  );
});

test('one important card below the hero, Surprise me moves after the inline questions', () => {
  const { pinned, inline } = planHomePrompts({
    now: NOW,
    progress: [watched(1, 1), watched(2, 2), inProgress(3, 0.4, 5)],
    candidates: Array.from({ length: 20 }, (_, i) => movie(500 + i)),
    rng: rng(),
  });
  assert.equal(pinned.length, MAX_PINNED_IMPORTANT);
  assert.ok([PromptType.DID_YOU_LIKE, PromptType.FINISH_STARTED].includes(pinned[0].type));
  assert.equal(inline.filter((p) => p.type !== PromptType.SURPRISE).length, MAX_INLINE_PROMPTS);
  assert.equal(inline[inline.length - 1].type, PromptType.SURPRISE);
  assert.deepEqual(
    inline.map((p) => p.afterRow),
    inlineSlots(MAX_INLINE_PROMPTS + 1),
  );
});

test('Surprise me takes the slot below the hero once every important card is answered', () => {
  const { pinned, inline } = planHomePrompts({
    now: NOW,
    progress: [watched(1, 1)],
    promptState: { entries: [{ type: PromptType.DID_YOU_LIKE, url: 'movie_1', until: NOW + DAY }] },
    candidates: Array.from({ length: 10 }, (_, i) => movie(600 + i)),
    rng: rng(),
  });
  assert.deepEqual(
    pinned.map((p) => p.type),
    [PromptType.SURPRISE],
  );
  assert.ok(inline.every((p) => p.type !== PromptType.SURPRISE));
});

test('Surprise me is available with an empty library', () => {
  const { pinned, inline } = planHomePrompts({ now: NOW, candidates: [], rng: rng() });
  assert.deepEqual(
    pinned.map((p) => p.type),
    [PromptType.SURPRISE],
  );
  assert.equal(inline.length, 0);
});

test('inline: capped, spaced by rows, never seen or disliked, no duplicates', () => {
  const candidates = Array.from({ length: 30 }, (_, i) => movie(100 + i));
  const { inline } = planHomePrompts({
    now: NOW,
    progress: [inProgress(100, 0.5, 1)],
    favorites: [movie(101)],
    dislikedKeys: new Set(['movie_102']),
    candidates,
    rng: rng(),
  });
  assert.equal(inline.length, MAX_INLINE_PROMPTS);
  assert.deepEqual(
    inline.map((p) => p.afterRow),
    inlineSlots(MAX_INLINE_PROMPTS),
  );
  const urls = inline.map((p) => p.item.url);
  assert.equal(new Set(urls).size, urls.length);
  for (const bad of ['movie_100', 'movie_101', 'movie_102']) assert.ok(!urls.includes(bad));
  assert.ok(inline.every((p) => p.type === PromptType.WHAT_THINK));
});

test('dismissing a "what do you think" card replaces only that card, in its place', () => {
  const candidates = Array.from({ length: 30 }, (_, i) => movie(700 + i));
  const first = planHomePrompts({ now: NOW, candidates, rng: rng() });
  const dismissed = first.inline[1];
  const second = planHomePrompts({
    now: NOW,
    candidates,
    dislikedKeys: new Set([dismissed.item.url]),
    rng: rng(),
    previous: first,
  });
  assert.equal(second.inline.length, first.inline.length);
  assert.deepEqual(
    second.inline.map((p) => p.afterRow),
    first.inline.map((p) => p.afterRow),
  );
  first.inline.forEach((p, i) => {
    if (i !== 1) assert.equal(second.inline[i].id, p.id);
  });
  assert.notEqual(second.inline[1].id, dismissed.id);
  assert.equal(second.inline[1].type, PromptType.WHAT_THINK);
});

test('inline: types are spread out, never two of one type in a row', () => {
  const progress = [
    watched(1, 1),
    watched(2, 2),
    watched(3, 3),
    watched(5, 4),
    inProgress(4, 0.4, 5),
  ];
  for (let seed = 1; seed <= 30; seed += 1) {
    const { pinned, inline } = planHomePrompts({
      now: NOW,
      progress,
      candidates: Array.from({ length: 10 }, (_, i) => movie(200 + i)),
      rng: createRng(seed, 'prompts'),
    });
    assert.equal(inline.length, MAX_INLINE_PROMPTS + 1);
    const types = [...pinned, ...inline].map((p) => p.type);
    assert.ok(types.includes(PromptType.WHAT_THINK));
    assert.ok(types.includes(PromptType.FINISH_STARTED));
    assert.equal(types[types.length - 1], PromptType.SURPRISE);
    for (let i = 1; i < types.length; i += 1) assert.notEqual(types[i], types[i - 1]);
  }
});

test('different visits ask different questions', () => {
  const progress = Array.from({ length: 6 }, (_, i) => watched(i + 1, i + 1));
  const candidates = Array.from({ length: 40 }, (_, i) => movie(800 + i));
  const plans = Array.from({ length: 10 }, (_, i) =>
    planHomePrompts({ now: NOW, progress, candidates, rng: createRng(i + 1, 'prompts') }),
  );
  assert.ok(new Set(plans.map((p) => p.pinned[0].id)).size > 1);
  assert.ok(new Set(plans.map((p) => p.inline.map((c) => c.id).join())).size > 1);
});

test('titles from the previous visit are drawn less often', () => {
  const progress = Array.from({ length: 4 }, (_, i) => watched(i + 1, 1));
  let repeats = 0;
  for (let seed = 1; seed <= 200; seed += 1) {
    const { pinned } = planHomePrompts({
      now: NOW,
      progress,
      candidates: [],
      rng: createRng(seed, 'prompts'),
      shownBefore: new Set(['movie_1']),
    });
    if (pinned[0].item?.url === 'movie_1') repeats += 1;
  }
  // Without the penalty movie_1 would lead about a quarter of the time.
  assert.ok(repeats < 30);
});

test('a dismissed title gets no card of any type, but is not disliked', () => {
  const until = NOW + DAY;
  const { pinned, inline } = planHomePrompts({
    now: NOW,
    progress: [watched(1, 1), inProgress(4, 0.4, 5)],
    promptState: {
      entries: ['movie_1', 'movie_4', 'movie_900'].map((url) => ({
        type: DISMISSED_KEY,
        url,
        until,
      })),
    },
    candidates: Array.from({ length: 10 }, (_, i) => movie(900 + i)),
    rng: rng(),
  });
  const urls = [...pinned, ...inline].map((p) => p.item?.url).filter(Boolean);
  for (const url of ['movie_1', 'movie_4', 'movie_900']) assert.ok(!urls.includes(url));
  assert.deepEqual(
    pinned.map((p) => p.type),
    [PromptType.SURPRISE],
  );
});

test('inline: many finished titles still leave room for "what do you think"', () => {
  const { inline } = planHomePrompts({
    now: NOW,
    progress: Array.from({ length: 8 }, (_, i) => watched(i + 1, i + 1)),
    candidates: Array.from({ length: 10 }, (_, i) => movie(200 + i)),
    rng: rng(),
  });
  const questions = inline.filter((p) => p.type !== PromptType.SURPRISE);
  assert.equal(questions.filter((p) => p.type === PromptType.WHAT_THINK).length, 2);
  assert.equal(questions.filter((p) => p.type === PromptType.DID_YOU_LIKE).length, 2);
});

test('did you like: a series still being watched is not asked about', () => {
  const ep = (n, daysAgo, done) => ({
    kind: done ? 'Watched' : 'InProgress',
    url: `show_9_1_${n}`,
    parentUrl: 'show_9',
    titlePl: `Ep ${n}`,
    seriesTitle: 'Show',
    season: 1,
    episode: n,
    hasNextEpisode: false,
    progressPercentage: done ? 1 : 0.3,
    progressMs: 1_000_000,
    timestamp: NOW - daysAgo * DAY,
  });
  const plan = planDidYouLike({
    now: NOW,
    progress: [ep(2, 1, false), ep(1, 3, true)],
    favorites: [],
    dislikedKeys: new Set(),
    promptState: null,
  });
  assert.equal(plan.length, 0);
});

test('did you like: a finished series is shown as the whole series', () => {
  const finale = {
    kind: 'Watched',
    url: 'show_9_2_10',
    parentUrl: 'show_9',
    titlePl: 'Finale',
    posterUrl: 'episode_still',
    season: 2,
    episode: 10,
    hasNextEpisode: false,
    progressPercentage: 1,
    timestamp: NOW - DAY,
  };
  const series = {
    url: 'show_9',
    titlePl: 'The Show',
    posterUrl: 'show_poster',
    backgroundUrl: 'show_backdrop',
    isTvShow: true,
  };
  const [prompt] = planDidYouLike({
    now: NOW,
    progress: [finale],
    favorites: [],
    dislikedKeys: new Set(),
    promptState: null,
    known: [series],
  });
  assert.equal(prompt.item.url, 'show_9');
  assert.equal(prompt.item.titlePl, 'The Show');
  assert.equal(prompt.item.backgroundUrl, 'show_backdrop');
  assert.equal(prompt.item.isTvShow, true);
});

test('dismissed spots stay empty', () => {
  const plan = planHomePrompts({
    now: NOW,
    progress: [watched(1, 1)],
    candidates: Array.from({ length: 10 }, (_, i) => movie(200 + i)),
    rng: rng(),
  });
  const filtered = withoutDismissed(
    plan,
    new Set([spotKey(plan.pinned[0]), spotKey(plan.inline[0])]),
  );
  assert.equal(filtered.pinned.length, 0);
  assert.deepEqual(filtered.inline, plan.inline.slice(1));
});

test('inline: leans towards the favorite genres', () => {
  const horror = Array.from({ length: 10 }, (_, i) => movie(300 + i, { genreIds: [27] }));
  const other = Array.from({ length: 10 }, (_, i) => movie(400 + i, { genreIds: [35] }));
  let horrorPicks = 0;
  let total = 0;
  for (let seed = 1; seed <= 40; seed += 1) {
    const { inline } = planHomePrompts({
      now: NOW,
      favorites: [movie(1, { genreIds: [27] })],
      candidates: [...horror, ...other],
      rng: createRng(seed, 'genre'),
    });
    for (const p of inline) {
      total += 1;
      if (p.item.genreIds.includes(27)) horrorPicks += 1;
    }
  }
  assert.ok(horrorPicks / total > 0.6, `horror share ${horrorPicks / total}`);
});

test('topGenreIds weights favorites above the watchlist', () => {
  const genres = topGenreIds(
    [movie(1, { genreIds: [27, 53] })],
    [movie(2, { genreIds: [35] }), movie(3, { genreIds: [35] }), movie(4, { genreIds: [35] })],
  );
  assert.deepEqual(genres, [35, 27, 53]);
});

test('surprise: unseen, not disliked, enough votes', () => {
  const pool = [
    movie(1), // seen
    movie(2), // disliked
    movie(3, { voteCount: 10 }), // too few votes
    movie(4),
  ];
  for (let seed = 1; seed <= 20; seed += 1) {
    const pick = pickSurprise({
      pool,
      favorites: [movie(1)],
      dislikedKeys: new Set(['movie_2']),
      rng: createRng(seed, 's'),
    });
    assert.equal(pick.url, 'movie_4');
  }
});

test('surprise: returns null without usable titles and varies with the seed', () => {
  assert.equal(pickSurprise({ pool: [], rng: rng() }), null);
  const pool = Array.from({ length: 50 }, (_, i) => movie(500 + i));
  const picks = new Set();
  for (let seed = 1; seed <= 30; seed += 1) {
    picks.add(pickSurprise({ pool, rng: createRng(seed, 's') }).url);
  }
  assert.ok(picks.size > 5);
});

test('surprise: mostly picks from the top genres', () => {
  const liked = Array.from({ length: 20 }, (_, i) => movie(600 + i, { genreIds: [27] }));
  const other = Array.from({ length: 20 }, (_, i) => movie(700 + i, { genreIds: [35] }));
  let likedPicks = 0;
  const runs = 300;
  for (let seed = 1; seed <= runs; seed += 1) {
    const pick = pickSurprise({
      pool: [...liked, ...other],
      favorites: [movie(1, { genreIds: [27] })],
      rng: createRng(seed, 'mix'),
    });
    if (pick.genreIds.includes(27)) likedPicks += 1;
  }
  const share = likedPicks / runs;
  assert.ok(share > 0.6 && share < 0.85, `share ${share}`);
});

test('prompt state: expired and malformed entries are dropped', () => {
  const state = sanitizePromptState(
    {
      updatedAt: 5,
      entries: [
        { type: 'did_you_like', url: 'movie_1', until: NOW + DAY },
        { type: 'did_you_like', url: 'movie_1', until: NOW + 2 * DAY },
        { type: 'finish_started', url: 'movie_2', until: NOW - DAY },
        { type: 'x' },
        null,
      ],
    },
    NOW,
  );
  assert.equal(state.entries.length, 1);
  assert.equal(isPromptSnoozed(state, 'did_you_like', 'movie_1', NOW), true);
  assert.equal(isPromptSnoozed(state, 'finish_started', 'movie_2', NOW), false);
  assert.ok(PROMPT_SNOOZE_MS.did_you_like > PROMPT_SNOOZE_MS.finish_started);
});

test('surprise pool: combines fetched pages with Home titles and survives failures', async () => {
  process.env.VITE_TMDB_API_KEY = 'test_api_key';
  const { chooseSurpriseTitle } = await import('../src/data/api/surprisePool.js');
  const calls = [];
  const fetchPage = async (feed, page) => {
    calls.push([typeof feed === 'string' ? feed : feed.type, page]);
    if (feed === 'TV_POPULAR') throw new Error('network');
    return { movies: [movie(800 + calls.length)] };
  };
  const pick = await chooseSurpriseTitle({
    favorites: [movie(1, { genreIds: [27] })],
    watchlist: [],
    progress: [],
    dislikedKeys: new Set(),
    rng: createRng(3, 'pool'),
    extra: [],
    fetchPage,
  });
  assert.ok(pick);
  assert.ok(calls.some(([feed]) => feed === 'DISCOVER_BY_GENRE'));
  assert.ok(calls.some(([feed]) => feed === 'MOVIES_POPULAR'));
});
