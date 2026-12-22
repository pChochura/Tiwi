// Finds the trailer of a title on YouTube, like the Android resolver (TrailerResolver.kt and
// YoutubeSearchService.kt): the link TMDB lists, or a search when it cannot be played. On top of
// that a portrait trailer (a Short) comes first, since the feed fills a phone screen.

import { getVideo } from './youtubeVideo.js';

const API = 'https://www.youtube.com/youtubei/v1';
const TIMEOUT_MS = 8_000;

const SEARCH_CONTEXT = { clientName: 'WEB', clientVersion: '2.20250312.04.00' };
/** Search filters "Type: Video" and "Type: Shorts". */
const FILTER_VIDEOS = 'EgIQAQ==';
const FILTER_SHORTS = 'EgIQCQ==';

const MIN_TRAILER_SEC = 10;
const MAX_TRAILER_SEC = 6 * 60;
/** Vertical trailers came with Shorts; for an older title a match is most likely another film. */
const FIRST_SHORTS_YEAR = 2020;
/** Search results opened before giving up on them. */
const MAX_CHECKED = 3;

const TRAILER_WORDS = ['trailer', 'teaser', 'zwiastun'];
const EXCLUDED = [
  'review', 'react', 'video essay', 'behind the scenes', 'full movie', 'explained', 'breakdown',
  'recap', 'parody', 'fan made', 'fan-made', 'fanmade', 'concept', 'recenzja', 'reakcja',
  'gameplay', 'video game', 'ps4', 'ps5', 'xbox',
  'cały film', 'caly film', 'pełny film', 'lektor pl cały',
];
/** Words that tell a sequel from the title it follows ("Dune: Part Two" from "Dune"). */
const SEQUEL_WORD = /^(\d|ii|iii|iv|vi|vii|viii|part|chapter|volume|vol)$/;
/** "Fantastic Four" and "Fantastic 4" are the same title. */
const NUMBERS = { two: '2', three: '3', four: '4', five: '5', six: '6', seven: '7', eight: '8' };

function words(text) {
  return String(text || '')
    .toLowerCase()
    .replace(/ł/g, 'l')
    .normalize('NFD')
    .replace(/\p{M}/gu, '')
    .split(/[^\p{L}\p{N}]+/u)
    .filter(Boolean)
    .map((word) => NUMBERS[word] || word);
}

/** Whether a video called `name` is a trailer of the title (known by any of `titles`). */
export function isTrailerOf(name, { titles, year = null, isTvShow = false }) {
  const lower = String(name || '').toLowerCase();
  if (!TRAILER_WORDS.some((k) => lower.includes(k)) || EXCLUDED.some((k) => lower.includes(k))) {
    return false;
  }
  const nameWords = words(name);
  // Trailers of later seasons spoil a series the user has not seen
  if (isTvShow && /\b(season|sezon|s)\s?0?([2-9]|1\d)\b/.test(nameWords.join(' '))) return false;
  return titles.some((title) => {
    const titleWords = words(title);
    if (titleWords.length === 0 || !titleWords.every((w) => nameWords.includes(w))) return false;
    // One word is found in too many names, so it has to lead them.
    if (titleWords.length === 1 && nameWords[0] !== titleWords[0]) return false;
    return nameWords.every((word, i) => {
      if (titleWords.includes(word)) return true;
      if (/^(19|20)\d\d$/.test(word)) return !year || isTvShow || Math.abs(year - Number(word)) <= 1;
      // "Trailer 2" is the second trailer, not the second film
      return isTvShow || !SEQUEL_WORD.test(word) || TRAILER_WORDS.includes(nameWords[i - 1]);
    });
  });
}

async function post(endpoint, body) {
  const res = await fetch(`${API}/${endpoint}?prettyPrint=false`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
    signal: AbortSignal.timeout(TIMEOUT_MS),
  });
  if (!res.ok) throw new Error(`YouTube ${endpoint} answered ${res.status}`);
  return res.json();
}

function collect(node, key, out = []) {
  if (node && typeof node === 'object') {
    for (const [k, value] of Object.entries(node)) {
      if (k === key) out.push(value);
      else collect(value, key, out);
    }
  }
  return out;
}

async function search(query, filter, language) {
  const data = await post('search', {
    context: { client: { ...SEARCH_CONTEXT, hl: language } },
    query,
    params: filter,
  });
  return filter === FILTER_SHORTS
    ? collect(data, 'shortsLockupViewModel').map((s) => ({
        id: collect(s, 'reelWatchEndpoint')[0]?.videoId,
        name: s.overlayMetadata?.primaryText?.content,
      }))
    : collect(data, 'videoRenderer').map((v) => ({
        id: v.videoId,
        name: v.title?.runs?.map((r) => r.text).join(''),
      }));
}

/**
 * The video, null when YouTube says it cannot be played. When it could not be extracted, which
 * happens to servers YouTube takes for bots, the viewer's browser can still play it in an embed.
 */
async function getVideoOrEmbed(videoId, portrait) {
  try {
    return await getVideo(videoId);
  } catch (err) {
    console.warn(`[Trailer] ${videoId} is left to the YouTube player: ${err.message}`);
    return { videoId, portrait, embedOnly: true };
  }
}

/** The first playable search result that is a trailer of `title` and passes `accept`. */
async function findTrailer(title, filter, accept) {
  const { titleEn, titlePl, year, language } = title;
  // `titlePl` is the title in the app language, `titleEn` the original one, whatever its language
  const queries = [
    ...(language === 'pl' && titlePl ? [`${titlePl} ${year || ''} zwiastun PL`] : []),
    ...(language !== 'pl' && titlePl ? [`${titlePl} ${year || ''} official trailer`] : []),
    ...(titleEn ? [`${titleEn} ${year || ''} official trailer`] : []),
  ];
  const results = await Promise.all(
    [...new Set(queries)].map((query) => search(query, filter, language).catch(() => [])),
  );
  const titles = [titleEn, titlePl].filter(Boolean);
  const ids = results
    .flat()
    .filter((r) => r.id && isTrailerOf(r.name, { ...title, titles }))
    .map((r) => r.id);
  for (const id of [...new Set(ids)].slice(0, MAX_CHECKED)) {
    const video = await getVideoOrEmbed(id, filter === FILTER_SHORTS);
    if (!video) continue;
    if (video.embedOnly) return video;
    if (
      video.durationMs >= MIN_TRAILER_SEC * 1000 &&
      video.durationMs <= MAX_TRAILER_SEC * 1000 &&
      accept(video)
    ) {
      return video;
    }
  }
  return null;
}

/**
 * The trailer of a title: a portrait one, else the one TMDB lists (`videoId`), else a landscape one
 * found by searching. Null when there is none. With `embedOnly` it has no streams. `title` is
 * `{ titleEn, titlePl, year, isTvShow, language, videoId }`.
 */
export async function resolveTrailer(title) {
  if (title.year >= FIRST_SHORTS_YEAR) {
    const portrait = await findTrailer(title, FILTER_SHORTS, (v) => v.portrait);
    if (portrait) return portrait;
  }
  const listed = title.videoId ? await getVideoOrEmbed(title.videoId, false) : null;
  return listed || findTrailer(title, FILTER_VIDEOS, () => true);
}
