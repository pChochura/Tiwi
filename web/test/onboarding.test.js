import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  ONBOARDING_BACKDATE_MS,
  applyOnboardingSelection,
  collagePosters,
  dedupeRows,
} from '../src/data/api/onboardingCatalog.js';
import { progressStore } from '../src/data/local/progressStore.js';
import { favoritesStore } from '../src/data/local/favoritesStore.js';
import { isOnboardingPending, setOnboardingPending } from '../src/data/local/onboardingStore.js';
import { clearAllLocalData } from '../src/data/local/clearAllLocalData.js';

const item = (url, isTvShow = false) => ({
  url,
  titlePl: url,
  posterUrl: `https://img/${url}.jpg`,
  isTvShow,
  detailsRequest: { url, isTvShow },
});

describe('onboarding catalog', () => {
  it('dedupes titles across rows and drops empty rows', () => {
    const rows = dedupeRows([
      { id: 'a', items: [item('movie_1'), item('movie_2')] },
      { id: 'b', items: [item('movie_2'), item('movie_1')] },
      { id: 'c', items: [item('movie_3')] },
    ]);
    assert.deepEqual(rows.map((r) => r.id), ['a', 'c']);
    assert.deepEqual(rows[1].items.map((i) => i.url), ['movie_3']);
  });

  it('interleaves rows for the collage', () => {
    const rows = [
      { id: 'a', items: [item('movie_1'), item('movie_2')] },
      { id: 'b', items: [item('movie_3')] },
    ];
    assert.deepEqual(collagePosters(rows, 3), [
      'https://img/movie_1.jpg',
      'https://img/movie_3.jpg',
      'https://img/movie_2.jpg',
    ]);
  });

  it('saves watched picks as backdated history and liked picks as favorites', () => {
    clearAllLocalData();
    const now = 1_800_000_000_000;
    applyOnboardingSelection(
      { watched: [item('movie_10'), item('show_20', true)], liked: [item('movie_10'), item('movie_11')] },
      now,
    );
    const progress = progressStore.get();
    assert.equal(progress.length, 2);
    for (const p of progress) {
      assert.equal(p.kind, 'Watched');
      assert.equal(p.progressPercentage, 1);
      assert.equal(p.timestamp, now - ONBOARDING_BACKDATE_MS);
    }
    assert.ok(progress.some((p) => p.url === 'show_20' && p.season === null));
    assert.deepEqual(favoritesStore.get().map((m) => m.url).sort(), ['movie_10', 'movie_11']);
  });

  it('clearing local data resets the pending flag', () => {
    setOnboardingPending(true);
    assert.equal(isOnboardingPending(), true);
    clearAllLocalData();
    assert.equal(isOnboardingPending(), false);
  });
});
