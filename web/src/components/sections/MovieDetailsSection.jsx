import React from 'react';
import { t } from '../../i18n/index.js';
import { SectionFocusPrefix } from '../../focus/focusRestoration.js';
import { useLongPress } from '../../hooks/useLongPress.js';
import { IconCheck } from '../Icons.jsx';
import SectionHeader from '../SectionHeader.jsx';
import { castAndCrewItems, personInitials } from '../../data/api/detailsSections.js';

export default function MovieDetailsSection({ actors = [], onActorClick, onActorLongClick, followedIds }) {
  if (!actors || actors.length === 0) return null;
  const items = castAndCrewItems(actors, t);
  return (
    <PeopleRow
      title={t('details_cast_and_crew', items.length)}
      items={items}
      focusGroup="details_cast_and_crew"
      onPersonClick={onActorClick}
      onPersonLongClick={onActorLongClick}
      followedIds={followedIds}
    />
  );
}

/**
 * One row of person cards. Each item: `person`, a `subtitle` and an optional `pill`.
 * People in `followedIds` get a badge.
 */
export function PeopleRow({ title, items, focusGroup, onPersonClick, onPersonLongClick = null, followedIds = null }) {
  return (
    <section>
      <SectionHeader title={title} />
      <div className="cards-row cards-row--compact-gap horizontal-bleed">
        {items.map((item, idx) => (
          <PersonCard
            key={`${item.person.role}_${item.person.url}_${idx}`}
            {...item}
            isFollowed={Boolean(followedIds?.has(item.person.url))}
            focusGroup={focusGroup}
            onClick={onPersonClick}
            onLongClick={onPersonLongClick}
          />
        ))}
      </div>
    </section>
  );
}

function PersonCard({ person, pill, subtitle, isFollowed, focusGroup, onClick, onLongClick }) {
  const focusKey = `${SectionFocusPrefix.CREW}${person.role}_${person.url}`;
  const { ref, props } = useLongPress(
    () => onClick?.(person.url),
    onLongClick ? () => onLongClick(person, focusKey) : null,
  );
  return (
    <button
      ref={ref}
      type="button"
      className="person-card selectable-pulse"
      data-focusable="true"
      data-focus-zone="content"
      data-focus-key={focusKey}
      data-focus-group={focusGroup}
      data-focus-wrap="true"
      {...props}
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
      {isFollowed && (
        <span className="person-card__followed" role="img" aria-label={t('person_following')}>
          <IconCheck size={14} />
        </span>
      )}
      <div className="person-card__bottom">
        <span className="person-card__name type-body-medium">{person.name}</span>
        {subtitle && <span className="person-card__sub type-label-small">{subtitle}</span>}
      </div>
    </button>
  );
}
