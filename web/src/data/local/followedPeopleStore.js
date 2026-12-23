import { useMemo } from 'react';
import { createPersistedStore, useStore } from './createStore.js';

// Actors, directors and writers whose new releases the user wants to see.
// Synced through the `preferences` map, in the same JSON shape as the Android client.
export const FOLLOWED_SYNC_PREFERENCE_KEY = 'followed_people';
export const MAX_FOLLOWED = 50;

// The sync server limits a request to 100 KB, so only the newest unfollows are kept.
const MAX_UNFOLLOWED = 100;
const EMPTY_STATE = { people: [] };

function sanitizePerson(raw) {
  const id = String(raw?.id ?? '');
  if (!/^\d+$/.test(id)) return null;
  const followed = raw.followed !== false;
  return {
    id,
    name: followed && typeof raw.name === 'string' ? raw.name : '',
    photoUrl: followed && typeof raw.photoUrl === 'string' ? raw.photoUrl : '',
    followed,
    updatedAt: Number(raw.updatedAt) > 0 ? Number(raw.updatedAt) : 0,
  };
}

/** Keeps the newest record of each person; an unfollow is a record too, so it survives syncing. */
export function sanitizeFollowedPeople(raw) {
  if (!Array.isArray(raw?.people)) return EMPTY_STATE;
  const byId = new Map();
  for (const person of raw.people.map(sanitizePerson)) {
    if (person && !(byId.get(person.id)?.updatedAt >= person.updatedAt)) byId.set(person.id, person);
  }
  const people = [...byId.values()].sort((a, b) => b.updatedAt - a.updatedAt);
  return {
    people: [...people.filter((p) => p.followed), ...people.filter((p) => !p.followed).slice(0, MAX_UNFOLLOWED)],
  };
}

export const followedPeopleStore = createPersistedStore('tiwi_followed_people', EMPTY_STATE, sanitizeFollowedPeople);

/** Followed people, the latest first. */
export function followedPeopleOf(state) {
  return state.people.filter((p) => p.followed).slice(0, MAX_FOLLOWED);
}

export function useFollowedPeople() {
  const state = useStore(followedPeopleStore);
  return useMemo(() => followedPeopleOf(state), [state]);
}

export function useFollowedIds() {
  const people = useFollowedPeople();
  return useMemo(() => new Set(people.map((p) => p.id)), [people]);
}

export function isFollowed(id) {
  return followedPeopleOf(followedPeopleStore.get()).some((p) => p.id === String(id));
}

function put(person) {
  followedPeopleStore.set((prev) => {
    const previous = prev.people.find((p) => p.id === person.id);
    const updatedAt = Math.max(Date.now(), (previous?.updatedAt || 0) + 1);
    return { people: [...prev.people, { ...person, updatedAt }] };
  });
}

/** Returns false when the limit of followed people is reached. */
export function followPerson({ id, name, photoUrl }) {
  if (isFollowed(id)) return true;
  if (followedPeopleOf(followedPeopleStore.get()).length >= MAX_FOLLOWED) return false;
  put({ id: String(id), name, photoUrl, followed: true });
  return true;
}

export function unfollowPerson(id) {
  if (isFollowed(id)) put({ id: String(id), followed: false });
}

/** Value of the synced preference, or null when the user never used the feature. */
export function followedSnapshotForSync() {
  const state = followedPeopleStore.get();
  return state.people.length > 0 ? JSON.stringify(state) : null;
}

/** Merges person by person, so follows made on two devices are both kept. */
export function applyFollowedSnapshot(encoded) {
  let remote;
  try {
    remote = sanitizeFollowedPeople(JSON.parse(encoded));
  } catch {
    return;
  }
  followedPeopleStore.set((prev) => ({ people: [...prev.people, ...remote.people] }));
}
