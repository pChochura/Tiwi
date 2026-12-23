import { languageTag } from '../../i18n/locale.js';
import { createPersistedStore } from '../local/createStore.js';
import { followedPeopleOf, followedPeopleStore } from '../local/followedPeopleStore.js';
import { ReleaseStatus, isoDayPlus, releaseDateOf, releaseStatus } from '../models/releaseInfo.js';
import { getPersonReleases, todayIsoDate } from './tmdbClient.js';

// New and upcoming titles of the followed people, by the same rules as on Android
// (FollowedRelease.kt). Everybody's titles are cached and checked at most once a day.

/** A title stays in the row for this long after it came out. */
const RELEASE_WINDOW_DAYS = 90;
const UPCOMING_WINDOW_DAYS = 180;
const MAX_RELEASES = 30;
const PARALLELISM = 3;

/** One row out of everybody's titles: released ones newest first, then the upcoming ones by date. */
export function mergeReleases(people, titlesById, today) {
  const oldest = isoDayPlus(today, -RELEASE_WINDOW_DAYS);
  const latest = isoDayPlus(today, UPCOMING_WINDOW_DAYS);
  const byUrl = new Map();
  for (const person of people) {
    for (const { movie, role, release } of titlesById[person.id] || []) {
      const credit = { id: person.id, name: person.name, role };
      const known = byUrl.get(movie.url);
      if (known) {
        known.release.people.push(credit);
        continue;
      }
      const status = releaseStatus(release, today);
      const date = releaseDateOf(release, status);
      if (!date || date < oldest || date > latest) continue;
      byUrl.set(movie.url, { ...movie, release: { status, date, people: [credit] } });
    }
  }
  const all = [...byUrl.values()];
  const isUpcoming = (m) => m.release.status === ReleaseStatus.UPCOMING;
  return [
    ...all.filter((m) => !isUpcoming(m)).sort((a, b) => b.release.date.localeCompare(a.release.date)),
    ...all.filter(isUpcoming).sort((a, b) => a.release.date.localeCompare(b.release.date)),
  ].slice(0, MAX_RELEASES);
}

/** Titles by person id: `{ day, language, titles }`. */
export const followedReleasesStore = createPersistedStore('tiwi_followed_releases', {}, (raw) =>
  raw && typeof raw === 'object' && !Array.isArray(raw) ? raw : {},
);

export function followedReleases(people, cache, today = todayIsoDate()) {
  const titlesById = Object.fromEntries(Object.entries(cache).map(([id, entry]) => [id, entry.titles || []]));
  return mergeReleases(people, titlesById, today);
}

let refreshing = Promise.resolve();

/** Checks the people not checked today, one refresh at a time. */
export function refreshFollowedReleases(load = getPersonReleases) {
  refreshing = refreshing.then(() => refresh(load)).catch(() => {});
  return refreshing;
}

async function refresh(load) {
  const day = todayIsoDate();
  const language = languageTag();
  const cache = followedReleasesStore.get();
  const queue = followedPeopleOf(followedPeopleStore.get()).filter(
    ({ id }) => cache[id]?.day !== day || cache[id]?.language !== language,
  );
  const fresh = {};
  const worker = async () => {
    for (let person = queue.shift(); person; person = queue.shift()) {
      // A failed check keeps the titles of the last one and is retried next time.
      const titles = await load(person.id).catch(() => null);
      if (titles) fresh[person.id] = { day, language, titles };
    }
  };
  await Promise.all(Array.from({ length: PARALLELISM }, worker));

  // People can be unfollowed (or the user logged out) in the meantime.
  const ids = new Set(followedPeopleOf(followedPeopleStore.get()).map((p) => p.id));
  const isStale = Object.keys(cache).some((id) => !ids.has(id));
  if (Object.keys(fresh).length === 0 && !isStale) return;
  followedReleasesStore.set((prev) =>
    Object.fromEntries(Object.entries({ ...prev, ...fresh }).filter(([id]) => ids.has(id))),
  );
}
