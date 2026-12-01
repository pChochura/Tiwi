import React, { useEffect, useState } from 'react';
import { t } from '../i18n/index.js';

export default function CollapsibleDescription({ text, focusKey, resetKey }) {
  const [expanded, setExpanded] = useState(false);

  useEffect(() => {
    setExpanded(false);
  }, [resetKey]);

  if (!text) return null;

  return (
    <button
      type="button"
      className="actor-bio-card selectable-pulse"
      data-focusable="true"
      data-focus-zone="content"
      data-focus-key={focusKey || undefined}
      onClick={() => setExpanded((prev) => !prev)}
    >
      <p
        className={`type-body-large ${expanded ? '' : 'actor-bio-card__text--clamped'}`}
        style={{ color: 'var(--color-on-surface-variant)' }}
      >
        {text}
      </p>
      <span className="type-label-large" style={{ color: 'var(--color-on-surface)' }}>
        {expanded ? t('common_show_less') : t('common_read_more')}
      </span>
    </button>
  );
}
