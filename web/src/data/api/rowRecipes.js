import { mapGenreIdsForDiscover } from '../../i18n/locale.js';
import { TmdbFeed } from './tmdbClient.js';
import { pickOne, randomPage } from './rowRandom.js';

// A recipe describes one row: how to fetch it, how to title it and a stable signature
// used to avoid repeating the same combination twice in a session.

export const RowScope = {
  HOME: 'home',
  MOVIES: 'movies',
  TV: 'tv',
  KIDS: 'kids',
};

const MOVIE_GENRES = [28, 12, 16, 35, 80, 99, 18, 10751, 14, 36, 27, 10402, 9648, 10749, 878, 53, 10752, 37];
const TV_GENRES = [10759, 16, 35, 80, 99, 18, 10751, 9648, 10765, 10768, 37];
const KIDS_MOVIE_GENRES = [16, 10751, 12, 14, 35];
const DECADES = [1970, 1980, 1990, 2000, 2010, 2020];
const KIDS_DECADES = [1980, 1990, 2000, 2010, 2020];

const STUDIOS = [
  { id: 41077, name: 'A24' },
  { id: 420, name: 'Marvel Studios' },
  { id: 3, name: 'Pixar' },
  { id: 2, name: 'Walt Disney Pictures' },
  { id: 521, name: 'DreamWorks Animation' },
  { id: 10342, name: 'Studio Ghibli' },
  { id: 3172, name: 'Blumhouse' },
  { id: 1632, name: 'Lionsgate' },
  { id: 174, name: 'Warner Bros.' },
  { id: 33, name: 'Universal Pictures' },
  { id: 4, name: 'Paramount Pictures' },
  { id: 5, name: 'Columbia Pictures' },
];

const KIDS_STUDIOS = [
  { id: 2, name: 'Walt Disney Pictures' },
  { id: 3, name: 'Pixar' },
  { id: 521, name: 'DreamWorks Animation' },
  { id: 10342, name: 'Studio Ghibli' },
  { id: 6704, name: 'Illumination' },
  { id: 9383, name: 'Blue Sky Studios' },
  { id: 2785, name: 'Warner Animation' },
];

// Verified TMDB keyword ids. titleKey points to an i18n string.
const KEYWORDS = [
  { id: 9715, titleKey: 'row_kw_superhero' },
  { id: 4565, titleKey: 'row_kw_dystopia' },
  { id: 12377, titleKey: 'row_kw_zombie' },
  { id: 9882, titleKey: 'row_kw_space' },
  { id: 4344, titleKey: 'row_kw_musical' },
  { id: 9799, titleKey: 'row_kw_romcom' },
  { id: 9748, titleKey: 'row_kw_revenge' },
  { id: 9672, titleKey: 'row_kw_true_story' },
  { id: 818, titleKey: 'row_kw_based_on_book' },
  { id: 10714, titleKey: 'row_kw_serial_killer' },
];

const GENERIC_KINDS = [
  { kind: 'genre_best', weight: 3 },
  { kind: 'genre_popular', weight: 2 },
  { kind: 'genre_decade', weight: 3 },
  { kind: 'decade_best', weight: 2 },
  { kind: 'hidden_gems', weight: 3 },
  { kind: 'studio', weight: 1.5 },
  { kind: 'keyword', weight: 2 },
];

const PERSONAL_KINDS = [
  { kind: 'because', weight: 3 },
  { kind: 'director', weight: 2 },
  { kind: 'actor', weight: 2 },
  { kind: 'profile_keyword', weight: 2 },
];

export function pickWeighted(items, rng, exclude = null) {
  const pool = items.filter((i) => i.kind !== exclude);
  const list = pool.length > 0 ? pool : items;
  const total = list.reduce((sum, i) => sum + i.weight, 0);
  let roll = rng() * total;
  for (const item of list) {
    roll -= item.weight;
    if (roll <= 0) return item.kind;
  }
  return list[list.length - 1].kind;
}

function genreName(ctx, isTv, id) {
  return (isTv ? ctx.genreNames?.tv : ctx.genreNames?.movie)?.get(id) || null;
}

function decadeRange(decade) {
  return { dateGte: `${decade}-01-01`, dateLte: `${decade + 9}-12-31` };
}

function discoverRecipe({ kind, mediaType, kids, signature, titleKey, titleArgs, params, maxPage, rng }) {
  const spec = { type: TmdbFeed.DISCOVER, mediaType, kids: Boolean(kids), params };
  return {
    kind,
    mediaType,
    signature,
    titleKey,
    titleArgs,
    spec,
    page: randomPage(rng, maxPage),
  };
}

