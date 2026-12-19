import React from 'react';
import { t } from '../i18n/index.js';
import { useDownloadRecord } from '../offline/downloadsStore.js';
import { DownloadStatus, downloadIdFor, isActiveStatus, needsAttention, percentOf } from '../offline/downloadModel.js';
import { isDownloadSupported } from '../offline/downloads.js';
import { openDownloadSources } from '../offline/downloadUi.js';
import { openDownloads } from '../offline/offlineNav.js';
import { useOnlineStatus } from '../offline/connectivity.js';
import { IconAlert, IconDownload, IconDownloadDone } from './Icons.jsx';
import { DownloadRing } from './DownloadBadge.jsx';
import TiwiButton from './TiwiButton.jsx';

/** Details screen action for one movie or episode: download, progress, or "downloaded". */
export default function DownloadButton({ movie, label = null, focusKey }) {
  const online = useOnlineStatus();
  const id = movie ? downloadIdFor(movie.url, movie.isTvShow) : null;
  const record = useDownloadRecord(id);
  if (!id || !isDownloadSupported()) return null;
  if (!record && !online) return null;

  let text = label || t('download_action');
  let icon = <IconDownload size={20} />;
  let onClick = () => openDownloadSources(movie);

  if (record?.status === DownloadStatus.COMPLETED) {
    text = t('download_badge_available');
    icon = <IconDownloadDone size={20} />;
    onClick = openDownloads;
  } else if (record && needsAttention(record.status)) {
    text = t('download_badge_failed');
    icon = <IconAlert size={20} />;
    onClick = record.status === DownloadStatus.NEEDS_SOURCE && online ? () => openDownloadSources(movie) : openDownloads;
  } else if (record && (isActiveStatus(record.status) || record.status === DownloadStatus.PAUSED)) {
    const percent = percentOf(record);
    text = record.status === DownloadStatus.PAUSED ? t('download_badge_paused') : t('download_badge_downloading', percent);
    icon = <DownloadRing percent={percent} dashed={record.status !== DownloadStatus.DOWNLOADING} size={20} />;
    onClick = openDownloads;
  }

  return <TiwiButton text={text} icon={icon} variant="secondary" focusKey={focusKey} onClick={onClick} />;
}
