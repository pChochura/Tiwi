import {
  countryCode,
  getKidsCertification,
  languageCode,
  languageTag,
  mapGenreIdsForDiscover,
} from '../../i18n/locale.js';
import { getSortOption, getDecadeOption } from '../models/filterState.js';
import { formatDuration } from '../../i18n/index.js';
import { createTtlCache } from './ttlCache.js';
import { connectivity } from '../../offline/connectivity.js';
import { isNetworkFailure, loadLastKnown, saveLastKnown } from '../../offline/persistentApiCache.js';
import { isoDayPlus, parseReleaseInfo } from '../models/releaseInfo.js';
import { makeEpisodeKey, makeMovieKey, makeShowKey, parseMediaRef } from '../models/mediaRef.js';

export let TMDB_API_KEY =
  (typeof window !== 'undefined' && window.__ENV__ && window.__ENV__.VITE_TMDB_API_KEY) ||
  (typeof import.meta !== 'undefined' && import.meta.env && import.meta.env.VITE_TMDB_API_KEY) ||
  (typeof process !== 'undefined' && process.env && (process.env.VITE_TMDB_API_KEY || process.env.TMDB_API_KEY)) ||
  '';

export function getTmdbApiKey() {
  const key =
    (typeof window !== 'undefined' && window.__ENV__ && window.__ENV__.VITE_TMDB_API_KEY) ||
    (typeof import.meta !== 'undefined' && import.meta.env && import.meta.env.VITE_TMDB_API_KEY) ||
    (typeof process !== 'undefined' && process.env && (process.env.VITE_TMDB_API_KEY || process.env.TMDB_API_KEY)) ||
    '';
  if (key) {
    TMDB_API_KEY = key;
  }
  return key;
}
const BASE_URL = 'https://api.themoviedb.org/3';
export const POSTER_BASE_URL = 'https://image.tmdb.org/t/p/w500';
export const BACKDROP_BASE_URL = 'https://image.tmdb.org/t/p/w1280';
export const PROFILE_BASE_URL = 'https://image.tmdb.org/t/p/w342';

export const TmdbFeed = {
  TRENDING_ALL_DAY: 'TRENDING_ALL_DAY',
  MOVIES_NOW_PLAYING: 'MOVIES_NOW_PLAYING',
  MOVIES_POPULAR: 'MOVIES_POPULAR',
  MOVIES_TOP_RATED: 'MOVIES_TOP_RATED',
  MOVIES_NEW_RELEASES: 'MOVIES_NEW_RELEASES',
  TRENDING_TV_WEEK: 'TRENDING_TV_WEEK',
  TV_ON_THE_AIR: 'TV_ON_THE_AIR',
  TV_AIRING_TODAY: 'TV_AIRING_TODAY',
  TV_POPULAR: 'TV_POPULAR',
  TV_TOP_RATED: 'TV_TOP_RATED',
  TV_NEW_RELEASES: 'TV_NEW_RELEASES',
  KIDS_POPULAR_MOVIES: 'KIDS_POPULAR_MOVIES',
  KIDS_TV_SHOWS: 'KIDS_TV_SHOWS',
  KIDS_TOP_RATED_FAMILY: 'KIDS_TOP_RATED_FAMILY',
  KIDS_DISNEY_PIXAR: 'KIDS_DISNEY_PIXAR',
  KIDS_DREAMWORKS_GHIBLI: 'KIDS_DREAMWORKS_GHIBLI',
  DISCOVER_BY_GENRE: 'DISCOVER_BY_GENRE',
  DISCOVER_BY_KEYWORD: 'DISCOVER_BY_KEYWORD',
  DISCOVER_FILTERED: 'DISCOVER_FILTERED',
  DISCOVER: 'DISCOVER',
  RECOMMENDATIONS: 'RECOMMENDATIONS',
  PERSONALIZED_FOR_YOU: 'PERSONALIZED_FOR_YOU',
};

const sparseKidsCountries = new Set();
const categoriesCache = new Map();

const feedPageCache = createTtlCache({ maxEntries: 100, ttlMs: 10 * 60 * 1000 });
const searchCache = createTtlCache({ maxEntries: 50, ttlMs: 5 * 60 * 1000 });

export function clearFeedCaches() {
  feedPageCache.clear();
  searchCache.clear();
  categoriesCache.clear();
}

export function todayIsoDate() {
  return new Date().toISOString().slice(0, 10);
}

function mapSummaryToMovieItem(raw, defaultMediaType = null) {
  if (!raw || raw.media_type === 'person') return null;
  if (!raw.poster_path) return null;

  const rawType = raw.media_type;
  const isTv =
    rawType === 'tv' ||
    (rawType !== 'movie' &&
      (defaultMediaType === 'TV_SHOW' ||
        (defaultMediaType === null && Boolean(raw.name) && !raw.title)));

  const itemUrl = isTv ? makeShowKey(raw.id) : makeMovieKey(raw.id);
  const title = raw.title || raw.name || '';
  const originalTitle = raw.original_title || raw.original_name || null;
  const releaseDate = raw.release_date || raw.first_air_date || null;
  const year = releaseDate ? Number.parseInt(releaseDate.slice(0, 4), 10) : null;
  const voteAvg = typeof raw.vote_average === 'number' && raw.vote_average > 0 ? raw.vote_average : null;

  return {
    url: itemUrl,
    detailsRequest: { url: itemUrl, isTvShow: isTv },
    titlePl: title,
    titleEn: originalTitle,
    posterUrl: `${POSTER_BASE_URL}${raw.poster_path}`,
    backgroundUrl: raw.backdrop_path ? `${BACKDROP_BASE_URL}${raw.backdrop_path}` : '',
    description: raw.overview || '',
    year: Number.isFinite(year) ? year : null,
    tiwiRating: voteAvg,
    filmanRating: voteAvg,
    imdbRating: voteAvg,
    isTvShow: isTv,
    genreIds: Array.isArray(raw.genre_ids) ? raw.genre_ids : [],
    voteCount: typeof raw.vote_count === 'number' ? raw.vote_count : null,
    originalLanguage: raw.original_language || null,
  };
}

