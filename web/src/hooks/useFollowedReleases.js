import { useEffect, useMemo } from 'react';
import { followedReleases, followedReleasesStore, refreshFollowedReleases } from '../data/api/followedReleases.js';
import { useStore } from '../data/local/createStore.js';
import { useFollowedPeople } from '../data/local/followedPeopleStore.js';

/** Titles of the "New from people you follow" row; refreshed when somebody is followed. */
export function useFollowedReleases() {
  const people = useFollowedPeople();
  const cache = useStore(followedReleasesStore);
  const ids = people.map((p) => p.id).join(',');
  useEffect(() => {
    refreshFollowedReleases();
  }, [ids]);
  return useMemo(() => followedReleases(people, cache), [people, cache]);
}
