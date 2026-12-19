import test from 'node:test';
import assert from 'node:assert/strict';
import { STRINGS_EN } from '../src/i18n/strings.en.js';
import { STRINGS_PL } from '../src/i18n/strings.pl.js';
import { expiredWatchedDownloads } from '../src/offline/downloadSettings.js';

const DAY = 24 * 60 * 60 * 1000;

test('watched downloads expire after the chosen number of days', () => {
  const now = 100 * DAY;
  const records = [
    { id: 'movie_1', url: 'movie_1', status: 'completed' },
    { id: 'movie_2', url: 'movie_2', status: 'completed' },
    { id: 'movie_3', url: 'movie_3', status: 'downloading' },
    { id: 'movie_4', url: 'movie_4', status: 'completed' },
  ];
  const progress = [
    { url: 'movie_1', kind: 'Watched', timestamp: now - 8 * DAY },
    { url: 'movie_2', kind: 'Watched', timestamp: now - 2 * DAY },
    { url: 'movie_3', kind: 'Watched', timestamp: now - 30 * DAY },
    { url: 'movie_4', kind: 'InProgress', timestamp: now - 30 * DAY },
  ];
  assert.deepEqual(expiredWatchedDownloads(records, progress, 7, now).map((r) => r.id), ['movie_1']);
  assert.deepEqual(expiredWatchedDownloads(records, progress, 1, now).map((r) => r.id), ['movie_1', 'movie_2']);
  assert.deepEqual(expiredWatchedDownloads(records, progress, 0, now), []);
});

test('every download and offline string exists in English and Polish', () => {
  const keys = Object.keys(STRINGS_EN).filter((k) => /^(download|downloads|offline|notification_download|overlay_menu_downloads|overlay_menu_logout_)/.test(k));
  assert.ok(keys.length > 60);
  for (const key of keys) {
    assert.ok(STRINGS_PL[key], `pl ${key}`);
    const en = JSON.stringify(STRINGS_EN[key]);
    const pl = JSON.stringify(STRINGS_PL[key]);
    // Placeholders must match so formatting never shows raw %1$s
    const holders = (s) => [...new Set(s.match(/%\d\$[sd]/g) || [])].sort().join(',');
    assert.equal(holders(pl), holders(en), key);
  }
  for (const key of Object.keys(STRINGS_PL).filter((k) => /^(download|downloads|offline)/.test(k))) {
    assert.ok(STRINGS_EN[key], `en ${key}`);
  }
});

test('logout asks about downloads only when there are some', async () => {
  globalThis.localStorage ??= { getItem: () => null, setItem() {}, removeItem() {} };
  const { buildLogoutConfirmItems } = await import('../src/menus/appSettingsMenu.js');
  const calls = [];
  const withDownloads = buildLogoutConfirmItems({ hasDownloads: true, onLogout: (o) => calls.push(o) });
  withDownloads.find((i) => i.id === 'logout_keep_downloads').onClick();
  withDownloads.find((i) => i.id === 'logout_remove_downloads').onClick();
  assert.deepEqual(calls, [{ removeDownloads: false }, { removeDownloads: true }]);
  const without = buildLogoutConfirmItems({ hasDownloads: false, onLogout: (o) => calls.push(o) });
  assert.ok(without.some((i) => i.id === 'logout_yes'));
  assert.ok(!without.some((i) => i.id === 'logout_remove_downloads'));
});
