import { fetchFeedPage, findKeywordId, searchMulti, searchPeople, todayIsoDate } from './tmdbClient.js';
import { describedFeeds, isDescriptive, parseDescribedQuery, wordsOf } from './describedQuery.js';

/**
 * Titles, people and described titles for a search text, loaded in parallel. Only a failed title
 * search is an error: without the other two there is just less to show. Mirrors
 * TiwiRepository.searchMovies.
 *
 * `people` are actors, directors and writers whose name matches; `peopleFirst` when the text is a
 * name rather than a title. `described` holds one `{ feed, movies, page, hasMore }` per feed of
 * titles that fit the text as a description; `describedFirst` when it is one rather than a title.
 */
export async function searchTitles(text) {
  const query = parseDescribedQuery(text);
  const [titles, people, described] = await Promise.all([
    searchMulti(text, 1),
    searchPeople(text).catch(() => []),
    loadDescribed(query).catch(() => []),
  ]);
  const words = wordsOf(text).join(' ');
  const isText = (name) => wordsOf(name).join(' ') === words;
  return {
    ...titles,
    people,
    peopleFirst: Boolean(titles.isPersonFirst) || (words.includes(' ') && people.some((p) => isText(p.name))),
    described,
    describedFirst:
      !query.unknown &&
      ![...titles.movies, ...titles.tvShows].some((m) => isText(m.titlePl) || isText(m.titleEn)),
  };
}

async function loadDescribed(query) {
  let understood = query;
  if (query.unknown) {
    // Words the lexicon does not know may still be a TMDB keyword; otherwise it is a title.
    const id = await findKeywordId(query.unknown);
    if (id === null) return [];
    understood = { ...query, themes: [...query.themes, [id]] };
  }
  if (!isDescriptive(understood)) return [];
  const pages = await Promise.all(
    describedFeeds(understood, todayIsoDate()).map(async (feed) => ({ feed, ...(await fetchFeedPage(feed, 1)) })),
  );
  return pages.filter((p) => p.movies.length > 0);
}