function genreParam(genreId, isTv) {
  return mapGenreIdsForDiscover([genreId], isTv);
}

function pickMediaType(ctx, rng) {
  if (ctx.scope === RowScope.MOVIES) return 'MOVIE';
  if (ctx.scope === RowScope.TV) return 'TV';
  if (ctx.scope === RowScope.KIDS) return rng() < 0.65 ? 'MOVIE' : 'TV';
  return rng() < 0.5 ? 'MOVIE' : 'TV';
}

function makeGenericRecipe(kind, ctx, rng) {
  const kids = ctx.scope === RowScope.KIDS;
  const mediaType = pickMediaType(ctx, rng);
  const isTv = mediaType === 'TV';
  const minVotes = isTv ? 150 : 300;

  // Kids TV is restricted to the dedicated kids genre; there is no certification filter for TV.
  const pickGenre = () => {
    if (kids) return isTv ? 10762 : pickOne(KIDS_MOVIE_GENRES, rng);
    return pickOne(isTv ? TV_GENRES : MOVIE_GENRES, rng);
  };
  const decades = kids ? KIDS_DECADES : DECADES;

  switch (kind) {
    case 'genre_best':
    case 'genre_popular': {
      const genreId = pickGenre();
      const name = kids && isTv ? genreName(ctx, true, 10762) : genreName(ctx, isTv, genreId);
      if (!name) return null;
      const best = kind === 'genre_best';
      const kidsTv = kids && isTv;
      return discoverRecipe({
        kind,
        mediaType,
        kids,
        rng,
        signature: `${kind}:${mediaType}:${genreId}`,
        titleKey: kidsTv
          ? best ? 'row_kids_tv_best' : 'row_kids_tv_popular'
          : best ? 'row_best_of_genre' : 'row_popular_genre',
        titleArgs: kidsTv ? [] : [name],
        params: {
          withGenres: genreParam(genreId, isTv),
          sortBy: best ? 'rating' : 'popularity',
          voteCountGte: best ? minVotes : 100,
        },
        maxPage: best ? 3 : 6,
      });
    }
    case 'genre_decade': {
      const genreId = pickGenre();
      const name = kids && isTv ? genreName(ctx, true, 10762) : genreName(ctx, isTv, genreId);
      const decade = pickOne(decades, rng);
      if (!name) return null;
      return discoverRecipe({
        kind,
        mediaType,
        kids,
        rng,
        signature: `${kind}:${mediaType}:${genreId}:${decade}`,
        titleKey: kids && isTv ? 'row_kids_tv_decade' : 'row_genre_decade',
        titleArgs: kids && isTv ? [String(decade)] : [name, String(decade)],
        params: {
          withGenres: genreParam(genreId, isTv),
          ...decadeRange(decade),
          sortBy: 'rating',
          voteCountGte: 100,
        },
        maxPage: 2,
      });
    }
    case 'decade_best': {
      const decade = pickOne(decades, rng);
      return discoverRecipe({
        kind,
        mediaType,
        kids,
        rng,
        signature: `${kind}:${mediaType}:${decade}`,
        titleKey: 'row_decade_best',
        titleArgs: [String(decade)],
        params: {
          ...decadeRange(decade),
          ...(kids ? { withGenres: isTv ? '10762' : '16|10751' } : {}),
          sortBy: 'rating',
          voteCountGte: isTv ? 200 : 500,
        },
        maxPage: 3,
      });
    }
    case 'hidden_gems': {
      const withGenre = kids || rng() < 0.5;
      const genreId = withGenre ? pickGenre() : null;
      const name = genreId ? (kids && isTv ? genreName(ctx, true, 10762) : genreName(ctx, isTv, genreId)) : null;
      if (genreId && !name) return null;
      return discoverRecipe({
        kind,
        mediaType,
        kids,
        rng,
        signature: `${kind}:${mediaType}:${genreId || 'any'}`,
        titleKey: kids && isTv ? 'row_kids_tv_gems' : name ? 'row_hidden_gems_genre' : 'row_hidden_gems',
        titleArgs: name && !(kids && isTv) ? [name] : [],
        params: {
          ...(genreId ? { withGenres: genreParam(genreId, isTv) } : {}),
          sortBy: 'rating',
          voteAverageGte: 7.4,
          voteCountGte: 150,
          voteCountLte: 2500,
        },
        maxPage: 3,
      });
    }
    case 'studio': {
      if (isTv) return null;
      const studio = pickOne(kids ? KIDS_STUDIOS : STUDIOS, rng);
      return discoverRecipe({
        kind,
        mediaType: 'MOVIE',
        kids,
        rng,
        signature: `${kind}:${studio.id}`,
        titleKey: 'row_from_studio',
        titleArgs: [studio.name],
        params: { withCompanies: String(studio.id), sortBy: 'popularity', voteCountGte: 100 },
        maxPage: 4,
      });
    }
    case 'keyword': {
      if (kids) return null;
      const kw = pickOne(KEYWORDS, rng);
      return discoverRecipe({
        kind,
        mediaType,
        kids,
        rng,
        signature: `${kind}:${mediaType}:${kw.id}`,
        titleKey: kw.titleKey,
        titleArgs: [],
        params: { withKeywords: String(kw.id), sortBy: 'popularity', voteCountGte: 100 },
        maxPage: 3,
      });
    }
    default:
      return null;
  }
}

