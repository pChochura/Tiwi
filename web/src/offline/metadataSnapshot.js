import { hasIndexedDb, idbDelete, idbGet, idbGetAll, idbPut } from './db.js';

// Everything a downloaded title needs to be shown without the network: one `details` record per
// download (movie or episode) and one `shows` record per series.

export const DETAILS_SCHEMA_VERSION = 1;
export const OFFLINE_IMAGE_CACHE = 'tiwi-offline-images-v1';
const MAX_CAST = 15;
const MAX_COLLECTION = 20;

const TMDB_IMAGE_RE = /^(https:\/\/image\.tmdb\.org\/t\/p\/)w\d+(\/.+)$/;

/** The sizes the app asks for (srcSet), so the pinned copies match what cards request. */
export function imageVariants(url, widths) {
  const m = typeof url === 'string' ? TMDB_IMAGE_RE.exec(url) : null;
  if (!m) return url ? [url] : [];
  return [...new Set([url, ...widths.map((w) => `${m[1]}w${w}${m[2]}`)])];
}

function people(actors = []) {
  const pick = (role, max) =>
    actors.filter((a) => a.role === role).slice(0, max).map((a) => ({
      id: a.id,
      role: a.role,
      name: a.name,
      character: a.character || null,
      avatarUrl: a.avatarUrl || null,
      url: a.url,
    }));
  return [...pick('DIRECTOR', 3), ...pick('WRITER', 3), ...pick('ACTOR', MAX_CAST)];
}

function common(details) {
  const base = details.baseItem || {};
  return {
    tmdbId: details.tmdbId ?? null,
    imdbId: details.imdbId ?? null,
    titleEn: base.titleEn || null,
    description: base.description || '',
    year: base.year ?? details.metaInfo?.year ?? null,
    tiwiRating: base.tiwiRating ?? null,
    imdbRating: base.imdbRating ?? null,
    posterUrl: base.posterUrl || '',
    backgroundUrl: base.backgroundUrl || '',
    logoUrl: details.logoUrl || null,
    certification: details.certification || null,
    genreIds: base.genreIds || [],
    originalLanguage: base.originalLanguage || null,
    categories: (details.categories || []).map((c) => ({ id: c.id, name: c.name, url: c.url })),
    metaInfo: {
      year: details.metaInfo?.year ?? null,
      duration: details.metaInfo?.duration ?? null,
      runtimeMinutes: details.metaInfo?.runtimeMinutes ?? null,
      countries: details.metaInfo?.countries || [],
    },
    actors: people(details.actors),
  };
}

/** Snapshot of one download (a movie, or one episode with its own title and overview). */
export function buildDetailsSnapshot(details, record, now = Date.now()) {
  const base = details.baseItem || {};
  const out = {
    id: record.id,
    schemaVersion: DETAILS_SCHEMA_VERSION,
    savedAt: now,
    url: record.url,
    isTvShow: record.isTvShow,
    ...common(details),
    titlePl: base.titlePl || record.title || '',
  };
  if (record.isTvShow) {
    let episode = null;
    for (const s of base.seasons || []) {
      episode = (s.episodes || []).find((e) => e.seasonNumber === record.season && e.episodeNumber === record.episode) || episode;
    }
    out.showUrl = record.showUrl;
    out.seriesTitle = base.seriesTitle || record.showTitle || '';
    out.season = record.season;
    out.episode = record.episode;
    out.episodeTitle = episode?.title || base.episodeTitle || record.episodeTitle || null;
    out.episodeOverview = episode?.overview || '';
    out.nextEpisodeUrl = base.nextEpisodeUrl || null;
  } else {
    out.collection = (details.collectionMovies || []).slice(0, MAX_COLLECTION).map((m) => ({
      url: m.url,
      titlePl: m.titlePl,
      year: m.year,
      posterUrl: m.posterUrl,
      isTvShow: false,
    }));
  }
  return out;
}

/** Show level snapshot shared by every downloaded episode: all seasons and episode names. */
export function buildShowSnapshot(details, showUrl, now = Date.now()) {
  const base = details.baseItem || {};
  return {
    id: showUrl,
    schemaVersion: DETAILS_SCHEMA_VERSION,
    savedAt: now,
    url: showUrl,
    isTvShow: true,
    ...common(details),
    titlePl: base.seriesTitle || base.titlePl || '',
    seasons: (base.seasons || []).map((s) => ({
      seasonNumber: s.seasonNumber,
      name: s.name,
      episodes: (s.episodes || []).map((e) => ({
        url: e.url,
        title: e.title,
        overview: e.overview || '',
        seasonNumber: e.seasonNumber,
        episodeNumber: e.episodeNumber,
      })),
    })),
  };
}

