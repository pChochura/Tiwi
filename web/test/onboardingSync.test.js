import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  applyOnboardingSnapshot,
  isOnboardingPending,
  onboardingSnapshotForSync,
  resetOnboarding,
  setOnboardingPending,
} from '../src/data/local/onboardingStore.js';

describe('onboarding sync', () => {
  it('has nothing to sync until onboarding started', () => {
    resetOnboarding();
    assert.equal(onboardingSnapshotForSync(), null);
  });

  it('a snapshot made on one device is applied on another', () => {
    resetOnboarding();
    setOnboardingPending(true, 1000);
    const snapshot = onboardingSnapshotForSync();
    resetOnboarding(); // "other device"
    applyOnboardingSnapshot(snapshot);
    assert.equal(isOnboardingPending(), true);
  });

  it('the newest state wins in both directions', () => {
    resetOnboarding();
    setOnboardingPending(true, 1000);
    applyOnboardingSnapshot(JSON.stringify({ pending: false, updatedAt: 2000 }));
    assert.equal(isOnboardingPending(), false);
    applyOnboardingSnapshot(JSON.stringify({ pending: true, updatedAt: 1500 }));
    assert.equal(isOnboardingPending(), false);
  });

  it('ignores garbage snapshots', () => {
    resetOnboarding();
    setOnboardingPending(true, 1000);
    applyOnboardingSnapshot('not json');
    assert.equal(isOnboardingPending(), true);
  });
});
