import test from 'node:test';
import assert from 'node:assert/strict';

const store = await import('../src/data/local/followedPeopleStore.js');
const { mergeReleases, followedReleases, followedReleasesStore, refreshFollowedReleases } = await import(
  '../src/data/api/followedReleases.js'
);
const { releaseCandidates } = await import('../src/data/api/tmdbClient.js');
const { ReleaseStatus, isoDayPlus, parseReleaseInfo, releaseDateOf, releaseStatus } = await import(
  '../src/data/models/releaseInfo.js'
);
const { buildPersonMenu } = await import('../src/components/personMenu.js');

const TODAY = '2026-06-15';
const reset = () => {
  store.followedPeopleStore.set({ people: [] });
  followedReleasesStore.set({});
};
const follow = (id, name = `P${id}`) => store.followPerson({ id, name, photoUrl: '' });
const followedIds = () => store.followedPeopleOf(store.followedPeopleStore.get()).map((p) => p.id);
const movie = (id) => ({ url: `movie_${id}`, titlePl: `M${id}` });

test('release status follows the cinema and home dates', () => {
  const status = (releaseDate, homeDate = null) => releaseStatus({ releaseDate, homeDate }, TODAY);
  assert.equal(status('2026-06-01'), ReleaseStatus.IN_CINEMAS);
  assert.equal(status('2026-06-01', '2026-06-10'), ReleaseStatus.AVAILABLE);
  assert.equal(status('2026-01-01'), ReleaseStatus.AVAILABLE);
  assert.equal(status('2026-01-01', '2026-07-01'), ReleaseStatus.IN_CINEMAS);
  assert.equal(status('2026-07-01'), ReleaseStatus.UPCOMING);
  assert.equal(status(null), ReleaseStatus.AVAILABLE);
  assert.equal(releaseDateOf({ releaseDate: '2026-05-01', homeDate: '2026-06-01' }, ReleaseStatus.AVAILABLE), '2026-06-01');
});

test('release dates take the first cinema and home day, not the premiere', () => {
  const day = (type, date) => ({ type, release_date: `${date}T00:00:00.000Z` });
  assert.deepEqual(
    parseReleaseInfo({
      release_date: '2026-01-01',
      release_dates: {
        results: [
          { release_dates: [day(1, '2026-01-01'), day(3, '2026-03-05')] },
          { release_dates: [day(3, '2026-03-01'), day(4, '2026-05-01')] },
        ],
      },
    }),
    { releaseDate: '2026-03-01', homeDate: '2026-05-01' },
  );
  assert.deepEqual(parseReleaseInfo({ release_date: '2026-01-01' }), { releaseDate: '2026-01-01', homeDate: null });
});

test('candidates are near today, have a poster and are no talk show visits', () => {
  const credit = (id, extra = {}) => ({
    id,
    media_type: 'movie',
    title: `M${id}`,
    poster_path: '/p',
    release_date: '2026-06-01',
    ...extra,
  });
  const found = releaseCandidates(
    {
      combined_credits: {
        cast: [
          credit(1),
          credit(2, { release_date: '2020-01-01' }),
          credit(3, { poster_path: null }),
          credit(4, { media_type: 'tv', genre_ids: [10767] }),
          credit(5, { character: 'Self - Guest' }),
          credit(6, { release_date: '' }),
          credit(7),
        ],
        crew: [credit(7, { job: 'Director' })],
      },
    },
    TODAY,
  );
  assert.deepEqual(found.map(({ raw, role }) => [raw.id, role]).sort(), [[1, 'ACTOR'], [7, 'DIRECTOR']]);
});

test('the row lists released titles newest first, then upcoming ones, once each', () => {
  const people = [{ id: '1', name: 'A' }, { id: '2', name: 'B' }];
  const title = (id, date, role = 'ACTOR', homeDate = date) => ({
    movie: movie(id),
    role,
    release: { releaseDate: date, homeDate },
  });
  const row = mergeReleases(
    people,
    {
      1: [title(1, '2026-05-01'), title(2, '2026-06-10'), title(3, '2026-09-01'), title(4, '2026-01-01')],
      2: [title(2, '2026-06-10', 'DIRECTOR'), title(5, '2026-07-01'), title(6, '2027-06-01')],
    },
    TODAY,
  );
  assert.deepEqual(row.map((m) => m.url), ['movie_2', 'movie_1', 'movie_5', 'movie_3']);
  assert.deepEqual(row[0].release.people.map((p) => [p.name, p.role]), [['A', 'ACTOR'], ['B', 'DIRECTOR']]);
});

test('following stops at the limit', () => {
  reset();
  for (let id = 1; id <= store.MAX_FOLLOWED; id += 1) assert.equal(follow(id), true);
  assert.equal(follow(999), false);
  assert.equal(follow(1), true);
  store.unfollowPerson(1);
  assert.equal(follow(999), true);
});

test('synced follows are merged person by person and unfollows win when newer', () => {
  reset();
  follow('1');
  follow('2');
  const later = Date.now() + 1000;
  store.applyFollowedSnapshot(
    JSON.stringify({
      people: [
        { id: '1', followed: false, updatedAt: later },
        { id: '2', followed: false, updatedAt: 1 },
        { id: '3', name: 'C', photoUrl: '', followed: true, updatedAt: later },
        { id: 'x', followed: true, updatedAt: later },
      ],
    }),
  );
  assert.deepEqual(followedIds(), ['3', '2']);
  assert.equal(JSON.parse(store.followedSnapshotForSync()).people.length, 3);
  store.applyFollowedSnapshot('not json');
  assert.deepEqual(followedIds(), ['3', '2']);
});

test('people are checked once a day and a failed check is retried', async () => {
  reset();
  follow('1');
  follow('2');
  const calls = [];
  let isBroken = true;
  const today = new Date().toISOString().slice(0, 10);
  const load = async (id) => {
    calls.push(id);
    if (id === '2' && isBroken) throw new Error('offline');
    const day = isoDayPlus(today, -1);
    return [{ movie: movie(id), role: 'ACTOR', release: { releaseDate: day, homeDate: day } }];
  };
  await refreshFollowedReleases(load);
  isBroken = false;
  await refreshFollowedReleases(load);
  await refreshFollowedReleases(load);
  assert.deepEqual(calls.sort(), ['1', '2', '2']);

  const people = () => store.followedPeopleOf(store.followedPeopleStore.get());
  assert.equal(followedReleases(people(), followedReleasesStore.get()).length, 2);
  store.unfollowPerson('1');
  await refreshFollowedReleases(load);
  assert.deepEqual(Object.keys(followedReleasesStore.get()), ['2']);
});

test('the person menu follows and unfollows', () => {
  reset();
  const person = { url: '7', name: 'Ann', avatarUrl: null };
  let closed = 0;
  buildPersonMenu(person, () => (closed += 1)).items[0].onClick();
  assert.equal(store.isFollowed('7'), true);
  buildPersonMenu(person, () => (closed += 1)).items[0].onClick();
  assert.equal(store.isFollowed('7'), false);
  assert.equal(closed, 2);
});
