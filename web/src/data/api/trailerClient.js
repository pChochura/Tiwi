import { languageCode } from '../../i18n/locale.js';
import { createTtlCache } from './ttlCache.js';

const cache = createTtlCache({ ttlMs: 60 * 60 * 1000, maxEntries: 100 });

/**
 * The trailer of a feed title: `{ youtubeId, videoUrl, audioUrl, portrait }`, sound separate from the
 * picture. Without `videoUrl` it plays only in YouTube's own player. Null when there is no playable trailer; throws when the lookup itself failed.
 */
export function getTrailer(item) {
  const params = new URLSearchParams({
    title_en: item.titleEn || '',
    title_pl: item.titlePl || '',
    year: item.year ? String(item.year) : '',
    tv: item.isTvShow ? '1' : '0',
    lang: languageCode(),
    video_id: item.youtubeId,
  });
  return load(params);
}

/** The streams of one YouTube video, like `getTrailer`, in fullscreen quality. */
export function getYoutubeVideo(youtubeId) {
  return load(new URLSearchParams({ video_id: youtubeId }));
}

function load(params) {
  return cache.getOrLoad(params.toString(), async () => {
    const res = await fetch(`/api/trailer?${params}`);
    if (res.status === 404) return null;
    if (!res.ok) throw new Error(`Trailer lookup answered ${res.status}`);
    return res.json();
  });
}
