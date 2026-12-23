import React from 'react';
import CollapsibleDescription from '../CollapsibleDescription.jsx';
import { t } from '../../i18n/index.js';
import TiwiButton from '../TiwiButton.jsx';
import { IconCalendar, IconCheck, IconLocation, IconPerson, IconPersonAdd } from '../Icons.jsx';

export default function ActorInfoSection({ actor, isFollowed, onFollowToggle }) {
  if (!actor) return null;

  const metaItems = [];
  if (actor.birthDate) {
    metaItems.push({ icon: <IconCalendar size={16} />, text: actor.birthDate });
  }
  if (actor.birthPlace) {
    metaItems.push({ icon: <IconLocation size={16} />, text: actor.birthPlace });
  }

  return (
    <section className="actor-info-section">
      {actor.avatarUrl ? (
        <img src={actor.avatarUrl} alt={actor.name} className="actor-avatar" />
      ) : (
        <div className="actor-avatar">
          <IconPerson size={48} />
        </div>
      )}

      <div style={{ flex: 1, display: 'flex', flexDirection: 'column', gap: 'var(--spacing-md)' }}>
        <h1 className="type-display-medium">{actor.name}</h1>

        {metaItems.length > 0 && (
          <div className="meta-info-row type-body-medium">
            {metaItems.map((m, idx) => (
              <React.Fragment key={idx}>
                {idx > 0 && <span>•</span>}
                <span style={{ display: 'inline-flex', alignItems: 'center', gap: '6px' }}>
                  {m.icon}
                  <span>{m.text}</span>
                </span>
              </React.Fragment>
            ))}
          </div>
        )}

        <div>
          <TiwiButton
            text={t(isFollowed ? 'person_following' : 'person_follow')}
            icon={isFollowed ? <IconCheck size={20} /> : <IconPersonAdd size={20} />}
            variant={isFollowed ? 'secondary' : 'default'}
            focusKey="actor_follow"
            aria-pressed={isFollowed}
            onClick={onFollowToggle}
          />
        </div>

        <CollapsibleDescription
          text={actor.description}
          resetKey={actor.url || actor.name}
        />
      </div>
    </section>
  );
}
