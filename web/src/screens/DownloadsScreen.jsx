import React, { useEffect, useMemo, useState } from 'react';
import { t, tp } from '../i18n/index.js';
import { useDownloadList, useDownloadSummary } from '../offline/downloadsStore.js';
import { DownloadStatus, isActiveStatus, needsAttention, percentOf, videoFraction } from '../offline/downloadModel.js';
import { pauseDownload, removeDownload, resumeDownload, retryDownload, retryDownloadExtras } from '../offline/downloads.js';
import { formatBytes, formatEta, formatSpeed } from '../offline/format.js';
import { estimateStorage } from '../offline/storageQuota.js';
import { toGridItems } from '../offline/downloadsGrid.js';
import { useOnlineStatus } from '../offline/connectivity.js';
import { pushFocusKey } from '../focus/focusRestoration.js';
import TiwiButton from '../components/TiwiButton.jsx';
import TiwiProgressBar from '../components/TiwiProgressBar.jsx';
import SectionHeader from '../components/SectionHeader.jsx';
import MoviesGridSection from '../components/sections/MoviesGridSection.jsx';
import EmptySection from '../components/sections/EmptySection.jsx';

const FOCUS_PREFIX = 'downloads_item_';

/** Voice-over state of a finished download, or null when there is nothing to say. */
export function voiceoverText(rec) {
  const vo = rec.voiceover;
  if (!rec.options?.lektor || !vo) return null;
  if (vo.state === 'running') return t('downloads_voiceover_progress', Math.floor((rec.progress?.voiceover || 0) * 100));
  if (vo.state === 'partial') return t('downloads_voiceover_partial', Math.max(1, (vo.total || 0) - (vo.done || 0)));
  if (vo.state === 'no_subtitles') return t('downloads_voiceover_no_subtitles');
  return null;
}

/** Status line of a download that is not finished yet. */
export function statusText(rec) {
  const code = rec.error?.code;
  switch (rec.status) {
    case DownloadStatus.QUEUED:
      if (code === 'server_cap') return t('downloads_status_server_cap');
      if (rec.error?.retryAt) return t('downloads_status_retrying');
      return t('downloads_status_queued');
    case DownloadStatus.PROBING:
      return t('downloads_status_preparing');
    case DownloadStatus.PAUSED:
      if (code === 'quota') return t('downloads_status_no_space');
      if (code === 'offline') return t('downloads_status_offline');
      return t('downloads_status_paused');
    case DownloadStatus.NEEDS_SOURCE:
      return t('downloads_status_needs_source');
    case DownloadStatus.FAILED:
      if (code === 'unsupported') return t('downloads_status_unsupported');
      if (code === 'disabled') return t('downloads_status_disabled');
      return t('downloads_status_failed');
    default: {
      const total = rec.media?.totalBytes || rec.media?.estimatedBytes || 0;
      const parts = [`${percentOf(rec)}%`];
      if (total > 0) parts.push(`${formatBytes(rec.media.writtenBytes)} / ${formatBytes(total)}`);
      const speed = formatSpeed(rec.progress?.speedBps);
      if (speed) parts.push(speed);
      const eta = formatEta(rec.progress?.etaSec);
      if (eta) parts.push(t('downloads_eta', eta));
      return parts.join(' · ');
    }
  }
}

function ActiveRow({ rec, onOpenMenu }) {
  const attention = needsAttention(rec.status);
  const paused = rec.status === DownloadStatus.PAUSED;
  return (
    <div className="download-row" data-focus-group="downloads_active">
      {rec.posterUrl ? <img className="download-row__poster" src={rec.posterUrl} alt="" loading="lazy" /> : <div className="download-row__poster" />}
      <div className="download-row__body">
        <div className="download-row__title type-title-medium">{rec.title}</div>
        {rec.source?.serverName && (
          <div className="download-row__meta type-body-small">
            {[rec.source.serverName, rec.source.quality, rec.source.version].filter(Boolean).join(' · ')}
          </div>
        )}
        {!attention && rec.status !== DownloadStatus.COMPLETED && (
          <TiwiProgressBar progress={videoFraction(rec)} className="download-row__progress" />
        )}
        {rec.status === DownloadStatus.COMPLETED && rec.voiceover?.state === 'running' && (
          <TiwiProgressBar progress={rec.progress?.voiceover || 0} className="download-row__progress" />
        )}
        <div className={`download-row__status type-body-small ${attention ? 'is-error' : ''}`}>
          {rec.status === DownloadStatus.COMPLETED ? t('download_badge_available') : statusText(rec)}
        </div>
        {voiceoverText(rec) && <div className="download-row__status type-body-small">{voiceoverText(rec)}</div>}
      </div>
      <div className="download-row__actions">
        {rec.status === DownloadStatus.COMPLETED ? (
          rec.voiceover?.state !== 'running' && (
            <TiwiButton text={t('downloads_retry')} variant="secondary" onClick={() => retryDownloadExtras(rec.id)} />
          )
        ) : attention ? (
          <TiwiButton text={t('downloads_retry')} variant="secondary" onClick={() => retryDownload(rec.id)} />
        ) : paused ? (
          <TiwiButton text={t('downloads_resume')} variant="secondary" onClick={() => resumeDownload(rec.id)} />
        ) : (
          <TiwiButton text={t('downloads_pause')} variant="secondary" onClick={() => pauseDownload(rec.id)} />
        )}
        <TiwiButton text={t('downloads_more')} variant="secondary" onClick={() => onOpenMenu(rec)} />
      </div>
    </div>
  );
}