function buildDiscoverFilteredUrl(feedSpec, page, lang, country) {
  const isTv = feedSpec.mediaType === 'TV';
  const endpoint = isTv ? 'tv' : 'movie';
  const dateParam = isTv ? 'first_air_date' : 'primary_release_date';
  const filter = feedSpec.filter || {};
  const sortOption = getSortOption(filter.sortBy);
  const decadeOption = getDecadeOption(filter.decade);

  const params = new URLSearchParams();
  params.set('api_key', TMDB_API_KEY);
  params.set('page', String(page));
  params.set('language', lang);
  if (!isTv) params.set('region', country);
  params.set('include_adult', 'false');
  params.set('sort_by', isTv ? sortOption.tvApiValue : sortOption.movieApiValue);

  if (Array.isArray(filter.selectedGenreIds) && filter.selectedGenreIds.length > 0) {
    const genres = mapGenreIdsForDiscover(filter.selectedGenreIds, isTv);
    if (genres) params.set('with_genres', genres);
  }
  if (decadeOption.fromYear !== null) {
    params.set(`${dateParam}.gte`, `${decadeOption.fromYear}-01-01`);
  }
  const toDate =
    decadeOption.toYear !== null
      ? `${decadeOption.toYear}-12-31`
      : sortOption.id === 'RELEASE_DATE_DESC'
        ? todayIsoDate()
        : null;
  if (toDate) params.set(`${dateParam}.lte`, toDate);

  if (filter.minRating !== null && filter.minRating !== undefined) {
    params.set('vote_average.gte', String(filter.minRating));
  }
  if (sortOption.id === 'RATING_DESC' || filter.minRating !== null) {
    params.set('vote_count.gte', '50');
  } else if (sortOption.id === 'RELEASE_DATE_DESC') {
    params.set('vote_count.gte', '20');
  }

  return `${BASE_URL}/discover/${endpoint}?${params.toString()}`;
}

/**
 * Generic discover query used by the rotating row recipes.
 * spec: { mediaType: 'MOVIE' | 'TV', kids?: boolean, params: { withGenres, withKeywords, withPeople,
 *         withCast, withCompanies, withOriginCountry, dateGte, dateLte, sortBy, voteCountGte, voteCountLte, voteAverageGte } }
 * Kids movie queries always carry the certification limit.
 */
export function buildDiscoverUrl(spec, page, lang, country, cert = null) {
  const isTv = spec.mediaType === 'TV';
  const p = spec.params || {};
  const dateParam = isTv ? 'first_air_date' : 'primary_release_date';
  const defaultSort = isTv ? 'popularity.desc' : 'popularity.desc';
  const sortBy =
    p.sortBy === 'rating'
      ? 'vote_average.desc'
      : p.sortBy === 'newest'
        ? `${dateParam}.desc`
        : defaultSort;

  const params = new URLSearchParams();
  params.set('api_key', TMDB_API_KEY);
  params.set('page', String(page));
  params.set('language', lang);
  if (!isTv) params.set('region', country);
  params.set('include_adult', 'false');
  params.set('sort_by', sortBy);
  if (p.withGenres) params.set('with_genres', String(p.withGenres));
  if (p.withKeywords) params.set('with_keywords', String(p.withKeywords));
  if (p.withPeople) params.set('with_people', String(p.withPeople));
  if (p.withCast) params.set('with_cast', String(p.withCast));
  if (p.withCompanies) params.set('with_companies', String(p.withCompanies));
  if (p.withOriginCountry) params.set('with_origin_country', String(p.withOriginCountry));
  if (p.dateGte) params.set(`${dateParam}.gte`, p.dateGte);
  if (p.dateLte) params.set(`${dateParam}.lte`, p.dateLte);
  if (p.voteCountGte) params.set('vote_count.gte', String(p.voteCountGte));
  if (p.voteCountLte) params.set('vote_count.lte', String(p.voteCountLte));
  if (p.voteAverageGte) params.set('vote_average.gte', String(p.voteAverageGte));
  if (spec.kids && !isTv && cert) {
    params.set('certification_country', cert.country);
    params.set('certification.lte', cert.certificationLte);
  }
  return `${BASE_URL}/discover/${isTv ? 'tv' : 'movie'}?${params.toString()}`;
}

function shapePage(data, page, defaultType) {
  const movies = (data.results || []).map((r) => mapSummaryToMovieItem(r, defaultType)).filter(Boolean);
  const featured = movies.filter((m) => Boolean(m.backgroundUrl));
  const currentPage = data.page || page;
  const totalPages = data.total_pages || 1;
  return {
    movies,
    featuredItems: (featured.length > 0 ? featured : movies).slice(0, 5),
    hasMore: currentPage < totalPages && movies.length > 0,
    page: currentPage,
    totalPages,
    errorMessage: null,
  };
}

async function fetchDiscoverPage(spec, page, lang, country) {
  const isTv = spec.mediaType === 'TV';
  const defaultType = isTv ? 'TV_SHOW' : 'MOVIE';
  if (spec.kids && !isTv) {
    let cert = getKidsCertification(country);
    if (sparseKidsCountries.has(cert.country)) {
      cert = { country: 'US', certificationLte: 'PG' };
    }
    const first = shapePage(await fetchJson(buildDiscoverUrl(spec, page, lang, country, cert)), page, defaultType);
    if (page === 1 && cert.country !== 'US' && first.movies.length < 5) {
      sparseKidsCountries.add(cert.country);
      const us = { country: 'US', certificationLte: 'PG' };
      const fallback = shapePage(await fetchJson(buildDiscoverUrl(spec, page, lang, country, us)), page, defaultType);
      if (fallback.movies.length > first.movies.length) return fallback;
    }
    return first;
  }
  return shapePage(await fetchJson(buildDiscoverUrl(spec, page, lang, country)), page, defaultType);
}

function kidsExtraParams(feedType) {
  switch (feedType) {
    case TmdbFeed.KIDS_POPULAR_MOVIES:
      return 'with_genres=16|10751&sort_by=popularity.desc';
    case TmdbFeed.KIDS_TOP_RATED_FAMILY:
      return 'with_genres=10751&sort_by=vote_average.desc&vote_count.gte=300';
    case TmdbFeed.KIDS_DISNEY_PIXAR:
      return 'with_companies=2|3&sort_by=popularity.desc';
    case TmdbFeed.KIDS_DREAMWORKS_GHIBLI:
      return 'with_companies=521|10342&sort_by=popularity.desc';
    default:
      return null;
  }
}

