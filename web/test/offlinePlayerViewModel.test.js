import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildOfflineDetailedMedia,
  buildOfflineSource,
  createOfflinePlayerViewModel,
  nextDownloadedEpisode,
  offlineSubtitleUrl,
  parseOfflineSubtitleUrl,
} from '../src/player/offlinePlayerViewModel.js';
import { onlinePlayerViewModel } from '../src/player/onlinePlayerViewModel.js';
import { createDownloadsStore } from '../src/offline/downloadsStore.js';
import { DownloadStatus, newDownloadRecord } from '../src/offline/downloadModel.js';

const done = (url, extra = {}) => ({ ...newDownloadRecord({ url, title: 'Show', showTitle: 'Show' }), status: DownloadStatus.COMPLETED, ...extra });

test('both view models offer the same contract', () => {
  const offline = createOfflinePlayerViewModel('movie_1');
  const keys = (vm) => Object.keys(vm).filter((k) => k !== 'mode').sort();
  assert.deepEqual(keys(offline), keys(onlinePlayerViewModel));
  assert.deepEqual(Object.keys(offline.capabilities).sort(), Object.keys(onlinePlayerViewModel.capabilities).sort());
  assert.ok(Object.values(onlinePlayerViewModel.capabilities).every(Boolean));
  assert.ok(Object.values(offline.capabilities).every((v) => v === false));
});

test('offline subtitle urls round-trip', () => {
  const u = offlineSubtitleUrl('show_1_2_3', 'pl');
  assert.deepEqual(parseOfflineSubtitleUrl(u), { id: 'show_1_2_3', lang: 'pl' });
  assert.equal(parseOfflineSubtitleUrl('https://x/sub.srt'), null);
});

test('next episode is the next downloaded one of the same show', () => {
  const records = [done('show_5_1_1'), done('show_5_1_3'), done('show_5_2_1'), done('show_6_1_2'), { ...done('show_5_1_2'), status: DownloadStatus.DOWNLOADING }];
  assert.equal(nextDownloadedEpisode(records[0], records).url, 'show_5_1_3');
  assert.equal(nextDownloadedEpisode(records[1], records).url, 'show_5_2_1');
  assert.equal(nextDownloadedEpisode(records[2], records), null);
  assert.equal(nextDownloadedEpisode(done('movie_1'), records), null);
});

test('details come from the saved snapshot with player fields filled in', () => {
  const rec = done('show_5_1_1', { rating: 7 });
  const dm = buildOfflineDetailedMedia(
    rec,
    { tmdbId: 5, titlePl: 'Show', episodeTitle: 'Pilot', episodeOverview: 'First', metaInfo: { year: 2010, countries: ['US'], runtimeMinutes: 42 }, genreIds: [18], originalLanguage: 'en' },
    { titlePl: 'Show' },
    [rec, done('show_5_1_2')],
  );
  assert.equal(dm.baseItem.url, 'show_5_1_1');
  assert.equal(dm.baseItem.seriesUrl, 'show_5');
  assert.equal(dm.baseItem.seasonNumber, 1);
  assert.equal(dm.baseItem.titlePl, 'Show - S1E1');
  assert.equal(dm.baseItem.description, 'First');
  assert.equal(dm.baseItem.nextEpisodeUrl, 'show_5_1_2');
  assert.deepEqual(dm.metaInfo.countries, ['US']);
  assert.deepEqual(dm.recommendations, []);
  const bare = buildOfflineDetailedMedia(done('movie_3', { title: 'Film' }), null, null, []);
  assert.equal(bare.baseItem.titlePl, 'Film');
});

test('the single source is local, unproxied and carries the saved subtitles', () => {
  const src = buildOfflineSource(
    done('movie_9', { source: { serverName: 'Prov', quality: '1080p', version: 'Lektor' } }),
    { url: 'blob:x', hlsConfig: { loader: 'L' } },
    [{ lang: 'pl', label: 'Polski' }, { lang: 'en' }],
  );
  assert.equal(src.directOnly, true);
  assert.equal(src.version, 'Lektor');
  assert.deepEqual(src.hlsConfig, { loader: 'L' });
  assert.deepEqual(src.subtitles.map((s) => [s.language, s.label]), [['pl', 'Polski'], ['en', 'EN']]);
  assert.ok(parseOfflineSubtitleUrl(src.subtitles[0].url));
});

test('offline view model never needs the network', async () => {
  const store = createDownloadsStore({ channel: null, persistence: { getAll: async () => [], put: async () => {}, delete: async () => {} } });
  const vm = createOfflinePlayerViewModel('movie_1', { store, isOnline: () => false });
  assert.deepEqual(await vm.fetchIntroSegment({}), { segment: null, credits: null, confirmedNone: false });
  assert.deepEqual(await vm.findPolishSubtitle({}), { found: false });
  assert.equal(await vm.findReferenceSubtitle({}), null);
  assert.deepEqual(await vm.fetchSubtitleText({ url: 'https://x/a.srt' }), { ok: false, notifyDownloadError: false, body: null });
  assert.deepEqual(vm.nextEpisodeRoute('show_1_1_2'), { name: 'offlineplayer', id: 'show_1_1_2', replace: true });
  const settled = await new Promise((resolve) => vm.subscribeSources({ onSettled: resolve }));
  assert.equal(settled.status, 'ERROR', 'a missing download settles with an error');
});
