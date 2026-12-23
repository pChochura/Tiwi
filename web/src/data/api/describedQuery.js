import { DESCRIBED_QUERY_LEXICON } from './describedQueryLexicon.js';
import { TmdbFeed } from './tmdbClient.js';

// A search text read as a description ("świąteczna komedia", "polish crime series from the 90s")
// instead of a title, as filters for TMDB discover. Mirrors DescribedQuery.kt.

// Series have no horror, romance and similar genres on TMDB, only keywords.
const TV_GENRE_THEMES = { 27: 315058, 53: 316362, 10749: 9840, 36: 282633, 10402: 4344 };
const TV_GENRES = { 28: 10759, 12: 10759, 878: 10765, 14: 10765, 10752: 10768 };

const YEAR = /^(19|20)\d\d$/;
const DECADE = /^(19|20)?(\d0)$/;
const DECADE_WORD = /^(19|20)?(\d0)s$/;
const DECADE_LEAD = new Set(['lata', 'lat', 'latach']);
const DECADE_TAIL = new Set(['te', 'tych', 'ych']);

const concepts = DESCRIBED_QUERY_LEXICON.trim()
  .split('\n')
  .flatMap((line) => {
    const [head, phrases] = line.split(':');
    const [kind, value] = head.split(' ');
    return phrases.split(',').map((phrase) => {
      const words = phrase.trim().split(' ');
      return { kind, value, words, length: words.join('').length };
    });
  });

const matches = (concept, words, at) =>
  concept.words.every((stem, i) => {
    const word = words[at + i];
    if (word === undefined) return false;
    return stem.startsWith('=') ? word === stem.slice(1) : word.startsWith(stem);
  });

/** Lowercase words without diacritics and punctuation. */
export function wordsOf(text) {
  return String(text || '')
    .toLowerCase()
    .normalize('NFD')
    .replace(/\p{Mn}+/gu, '')
    .replaceAll('ł', 'l')
    .split(/[^\p{L}\p{N}]+/u)
    .filter(Boolean);
}

/**
 * `themes` has one list per theme: the ids of the TMDB keywords that mean it. `unknown` holds the
 * words no concept covers, in order; when it is not empty the text is not fully understood.
 */
export function parseDescribedQuery(text) {
  const words = wordsOf(text);
  const query = {
    genreIds: [],
    themes: [],
    country: null,
    mediaType: null,
    sort: 'POPULARITY',
    fromYear: null,
    toYear: null,
    unknown: '',
  };
  const unknown = [];
  let i = 0;
  while (i < words.length) {
    const decadeAt = DECADE_LEAD.has(words[i]) ? i + 1 : i;
    const decade = (words[decadeAt] || '').match(decadeAt > i ? DECADE : DECADE_WORD);
    if (decade) {
      query.fromYear = Number((decade[1] || (Number(decade[2]) < 30 ? '20' : '19')) + decade[2]);
      query.toYear = query.fromYear + 9;
      i = decadeAt + 1;
      if (DECADE_TAIL.has(words[i])) i += 1;
      continue;
    }
    if (YEAR.test(words[i])) {
      query.fromYear = Number(words[i]);
      query.toYear = query.fromYear;
      i += 1;
      continue;
    }
    // The longest phrase wins: "psychological thriller" over "thriller".
    let best = null;
    for (const c of concepts) {
      if (!matches(c, words, i)) continue;
      const longer = best && (c.words.length - best.words.length || c.length - best.length) > 0;
      if (!best || longer) best = c;
    }
    if (best) apply(query, best);
    else unknown.push(words[i]);
    i += best ? best.words.length : 1;
  }
  query.unknown = unknown.join(' ');
  return query;
}

function apply(query, { kind, value }) {
  if (kind === 'genre') {
    if (!query.genreIds.includes(Number(value))) query.genreIds.push(Number(value));
  } else if (kind === 'theme') {
    const ids = value.split('|').map(Number);
    if (!query.themes.some((t) => t[0] === ids[0])) query.themes.push(ids);
  } else if (kind === 'country') query.country = value;
  else if (kind === 'type') query.mediaType = value;
  else if (kind === 'sort') query.sort = value;
}

/** A year, a type or an order alone ("1917", "best movies") does not describe anything. */
export const isDescriptive = (query) =>
  query.genreIds.length > 0 || query.themes.length > 0 || query.country !== null;

/** Discover feeds for movies and series, or only the kind the text asks for. */
export function describedFeeds(query, today) {
  return ['MOVIE', 'TV']
    .filter((type) => !query.mediaType || query.mediaType === type)
    .map((mediaType) => ({ type: TmdbFeed.DISCOVER, mediaType, params: discoverParams(query, mediaType, today) }));
}

function discoverParams(query, mediaType, today) {
  const isTv = mediaType === 'TV';
  const asTheme = (id) => isTv && TV_GENRE_THEMES[id];
  const genres = query.genreIds.filter((id) => !asTheme(id)).map((id) => (isTv && TV_GENRES[id]) || id);
  const themes = [...query.themes, ...query.genreIds.filter(asTheme).map((id) => [TV_GENRE_THEMES[id]])];
  return {
    withGenres: [...new Set(genres)].join(',') || null,
    // TMDB cannot mix "any of" and "all of": several themes use the main keyword of each.
    withKeywords: (themes.length === 1 ? themes[0].join('|') : themes.map((t) => t[0]).join(',')) || null,
    withOriginCountry: query.country,
    dateGte: query.fromYear ? `${query.fromYear}-01-01` : null,
    dateLte: query.toYear ? `${query.toYear}-12-31` : query.sort === 'NEWEST' ? today : null,
    sortBy: query.sort.toLowerCase(),
    voteCountGte: query.sort === 'RATING' ? 100 : isTv ? null : 10,
  };
}
