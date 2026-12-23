import React, { memo } from 'react';
import { t } from '../../i18n/index.js';
import { SectionFocusPrefix } from '../../focus/focusRestoration.js';
import SectionHeader from '../SectionHeader.jsx';
import MediaCard from '../MediaCard.jsx';

const RowCard = memo(function RowCard({ item, badge, pill, progress, focusKey, focusGroup, onItemClick, onItemLongClick }) {
  return (
    <MediaCard
      rowVariant="portrait"
      imageUrl={item.posterUrl}
      mediaUrl={item.url}
      title={item.titlePl}
      badgeText={badge || (item.isTvShow ? t('common_tab_series') : null)}
      sourceLabels={pill ? <span className="media-card__pill type-label-small">{pill}</span> : null}
      rating={item.tiwiRating ?? item.filmanRating}
      progress={progress}
      focusKey={focusKey}
      focusGroup={focusGroup}
      focusWrap={true}
      onClick={() => onItemClick?.(item)}
      onLongClick={() => onItemLongClick?.(item)}
    />
  );
});

function MoviesRowSection({
  title,
  badgeFor = null,
  // Short label in the corner of the poster, e.g. "In cinemas"
  pillFor = null,
  items = [],
  progressMap = {},
  onItemClick,
  onItemLongClick,
}) {
  if (!items || items.length === 0) return null;
  const prefix = SectionFocusPrefix.moviesRowPrefix(title);

  return (
    <section>
      <SectionHeader title={title} />
      <div className="cards-row horizontal-bleed">
        {items.map((item) => (
          <RowCard
            key={item.url}
            item={item}
            badge={badgeFor ? badgeFor(item) : null}
            pill={pillFor ? pillFor(item) : null}
            progress={progressMap[item.url] ?? null}
            focusKey={`${prefix}${item.url}`}
            focusGroup={`row_${title}`}
            onItemClick={onItemClick}
            onItemLongClick={onItemLongClick}
          />
        ))}
      </div>
    </section>
  );
}

export default memo(MoviesRowSection);
