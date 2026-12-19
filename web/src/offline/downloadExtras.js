// Steps that run after a video finished downloading. Loaded lazily by downloads.js.
import { getMediaDetails } from '../data/api/tmdbClient.js';
import { fetchRawSubtitleContent, findBestPolishSubtitle } from '../data/api/subtitleRepository.js';
import { synthesizeEdgeTtsOverHttp } from '../player/lektor/edgeLektorPlayback.js';
import { createSubtitleProcessor } from './subtitleDownloader.js';
import { createLektorProcessor, deleteLektorClips } from './lektorDownloader.js';
import { LEKTOR_CACHE_NAME } from './lektorPlan.js';
import { connectivity } from './connectivity.js';

export const subtitleProcessor = createSubtitleProcessor({
  fetchText: async (url, headers) => {
    const res = await fetchRawSubtitleContent({ url, isDownloaded: !headers, videoHeaders: headers || {} });
    return res.ok ? res.body : null;
  },
  loadDetails: (record) => getMediaDetails({ url: record.url, isTvShow: record.isTvShow }),
  findPolish: async (record, details) => {
    if (!details) return null;
    const result = await findBestPolishSubtitle({
      detailedMedia: details,
      videoUrl: record.source?.url,
      videoHeaders: record.source?.headers || {},
      durationMs: (record.media?.durationSec || 0) * 1000,
      serverName: record.source?.serverName,
      quality: record.source?.quality,
      filename: record.source?.filename,
    });
    return result?.found ? result.subtitle : null;
  },
});

export const lektorProcessor = createLektorProcessor({
  synthesize: synthesizeEdgeTtsOverHttp,
  openCache: () => caches.open(LEKTOR_CACHE_NAME),
  isOnline: () => connectivity.isOnline(),
});

export { deleteLektorClips };
