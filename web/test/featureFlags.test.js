import test from 'node:test';
import assert from 'node:assert/strict';
import {
  FeatureFlag,
  applyFlagParams,
  isOfflineModeEnabled,
  setFeatureEnabled,
} from '../src/featureFlags.js';

test('ff query values turn known flags on and off', () => {
  assert.deepEqual(applyFlagParams({}, '?ff=enableOfflineMode'), { offlineMode: true });
  assert.deepEqual(applyFlagParams({ offlineMode: true }, '?ff=disableOfflineMode'), { offlineMode: false });
  assert.deepEqual(applyFlagParams({ offlineMode: true }, ''), { offlineMode: true }, 'remembered without the query');
  assert.deepEqual(applyFlagParams({}, '?ff=enableOfflineMode,enableNope&ff=garbage'), { offlineMode: true });
  assert.deepEqual(applyFlagParams({}, '?ff=ENABLEOfflineMode'), { offlineMode: true });
  assert.deepEqual(applyFlagParams({}, '?other=1'), {});
});

test('offline mode is off unless enabled', () => {
  assert.equal(isOfflineModeEnabled(), false);
  setFeatureEnabled(FeatureFlag.OFFLINE_MODE, true);
  assert.equal(isOfflineModeEnabled(), true);
  setFeatureEnabled(FeatureFlag.OFFLINE_MODE, false);
  assert.equal(isOfflineModeEnabled(), false);
});

test('download actions stay hidden with the flag off', async () => {
  const { isDownloadSupported } = await import('../src/offline/downloads.js');
  assert.equal(isDownloadSupported(), false);
});

test('ff works before or after the hash', async () => {
  const { flagSearchOf } = await import('../src/featureFlags.js');
  assert.deepEqual(applyFlagParams({}, flagSearchOf({ search: '?ff=enableOfflineMode', hash: '#home' })), { offlineMode: true });
  assert.deepEqual(applyFlagParams({}, flagSearchOf({ search: '', hash: '#details/movie_1?ff=enableOfflineMode' })), { offlineMode: true });
  assert.equal(flagSearchOf({ search: '', hash: '#home' }), '');
});
