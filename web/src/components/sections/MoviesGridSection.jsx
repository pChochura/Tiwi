import React, { memo, useEffect, useRef } from 'react';
import { useStableCallback } from '../../hooks/useStableCallback.js';
import { t } from '../../i18n/index.js';
import SectionHeader from '../SectionHeader.jsx';
import MediaCard from '../MediaCard.jsx';
import LoadingMoreFooter from '../LoadingMoreFooter.jsx';
import { IconAdd } from '../Icons.jsx';

const GridCard = memo(function GridCard({
  item,
  index,
  progress,
  focusKey,
  itemRefs,
  onCardClick,
  onItemLongClick,
}) {
  return (
    <MediaCard
      cardRef={(node) => {
        itemRefs.current[index] = node;
      }}
      aspect="portrait"
      imageUrl={item.posterUrl}
      mediaUrl={item.url}
      title={item.titlePl}
      badgeText={item.isTvShow ? t('common_tab_series') : null}
      rating={item.tiwiRating ?? item.filmanRating}
      progress={progress}
      focusKey={focusKey}
      onClick={() => onCardClick(item)}
      onLongClick={() => onItemLongClick?.(item)}
    />
  );
});

function MoviesGridSection({
  title = null,
  headerAction = null,
  items = [],
  progressMap = {},
  hasMore = false,
  isLoadingMore = false,
  showLoadMoreButton = false,
  focusPrefix = 'grid_',
  onItemClick,
  onItemLongClick,
  onLoadNextPage,
}) {
  const sentinelRef = useRef(null);
  const itemRefs = useRef([]);
  const handleCardClick = useStableCallback((item) => {
    onItemClick?.(item);
  });

  useEffect(() => {
    if (showLoadMoreButton || !hasMore || isLoadingMore || !onLoadNextPage) return undefined;
    const node = sentinelRef.current;
    if (!node || typeof IntersectionObserver === 'undefined') return undefined;

    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((e) => e.isIntersecting)) {
          onLoadNextPage();
        }
      },
      { rootMargin: '300px' },
    );
    observer.observe(node);
    return () => observer.disconnect();
  }, [showLoadMoreButton, hasMore, isLoadingMore, onLoadNextPage, items.length]);

  if (!items || items.length === 0) return null;

  const shouldDropLast =
    showLoadMoreButton && hasMore && items.length > 0 && items.length % 5 === 0;
  const displayedItems = shouldDropLast ? items.slice(0, -1) : items;

  const handleShowMoreClick = () => {
    const leftIdx = displayedItems.length - 1;
    if (leftIdx >= 0 && itemRefs.current[leftIdx]) {
      itemRefs.current[leftIdx].focus();
    }
    onLoadNextPage?.();
  };

  return (
    <section>
      {(title || headerAction) && <SectionHeader title={title} action={headerAction} />}
      <div className="movies-grid">
        {displayedItems.map((item, idx) => (
          <GridCard
            key={item.url}
            item={item}
            index={idx}
            progress={progressMap[item.url] ?? null}
            focusKey={`${focusPrefix}${item.url}`}
            itemRefs={itemRefs}
            onCardClick={handleCardClick}
            onItemLongClick={onItemLongClick}
          />
        ))}

        {showLoadMoreButton && hasMore && (
          <button
            type="button"
            className="show-more-card selectable-pulse"
            data-focusable="true"
            data-focus-zone="content"
            disabled={isLoadingMore}
            onClick={handleShowMoreClick}
          >
            {isLoadingMore ? (
              <span className="spinner spinner--sm" />
            ) : (
              <>
                <IconAdd size={28} />
                <span className="type-title-medium">{t('common_show_more')}</span>
              </>
            )}
          </button>
        )}
      </div>

      {!showLoadMoreButton && hasMore && (
        <div ref={sentinelRef}>
          {isLoadingMore && <LoadingMoreFooter />}
        </div>
      )}
    </section>
  );
}

export default memo(MoviesGridSection);
