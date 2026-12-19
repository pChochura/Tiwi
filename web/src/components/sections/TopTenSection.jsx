import React, { memo } from 'react';
import SectionHeader from '../SectionHeader.jsx';
import MediaCard from '../MediaCard.jsx';

export const TOP_TEN_COUNT = 10;

const TopTenCard = memo(function TopTenCard({
  rank,
  item,
  progress,
  focusKey,
  focusGroup,
  onItemClick,
  onItemLongClick,
}) {
  return (
    <div className="top-ten__item" style={{ '--digits': String(rank).length }}>
      <span className="top-ten__rank" aria-hidden="true">
        {rank}
      </span>
      <MediaCard
        rowVariant="portrait"
        imageUrl={item.posterUrl}
        mediaUrl={item.url}
        title={null}
        progress={progress}
        focusKey={focusKey}
        focusGroup={focusGroup}
        focusWrap={true}
        onClick={() => onItemClick?.(item)}
        onLongClick={onItemLongClick ? () => onItemLongClick(item) : undefined}
      />
    </div>
  );
});

/**
 * A row of the first ten titles with a huge rank number behind each poster, bottom aligned. The
 * poster covers the right 40% of its number. Mirrors the Android "Top 10" row.
 */
function TopTenSection({
  title = null,
  headerAction = null,
  items = [],
  progressMap = {},
  focusPrefix = 'top_ten_',
  onItemClick,
  onItemLongClick,
}) {
  const shown = (items || []).slice(0, TOP_TEN_COUNT);
  if (shown.length === 0) return null;
  const focusGroup = `row_${focusPrefix}`;
  return (
    <section>
      <SectionHeader title={title} action={headerAction} />
      <div className="top-ten cards-row horizontal-bleed">
        {shown.map((item, index) => (
          <TopTenCard
            key={item.url}
            rank={index + 1}
            item={item}
            progress={progressMap[item.url] ?? null}
            focusKey={`${focusPrefix}${item.url}`}
            focusGroup={focusGroup}
            onItemClick={onItemClick}
            onItemLongClick={onItemLongClick}
          />
        ))}
      </div>
    </section>
  );
}

export default memo(TopTenSection);