function buildFeedUrl(feedSpec, page, lang, country) {
  const feedType = typeof feedSpec === 'string' ? feedSpec : feedSpec.type;
  const today = todayIsoDate();

  switch (feedType) {
    case TmdbFeed.TRENDING_ALL_DAY:
      return {
        url: `${BASE_URL}/trending/all/day?api_key=${TMDB_API_KEY}&page=${page}&language=${lang}&include_adult=false`,
        defaultType: null,
      };
    case TmdbFeed.TRENDING_TV_WEEK:
      return {
        url: `${BASE_URL}/trending/tv/week?api_key=${TMDB_API_KEY}&page=${page}&language=${lang}&include_adult=false`,
        defaultType: 'TV_SHOW',
      };
    case TmdbFeed.MOVIES_NOW_PLAYING:
      return {
        url: `${BASE_URL}/movie/now_playing?api_key=${TMDB_API_KEY}&page=${page}&language=${lang}&region=${country}`,
        defaultType: 'MOVIE',
      };
    case TmdbFeed.MOVIES_POPULAR:
      return {
        url: `${BASE_URL}/movie/popular?api_key=${TMDB_API_KEY}&page=${page}&language=${lang}&region=${country}`,
        defaultType: 'MOVIE',
      };
    case TmdbFeed.MOVIES_TOP_RATED:
      return {
        url: `${BASE_URL}/movie/top_rated?api_key=${TMDB_API_KEY}&page=${page}&language=${lang}&region=${country}`,
        defaultType: 'MOVIE',
      };
    case TmdbFeed.MOVIES_NEW_RELEASES:
      return {
        url: `${BASE_URL}/discover/movie?api_key=${TMDB_API_KEY}&page=${page}&language=${lang}&region=${country}&include_adult=false&sort_by=primary_release_date.desc&vote_count.gte=30&primary_release_date.lte=${today}`,
        defaultType: 'MOVIE',
      };
    case TmdbFeed.TV_ON_THE_AIR:
      return {
        url: `${BASE_URL}/tv/on_the_air?api_key=${TMDB_API_KEY}&page=${page}&language=${lang}`,
        defaultType: 'TV_SHOW',
      };
    case TmdbFeed.TV_AIRING_TODAY:
      return {
        url: `${BASE_URL}/tv/airing_today?api_key=${TMDB_API_KEY}&page=${page}&language=${lang}`,
        defaultType: 'TV_SHOW',
      };
    case TmdbFeed.TV_POPULAR:
      return {
        url: `${BASE_URL}/tv/popular?api_key=${TMDB_API_KEY}&page=${page}&language=${lang}`,
        defaultType: 'TV_SHOW',
      };
    case TmdbFeed.TV_TOP_RATED:
      return {
        url: `${BASE_URL}/tv/top_rated?api_key=${TMDB_API_KEY}&page=${page}&language=${lang}`,
        defaultType: 'TV_SHOW',
      };
    case TmdbFeed.TV_NEW_RELEASES:
      return {
        url: `${BASE_URL}/discover/tv?api_key=${TMDB_API_KEY}&page=${page}&language=${lang}&include_adult=false&sort_by=first_air_date.desc&vote_count.gte=20&first_air_date.lte=${today}`,
        defaultType: 'TV_SHOW',
      };
    case TmdbFeed.KIDS_TV_SHOWS:
      return {
        url: `${BASE_URL}/discover/tv?api_key=${TMDB_API_KEY}&page=${page}&language=${lang}&include_adult=false&with_genres=10762&sort_by=popularity.desc`,
        defaultType: 'TV_SHOW',
      };
    case TmdbFeed.DISCOVER_BY_GENRE: {
      const isTv = feedSpec.mediaType === 'TV';
      const genres = mapGenreIdsForDiscover([feedSpec.genreId], isTv);
      return {
        url: `${BASE_URL}/discover/${isTv ? 'tv' : 'movie'}?api_key=${TMDB_API_KEY}&with_genres=${genres}&page=${page}&language=${lang}&include_adult=false&sort_by=popularity.desc`,
        defaultType: isTv ? 'TV_SHOW' : 'MOVIE',
      };
    }
    case TmdbFeed.DISCOVER_BY_KEYWORD: {
      const isTv = feedSpec.mediaType === 'TV';
      return {
        url: `${BASE_URL}/discover/${isTv ? 'tv' : 'movie'}?api_key=${TMDB_API_KEY}&with_keywords=${encodeURIComponent(feedSpec.keywordId)}&page=${page}&language=${lang}&include_adult=false&sort_by=popularity.desc`,
        defaultType: isTv ? 'TV_SHOW' : 'MOVIE',
      };
    }
    case TmdbFeed.DISCOVER_FILTERED:
      return {
        url: buildDiscoverFilteredUrl(feedSpec, page, lang, country),
        defaultType: feedSpec.mediaType === 'TV' ? 'TV_SHOW' : 'MOVIE',
      };
    case TmdbFeed.RECOMMENDATIONS: {
      const ref = feedSpec.ref;
      const isTv = Boolean(ref?.isTvShow);
      return {
        url: `${BASE_URL}/${isTv ? 'tv' : 'movie'}/${ref.tmdbId}/recommendations?api_key=${TMDB_API_KEY}&page=${page}&language=${lang}`,
        defaultType: isTv ? 'TV_SHOW' : 'MOVIE',
      };
    }
    default:
      return null;
  }
}

async function fetchJson(url) {
  const currentKey = getTmdbApiKey();
  if (!currentKey) {
    throw new Error('TMDB_API_KEY is not configured');
  }
  let targetUrl = url;
  if (targetUrl.includes('api_key=') && !targetUrl.includes(`api_key=${currentKey}`)) {
    targetUrl = targetUrl.replace(/api_key=[^&]*/, `api_key=${currentKey}`);
  }
  let res;
  try {
    res = await fetch(targetUrl);
  } catch (error) {
    if (isNetworkFailure(error)) {
      connectivity.reportNetworkFailure();
      // Offline: answer with the last response seen for this request
      const lastKnown = await loadLastKnown(targetUrl);
      if (lastKnown) return lastKnown;
    }
    throw error;
  }
  connectivity.reportNetworkSuccess();
  if (!res.ok) {
    throw new Error(`TMDB HTTP ${res.status}`);
  }
  const data = await res.json();
  saveLastKnown(targetUrl, data);
  return data;
}

export function fetchFeedPage(feedSpec, page = 1) {
  const key = JSON.stringify([feedSpec, page, languageTag(), countryCode()]);
  return feedPageCache.getOrLoad(
    key,
    () => fetchFeedPageUncached(feedSpec, page),
    (r) => !r.errorMessage && r.movies.length > 0,
  );
}

