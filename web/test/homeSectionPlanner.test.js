import test from 'node:test';
import assert from 'node:assert/strict';

const {
  PromptType,
  planHomePrompts,
  planDidYouLike,
  planFinishStarted,
  planRewatch,
  planSimilar,
  planNewSeason,
  planRate,
  planWatchlistNudge,
  PromptScope,
  Mood,
  isImportant,
  scopedSpotKey,
  pickSurprise,
  topGenreIds,
  inlineSlots,
  collectionBannerSlot,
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
  assert.deepEqual(
    inline.map((p) => p.type),
    [PromptType.MOOD],
  );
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
  const urls = inline.map((p) => p.item?.url).filter(Boolean);
  assert.equal(new Set(urls).size, urls.length);
  for (const bad of ['movie_100', 'movie_101', 'movie_102']) assert.ok(!urls.includes(bad));
  assert.ok(inline.every((p) => p.type === PromptType.WHAT_THINK || p.type === PromptType.MOOD));
});

test('dismissing a "what do you think" card replaces only that card, in its place', () => {
  const candidates = Array.from({ length: 30 }, (_, i) => movie(700 + i));
  const first = planHomePrompts({ now: NOW, candidates, rng: rng() });
  const index = first.inline.findIndex((p) => p.type === PromptType.WHAT_THINK && p.item);
  const dismissed = first.inline[index];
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
    if (i !== index) assert.equal(second.inline[i].id, p.id);
  });
  assert.notEqual(second.inline[index].id, dismissed.id);
  assert.equal(second.inline[index].type, PromptType.WHAT_THINK);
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
  assert.ok(questions.filter((p) => p.type === PromptType.WHAT_THINK).length >= 1);
  assert.ok(questions.filter((p) => p.type === PromptType.DID_YOU_LIKE).length >= 1);
  for (let i = 1; i < questions.length; i += 1) {
    assert.notEqual(questions[i].type, questions[i - 1].type);
  }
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
    new Set([scopedSpotKey(plan.pinned[0], PromptScope.HOME), scopedSpotKey(plan.inline[0], PromptScope.HOME)]),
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
      if ((p.item?.genreIds || []).includes(27)) horrorPicks += 1;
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
  const expectedDays = {
    did_you_like: 365,
    finish_started: 14,
    what_think: 30,
    rewatch: 60,
    similar: 30,
    new_season: 60,
    rate: 365,
    watchlist_nudge: 14,
    dismissed: 30,
  };
  for (const [type, days] of Object.entries(expectedDays)) {
    assert.equal(PROMPT_SNOOZE_MS[type], days * DAY, type);
  }
});

test('surprise pool: combines fetched pages with Home titles and survives failures', async () => {
  process.env.VITE_TMDB_API_KEY = 'test_api_key';
  const { chooseSurpriseTitle, surpriseSource } = await import('../src/data/api/surprisePool.js');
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
    source: surpriseSource(),
    fetchPage,
  });
  assert.ok(pick);
  assert.ok(calls.some(([feed]) => feed === 'DISCOVER_BY_GENRE'));
  assert.ok(calls.some(([feed]) => feed === 'MOVIES_POPULAR'));
});

const show = (id, genreIds = []) =>
  movie(id, { url: `show_${id}`, titlePl: `Show ${id}`, isTvShow: true, genreIds });
const series = (id, season, episode, daysAgo, hasNext = false) => ({
  kind: 'Watched',
  url: `show_${id}_${season}_${episode}`,
  parentUrl: `show_${id}`,
  posterUrl: `poster_${id}`,
  titlePl: 'Episode',
  seriesTitle: `Show ${id}`,
  season,
  episode,
  hasNextEpisode: hasNext,
  progressPercentage: 1,
  timestamp: NOW - daysAgo * DAY,
});
const base = { now: NOW, dislikedKeys: new Set(), promptState: null };

test('rewatch suggests old titles that match what the user liked', () => {
  const result = planRewatch({
    ...base,
    progress: [watched(1, 200), watched(2, 200), watched(3, 10), watched(4, 200)],
    favorites: [movie(9, { genreIds: [878] }), movie(4)],
    known: [
      movie(1, { genreIds: [878] }),
      movie(2, { genreIds: [35] }),
      movie(3, { genreIds: [878] }),
    ],
  });
  // 1 shares a genre with a favorite, 4 is a favorite itself; 2 matches nothing and 3 is recent.
  assert.deepEqual(result.map((p) => p.item.url).sort(), ['movie_1', 'movie_4']);
  assert.equal(result.find((p) => p.item.url === 'movie_1').relatedTitle, 'Movie 9');
  assert.equal(result[0].item.url, 'movie_4');
});

