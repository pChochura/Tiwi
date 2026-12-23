// When a title can be watched, by its release days (`yyyy-MM-dd`, which also compare as text).
// Same rules as ReleaseInfo.kt on Android.
export const ReleaseStatus = {
  /** Out at home (digital, disc or TV), or old enough that it does not matter. */
  AVAILABLE: 'AVAILABLE',
  /** Released, but only in cinemas so far. */
  IN_CINEMAS: 'IN_CINEMAS',
  UPCOMING: 'UPCOMING',
};

const UNKNOWN_CINEMA_DAYS = 90;
const MAX_CINEMA_DAYS = 365;

// TMDB release types: 1 premiere, 2-3 cinema, 4 digital, 5 disc, 6 TV
const CINEMA_RELEASE_TYPES = [2, 3];
const HOME_RELEASE_TYPES = [4, 5, 6];

/** `day` moved by `days`, in UTC so daylight saving never shifts it. */
export function isoDayPlus(day, days) {
  return new Date(Date.parse(`${day}T00:00:00Z`) + days * 86_400_000).toISOString().slice(0, 10);
}

/** Release days of a movie loaded with `release_dates` appended. */
export function parseReleaseInfo(data) {
  const releases = (data?.release_dates?.results || [])
    .flatMap((country) => country.release_dates || [])
    .map((r) => ({ type: r.type, day: String(r.release_date || '').slice(0, 10) }))
    .filter((r) => r.day);
  const firstOf = (types) =>
    releases
      .filter((r) => types.includes(r.type))
      .map((r) => r.day)
      .sort()[0] || null;
  return {
    // `release_date` can be a festival premiere, so it only counts when nothing better is known.
    releaseDate: firstOf(CINEMA_RELEASE_TYPES) || (releases.length === 0 && data?.release_date) || null,
    homeDate: firstOf(HOME_RELEASE_TYPES),
  };
}

export function releaseStatus({ releaseDate, homeDate }, today) {
  if (homeDate && homeDate <= today) return ReleaseStatus.AVAILABLE;
  if (!releaseDate) return homeDate ? ReleaseStatus.UPCOMING : ReleaseStatus.AVAILABLE;
  if (releaseDate > today) return ReleaseStatus.UPCOMING;
  // TMDB often misses the digital date, so without one a film counts as in cinemas only while new.
  const cinemaDays = homeDate ? MAX_CINEMA_DAYS : UNKNOWN_CINEMA_DAYS;
  return releaseDate >= isoDayPlus(today, -cinemaDays) ? ReleaseStatus.IN_CINEMAS : ReleaseStatus.AVAILABLE;
}

/** The day the title got (or gets) its current status. */
export function releaseDateOf({ releaseDate, homeDate }, status) {
  if (status === ReleaseStatus.AVAILABLE) return homeDate || releaseDate || null;
  if (status === ReleaseStatus.IN_CINEMAS) return releaseDate || null;
  return [releaseDate, homeDate].filter(Boolean).sort()[0] || null;
}
