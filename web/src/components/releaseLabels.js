import { t } from '../i18n/index.js';
import { languageTag } from '../i18n/locale.js';
import { ReleaseStatus } from '../data/models/releaseInfo.js';

/** Day and month, with the year unless it is the current one. */
function shortDate(isoDay) {
  const isThisYear = isoDay.slice(0, 4) === String(new Date().getFullYear());
  return new Intl.DateTimeFormat(languageTag(), {
    day: 'numeric',
    month: 'short',
    year: isThisYear ? undefined : 'numeric',
    timeZone: 'UTC',
  }).format(new Date(`${isoDay}T00:00:00Z`));
}

/** "In cinemas" or "Coming 12 Mar"; null for a title that can be watched at home. */
export function releaseBadge(status, date) {
  if (status === ReleaseStatus.IN_CINEMAS) return t('release_in_cinemas');
  if (status === ReleaseStatus.UPCOMING && date) return t('release_coming', shortDate(date));
  return null;
}

const CREDITS = [
  ['DIRECTOR', 'release_directed_by'],
  ['WRITER', 'release_written_by'],
  ['ACTOR', 'release_with'],
];

/** Who of the followed people made the title: "Directed by A · With B, C". */
export function releaseCredits(people) {
  return CREDITS.map(([role, label]) => {
    const names = people.filter((p) => p.role === role).map((p) => p.name);
    return names.length > 0 ? t(label, names.join(', ')) : null;
  })
    .filter(Boolean)
    .join(' · ');
}