test('rewatch skips answered and disliked titles', () => {
  const result = planRewatch({
    ...base,
    progress: [watched(1, 200), watched(2, 200)],
    favorites: [movie(1), movie(2)],
    dislikedKeys: new Set(['movie_2']),
    promptState: { entries: [{ type: PromptType.REWATCH, url: 'movie_1', until: NOW + DAY }] },
  });
  assert.equal(result.length, 0);
});

test('similar picks unseen titles that share genres with a favorite', () => {
  const result = planSimilar({
    ...base,
    candidates: [
      movie(10, { genreIds: [878, 12] }),
      movie(11, { genreIds: [35] }),
      movie(12, { genreIds: [878, 12] }),
      movie(1, { genreIds: [878, 12] }),
    ],
    favorites: [movie(1, { genreIds: [878, 12] })],
    watchlist: [],
    progress: [],
    rng: createRng(1, 'similar'),
    count: 5,
  });
  assert.deepEqual(result.map((p) => p.item.url).sort(), ['movie_10', 'movie_12']);
  assert.ok(result.every((p) => p.relatedTitle === 'Movie 1'));
});

test('new season needs an earlier season watched and this one not started', () => {
  const episodes = [
    { ...show(1), url: 'show_1_3_1', seriesUrl: 'show_1', titlePl: 'Show 1 - Episode' },
    { ...show(2), url: 'show_2_2_1', seriesUrl: 'show_2' },
    { ...show(3), url: 'show_3_2_5', seriesUrl: 'show_3' },
    { ...show(4), url: 'show_4_2_1', seriesUrl: 'show_4' },
  ];
  const progress = [
    series(1, 2, 8, 5),
    series(2, 1, 8, 5),
    series(2, 2, 3, 1),
    series(3, 1, 8, 5),
  ];
  const result = planNewSeason({ ...base, newEpisodes: episodes, progress });
  // 1: watched season 2, season 3 is out. 2: already in season 2. 3: not a first episode.
  // 4: never watched.
  assert.deepEqual(
    result.map((p) => p.item.url),
    ['show_1'],
  );
  assert.equal(result[0].season, 3);
  assert.equal(result[0].episodeUrl, 'show_1_3_1');
  assert.equal(result[0].item.titlePl, 'Show 1');
  assert.ok(isImportant(PromptType.NEW_SEASON));
});

test('rate asks about titles finished after the did you like window', () => {
  const args = { ...base, favorites: [] };
  const result = planRate({ ...args, progress: [watched(1, 5), watched(2, 30), watched(3, 100)] });
  assert.deepEqual(
    result.map((p) => p.item.url),
    ['movie_2'],
  );
  const answered = planRate({
    ...args,
    progress: [watched(2, 30)],
    promptState: { entries: [{ type: PromptType.DID_YOU_LIKE, url: 'movie_2', until: NOW + DAY }] },
  });
  assert.equal(answered.length, 0);
});

test('watchlist nudge skips started titles', () => {
  const result = planWatchlistNudge({
    ...base,
    watchlist: [movie(1), movie(2), movie(3)],
    favorites: [],
    progress: [inProgress(2, 0.3, 2)],
    dislikedKeys: new Set(['movie_3']),
    rng: createRng(1, 'nudge'),
    count: 5,
  });
  assert.deepEqual(
    result.map((p) => p.item.url),
    ['movie_1'],
  );
});

test('scopes only ask about their kind of title', () => {
  const progress = [watched(1, 2), series(2, 1, 8, 2)];
  const known = [movie(1), show(2)];
  const urls = (scope) => {
    const { pinned, inline } = planHomePrompts({
      now: NOW,
      progress,
      candidates: known,
      rng: createRng(3, 'scope'),
      scope,
    });
    return [...pinned, ...inline].map((p) => p.item?.url).filter(Boolean);
  };
  assert.ok(urls(PromptScope.MOVIES).includes('movie_1'));
  assert.ok(!urls(PromptScope.MOVIES).some((u) => u.startsWith('show_')));
  assert.ok(urls(PromptScope.TV_SHOWS).some((u) => u.startsWith('show_')));
  assert.ok(!urls(PromptScope.TV_SHOWS).includes('movie_1'));
});

test("kids only gets children's titles from the library", () => {
  const { pinned, inline } = planHomePrompts({
    now: NOW,
    progress: [watched(1, 2), watched(2, 2)],
    candidates: [movie(1, { genreIds: [16] }), movie(2, { genreIds: [27] })],
    rng: createRng(3, 'kids'),
    scope: PromptScope.KIDS,
  });
  const urls = [...pinned, ...inline].map((p) => p.item?.url).filter(Boolean);
  assert.ok(urls.includes('movie_1'));
  assert.ok(!urls.includes('movie_2'));
});

