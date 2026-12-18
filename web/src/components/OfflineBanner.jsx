import React from 'react';
import { t } from '../i18n/index.js';
import { useOnlineStatus } from '../offline/connectivity.js';

/** Floating notice while the server cannot be reached. */
export default function OfflineBanner({ hidden = false, onOpenDownloads }) {
  const online = useOnlineStatus();
  if (online || hidden) return null;
  return (
    <div className="offline-banner type-body-medium" role="status" aria-live="polite">
      <span className="offline-banner__text">{t('offline_banner')}</span>
      {onOpenDownloads && (
        <button
          type="button"
          className="offline-banner__action selectable-pulse"
          data-focusable="true"
          onClick={onOpenDownloads}
        >
          {t('offline_open_downloads')}
        </button>
      )}
    </div>
  );
}
