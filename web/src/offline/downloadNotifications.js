import { t } from '../i18n/index.js';
import { DownloadStatus, percentOf } from './downloadModel.js';
import { formatBytes, formatEta, formatSpeed } from './format.js';

// Download progress in system notifications, shown by the service worker while the app is in
// the background. The page builds the text (the worker has no translations) and throttles updates.

export const PROGRESS_MIN_INTERVAL_MS = 10_000;
export const PROGRESS_MIN_STEP = 5;
export const NOTIFICATION_TAG_PREFIX = 'tiwi-dl-';

export function notificationTag(id) {
  return `${NOTIFICATION_TAG_PREFIX}${id}`;
}

export function idFromTag(tag) {
  return String(tag || '').startsWith(NOTIFICATION_TAG_PREFIX) ? String(tag).slice(NOTIFICATION_TAG_PREFIX.length) : null;
}

/** Notification for one record and event, or null when nothing should be shown. */
export function buildDownloadNotification(record, kind) {
  const tag = notificationTag(record.id);
  const data = { id: record.id, url: record.url };
  if (kind === 'completed') {
    return {
      title: t('notification_download_done_title'),
      options: { tag, body: record.title, icon: record.posterUrl || '/icons/icon-192.png', badge: '/icons/icon-192.png', data: { ...data, open: 'play' }, silent: false, renotify: true },
    };
  }
  if (kind === 'failed') {
    return {
      title: t('notification_download_failed_title'),
      options: { tag, body: `${record.title}: ${t('downloads_status_failed')}`, icon: '/icons/icon-192.png', data: { ...data, open: 'downloads' }, silent: false, renotify: true },
    };
  }
  if (kind === 'progress') {
    const parts = [`${percentOf(record)}%`];
    const total = record.media?.totalBytes || record.media?.estimatedBytes || 0;
    if (total > 0) parts.push(`${formatBytes(record.media.writtenBytes)} / ${formatBytes(total)}`);
    const speed = formatSpeed(record.progress?.speedBps);
    if (speed) parts.push(speed);
    const eta = formatEta(record.progress?.etaSec);
    if (eta) parts.push(t('downloads_eta', eta));
    return {
      title: t('notification_downloading_title', record.title),
      options: {
        tag,
        body: parts.join(' · '),
        icon: record.posterUrl || '/icons/icon-192.png',
        badge: '/icons/icon-192.png',
        data: { ...data, open: 'downloads' },
        silent: true,
        renotify: false,
        actions: [
          { action: 'pause', title: t('downloads_pause') },
          { action: 'cancel', title: t('downloads_cancel') },
        ],
      },
    };
  }
  return null;
}

/** Decides whether a progress notification is due: at most every 10 s and only after 5% more. */
export function createProgressThrottle({ minIntervalMs = PROGRESS_MIN_INTERVAL_MS, minStep = PROGRESS_MIN_STEP, now = () => Date.now() } = {}) {
  const last = new Map();
  return {
    shouldShow(id, percent) {
      const prev = last.get(id);
      const t0 = now();
      if (prev && (t0 - prev.at < minIntervalMs || percent - prev.percent < minStep)) return false;
      last.set(id, { at: t0, percent });
      return true;
    },
    forget(id) {
      last.delete(id);
    },
  };
}

/**
 * Wires manager events to notifications. deps: { manager, store, show(title, options), close(tag),
 * isHidden() -> boolean, isEnabled() -> boolean }
 */
export function connectDownloadNotifications({ manager, store, show, close, isHidden, isEnabled }) {
  const throttle = createProgressThrottle();
  return manager.subscribe((event) => {
    if (!isEnabled()) return;
    const record = store.getRecord(event.id) || event.record;
    if (!record) return;
    if (event.type === 'removed') {
      throttle.forget(event.id);
      close(notificationTag(event.id));
      return;
    }
    if (event.type === 'completed') {
      throttle.forget(event.id);
      const n = buildDownloadNotification(record, 'completed');
      if (isHidden()) show(n.title, n.options);
      else close(n.options.tag);
      return;
    }
    if (event.type === 'failed') {
      throttle.forget(event.id);
      const status = store.getRecord(event.id)?.status;
      if (status === DownloadStatus.FAILED || status === DownloadStatus.NEEDS_SOURCE) {
        const n = buildDownloadNotification(record, 'failed');
        if (isHidden()) show(n.title, n.options);
      } else {
        close(notificationTag(event.id));
      }
      return;
    }
    if (event.type === 'progress' && isHidden()) {
      if (!throttle.shouldShow(event.id, percentOf(record))) return;
      const n = buildDownloadNotification(record, 'progress');
      show(n.title, n.options);
    }
  });
}