async function fetchFeedPageUncached(feedSpec, page) {
  const feedType = typeof feedSpec === 'string' ? feedSpec : feedSpec.type;
  const lang = languageTag();
  const country = countryCode();

  try {
    if (feedType === TmdbFeed.DISCOVER) {
      return await fetchDiscoverPage(feedSpec, page, lang, country);
    }
    const kidsExtra = kidsExtraParams(feedType);
    if (kidsExtra) {
      let cert = getKidsCertification(country);
      if (sparseKidsCountries.has(cert.country)) {
        cert = { country: 'US', certificationLte: 'PG' };
      }
      const makeKidsUrl = (c) =>
        `${BASE_URL}/discover/movie?api_key=${TMDB_API_KEY}&page=${page}&language=${lang}&include_adult=false&${kidsExtra}&certification_country=${c.country}&certification.lte=${encodeURIComponent(c.certificationLte)}`;

      let data = await fetchJson(makeKidsUrl(cert));
      let results = (data.results || [])
        .map((r) => mapSummaryToMovieItem(r, 'MOVIE'))
        .filter(Boolean);

      if (page === 1 && cert.country !== 'US' && results.length < 5) {
        sparseKidsCountries.add(cert.country);
        const fallback = await fetchJson(makeKidsUrl({ country: 'US', certificationLte: 'PG' }));
        const fallbackResults = (fallback.results || [])
          .map((r) => mapSummaryToMovieItem(r, 'MOVIE'))
          .filter(Boolean);
        if (fallbackResults.length > results.length) {
          data = fallback;
          results = fallbackResults;
        }
      }

      const featured = results.filter((m) => Boolean(m.backgroundUrl));
      return {
        movies: results,
        featuredItems: (featured.length > 0 ? featured : results).slice(0, 5),
        hasMore: (data.page || page) < (data.total_pages || 1) && results.length > 0,
        page: data.page || page,
        totalPages: data.total_pages || 1,
        errorMessage: null,
      };
    }

    const built = buildFeedUrl(feedSpec, page, lang, country);
    if (!built) {
      return { movies: [], featuredItems: [], hasMore: false, page, totalPages: 1, errorMessage: null };
    }

    const data = await fetchJson(built.url);
    const movies = (data.results || [])
      .map((r) => mapSummaryToMovieItem(r, built.defaultType))
      .filter(Boolean);
    const featured = movies.filter((m) => Boolean(m.backgroundUrl));
    const currentPage = data.page || page;
    const totalPages = data.total_pages || 1;

    return {
      movies,
      featuredItems: (featured.length > 0 ? featured : movies).slice(0, 5),
      hasMore: currentPage < totalPages && movies.length > 0,
      page: currentPage,
      totalPages,
      errorMessage: null,
    };
  } catch (err) {
    return {
      movies: [],
      featuredItems: [],
      hasMore: false,
      page,
      totalPages: 1,
      errorMessage: err?.message || 'Unknown error',
    };
  }
}

export async function loadFeedCatalog(specs) {
  const entries = await Promise.all(
    specs.map(async (spec) => {
      const result = await fetchFeedPage(spec.feed, 1);
      return { spec, result };
    }),
  );

  const featuredSeen = new Set();
  const featuredItems = [];
  for (const { spec, result } of entries) {
    if (!spec.includeInFeatured) continue;
    for (const item of result.featuredItems) {
      if (!featuredSeen.has(item.url)) {
        featuredSeen.add(item.url);
        featuredItems.push(item);
        if (featuredItems.length >= 5) break;
      }
    }
    if (featuredItems.length >= 5) break;
  }

  return {
    entries,
    featuredItems,
  };
}

export async function getMovieCategories() {
  const lang = languageTag();
  const cacheKey = 'movie:' + lang;
  if (categoriesCache.has(cacheKey)) return categoriesCache.get(cacheKey);
  try {
    const data = await fetchJson(`${BASE_URL}/genre/movie/list?api_key=${TMDB_API_KEY}&language=${lang}`);
    const cats = (data.genres || []).map((g) => ({
      id: g.id,
      name: g.name,
      url: String(g.id),
    }));
    categoriesCache.set(cacheKey, cats);
    return cats;
  } catch {
    return [];
  }
}

export async function getTvCategories() {
  const lang = languageTag();
  const cacheKey = 'tv:' + lang;
  if (categoriesCache.has(cacheKey)) return categoriesCache.get(cacheKey);
  try {
    const data = await fetchJson(`${BASE_URL}/genre/tv/list?api_key=${TMDB_API_KEY}&language=${lang}`);
    const cats = (data.genres || []).map((g) => ({
      id: g.id,
      name: g.name,
      url: String(g.id),
    }));
    categoriesCache.set(cacheKey, cats);
    return cats;
  } catch {
    return [];
  }
}

export async function getMergedCategories() {
  const [movieCats, tvCats] = await Promise.all([getMovieCategories(), getTvCategories()]);
  const seen = new Set();
  const merged = [];
  for (const cat of [...movieCats, ...tvCats]) {
    if (!seen.has(cat.id)) {
      seen.add(cat.id);
      merged.push(cat);
    }
  }
  return merged;
}

export function searchMulti(query, page = 1) {
  const trimmed = String(query || '').trim();
  if (!trimmed) return Promise.resolve({ movies: [], tvShows: [], errorMessage: null });
  const key = JSON.stringify([trimmed, page, languageTag()]);
  return searchCache.getOrLoad(
    key,
    () => searchMultiUncached(trimmed, page),
    (r) => !r.errorMessage && r.movies.length + r.tvShows.length > 0,
  );
}

async function searchMultiUncached(trimmed, page) {
  const lang = languageTag();
  try {
    const data = await fetchJson(
      `${BASE_URL}/search/multi?api_key=${TMDB_API_KEY}&query=${encodeURIComponent(trimmed)}&page=${page}&language=${lang}&include_adult=false`,
    );
    const items = (data.results || [])
      .map((r) => mapSummaryToMovieItem(r, null))
      .filter(Boolean);
    return {
      movies: items.filter((m) => !m.isTvShow),
      tvShows: items.filter((m) => m.isTvShow),
      isPersonFirst: data.results?.[0]?.media_type === 'person',
      errorMessage: null,
    };
  } catch (err) {
    return {
      movies: [],
      tvShows: [],
      errorMessage: err?.message || 'Search failed',
    };
  }
}

const PERSON_ROLES = { Acting: 'ACTOR', Directing: 'DIRECTOR', Writing: 'WRITER' };

