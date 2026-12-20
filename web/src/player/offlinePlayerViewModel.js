import { onlinePlayerViewModel } from './onlinePlayerViewModel.js';
import { downloadsStore } from '../offline/downloadsStore.js';
import { DownloadStatus } from '../offline/downloadModel.js';
import { loadDetailsSnapshot, loadShowSnapshot } from '../offline/metadataSnapshot.js';
import { loadSubtitles } from '../offline/subtitleDownloader.js';
import { loadLektorPacks } from '../offline/lektorDownloader.js';
import { openOfflineMedia } from '../offline/offlineMedia.js';
import { createOfflineSynthesize } from '../offline/offlineClipProvider.js';
import { connectivity } from '../offline/connectivity.js';
import { analytics } from '../telemetry/analytics.js';
import { AnalyticsEvent, contentData } from '../telemetry/analyticsEvents.js';

const OFFLINE_SUBTITLE_PREFIX = 'offline-subtitle:';
const NO_INTRO = Object.freeze({ segment: null, credits: null, confirmedNone: false });

export function offlineSubtitleUrl(id, lang) {
  return `${OFFLINE_SUBTITLE_PREFIX}${encodeURIComponent(id)}:${encodeURIComponent(lang)}`;
}

export function parseOfflineSubtitleUrl(url) {
  if (typeof url !== 'string' || !url.startsWith(OFFLINE_SUBTITLE_PREFIX)) return null;
  const [id, lang] = url.slice(OFFLINE_SUBTITLE_PREFIX.length).split(':').map(decodeURIComponent);
  return id && lang ? { id, lang } : null;
}

/** The next episode of the same show that is downloaded, in season/episode order. */
export function nextDownloadedEpisode(record, records) {
  if (!record?.isTvShow || !record.showUrl) return null;
  const rank = (r) => (r.season ?? 0) * 10_000 + (r.episode ?? 0);
  const current = rank(record);
  return (
    records
      .filter((r) => r.showUrl === record.showUrl && r.status === DownloadStatus.COMPLETED && rank(r) > current)
      .sort((a, b) => rank(a) - rank(b))[0] || null
  );
}

/** The details shape the player expects, built from what was saved with the download. */
export function buildOfflineDetailedMedia(record, snapshot, show, records) {
  const snap = snapshot || {};
  const next = nextDownloadedEpisode(record, records);
  const seriesTitle = show?.titlePl || snap.seriesTitle || record.showTitle || null;
  const isEpisode = Boolean(record.isTvShow && record.season != null);
  return {
    tmdbId: snap.tmdbId ?? record.tmdbId ?? null,
    imdbId: snap.imdbId ?? null,
    baseItem: {
      url: record.url,
      seriesUrl: record.showUrl,
      seasonNumber: record.season,
      episodeNumber: record.episode,
      seriesTitle,
      episodeTitle: snap.episodeTitle || record.episodeTitle || null,
      nextEpisodeUrl: next?.url || null,
      titlePl: isEpisode && seriesTitle ? `${seriesTitle} - S${record.season}E${record.episode}` : snap.titlePl || record.title || '',
      titleEn: snap.titleEn || null,
      posterUrl: snap.posterUrl || record.posterUrl || '',
      backgroundUrl: snap.backgroundUrl || '',
      description: snap.episodeOverview || snap.description || '',
      year: snap.year ?? null,
      tiwiRating: snap.tiwiRating ?? record.rating ?? null,
      filmanRating: snap.tiwiRating ?? record.rating ?? null,
      imdbRating: snap.imdbRating ?? null,
      isTvShow: Boolean(record.isTvShow),
      genreIds: snap.genreIds || [],
      originalLanguage: snap.originalLanguage || null,
    },
    actors: snap.actors || [],
    categories: snap.categories || [],
    tags: [],
    metaInfo: snap.metaInfo || { year: snap.year ?? null, countries: [] },
    similarMovies: [],
    recommendations: [],
    collectionMovies: [],
    trailerUrl: null,
    certification: snap.certification || null,
    logoUrl: snap.logoUrl || null,
  };
}

/** The single source of a download, in the shape the player's source logic expects. */
export function buildOfflineSource(record, media, subtitles) {
  return {
    url: media.url,
    serverName: record.source?.serverName || 'Offline',
    version: record.source?.version || '',
    quality: record.source?.quality || '',
    filename: record.source?.filename || '',
    sourceWebsite: 'offline',
    headers: {},
    // Local media: never proxied, never reported, never swapped for another source
    directOnly: true,
    offline: true,
    hlsConfig: media.hlsConfig || null,
    subtitles: subtitles.map((sub) => ({
      url: offlineSubtitleUrl(record.id, sub.lang),
      label: sub.label || sub.lang.toUpperCase(),
      language: sub.lang,
    })),
  };
}

