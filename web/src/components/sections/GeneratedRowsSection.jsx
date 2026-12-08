import React, { useState } from 'react';
import { t } from '../../i18n/index.js';
import { formatRowTitle } from '../../data/api/rowGenerator.js';
import MoviesGridSection from './MoviesGridSection.jsx';
import LoadingMoreFooter from '../LoadingMoreFooter.jsx';

/**
 * Renders the endless discovery rows below a screen's fixed rows.
 */
export default function GeneratedRowsSection({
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
}) {
  const [loadingRowId, setLoadingRowId] = useState(null);

  return (
    <>
      {rows.map((row) => {
        const prefix = `${focusScope}_${row.rowId}_`;
        return (
          <MoviesGridSection
            key={row.rowId}
            title={formatRowTitle(row, t, mixedMedia)}
            items={row.movies}
            progressMap={progressMap}
            hasMore={row.hasMore}
            isLoadingMore={loadingRowId === row.rowId}
            showLoadMoreButton={true}
            focusPrefix={prefix}
            onItemClick={(m) => onItemClick?.(m, `${prefix}${m.url}`)}
            onItemLongClick={(m) => onItemLongClick?.(m, `${prefix}${m.url}`)}
            onLoadNextPage={() => onLoadMoreInRow?.(row.rowId, setLoadingRowId)}
          />
        );
      })}
      {isLoading && <LoadingMoreFooter />}
      {!done && <div ref={sentinelRef} style={{ height: 1 }} aria-hidden="true" />}
    </>
  );
}