export default function DownloadsScreen({ onNavigate, onOpenOverlay, onCloseOverlay, onToast }) {
  const list = useDownloadList();
  const summary = useDownloadSummary();
  const online = useOnlineStatus();
  const [storage, setStorage] = useState(null);

  useEffect(() => {
    let cancelled = false;
    estimateStorage().then((s) => !cancelled && setStorage(s));
    return () => {
      cancelled = true;
    };
  }, [summary.completed, summary.total]);

  const active = useMemo(
    () =>
      list.filter(
        (r) => isActiveStatus(r.status) || r.status === DownloadStatus.PAUSED || needsAttention(r.status) || voiceoverText(r),
      ),
    [list],
  );
  const done = useMemo(
    () => list.filter((r) => r.status === DownloadStatus.COMPLETED).sort((a, b) => (b.completedAt || 0) - (a.completedAt || 0)),
    [list],
  );
  const gridItems = useMemo(() => toGridItems(done), [done]);

  const play = (url) => onNavigate?.({ name: 'offlineplayer', id: url });

  const openMenu = (rec) => {
    pushFocusKey(`${FOCUS_PREFIX}${rec.url}`);
    const items = [];
    if (rec.status === DownloadStatus.COMPLETED) {
      items.push({ id: 'dl_play', type: 'button', icon: 'download_done', label: t('downloads_play'), onClick: () => { onCloseOverlay?.(); play(rec.url); } });
    }
    if (online) {
      items.push({
        id: 'dl_details',
        type: 'button',
        icon: 'info',
        label: t('common_open_details'),
        onClick: () => {
          onCloseOverlay?.();
          onNavigate?.({ name: 'details', request: { url: rec.showUrl || rec.url, isTvShow: rec.isTvShow }, autoPlay: false, episodeUrl: rec.isTvShow ? rec.url : null });
        },
      });
    }
    items.push({
      id: 'dl_remove',
      type: 'button',
      icon: 'delete',
      label: rec.status === DownloadStatus.COMPLETED ? t('downloads_remove') : t('downloads_cancel'),
      onClick: () => {
        onCloseOverlay?.();
        removeDownload(rec.id).then(() => onToast?.(t('downloads_removed')));
      },
    });
    onOpenOverlay?.({ title: rec.title, items, quickActions: [] });
  };

  const openShowMenu = (item) => {
    pushFocusKey(`${FOCUS_PREFIX}${item.url}`);
    const episodes = done.filter((r) => r.showUrl === item.url);
    onOpenOverlay?.({
      title: item.titlePl,
      quickActions: [],
      items: [
        {
          id: 'dl_show_details',
          type: 'button',
          icon: 'info',
          label: t('common_open_details'),
          onClick: () => {
            onCloseOverlay?.();
            onNavigate?.({ name: 'details', request: item.detailsRequest, autoPlay: false, episodeUrl: null });
          },
        },
        ...episodes.map((rec) => ({
          id: `dl_ep_${rec.id}`,
          type: 'button',
          icon: 'download_done',
          label: t('downloads_episode_tag', rec.season, rec.episode),
          value: rec.episodeTitle || '',
          onClick: () => {
            onCloseOverlay?.();
            play(rec.url);
          },
        })),
        {
          id: 'dl_show_remove',
          type: 'button',
          icon: 'delete',
          label: t('downloads_remove_all_episodes'),
          onClick: async () => {
            onCloseOverlay?.();
            for (const rec of episodes) await removeDownload(rec.id);
            onToast?.(t('downloads_removed'));
          },
        },
      ],
    });
  };

  const byUrl = useMemo(() => Object.fromEntries(done.map((r) => [r.url, r])), [done]);

  return (
    <div className="screen-content downloads-screen">
      <div className="screen-top-spacer" />

      <div className="downloads-storage type-body-medium">
        <span>{t('downloads_storage_used', formatBytes(summary.bytes))}</span>
        {storage?.known && <span>{t('downloads_storage_free', formatBytes(storage.free))}</span>}
      </div>

      {list.length === 0 && <EmptySection message={t('downloads_empty')} />}

      {active.length > 0 && (
        <section className="downloads-section">
          <SectionHeader title={t('downloads_in_progress')} />
          <div className="downloads-list">
            {active.map((rec) => (
              <ActiveRow key={rec.id} rec={rec} onOpenMenu={openMenu} />
            ))}
          </div>
        </section>
      )}

      {done.length > 0 && (
        <MoviesGridSection
          title={`${t('downloads_available')} · ${tp('downloads_count', done.length)}`}
          items={gridItems}
          progressMap={{}}
          hasMore={false}
          showLoadMoreButton={false}
          focusPrefix={FOCUS_PREFIX}
          onItemClick={(m) => {
            pushFocusKey(`${FOCUS_PREFIX}${m.url}`);
            onNavigate?.({ name: 'details', request: m.detailsRequest, autoPlay: false, episodeUrl: null });
          }}
          onItemLongClick={(m) => (byUrl[m.url] ? openMenu(byUrl[m.url]) : openShowMenu(m))}
        />
      )}
    </div>
  );
}
