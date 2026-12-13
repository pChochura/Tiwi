import React, { memo, useCallback, useState } from 'react';
import { t } from '../../i18n/index.js';
import { formatRowTitle } from '../../data/api/rowGenerator.js';
import MoviesGridSection from './MoviesGridSection.jsx';
import LoadingMoreFooter from '../LoadingMoreFooter.jsx';

/**
 * Renders the endless discovery rows below a screen's fixed rows.
 */
const GeneratedRow = memo(function GeneratedRow({
  row,
  focusScope,
  mixedMedia,
  progressMap,
  isLoadingMore,
  onItemClick,
  onItemLongClick,
  onLoadMoreInRow,
  setLoadingRowId,
}) {
  const prefix = `${focusScope}_${row.rowId}_`;
  const handleClick = useCallback((m) => onItemClick?.(m, `${prefix}${m.url}`), [onItemClick, prefix]);
  const handleLong = useCallback((m) => onItemLongClick?.(m, `${prefix}${m.url}`), [onItemLongClick, prefix]);
  const handleLoadNext = useCallback(
    () => onLoadMoreInRow?.(row.rowId, setLoadingRowId),
    [onLoadMoreInRow, row.rowId, setLoadingRowId],
  );
  return (
    <MoviesGridSection
      title={formatRowTitle(row, t, mixedMedia)}
      items={row.movies}
      progressMap={progressMap}
      hasMore={row.hasMore}
      isLoadingMore={isLoadingMore}
      showLoadMoreButton={true}
      focusPrefix={prefix}
      onItemClick={handleClick}
      onItemLongClick={handleLong}
      onLoadNextPage={handleLoadNext}
    />
  );
});

function GeneratedRowsSection({
  rows,
  isLoading,
  done,
  sentinelRef,
  mixedMedia = false,
  focusScope,
  progressMap = {},
  onItemClick,
  onItemLongClick,
  onLoadMoreInRow,
  renderAfterRow = null,
}) {
  const [loadingRowId, setLoadingRowId] = useState(null);

  return (
    <>
      {rows.map((row, index) => (
        <React.Fragment key={row.rowId}>
          <GeneratedRow
            row={row}
            focusScope={focusScope}
            mixedMedia={mixedMedia}
            progressMap={progressMap}
            isLoadingMore={loadingRowId === row.rowId}
            onItemClick={onItemClick}
            onItemLongClick={onItemLongClick}
            onLoadMoreInRow={onLoadMoreInRow}
            setLoadingRowId={setLoadingRowId}
          />
          {renderAfterRow?.(index)}
        </React.Fragment>
      ))}
      {isLoading && <LoadingMoreFooter />}
      {!done && <div ref={sentinelRef} style={{ height: 1 }} aria-hidden="true" />}
    </>
  );
}

export default memo(GeneratedRowsSection);