/** Actors, directors and writers with a photo; TMDB also lists crew nobody searches for. */
export async function searchPeople(query) {
  const data = await fetchJson(
    `${BASE_URL}/search/person?api_key=${TMDB_API_KEY}&query=${encodeURIComponent(query)}&language=${languageTag()}&include_adult=false`,
  );
  return (data.results || [])
    .filter((p) => p.name && p.profile_path && PERSON_ROLES[p.known_for_department])
    .map((p) => ({
      id: p.id,
      role: PERSON_ROLES[p.known_for_department],
      name: p.name,
      avatarUrl: `${PROFILE_BASE_URL}${p.profile_path}`,
      url: String(p.id),
    }));
}

/** Id of the TMDB keyword called exactly `name`, or null. TMDB keywords exist in English only. */
export async function findKeywordId(name) {
  const data = await fetchJson(
    `${BASE_URL}/search/keyword?api_key=${TMDB_API_KEY}&query=${encodeURIComponent(name)}`,
  );
  return (data.results || []).find((k) => String(k.name).toLowerCase() === name.toLowerCase())?.id ?? null;
}

export function extractCertification(data, isTv, country) {
  const wanted = String(country || 'US').toUpperCase();
  if (isTv) {
    const list = data?.content_ratings?.results || [];
    const hit = list.find((r) => r.iso_3166_1 === wanted) || list.find((r) => r.iso_3166_1 === 'US');
    return hit?.rating || null;
  }
  const list = data?.release_dates?.results || [];
  const pick = (code) => {
    const entry = list.find((r) => r.iso_3166_1 === code);
    return (entry?.release_dates || []).map((d) => d.certification).find((c) => c && c.trim()) || null;
  };
  return pick(wanted) || pick('US');
}

export function extractLogoUrl(images, preferredLang) {
  const logos = images?.logos || [];
  if (logos.length === 0) return null;
  const rank = (l) => (l.iso_639_1 === preferredLang ? 0 : l.iso_639_1 === 'en' ? 1 : 2);
  const isSvg = (l) => String(l.file_path || '').toLowerCase().endsWith('.svg');
  const best = [...logos].sort(
    (a, b) =>
      Number(isSvg(a)) - Number(isSvg(b)) ||
      rank(a) - rank(b) ||
      (b.vote_average || 0) - (a.vote_average || 0),
  )[0];
  return best?.file_path ? `https://image.tmdb.org/t/p/w500${best.file_path}` : null;
}

function extractTrailerUrl(videosResult, preferredLang) {
  const list = (videosResult?.results || []).filter(
    (v) => v.site === 'YouTube' && typeof v.key === 'string' && v.key.trim().length > 0,
  );
  if (list.length === 0) return null;
  const chosen =
    list.find((v) => v.type === 'Trailer' && v.iso_639_1 === preferredLang) ||
    list.find((v) => v.type === 'Trailer') ||
    list[0];
  return `https://www.youtube.com/watch?v=${chosen.key}`;
}

function mapCreditsToActors(raw, isTv) {
  const seen = new Set();
  const actors = [];
  const pushActor = (id, name, profilePath, role, character = null) => {
    const key = `${role}_${id}`;
    if (seen.has(key) || !name) return;
    seen.add(key);
    actors.push({
      id,
      role,
      name,
      ...(role === 'ACTOR' ? { character: String(character || '').trim() || null } : {}),
      avatarUrl: profilePath ? `${PROFILE_BASE_URL}${profilePath}` : null,
      url: String(id),
    });
  };

  if (isTv && Array.isArray(raw.created_by)) {
    for (const c of raw.created_by) {
      pushActor(c.id, c.name, c.profile_path, 'WRITER');
    }
  }

  const writingJobs = new Set(['Writer', 'Screenplay', 'Story', 'Creator', 'Novel']);
  for (const crew of raw.credits?.crew || []) {
    if (crew.job === 'Director') {
      pushActor(crew.id, crew.name, crew.profile_path, 'DIRECTOR');
    } else if (crew.department === 'Writing' || writingJobs.has(crew.job)) {
      pushActor(crew.id, crew.name, crew.profile_path, 'WRITER');
    }
  }

  for (const member of raw.credits?.cast || []) {
    pushActor(member.id, member.name, member.profile_path, 'ACTOR', member.character);
  }
  return actors;
}

const mediaDetailsCache = new Map();
const mediaDetailsInFlight = new Map();
const MAX_DETAILS_CACHE_SIZE = 150;

function buildDetailsCacheKey(ref) {
  const lang = languageTag();
  return `${ref.canonicalKey}_${ref.isTvShow ? 'tv' : 'movie'}_${lang}`;
}

export function getCachedMediaDetails(rawRequest) {
  const ref =
    typeof rawRequest === 'string'
      ? parseMediaRef(rawRequest)
      : parseMediaRef(rawRequest?.url, rawRequest?.isTvShow);
  if (!ref) return null;
  const cacheKey = buildDetailsCacheKey(ref);
  return mediaDetailsCache.get(cacheKey) || null;
}

export function clearMediaDetailsCache() {
  clearFeedCaches();
  mediaDetailsCache.clear();
  mediaDetailsInFlight.clear();
}