/** Image URLs a snapshot shows (both srcSet sizes of posters and backdrops). */
export function snapshotImages(snapshot) {
  if (!snapshot) return [];
  const urls = [
    ...imageVariants(snapshot.posterUrl, [342, 500]),
    ...imageVariants(snapshot.backgroundUrl, [780, 1280]),
    ...(snapshot.logoUrl ? [snapshot.logoUrl] : []),
    ...(snapshot.actors || []).map((a) => a.avatarUrl).filter(Boolean),
    ...(snapshot.collection || []).flatMap((m) => imageVariants(m.posterUrl, [342, 500])),
  ];
  return [...new Set(urls.filter(Boolean))];
}

/** Shape the details screen components expect (`detailedMedia`), rebuilt from a snapshot. */
export function toDetailedMedia(snapshot, downloadedUrls = null) {
  const seasons = (snapshot.seasons || [])
    .map((s) => ({
      ...s,
      episodes: downloadedUrls ? s.episodes.filter((e) => downloadedUrls.has(e.url)) : s.episodes,
    }))
    .filter((s) => s.episodes.length > 0);
  return {
    tmdbId: snapshot.tmdbId,
    imdbId: snapshot.imdbId,
    baseItem: {
      url: snapshot.url,
      titlePl: snapshot.titlePl,
      titleEn: snapshot.titleEn,
      posterUrl: snapshot.posterUrl,
      backgroundUrl: snapshot.backgroundUrl,
      description: snapshot.episodeOverview || snapshot.description,
      year: snapshot.year,
      tiwiRating: snapshot.tiwiRating,
      imdbRating: snapshot.imdbRating,
      isTvShow: snapshot.isTvShow,
      seasons,
      genreIds: snapshot.genreIds,
    },
    actors: snapshot.actors || [],
    categories: snapshot.categories || [],
    metaInfo: snapshot.metaInfo || {},
    logoUrl: snapshot.logoUrl,
    certification: snapshot.certification,
    trailerUrl: null,
  };
}

export async function pinImages(urls) {
  if (typeof caches === 'undefined' || urls.length === 0) return 0;
  const cache = await caches.open(OFFLINE_IMAGE_CACHE);
  let pinned = 0;
  await Promise.all(
    urls.map(async (url) => {
      try {
        if (await cache.match(url)) {
          pinned += 1;
          return;
        }
        const res = await fetch(url, { mode: 'cors', credentials: 'omit' });
        if (res.ok) {
          await cache.put(url, res);
          pinned += 1;
        }
      } catch {
        // an image is nice to have, never required
      }
    }),
  );
  return pinned;
}

/** Drops pinned images that no remaining snapshot uses. */
export async function unpinUnusedImages() {
  if (typeof caches === 'undefined' || !hasIndexedDb()) return;
  const [details, shows] = await Promise.all([idbGetAll('details'), idbGetAll('shows')]);
  const keep = new Set([...details, ...shows].flatMap(snapshotImages));
  const cache = await caches.open(OFFLINE_IMAGE_CACHE);
  for (const request of await cache.keys()) {
    if (!keep.has(request.url)) await cache.delete(request);
  }
}

export const loadDetailsSnapshot = (id) => (hasIndexedDb() ? idbGet('details', id) : Promise.resolve(null));
export const loadShowSnapshot = (url) => (hasIndexedDb() ? idbGet('shows', url) : Promise.resolve(null));

/**
 * Saves the snapshots of a download. `getMediaDetails` is passed in so this module stays free of
 * the TMDB client (and testable).
 */
export async function saveSnapshotsFor(record, getMediaDetails) {
  const details = await getMediaDetails({ url: record.url, isTvShow: record.isTvShow });
  if (!details) return null;
  const snapshot = buildDetailsSnapshot(details, record);
  await idbPut('details', snapshot);
  let show = null;
  if (record.isTvShow && record.showUrl) {
    show = buildShowSnapshot(details, record.showUrl);
    await idbPut('shows', show);
  }
  await pinImages([...snapshotImages(snapshot), ...snapshotImages(show)]);
  return { snapshot, show };
}

export async function removeSnapshotsFor(record, remainingRecords) {
  if (!hasIndexedDb()) return;
  await idbDelete('details', record.id);
  if (record.showUrl && !remainingRecords.some((r) => r.showUrl === record.showUrl)) {
    await idbDelete('shows', record.showUrl);
  }
  await unpinUnusedImages();
}
