import { parseMediaRef } from '../data/models/mediaRef.js';

export const DownloadStatus = {
  QUEUED: 'queued',
  PROBING: 'probing',
  DOWNLOADING: 'downloading',
  PAUSED: 'paused',
  PROCESSING: 'processing',
  COMPLETED: 'completed',
  FAILED: 'failed',
  NEEDS_SOURCE: 'needs_source',
};

/** Statuses in which the engine has work to do or is doing it. */
const ACTIVE = new Set([
  DownloadStatus.QUEUED,
  DownloadStatus.PROBING,
  DownloadStatus.DOWNLOADING,
  DownloadStatus.PROCESSING,
]);

export const isActiveStatus = (status) => ACTIVE.has(status);
export const needsAttention = (status) =>
  status === DownloadStatus.FAILED || status === DownloadStatus.NEEDS_SOURCE;

/** A download is identified by the app's own canonical url (`movie_1`, `show_1_2_3`). */
export function downloadIdFor(url, isTvShowHint = null) {
  const ref = parseMediaRef(url, isTvShowHint);
  return ref ? ref.canonicalKey : null;
}

export function showUrlOf(url) {
  const ref = parseMediaRef(url, null);
  return ref && ref.isTvShow ? ref.parentKey : null;
}

export function newDownloadRecord({
  url,
  isTvShow = null,
  title = '',
  posterUrl = '',
  source = null,
  options = {},
  showTitle = null,
  episodeTitle = null,
  rating = null,
  now = Date.now(),
}) {
  const ref = parseMediaRef(url, isTvShow);
  if (!ref) throw new Error(`Not a downloadable title: ${url}`);
  return {
    id: ref.canonicalKey,
    url: ref.canonicalKey,
    tmdbId: ref.tmdbId,
    isTvShow: ref.isTvShow,
    season: ref.season,
    episode: ref.episode,
    showUrl: ref.isTvShow ? ref.parentKey : null,
    title,
    showTitle,
    episodeTitle,
    rating,
    posterUrl,
    status: DownloadStatus.QUEUED,
    source,
    media: { opfsName: null, totalBytes: 0, writtenBytes: 0, mime: '' },
    progress: { video: 0, subtitles: 0, voiceover: 0, speedBps: 0, etaSec: null },
    options: { subtitleLangs: [], lektor: null, ...options },
    error: null,
    createdAt: now,
    completedAt: null,
    lastPlayedAt: null,
  };
}

/** Share of the video that is on disk, 0..1. */
export function videoFraction(record) {
  const total = record?.media?.totalBytes || 0;
  if (total > 0) return Math.min(1, (record.media.writtenBytes || 0) / total);
  return Math.min(1, Math.max(0, record?.progress?.video || 0));
}

export function percentOf(record) {
  if (record?.status === DownloadStatus.COMPLETED) return 100;
  return Math.floor(videoFraction(record) * 100);
}

/**
 * What a card shows for a url, as one primitive so cards re-render only when it really changes.
 * Formats: '' | 'queued' | 'paused' | 'failed' | 'active:NN' | 'done' | 'done:N' (series with N episodes)
 */
export function badgeKeyFor(byId, url) {
  const ref = parseMediaRef(url, null);
  if (!ref) return '';
  if (ref.isTvShow && !ref.isEpisode) {
    let done = 0;
    let active = false;
    let failed = false;
    for (const rec of Object.values(byId)) {
      if (rec.showUrl !== ref.parentKey) continue;
      if (rec.status === DownloadStatus.COMPLETED) done += 1;
      else if (isActiveStatus(rec.status)) active = true;
      else if (needsAttention(rec.status)) failed = true;
    }
    if (done > 0) return `done:${done}`;
    if (active) return 'queued';
    return failed ? 'failed' : '';
  }
  return badgeKeyOfRecord(byId[ref.canonicalKey]);
}

export function badgeKeyOfRecord(rec) {
  if (!rec) return '';
  switch (rec.status) {
    case DownloadStatus.COMPLETED:
      return 'done';
    case DownloadStatus.PAUSED:
      return 'paused';
    case DownloadStatus.FAILED:
    case DownloadStatus.NEEDS_SOURCE:
      return 'failed';
    case DownloadStatus.QUEUED:
    case DownloadStatus.PROBING:
      return 'queued';
    default:
      return `active:${percentOf(rec)}`;
  }
}

export function parseBadgeKey(key) {
  if (!key) return { state: 'none', percent: 0, count: 0 };
  const [state, value] = key.split(':');
  const num = Number.parseInt(value, 10);
  if (state === 'active') return { state: 'active', percent: Number.isFinite(num) ? num : 0, count: 0 };
  if (state === 'done') return { state: 'done', percent: 100, count: Number.isFinite(num) ? num : 1 };
  return { state, percent: 0, count: 0 };
}

export function summarizeDownloads(byId) {
  const out = { total: 0, completed: 0, active: 0, attention: 0, bytes: 0 };
  for (const rec of Object.values(byId)) {
    out.total += 1;
    out.bytes += rec.media?.writtenBytes || 0;
    if (rec.status === DownloadStatus.COMPLETED) out.completed += 1;
    else if (isActiveStatus(rec.status)) out.active += 1;
    else if (needsAttention(rec.status)) out.attention += 1;
  }
  return out;
}
