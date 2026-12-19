import React from 'react';
import { t, tp } from '../i18n/index.js';
import { IconAlert, IconDownloadDone } from './Icons.jsx';
import { useDownloadBadge } from '../offline/downloadsStore.js';

const RING_RADIUS = 9;
const RING_LENGTH = 2 * Math.PI * RING_RADIUS;

/** Progress ring drawn around a small arrow; `percent` 0..100, `dashed` for waiting items. */
export function DownloadRing({ percent = 0, dashed = false, size = 22 }) {
  const offset = RING_LENGTH * (1 - Math.min(100, Math.max(0, percent)) / 100);
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" fill="none" aria-hidden="true">
      <circle cx="12" cy="12" r={RING_RADIUS} stroke="rgba(255,255,255,0.28)" strokeWidth="2.4" />
      <circle
        cx="12"
        cy="12"
        r={RING_RADIUS}
        stroke="currentColor"
        strokeWidth="2.4"
        strokeLinecap="round"
        strokeDasharray={dashed ? '3 4' : RING_LENGTH}
        strokeDashoffset={dashed ? 0 : offset}
        transform="rotate(-90 12 12)"
        className={dashed ? 'download-ring--waiting' : undefined}
      />
      <g stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
        <path d="M12 8v6" />
        <polyline points="9.5 11.8 12 14.3 14.5 11.8" />
      </g>
    </svg>
  );
}

/** Small status marker for a title: available offline, in progress, waiting, paused or failed. */
export default function DownloadBadge({ url, className = '', size = 22 }) {
  const { state, percent, count } = useDownloadBadge(url);
  if (state === 'none') return null;

  let icon;
  let label;
  switch (state) {
    case 'done':
      icon = <IconDownloadDone size={size} />;
      label = count > 1 ? tp('download_badge_available_episodes', count) : t('download_badge_available');
      break;
    case 'active':
      icon = <DownloadRing percent={percent} size={size} />;
      label = t('download_badge_downloading', percent);
      break;
    case 'failed':
      icon = <IconAlert size={size} />;
      label = t('download_badge_failed');
      break;
    default:
      icon = <DownloadRing dashed size={size} />;
      label = t(state === 'paused' ? 'download_badge_paused' : 'download_badge_queued');
  }

  return (
    <div
      className={`download-badge download-badge--${state} ${className}`}
      role="img"
      aria-label={label}
      title={label}
    >
      {icon}
      {state === 'done' && count > 1 && <span className="download-badge__count type-label-small">{count}</span>}
    </div>
  );
}
