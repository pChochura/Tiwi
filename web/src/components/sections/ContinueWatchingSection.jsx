import React, { memo } from 'react';
import { t } from '../../i18n/index.js';
import {
  formatContinueWatchingTitle,
  formatSeasonEpisodeTag,
} from '../../data/local/continueWatchingMapper.js';
import SectionHeader from '../SectionHeader.jsx';
import MediaCard from '../MediaCard.jsx';

const ContinueCard = memo(function ContinueCard({ item, sectionPrefix, onItemClick, onItemLongClick }) {
  const displayTitle = formatContinueWatchingTitle(item, (base) =>
    t('common_next_episode_format', base),
  );
  return (
    <MediaCard
      rowVariant="landscape"
      imageUrl={item.posterUrl}
      mediaUrl={item.url}
      title={displayTitle}
      badgeText={formatSeasonEpisodeTag(item)}
      progress={item.kind === 'NextEpisode' ? 0 : item.progressPercentage}
      focusKey={`${sectionPrefix}${item.url}`}
      focusGroup={`row_${sectionPrefix}`}
      focusWrap={true}
      onClick={() => onItemClick?.(item)}
      onLongClick={() => onItemLongClick?.(item)}
    />
  );
});

function ContinueWatchingSection({
  title,
  items = [],
  sectionPrefix,
  onItemClick,
  onItemLongClick,
}) {
  if (!items || items.length === 0) return null;

  return (
    <section>
      <SectionHeader title={title} />
      <div className="cards-row horizontal-bleed">
        {items.map((item) => (
          <ContinueCard
            key={item.url}
            item={item}
            sectionPrefix={sectionPrefix}
            onItemClick={onItemClick}
            onItemLongClick={onItemLongClick}
          />
        ))}
      </div>
    </section>
  );
}

export default memo(ContinueWatchingSection);
