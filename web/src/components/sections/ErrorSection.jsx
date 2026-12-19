import React from 'react';
import { t } from '../../i18n/index.js';
import TiwiButton from '../TiwiButton.jsx';
import OfflineEmptyState from '../OfflineEmptyState.jsx';
import { useOnlineStatus } from '../../offline/connectivity.js';
import { canOpenDownloads, openDownloads } from '../../offline/offlineNav.js';
import { isOfflineModeEnabled } from '../../featureFlags.js';

export default function ErrorSection({ message, onRetry }) {
  const online = useOnlineStatus();
  // Without a connection a load error means "nothing cached", which has its own screen
  if (!online && isOfflineModeEnabled()) {
    return (
      <OfflineEmptyState
        onOpenDownloads={canOpenDownloads() ? openDownloads : undefined}
        onRetry={onRetry}
      />
    );
  }
  return (
    <div className="error-section">
      <p className="error-section__message type-title-medium">
        {message || t('common_couldnt_load_movies')}
      </p>
      {onRetry && (
        <TiwiButton
          text={t('refresh')}
          variant="primaryFocus"
          onClick={onRetry}
        />
      )}
    </div>
  );
}