async function fetchMediaDetailsDirect(ref) {
  const lang = languageTag();
  const langCode = languageCode();
  const videoLangs = [...new Set([langCode, 'en', 'null'])].join(',');
  const imageLangs = [...new Set([langCode, 'en', 'null'])].join(',');
  const append = ref.isTvShow
    ? 'credits,recommendations,similar,videos,external_ids,keywords,images,content_ratings'
    : 'credits,recommendations,similar,videos,external_ids,keywords,images,release_dates';
  const imageParam = `&include_image_language=${encodeURIComponent(imageLangs)}`;

  if (!ref.isTvShow) {
    const data = await fetchJson(
      `${BASE_URL}/movie/${ref.tmdbId}?api_key=${TMDB_API_KEY}&language=${lang}&append_to_response=${append}&include_video_language=${encodeURIComponent(videoLangs)}${imageParam}`,
    );
    const collectionId = data.belongs_to_collection?.id;
    let collectionMovies = [];
    if (collectionId) {
      try {
        const colData = await fetchJson(
          `${BASE_URL}/collection/${collectionId}?api_key=${TMDB_API_KEY}&language=${lang}`,
        );
        const mapped = (colData?.parts || [])
          .slice()
          .sort((a, b) => (a.release_date || '9999').localeCompare(b.release_date || '9999'))
          .map((r) => mapSummaryToMovieItem(r, 'MOVIE'))
          .filter(Boolean);
        if (mapped.length > 1) {
          collectionMovies = mapped;
        }
      } catch {
        // Collection fetch is best-effort; ignore failures
      }
    }
    const voteAvg = typeof data.vote_average === 'number' && data.vote_average > 0 ? data.vote_average : null;
    const year = data.release_date ? Number.parseInt(data.release_date.slice(0, 4), 10) : null;
    return {
      tmdbId: data.id,
      imdbId: data.external_ids?.imdb_id || data.imdb_id || null,
      baseItem: {
        url: makeMovieKey(data.id),
        titlePl: data.title || '',
        titleEn: data.original_title || null,
        posterUrl: data.poster_path ? `${POSTER_BASE_URL}${data.poster_path}` : '',
        backgroundUrl: data.backdrop_path ? `${BACKDROP_BASE_URL}${data.backdrop_path}` : '',
        description: data.overview || '',
        year: Number.isFinite(year) ? year : null,
        tiwiRating: voteAvg,
        filmanRating: voteAvg,
        imdbRating: voteAvg,
        isTvShow: false,
        genreIds: (data.genres || []).map((g) => g.id),
        originalLanguage: data.original_language || null,
      },
      actors: mapCreditsToActors(data, false),
      categories: (data.genres || []).map((g) => ({ id: g.id, name: g.name, url: String(g.id) })),
      tags: (data.keywords?.keywords || []).map((keyword) => ({
        name: keyword.name,
        url: String(keyword.id),
        id: keyword.id,
      })),
      metaInfo: {
        year: Number.isFinite(year) ? year : null,
        duration: formatDuration(data.runtime),
        runtimeMinutes: data.runtime || null,
        countries: (data.production_countries || []).map((c) => c.name).filter(Boolean),
      },
      similarMovies: (data.similar?.results || [])
        .map((r) => mapSummaryToMovieItem(r, 'MOVIE'))
        .filter(Boolean),
      collectionMovies,
      recommendations: (data.recommendations?.results || [])
        .map((r) => mapSummaryToMovieItem(r, 'MOVIE'))
        .filter(Boolean),
      recommendationsTotalPages: data.recommendations?.total_pages || 1,
      trailerUrl: extractTrailerUrl(data.videos, langCode),
      certification: extractCertification(data, false, countryCode()),
      releaseInfo: parseReleaseInfo(data),
      logoUrl: extractLogoUrl(data.images, langCode),
    };
  }

  const tvData = await fetchJson(
    `${BASE_URL}/tv/${ref.tmdbId}?api_key=${TMDB_API_KEY}&language=${lang}&append_to_response=${append}&include_video_language=${encodeURIComponent(videoLangs)}${imageParam}`,
  );

  const validSeasons = (tvData.seasons || []).filter((s) => s.season_number > 0);
  const seasonDetailsList = await Promise.all(
    validSeasons.map((s) =>
      fetchJson(
        `${BASE_URL}/tv/${ref.tmdbId}/season/${s.season_number}?api_key=${TMDB_API_KEY}&language=${lang}`,
      ).catch(() => ({ season_number: s.season_number, name: s.name, episodes: [] })),
    ),
  );

  const mappedSeasons = seasonDetailsList.map((s) => ({
    seasonNumber: s.season_number,
    name: s.name || `Season ${s.season_number}`,
    episodes: (s.episodes || []).map((ep) => ({
      title: ep.name || `Episode ${ep.episode_number}`,
      overview: ep.overview || '',
      stillPath: ep.still_path || null,
      seasonNumber: s.season_number,
      episodeNumber: ep.episode_number,
      url: makeEpisodeKey(tvData.id, s.season_number, ep.episode_number),
    })),
  }));

  let currentEpisodeTitle = null;
  let nextEpisodeUrl = null;
  let prevEpisodeUrl = null;

  if (ref.season !== null && ref.episode !== null) {
    const sIdx = mappedSeasons.findIndex((s) => s.seasonNumber === ref.season);
    const epList = mappedSeasons[sIdx]?.episodes || [];
    const eIdx = epList.findIndex((ep) => ep.episodeNumber === ref.episode);
    if (eIdx !== -1) {
      currentEpisodeTitle = epList[eIdx].title;
      const nextEp = epList[eIdx + 1] || mappedSeasons[sIdx + 1]?.episodes?.[0] || null;
      nextEpisodeUrl = nextEp?.url || null;
      const prevEp =
        eIdx > 0
          ? epList[eIdx - 1]
          : mappedSeasons[sIdx - 1]?.episodes?.[mappedSeasons[sIdx - 1].episodes.length - 1] || null;
      prevEpisodeUrl = prevEp?.url || null;
    }
  }

  const canonicalUrl =
    ref.season !== null && ref.episode !== null
      ? makeEpisodeKey(tvData.id, ref.season, ref.episode)
      : makeShowKey(tvData.id);
  const voteAvg = typeof tvData.vote_average === 'number' && tvData.vote_average > 0 ? tvData.vote_average : null;
  const year = tvData.first_air_date ? Number.parseInt(tvData.first_air_date.slice(0, 4), 10) : null;
  const runtimeMin =
    (Array.isArray(tvData.episode_run_time) && tvData.episode_run_time[0]) ||
    tvData.last_episode_to_air?.runtime ||
    null;

  return {
    tmdbId: tvData.id,
    imdbId: tvData.external_ids?.imdb_id || null,
    baseItem: {
      url: canonicalUrl,
      seriesUrl: makeShowKey(tvData.id),
      seasonNumber: ref.season,
      episodeNumber: ref.episode,
      seriesTitle: tvData.name || '',
      episodeTitle: currentEpisodeTitle,
      nextEpisodeUrl,
      prevEpisodeUrl,
      titlePl: currentEpisodeTitle ? `${tvData.name} - S${ref.season}E${ref.episode}` : tvData.name || '',
      titleEn: tvData.original_name || null,
      posterUrl: tvData.poster_path ? `${POSTER_BASE_URL}${tvData.poster_path}` : '',
      backgroundUrl: tvData.backdrop_path ? `${BACKDROP_BASE_URL}${tvData.backdrop_path}` : '',
      description: tvData.overview || '',
      year: Number.isFinite(year) ? year : null,
      tiwiRating: voteAvg,
      filmanRating: voteAvg,
      imdbRating: voteAvg,
      isTvShow: true,
      seasons: mappedSeasons,
      genreIds: (tvData.genres || []).map((g) => g.id),
      originalLanguage: tvData.original_language || null,
    },
    actors: mapCreditsToActors(tvData, true),
    categories: (tvData.genres || []).map((g) => ({ id: g.id, name: g.name, url: String(g.id) })),
    tags: (tvData.keywords?.results || []).map((keyword) => ({
      name: keyword.name,
      url: String(keyword.id),
      id: keyword.id,
    })),
    metaInfo: {
      year: Number.isFinite(year) ? year : null,
      duration: formatDuration(runtimeMin),
      runtimeMinutes: runtimeMin,
      countries: Array.isArray(tvData.origin_country) ? tvData.origin_country : [],
    },
    similarMovies: (tvData.similar?.results || [])
      .map((r) => mapSummaryToMovieItem(r, 'TV_SHOW'))
      .filter(Boolean),
    recommendations: (tvData.recommendations?.results || [])
      .map((r) => mapSummaryToMovieItem(r, 'TV_SHOW'))
      .filter(Boolean),
    recommendationsTotalPages: tvData.recommendations?.total_pages || 1,
    trailerUrl: extractTrailerUrl(tvData.videos, langCode),
    certification: extractCertification(tvData, true, countryCode()),
    releaseInfo: { releaseDate: tvData.first_air_date || null, homeDate: tvData.first_air_date || null },
    logoUrl: extractLogoUrl(tvData.images, langCode),
  };
}

