import { t } from '../i18n/index.js';
import { sourceSizeGb } from '../data/api/videoUrlResolver.js';
import { formatBytes } from './format.js';
import { fitsInStorage } from './storageQuota.js';
import { ProbeState } from './sourceProbe.js';

export const NEW_SOURCE_HIGHLIGHT_MS = 2500;
export const MAX_PARALLEL_PROBES = 3;

const PROBE_REASON_KEYS = {
  streaming_only: 'download_source_streaming_only',
  not_media: 'download_source_not_media',
  unreachable: 'download_source_unreachable',
  disabled: 'download_source_disabled',
  rate_limited: 'download_source_busy',
};

/** Stable menu id for a source: the overlay keys rows by it, so focus survives re-sorting. */
export function sourceItemId(source) {
  let h = 0;
  const text = String(source?.url || '');
  for (let i = 0; i < text.length; i += 1) h = (h * 31 + text.charCodeAt(i)) | 0;
  return `dl_src_${(h >>> 0).toString(36)}`;
}

/** What is kept from a source on the download record (no functions, nothing large). */
export function sourceSnapshot(source) {
  return {
    url: source.url,
    serverName: source.serverName || '',
    version: source.version || '',
    quality: source.quality || '',
    filename: source.filename || '',
    sourceWebsite: source.sourceWebsite || '',
    headers: source.headers || {},
    directOnly: Boolean(source.directOnly),
    reportProvider: source.reportProvider || '',
    reportUrl: source.reportUrl || '',
    subtitles: Array.isArray(source.subtitles) ? source.subtitles.slice(0, 40) : [],
  };
}

/** Sources with no probe yet, in rank order, limited by how many probes may still start. */
export function sourcesToProbe(sources, probes, inFlight, max = MAX_PARALLEL_PROBES) {
  const free = Math.max(0, max - inFlight);
  if (free === 0) return [];
  return sources.filter((s) => !probes[s.url]).slice(0, free);
}

/** Estimated size of a source in bytes: probed size first, then the size in the file name. */
export function sourceBytes(source, probe) {
  if (probe?.totalBytes > 0) return probe.totalBytes;
  const gb = sourceSizeGb(source);
  return gb ? Math.round(gb * 1024 ** 3) : 0;
}

function describeSource(source, probe, storage) {
  const parts = [];
  if (source.quality) parts.push(source.quality);
  const bytes = sourceBytes(source, probe);
  if (bytes > 0) parts.push(formatBytes(bytes));
  if (source.version) parts.push(source.version);
  if (probe?.protocol === 'hls') parts.push(t('download_source_hls'));

  let disabledReason = null;
  if (!probe || probe.state === ProbeState.CHECKING) {
    parts.push(t('download_source_checking'));
  } else if (probe.state === ProbeState.UNSUPPORTED) {
    disabledReason = t(PROBE_REASON_KEYS[probe.reason] || 'download_source_unreachable');
  } else if (!fitsInStorage(bytes, storage)) {
    disabledReason = t('download_source_no_space');
  }
  if (disabledReason) parts.push(disabledReason);
  return { value: parts.join(' · '), disabled: Boolean(disabledReason) };
}

/**
 * Menu for choosing what to download. `sources` are in rank order (best first) and grow while
 * the stream API answers; `probes` maps url -> { state, totalBytes, protocol, reason }.
 */
export function buildDownloadSourcesMenu({
  title,
  status,
  sources,
  probes = {},
  firstSeenAt = {},
  storage = null,
  now = Date.now(),
  optionItems = [],
  online = true,
  onPick,
  onRetry,
}) {
  const items = [];
  const searching = status === 'PENDING' || status === 'PARTIAL';

  if (!online) {
    items.push({ id: 'dl_offline', type: 'header', label: t('download_sources_offline') });
    return { title, items, quickActions: [] };
  }

  const usable = sources.filter((s) => probes[s.url]?.state !== ProbeState.UNSUPPORTED);
  const recommended = usable.find((s) => probes[s.url]?.state === ProbeState.OK && describeSource(s, probes[s.url], storage).disabled === false);

  items.push({
    id: 'dl_status',
    type: 'header',
    label: searching
      ? t('download_sources_searching', sources.length)
      : status === 'ERROR' && sources.length === 0
        ? t('download_sources_none')
        : t('download_sources_found', sources.length),
  });

  if (status === 'ERROR' && sources.length === 0 && onRetry) {
    items.push({ id: 'dl_retry', type: 'button', icon: 'replay', label: t('refresh'), onClick: onRetry });
  }

  const row = (source, { recommendedRow = false } = {}) => {
    const probe = probes[source.url];
    const { value, disabled } = describeSource(source, probe, storage);
    const isNew = !recommendedRow && firstSeenAt[source.url] && now - firstSeenAt[source.url] < NEW_SOURCE_HIGHLIGHT_MS;
    return {
      id: recommendedRow ? 'dl_recommended' : sourceItemId(source),
      type: 'button',
      icon: 'download',
      label: recommendedRow ? t('download_source_recommended', source.serverName || '') : source.serverName || t('player_unknown_source'),
      value: isNew ? `${t('download_source_new')} · ${value}` : value,
      disabled,
      onClick: () => onPick?.(source, probe),
    };
  };

  if (recommended) items.push(row(recommended, { recommendedRow: true }));

  if (optionItems.length > 0) items.push(...optionItems);

  if (sources.length > 0) {
    items.push({ id: 'dl_all_header', type: 'header', label: t('download_sources_all') });
    for (const source of sources) items.push(row(source));
  }

  items.push({ id: 'dl_footer', type: 'footer', label: t('download_sources_footer') });
  return { title, items, quickActions: [] };
}
