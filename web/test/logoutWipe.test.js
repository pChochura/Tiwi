import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { clearAllLocalData } from '../src/data/local/clearAllLocalData.js';
import { favoritesStore, deletedFavoritesStore } from '../src/data/local/favoritesStore.js';
import { watchlistStore } from '../src/data/local/watchlistStore.js';
import { progressStore, markAsWatched } from '../src/data/local/progressStore.js';
import { searchHistoryStore, addSearchQuery } from '../src/data/local/searchHistoryStore.js';
import { dislikedStore } from '../src/data/local/dislikedStore.js';
import { followPerson, followedPeopleStore } from '../src/data/local/followedPeopleStore.js';
import { settingsStore } from '../src/data/local/settingsStore.js';
import { logoutAccount } from '../src/data/sync/syncManager.js';
import { saveAuthSession, sessionStore } from '../src/data/local/sessionStore.js';

const movie = { url: 'movie_603', titlePl: 'Matrix', posterUrl: '', isTvShow: false };

function seed() {
  markAsWatched(movie);
  favoritesStore.set([{ ...movie }]);
  watchlistStore.set([{ ...movie }]);
  deletedFavoritesStore.set(['movie_1']);
  addSearchQuery('matrix');
  followPerson({ id: '1', name: 'A', photoUrl: '' });
}

describe('logout wipe', () => {
  it('clearAllLocalData empties library and history stores but keeps settings', () => {
    seed();
    const settingsBefore = settingsStore.get();
    assert.ok(progressStore.get().length > 0);
    clearAllLocalData();
    assert.equal(progressStore.get().length, 0);
    assert.equal(favoritesStore.get().length, 0);
    assert.equal(watchlistStore.get().length, 0);
    assert.equal(deletedFavoritesStore.get().length, 0);
    assert.equal(searchHistoryStore.get().length, 0);
    assert.equal(dislikedStore.get().items.length, 0);
    assert.equal(followedPeopleStore.get().people.length, 0);
    assert.deepEqual(settingsStore.get(), settingsBefore);
  });

  it('logoutAccount clears session and local data', () => {
    saveAuthSession({ token: 't', userId: 'u', username: 'name' });
    seed();
    logoutAccount();
    assert.equal(sessionStore.get().authToken, null);
    assert.equal(progressStore.get().length, 0);
    assert.equal(favoritesStore.get().length, 0);
  });
});