export async function getMediaDetails(rawRequest) {
  const ref =
    typeof rawRequest === 'string'
      ? parseMediaRef(rawRequest)
      : parseMediaRef(rawRequest?.url, rawRequest?.isTvShow);
  if (!ref) return null;

  const cacheKey = buildDetailsCacheKey(ref);
  if (mediaDetailsCache.has(cacheKey)) {
    return mediaDetailsCache.get(cacheKey);
  }
  if (mediaDetailsInFlight.has(cacheKey)) {
    return mediaDetailsInFlight.get(cacheKey);
  }

  const fetchPromise = (async () => {
    try {
      const result = await fetchMediaDetailsDirect(ref);
      if (result) {
        if (mediaDetailsCache.size >= MAX_DETAILS_CACHE_SIZE) {
          const oldestKey = mediaDetailsCache.keys().next().value;
          mediaDetailsCache.delete(oldestKey);
        }
        mediaDetailsCache.set(cacheKey, result);
      }
      return result;
    } finally {
      mediaDetailsInFlight.delete(cacheKey);
    }
  })();

  mediaDetailsInFlight.set(cacheKey, fetchPromise);
  return fetchPromise;
}

const WRITER_JOBS = new Set(['Writer', 'Screenplay', 'Story', 'Creator', 'Novel']);

/** Credits of a person loaded with `combined_credits` appended. */
function splitCredits(person) {
  const crew = person.combined_credits?.crew || [];
  return {
    directed: crew.filter((c) => c.job === 'Director'),
    written: crew.filter((c) => c.department === 'Writing' || WRITER_JOBS.has(c.job)),
    acted: person.combined_credits?.cast || [],
  };
}

export async function getActorDetails(personId) {
  const id = Number.parseInt(String(personId), 10);
  if (!Number.isFinite(id) || id <= 0) return null;
  const lang = languageTag();
  const data = await fetchJson(
    `${BASE_URL}/person/${id}?api_key=${TMDB_API_KEY}&language=${lang}&append_to_response=combined_credits`,
  );

  const dedupeMap = (items) => {
    const seen = new Set();
    const out = [];
    for (const raw of items) {
      const mapped = mapSummaryToMovieItem(raw, null);
      if (mapped && !seen.has(mapped.url)) {
        seen.add(mapped.url);
        out.push(mapped);
      }
    }
    return out;
  };

  const { directed, written, acted } = splitCredits(data);

  return {
    name: data.name || '',
    avatarUrl: data.profile_path ? `${PROFILE_BASE_URL}${data.profile_path}` : '',
    birthDate: data.birthday || null,
    birthPlace: data.place_of_birth || null,
    description: data.biography || '',
    moviesDirector: dedupeMap(directed),
    moviesWriter: dedupeMap(written),
    moviesCast: dedupeMap(acted),
  };
}

/** Cinema releases this old may still have a digital release that is news. */
const CREDIT_LOOKBACK_DAYS = 270;
const CREDIT_LOOKAHEAD_DAYS = 180;
const MAX_TITLES_PER_PERSON = 20;
const TALK_AND_NEWS_GENRES = [10767, 10763];
const SELF_APPEARANCE = /^\s*(self|himself|herself|themselves)\b|archive footage/i;

/** Credits worth checking: near today, with a poster, and not a guest seat in a talk show. */
export function releaseCandidates(person, today) {
  const from = isoDayPlus(today, -CREDIT_LOOKBACK_DAYS);
  const to = isoDayPlus(today, CREDIT_LOOKAHEAD_DAYS);
  const { directed, written, acted } = splitCredits(person);
  const seen = new Set();
  return [
    ...directed.map((raw) => ({ raw, role: 'DIRECTOR' })),
    ...acted
      .filter(
        (raw) =>
          !(raw.genre_ids || []).some((id) => TALK_AND_NEWS_GENRES.includes(id)) &&
          !SELF_APPEARANCE.test(raw.character || ''),
      )
      .map((raw) => ({ raw, role: 'ACTOR' })),
    ...written.map((raw) => ({ raw, role: 'WRITER' })),
  ]
    .filter(({ raw }) => {
      const date = raw.release_date || raw.first_air_date || '';
      const key = `${raw.media_type}_${raw.id}`;
      if (!raw.poster_path || date < from || date > to || seen.has(key)) return false;
      seen.add(key);
      return true;
    })
    .sort((a, b) => (b.raw.popularity || 0) - (a.raw.popularity || 0))
    .slice(0, MAX_TITLES_PER_PERSON);
}

