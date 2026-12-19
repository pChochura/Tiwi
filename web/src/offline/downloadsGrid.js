/**
 * Items of the Downloaded grid: one card per movie and one per series (its episodes are listed on
 * the series' details), newest first.
 */
export function toGridItems(records) {
  const items = [];
  const shows = new Map();
  for (const rec of records) {
    if (rec.isTvShow && rec.showUrl) {
      const existing = shows.get(rec.showUrl);
      if (existing) {
        existing.episodeCount += 1;
        continue;
      }
      const item = {
        url: rec.showUrl,
        titlePl: rec.showTitle || rec.title,
        posterUrl: rec.posterUrl,
        isTvShow: true,
        tiwiRating: rec.rating ?? null,
        episodeCount: 1,
        detailsRequest: { url: rec.showUrl, isTvShow: true },
      };
      shows.set(rec.showUrl, item);
      items.push(item);
    } else {
      items.push({
        url: rec.url,
        titlePl: rec.title,
        posterUrl: rec.posterUrl,
        isTvShow: false,
        tiwiRating: rec.rating ?? null,
        detailsRequest: { url: rec.url, isTvShow: false },
      });
    }
  }
  return items;
}