test('tabs have fewer inline cards and always keep Surprise me', () => {
  const candidates = [
    ...Array.from({ length: 30 }, (_, i) => movie(300 + i)),
    ...Array.from({ length: 30 }, (_, i) => show(400 + i)),
  ];
  for (const scope of [PromptScope.MOVIES, PromptScope.TV_SHOWS, PromptScope.KIDS]) {
    const { pinned, inline } = planHomePrompts({
      now: NOW,
      candidates,
      rng: createRng(5, scope.key),
      scope,
    });
    assert.deepEqual(
      pinned.map((p) => p.type),
      [PromptType.SURPRISE],
    );
    assert.equal(inline.length, scope.maxInline);
    assert.deepEqual(
      inline.map((p) => p.afterRow),
      inlineSlots(scope.maxInline, scope),
    );
  }
  assert.deepEqual(inlineSlots(4), [1, 4, 7, 10]);
  assert.deepEqual(inlineSlots(2, PromptScope.MOVIES), [1, 4]);
  assert.deepEqual(inlineSlots(2, PromptScope.TV_SHOWS), [1, 4]);
  assert.deepEqual(inlineSlots(2, PromptScope.KIDS), [1, 4]);
});

test('the collection banner never sits right next to an inline question card', () => {
  const at = (...rows) => rows.map((afterRow) => ({ afterRow }));
  assert.equal(collectionBannerSlot(2, 6, at(1, 4)), 2);
  assert.equal(collectionBannerSlot(2, 6, at(2, 5)), 3);
  assert.equal(collectionBannerSlot(1, 6, at(1, 4)), 2);
  assert.equal(collectionBannerSlot(1, 6, []), 1);
  assert.equal(collectionBannerSlot(2, 4, at(2, 3)), -1);
  assert.equal(collectionBannerSlot(2, 2, []), -1);
});

test('moods pick from the genre of the mood', () => {
  assert.deepEqual(Mood.LAUGH, {
    key: 'laugh',
    movieGenreId: 35,
    tvGenreId: 35,
    kidsFriendly: true,
  });
  assert.equal(Mood.THRILL.tvGenreId, 9648);
});

test('answering one card keeps the others in place', () => {
  const candidates = Array.from({ length: 40 }, (_, i) => movie(300 + i, { genreIds: [35] }));
  const favorites = [movie(1, { genreIds: [35] })];
  const plan = (promptState, previous = null) =>
    planHomePrompts({
      now: NOW,
      favorites,
      promptState,
      candidates,
      rng: createRng(8, 'stable'),
      previous,
    });
  const first = plan(null);
  const answered = first.inline.find((p) => p.item);
  const second = plan(
    { entries: [{ type: answered.type, url: answered.item.url, until: NOW + DAY }] },
    first,
  );
  assert.deepEqual(
    second.inline.map((p) => p.afterRow),
    first.inline.map((p) => p.afterRow),
  );
  assert.ok(!second.inline.some((p) => p.item?.url === answered.item.url));
});

test('surprise pool: scopes and moods only fetch what they cover', async () => {
  process.env.VITE_TMDB_API_KEY = 'test_api_key';
  const { loadSurprisePool } = await import('../src/data/api/surprisePool.js');
  const run = async (opts) => {
    const calls = [];
    const pool = await loadSurprisePool({
      favorites: [],
      watchlist: [],
      rng: createRng(4, 'pool'),
      fetchPage: async (feed, page) => {
        calls.push(typeof feed === 'string' ? feed : `${feed.type}:${feed.mediaType}:${feed.genreId}`);
        return { movies: [movie(900 + calls.length), show(950 + calls.length)], page };
      },
      ...opts,
    });
    return { calls, pool };
  };
  const movies = await run({ scope: PromptScope.MOVIES });
  assert.deepEqual(movies.calls, ['MOVIES_POPULAR']);
  assert.ok(movies.pool.every((m) => !m.isTvShow));
  const tv = await run({ scope: PromptScope.TV_SHOWS });
  assert.deepEqual(tv.calls, ['TV_POPULAR']);
  assert.ok(tv.pool.every((m) => m.isTvShow));
  const kids = await run({ scope: PromptScope.KIDS });
  assert.deepEqual(kids.calls, ['KIDS_POPULAR_MOVIES', 'KIDS_TV_SHOWS', 'KIDS_TOP_RATED_FAMILY']);
  const mood = await run({ scope: PromptScope.HOME, mood: Mood.THRILL });
  assert.ok(mood.calls.includes('DISCOVER_BY_GENRE:MOVIE:53'));
  assert.ok(mood.calls.includes('DISCOVER_BY_GENRE:TV:9648'));
  const movieMood = await run({ scope: PromptScope.MOVIES, mood: Mood.RELAX });
  assert.ok(movieMood.calls.every((c) => c === 'DISCOVER_BY_GENRE:MOVIE:10751'));
});