/** Recent and upcoming titles of a person: `{ movie, role, release }`. */
export async function getPersonReleases(personId) {
  const lang = languageTag();
  const today = todayIsoDate();
  const person = await fetchJson(
    `${BASE_URL}/person/${personId}?api_key=${TMDB_API_KEY}&language=${lang}&append_to_response=combined_credits`,
  );
  return Promise.all(
    releaseCandidates(person, today).map(async ({ raw, role }) => {
      // The list is kept in localStorage, so without the texts the row does not show.
      const { description, genreIds, ...movie } = mapSummaryToMovieItem(raw);
      const date = raw.release_date || raw.first_air_date;
      let release = { releaseDate: date, homeDate: movie.isTvShow ? date : null };
      if (!movie.isTvShow && date <= today) {
        // Only the movie itself knows whether it left the cinemas.
        release = await fetchJson(
          `${BASE_URL}/movie/${raw.id}?api_key=${TMDB_API_KEY}&append_to_response=release_dates`,
        ).then(parseReleaseInfo, () => release);
      }
      return { movie, role, release };
    }),
  );
}

export async function getImdbId(ref) {
  if (!ref?.tmdbId) return null;
  try {
    const data = await fetchJson(
      `${BASE_URL}/${ref.isTvShow ? 'tv' : 'movie'}/${ref.tmdbId}/external_ids?api_key=${TMDB_API_KEY}`,
    );
    return data.imdb_id || null;
  } catch {
    return null;
  }
}

export async function getTvSummaryForEpisodeCheck(tmdbId) {
  const lang = languageTag();
  try {
    const data = await fetchJson(`${BASE_URL}/tv/${tmdbId}?api_key=${TMDB_API_KEY}&language=${lang}`);
    const lastEp = data.last_episode_to_air;
    const latestEpisodeKey =
      lastEp?.season_number != null && lastEp?.episode_number != null
        ? makeEpisodeKey(tmdbId, lastEp.season_number, lastEp.episode_number)
        : null;
    return {
      title: data.name || '',
      posterUrl: data.poster_path ? `${POSTER_BASE_URL}${data.poster_path}` : '',
      backgroundUrl: data.backdrop_path ? `${BACKDROP_BASE_URL}${data.backdrop_path}` : '',
      totalEpisodes: Number(data.number_of_episodes) || 0,
      latestEpisodeKey,
    };
  } catch {
    return null;
  }
}

// ---------------------------------------------------------------------------
// Lightweight detail fetches built on append_to_response. Used for the taste
// profile (keywords, credits, recommendations, similar in one request) and for
// hero enrichment (logo, trailer, age rating, genres and runtime in one request).
// ---------------------------------------------------------------------------

const profileDetailsCache = new Map();
const heroEnrichmentCache = new Map();
const MAX_LIGHT_CACHE_SIZE = 120;

function rememberLight(cache, key, value) {
  if (cache.size >= MAX_LIGHT_CACHE_SIZE) {
    cache.delete(cache.keys().next().value);
  }
  cache.set(key, value);
}

export function clearLightDetailsCaches() {
  clearFeedCaches();
  profileDetailsCache.clear();
  heroEnrichmentCache.clear();
}

export async function getProfileDetails(rawRequest) {
  const ref =
    typeof rawRequest === 'string'
      ? parseMediaRef(rawRequest)
      : parseMediaRef(rawRequest?.url, rawRequest?.isTvShow);
  if (!ref) return null;
  const key = buildDetailsCacheKey(ref);
  if (profileDetailsCache.has(key)) return profileDetailsCache.get(key);

  const lang = languageTag();
  const type = ref.isTvShow ? 'tv' : 'movie';
  const data = await fetchJson(
    `${BASE_URL}/${type}/${ref.tmdbId}?api_key=${TMDB_API_KEY}&language=${lang}&append_to_response=keywords,credits,recommendations,similar`,
  );
  const defaultType = ref.isTvShow ? 'TV_SHOW' : 'MOVIE';
  const directors = ref.isTvShow
    ? (data.created_by || []).map((p) => ({ id: p.id, name: p.name }))
    : (data.credits?.crew || [])
        .filter((p) => p.job === 'Director')
        .map((p) => ({ id: p.id, name: p.name }));
  const result = {
    key: ref.canonicalKey,
    isTvShow: ref.isTvShow,
    title: data.title || data.name || '',
    genreIds: (data.genres || []).map((g) => g.id),
    keywords: ((ref.isTvShow ? data.keywords?.results : data.keywords?.keywords) || []).map((k) => ({
      id: k.id,
      name: k.name,
    })),
    directors: directors.slice(0, 2),
    cast: (data.credits?.cast || []).slice(0, 3).map((p) => ({ id: p.id, name: p.name })),
    recommendations: (data.recommendations?.results || [])
      .map((r) => mapSummaryToMovieItem(r, defaultType))
      .filter(Boolean),
    similar: (data.similar?.results || [])
      .map((r) => mapSummaryToMovieItem(r, defaultType))
      .filter(Boolean),
  };
  rememberLight(profileDetailsCache, key, result);
  return result;
}

export async function getHeroEnrichment(rawRequest) {
  const cached = getCachedMediaDetails(rawRequest);
  if (cached) {
    return {
      logoUrl: cached.logoUrl || null,
      trailerUrl: cached.trailerUrl || null,
      certification: cached.certification || null,
      genres: (cached.categories || []).map((c) => c.name),
      duration: cached.metaInfo?.duration || null,
    };
  }
  const ref =
    typeof rawRequest === 'string'
      ? parseMediaRef(rawRequest)
      : parseMediaRef(rawRequest?.url, rawRequest?.isTvShow);
  if (!ref) return null;
  const key = buildDetailsCacheKey(ref);
  if (heroEnrichmentCache.has(key)) return heroEnrichmentCache.get(key);

  const lang = languageTag();
  const langCode = languageCode();
  const langs = [...new Set([langCode, 'en', 'null'])].join(',');
  const type = ref.isTvShow ? 'tv' : 'movie';
  const append = ref.isTvShow ? 'images,videos,content_ratings' : 'images,videos,release_dates';
  const data = await fetchJson(
    `${BASE_URL}/${type}/${ref.tmdbId}?api_key=${TMDB_API_KEY}&language=${lang}&append_to_response=${append}&include_image_language=${encodeURIComponent(langs)}&include_video_language=${encodeURIComponent(langs)}`,
  );
  const result = {
    logoUrl: extractLogoUrl(data.images, langCode),
    trailerUrl: extractTrailerUrl(data.videos, langCode),
    certification: extractCertification(data, ref.isTvShow, countryCode()),
    genres: (data.genres || []).map((g) => g.name),
    duration: formatDuration(
      ref.isTvShow ? data.episode_run_time?.[0] || data.last_episode_to_air?.runtime : data.runtime,
    ),
  };
  rememberLight(heroEnrichmentCache, key, result);
  return result;
}