/**
 * View model for a downloaded title: everything comes from local storage. Network extras (intro
 * lookups, a better Polish subtitle) are used only while online and never needed.
 */
export function createOfflinePlayerViewModel(id, { store = downloadsStore, isOnline = () => connectivity.isOnline() } = {}) {
  const subtitleText = new Map();
  let packOptions = null;
  let detailsPromise = null;
  const getRecord = async () => {
    await store.hydrate?.();
    return store.getRecord(id);
  };

  return {
    mode: 'offline',
    capabilities: Object.freeze({
      sources: false,
      failover: false,
      reportSource: false,
      subtitleSearch: false,
      casting: false,
      prefetchNext: false,
    }),

    loadDetails() {
      detailsPromise = detailsPromise || (async () => {
        const record = await getRecord();
        if (!record) return null;
        const [snapshot, show] = await Promise.all([
          loadDetailsSnapshot(record.id).catch(() => null),
          record.showUrl ? loadShowSnapshot(record.showUrl).catch(() => null) : null,
        ]);
        return buildOfflineDetailedMedia(record, snapshot, show, store.list());
      })();
      return detailsPromise;
    },

    subscribeSources({ onSourcesUpdate, onSettled }) {
      const vm = this;
      let active = true;
      let revoke = null;
      (async () => {
        try {
          const record = await getRecord();
          if (!record || record.status !== DownloadStatus.COMPLETED) throw new Error('Download not available');
          // Details first: the player picks the default subtitle and mode once per source, from them
          await vm.loadDetails().catch(() => null);
          const [media, subtitles, packs] = await Promise.all([
            openOfflineMedia(record),
            loadSubtitles(record.id),
            loadLektorPacks(record.id).catch(() => []),
          ]);
          if (!active) {
            media.revoke?.();
            return;
          }
          revoke = media.revoke || null;
          for (const sub of subtitles) subtitleText.set(offlineSubtitleUrl(record.id, sub.lang), sub.text);
          packOptions = packs.find((p) => p.done > 0)?.options || null;
          const source = buildOfflineSource(record, media, subtitles);
          store.patch?.(record.id, { lastPlayedAt: Date.now() });
          analytics.track(AnalyticsEvent.OFFLINE_PLAY_STARTED, {
            ...contentData(record.url, record.isTvShow),
            online: isOnline(),
            protocol: record.protocol,
          });
          onSourcesUpdate?.([source], 'READY', null);
          onSettled?.({ status: 'READY', links: [source], message: null });
        } catch (error) {
          if (active) onSettled?.({ status: 'ERROR', links: [], message: error?.message || 'Download not available' });
        }
      })();
      return () => {
        active = false;
        revoke?.();
        revoke = null;
      };
    },

    subscribeProviderDisabled: () => () => {},
    reportBrokenStream: () => Promise.resolve(),

    async fetchSubtitleText(options) {
      const parsed = parseOfflineSubtitleUrl(options?.url);
      if (parsed) {
        if (!subtitleText.has(options.url)) {
          const subs = await loadSubtitles(parsed.id);
          for (const sub of subs) subtitleText.set(offlineSubtitleUrl(parsed.id, sub.lang), sub.text);
        }
        const body = subtitleText.get(options.url);
        return body ? { ok: true, notifyDownloadError: false, body } : { ok: false, notifyDownloadError: false, body: null };
      }
      return isOnline() ? onlinePlayerViewModel.fetchSubtitleText(options) : { ok: false, notifyDownloadError: false, body: null };
    },

    findPolishSubtitle: (options) =>
      isOnline() ? onlinePlayerViewModel.findPolishSubtitle(options) : Promise.resolve({ found: false }),
    searchSubtitleCandidates: () => Promise.resolve({ candidates: [], openSubs: [] }),
    downloadSubtitleCandidate: () => Promise.resolve(null),
    findReferenceSubtitle: (options) =>
      isOnline() ? onlinePlayerViewModel.findReferenceSubtitle(options) : Promise.resolve(null),
    fetchIntroSegment: (options) =>
      isOnline() ? onlinePlayerViewModel.fetchIntroSegment(options) : Promise.resolve(NO_INTRO),
    prefetchNext: () => {},
    nextEpisodeRoute: (url) => ({ name: 'offlineplayer', id: url, replace: true }),

    // Downloaded voice-over clips first; a line rendered for other voice settings falls back to the
    // voice the pack was made with, and to the network only while online.
    lektorSynthesize: createOfflineSynthesize({
      downloadId: id,
      isOnline,
      getPackOptions: () => packOptions,
    }),

    release: () => subtitleText.clear(),
  };
}
