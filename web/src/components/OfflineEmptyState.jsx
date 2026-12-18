import React from 'react';
import { t } from '../i18n/index.js';
import TiwiButton from './TiwiButton.jsx';

/** Shown instead of an error when a screen has nothing cached and the network is unreachable. */
export default function OfflineEmptyState({ onOpenDownloads, onRetry, children }) {
  return (
    <div className="offline-empty">
      <h2 className="offline-empty__title type-headline-small">{t('offline_empty_title')}</h2>
      <p className="offline-empty__message type-body-large">{t('offline_empty_message')}</p>
      <div className="offline-empty__actions">
        {onOpenDownloads && (
          <TiwiButton text={t('offline_open_downloads')} variant="primaryFocus" onClick={onOpenDownloads} />
        )}
        {onRetry && <TiwiButton text={t('refresh')} variant="secondary" onClick={onRetry} />}
      </div>
      {children}
    </div>
  );
}