test('the next random title keeps the category and skips the shown ones', async () => {
  process.env.VITE_TMDB_API_KEY = 'test_api_key';
  const { chooseSurpriseTitle, surpriseRoute, surpriseSource } = await import('../src/data/api/surprisePool.js');
  const feeds = [];
  const draw = (source) =>
    chooseSurpriseTitle({
      favorites: [],
      watchlist: [],
      progress: [],
      rng: createRng(5, 'next'),
      extra: [movie(1)], // loaded on the screen, not necessarily of the mood
      source,
      fetchPage: async (feed) => (feeds.push(feed), { movies: [movie(2), movie(3)] }),
    });
  let source = surpriseSource({ scope: PromptScope.MOVIES, mood: Mood.LAUGH });
  const seen = [];
  for (let i = 0; i < 2; i += 1) {
    const pick = await draw(source);
    seen.push(pick.url);
    source = surpriseRoute(pick, source).surprise;
  }
  assert.deepEqual(seen.sort(), ['movie_2', 'movie_3']);
  assert.equal(await draw(source), null);
  assert.ok(feeds.every((f) => f.genreId === Mood.LAUGH.movieGenreId && f.mediaType === 'MOVIE'));
});

test('session dismissals are scoped', () => {
  const plan = planHomePrompts({ now: NOW, candidates: [], rng: rng(), scope: PromptScope.MOVIES });
  const home = withoutDismissed(
    plan,
    new Set([scopedSpotKey(plan.pinned[0], PromptScope.HOME)]),
    PromptScope.MOVIES,
  );
  assert.equal(home.pinned.length, 1);
  const movies = withoutDismissed(
    plan,
    new Set([scopedSpotKey(plan.pinned[0], PromptScope.MOVIES)]),
    PromptScope.MOVIES,
  );
  assert.equal(movies.pinned.length, 0);
  assert.equal(scopedSpotKey(plan.pinned[0], PromptScope.TV_SHOWS), 'tv_shows:pinned');
});

test('collection banner candidates: favorite and finished movies, no series or duplicates', async () => {
  process.env.VITE_TMDB_API_KEY = 'test_api_key';
  const { collectionCandidates } = await import('../src/hooks/useCollectionBanner.js');
  const result = collectionCandidates(
    [movie(1), show(2), movie(3)],
    [watched(3, 5), watched(4, 5), series(5, 1, 1, 2), inProgress(6, 0.5, 1)],
  );
  assert.deepEqual(
    result.map((m) => m.url),
    ['movie_1', 'movie_3', 'movie_4'],
  );
});

test('prompt and layout strings exist in English and Polish', async () => {
  const { STRINGS_EN } = await import('../src/i18n/strings.en.js');
  const { STRINGS_PL } = await import('../src/i18n/strings.pl.js');
  const keys = [
    'common_watch_now',
    'common_see_collection',
    'common_collection_title',
    'common_n_titles',
    ...Object.keys(STRINGS_EN).filter((k) => /^home_prompt_(rewatch|similar|new_season|rate|watchlist|mood)/.test(k)),
    'home_prompt_not_now',
    'home_prompt_open',
    'home_prompt_not_interested',
    'home_prompt_later',
    'home_prompt_remove',
  ];
  for (const key of keys) {
    assert.ok(STRINGS_EN[key], `en ${key}`);
    assert.ok(STRINGS_PL[key], `pl ${key}`);
  }
});

test('the mood card shows three different moods that change between visits', () => {
  const moods = (seed, scope = PromptScope.HOME) =>
    planHomePrompts({ now: NOW, candidates: [], rng: createRng(seed, 'mood'), scope })
      .inline.find((p) => p.type === PromptType.MOOD)
      .moods.map((m) => m.key);
  const seeds = Array.from({ length: 20 }, (_, i) => i + 1);
  for (const seed of seeds) {
    const picked = moods(seed);
    assert.equal(picked.length, 3);
    assert.equal(new Set(picked).size, 3);
  }
  assert.ok(new Set(seeds.map((s) => moods(s).join())).size > 5);
  for (const seed of seeds) {
    const kids = moods(seed, PromptScope.KIDS).map((k) =>
      Object.values(Mood).find((m) => m.key === k),
    );
    assert.ok(kids.every((m) => m.kidsFriendly));
  }
});