function entriesFor(ctx, predicate) {
  return (ctx.profile?.entries || []).filter(predicate);
}

function makePersonalRecipe(kind, ctx, rng) {
  switch (kind) {
    case 'because': {
      const entry = pickOne(entriesFor(ctx, (e) => e.recommendations.length + e.similar.length >= 6), rng);
      if (!entry) return null;
      return {
        kind,
        mediaType: entry.isTvShow ? 'TV' : 'MOVIE',
        signature: `${kind}:${entry.key}`,
        titleKey: 'row_because_you_watched',
        titleArgs: [entry.title],
        spec: null,
        page: 1,
        staticItems: [...entry.recommendations, ...entry.similar],
      };
    }
    case 'director': {
      const entry = pickOne(entriesFor(ctx, (e) => !e.isTvShow && e.directors.length > 0), rng);
      if (!entry) return null;
      const person = pickOne(entry.directors, rng);
      return discoverRecipe({
        kind,
        mediaType: 'MOVIE',
        kids: false,
        rng,
        signature: `${kind}:${person.id}`,
        titleKey: 'row_more_from_director',
        titleArgs: [person.name],
        params: { withPeople: String(person.id), sortBy: 'popularity', voteCountGte: 50 },
        maxPage: 1,
      });
    }
    case 'actor': {
      const entry = pickOne(entriesFor(ctx, (e) => !e.isTvShow && e.cast.length > 0), rng);
      if (!entry) return null;
      const person = pickOne(entry.cast, rng);
      return discoverRecipe({
        kind,
        mediaType: 'MOVIE',
        kids: false,
        rng,
        signature: `${kind}:${person.id}`,
        titleKey: 'row_starring',
        titleArgs: [person.name],
        params: { withCast: String(person.id), sortBy: 'popularity', voteCountGte: 50 },
        maxPage: 1,
      });
    }
    case 'profile_keyword': {
      const entry = pickOne(entriesFor(ctx, (e) => e.keywords.length > 0), rng);
      if (!entry) return null;
      const kw = pickOne(entry.keywords, rng);
      const mediaType = entry.isTvShow ? 'TV' : 'MOVIE';
      return discoverRecipe({
        kind,
        mediaType,
        kids: false,
        rng,
        signature: `${kind}:${mediaType}:${kw.id}`,
        titleKey: 'row_like_keyword',
        titleArgs: [kw.name],
        params: { withKeywords: String(kw.id), sortBy: 'popularity', voteCountGte: 100 },
        maxPage: 2,
      });
    }
    default:
      return null;
  }
}

export function availableKinds(ctx) {
  const hasProfile = ctx.scope !== RowScope.KIDS && (ctx.profile?.entries?.length || 0) > 0;
  const generic = GENERIC_KINDS.filter((k) => !(ctx.scope === RowScope.KIDS && k.kind === 'keyword'));
  if (!hasProfile) return generic;
  // People based discovery only works for movies (TV discover has no people filter).
  const personal = PERSONAL_KINDS.filter(
    (k) => !(ctx.scope === RowScope.TV && (k.kind === 'director' || k.kind === 'actor')),
  );
  return [...generic, ...personal];
}

/**
 * Builds one recipe. Returns null when the chosen kind cannot be built (caller retries).
 */
export function makeRecipe(ctx, rng, previousKind = null) {
  const kinds = availableKinds(ctx);
  const kind = pickWeighted(kinds, rng, previousKind);
  const personal = PERSONAL_KINDS.some((k) => k.kind === kind);
  const recipe = personal ? makePersonalRecipe(kind, ctx, rng) : makeGenericRecipe(kind, ctx, rng);
  if (!recipe) return null;

  // Movies/TV tabs only show their own media type, even for personal recipes.
  if (ctx.scope === RowScope.MOVIES && recipe.mediaType !== 'MOVIE') return null;
  if (ctx.scope === RowScope.TV && recipe.mediaType !== 'TV') return null;
  return recipe;
}
