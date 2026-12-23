import React from 'react';
import { t } from '../../i18n/index.js';
import { SectionFocusPrefix } from '../../focus/focusRestoration.js';
import SectionHeader from '../SectionHeader.jsx';
import { castAndCrewItems, personInitials } from '../../data/api/detailsSections.js';

export default function MovieDetailsSection({ actors = [], onActorClick }) {
  if (!actors || actors.length === 0) return null;
  const items = castAndCrewItems(actors, t);
  return (
    <PeopleRow
      title={t('details_cast_and_crew', items.length)}
      items={items}
      focusGroup="details_cast_and_crew"
      onPersonClick={onActorClick}
    />
  );
}

/** One row of person cards. Each item: `person`, a `subtitle` and an optional `pill`. */
export function PeopleRow({ title, items, focusGroup, onPersonClick }) {
  return (
    <section>
      <SectionHeader title={title} />
      <div className="cards-row cards-row--compact-gap horizontal-bleed">
        {items.map(({ person, pill, subtitle }, idx) => (
          <button
            key={`${person.role}_${person.url}_${idx}`}
            type="button"
            className="person-card selectable-pulse"
            data-focusable="true"
            data-focus-zone="content"
            data-focus-key={`${SectionFocusPrefix.CREW}${person.role}_${person.url}`}
            data-focus-group={focusGroup}
            data-focus-wrap="true"
            onClick={() => onPersonClick?.(person.url)}
          >
            {person.avatarUrl ? (
              <img
                src={person.avatarUrl}
                alt={person.name}
                className="person-card__img"
                loading="lazy"
                decoding="async"
              />
            ) : (
              <div className="person-card__initials" aria-hidden="true">
                {personInitials(person.name)}
              </div>
            )}
            {pill && <span className="person-card__pill type-label-small">{pill}</span>}
            <div className="person-card__bottom">
              <span className="person-card__name type-body-medium">{person.name}</span>
              {subtitle && <span className="person-card__sub type-label-small">{subtitle}</span>}
            </div>
          </button>
        ))}
      </div>
    </section>
  );
}
