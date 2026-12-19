import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildDetailsSnapshot,
  buildShowSnapshot,
  imageVariants,
  snapshotImages,
  toDetailedMedia,
} from '../src/offline/metadataSnapshot.js';
import { newDownloadRecord } from '../src/offline/downloadModel.js';
import { toGridItems } from '../src/offline/downloadsGrid.js';

const movieDetails = {
  tmdbId: 1,
  imdbId: 'tt1',
  baseItem: {
    url: 'movie_1', titlePl: 'Film', titleEn: 'Movie', description: 'About', year: 2001,
    tiwiRating: 7.5, imdbRating: 7.5, posterUrl: 'https://image.tmdb.org/t/p/w500/p.jpg',
    backgroundUrl: 'https://image.tmdb.org/t/p/w1280/b.jpg', isTvShow: false, genreIds: [18], originalLanguage: 'en',
  },
  actors: [
    { id: 1, role: 'DIRECTOR', name: 'D', avatarUrl: 'https://image.tmdb.org/t/p/w342/d.jpg', url: '1' },
    ...Array.from({ length: 30 }, (_, i) => ({ id: 100 + i, role: 'ACTOR', name: `A${i}`, character: 'C', avatarUrl: null, url: String(100 + i) })),
  ],
  categories: [{ id: 18, name: 'Drama', url: '18' }],
  metaInfo: { year: 2001, duration: '2h', runtimeMinutes: 120, countries: ['Poland', 'France'] },
  collectionMovies: [{ url: 'movie_2', titlePl: 'Two', year: 2003, posterUrl: 'https://image.tmdb.org/t/p/w500/2.jpg' }],
  similarMovies: [{ url: 'movie_9' }],
  logoUrl: 'https://image.tmdb.org/t/p/w500/l.png',
  certification: '16',
};

const showDetails = {
  tmdbId: 5,
  baseItem: {
    url: 'show_5_1_2', seriesTitle: 'Show', titlePl: 'Show - S1E2', description: 'Series', year: 2010, isTvShow: true,
    posterUrl: 'https://image.tmdb.org/t/p/w500/s.jpg', episodeTitle: 'Second', nextEpisodeUrl: 'show_5_1_3',
    seasons: [{
      seasonNumber: 1, name: 'S1',
      episodes: [
        { url: 'show_5_1_1', title: 'First', overview: 'o1', seasonNumber: 1, episodeNumber: 1 },
        { url: 'show_5_1_2', title: 'Second', overview: 'o2', seasonNumber: 1, episodeNumber: 2 },
      ],
    }],
  },
  actors: [],
  categories: [],
  metaInfo: { year: 2010, countries: ['US'] },
};

test('movie snapshot keeps what the details screen shows and nothing from the network', () => {
  const rec = newDownloadRecord({ url: 'movie_1', title: 'Film' });
  const snap = buildDetailsSnapshot(movieDetails, rec, 42);
  assert.equal(snap.id, 'movie_1');
  assert.equal(snap.savedAt, 42);
  assert.equal(snap.description, 'About');
  assert.equal(snap.year, 2001);
  assert.equal(snap.tiwiRating, 7.5);
  assert.deepEqual(snap.metaInfo.countries, ['Poland', 'France']);
  assert.equal(snap.metaInfo.runtimeMinutes, 120);
  assert.equal(snap.certification, '16');
  assert.equal(snap.categories[0].name, 'Drama');
  assert.equal(snap.actors.filter((a) => a.role === 'ACTOR').length, 15);
  assert.equal(snap.collection[0].url, 'movie_2');
  assert.equal(snap.similarMovies, undefined);
});

test('episode and show snapshots', () => {
  const rec = newDownloadRecord({ url: 'show_5_1_2', title: 'Show' });
  const snap = buildDetailsSnapshot(showDetails, rec);
  assert.equal(snap.episodeTitle, 'Second');
  assert.equal(snap.episodeOverview, 'o2');
  assert.equal(snap.showUrl, 'show_5');
  assert.equal(snap.seriesTitle, 'Show');
  const show = buildShowSnapshot(showDetails, 'show_5');
  assert.equal(show.titlePl, 'Show');
  assert.equal(show.seasons[0].episodes.length, 2);
  const dm = toDetailedMedia(show, new Set(['show_5_1_2']));
  assert.deepEqual(dm.baseItem.seasons[0].episodes.map((e) => e.url), ['show_5_1_2']);
  assert.equal(dm.trailerUrl, null);
  assert.equal(toDetailedMedia(show, new Set()).baseItem.seasons.length, 0);
});

test('images are pinned in every size the app requests', () => {
  assert.deepEqual(imageVariants('https://image.tmdb.org/t/p/w500/p.jpg', [342, 500]), [
    'https://image.tmdb.org/t/p/w500/p.jpg',
    'https://image.tmdb.org/t/p/w342/p.jpg',
  ]);
  assert.deepEqual(imageVariants('', [342]), []);
  const urls = snapshotImages(buildDetailsSnapshot(movieDetails, newDownloadRecord({ url: 'movie_1' })));
  assert.ok(urls.includes('https://image.tmdb.org/t/p/w780/b.jpg'));
  assert.ok(urls.includes('https://image.tmdb.org/t/p/w342/d.jpg'));
  assert.ok(urls.includes('https://image.tmdb.org/t/p/w342/2.jpg'));
  assert.equal(new Set(urls).size, urls.length);
});

test('downloaded grid shows one card per series', () => {
  const recs = [
    { ...newDownloadRecord({ url: 'show_5_1_1', title: 'Show', showTitle: 'Show' }) },
    { ...newDownloadRecord({ url: 'movie_1', title: 'Film' }) },
    { ...newDownloadRecord({ url: 'show_5_1_2', title: 'Show', showTitle: 'Show' }) },
  ];
  const items = toGridItems(recs);
  assert.deepEqual(items.map((i) => i.url), ['show_5', 'movie_1']);
  assert.equal(items[0].episodeCount, 2);
  assert.deepEqual(items[0].detailsRequest, { url: 'show_5', isTvShow: true });
});
