import React from 'react';
import { backdropImageProps } from '../../data/api/imageUrls.js';
import { t, tp } from '../../i18n/index.js';
import { SectionFocusPrefix } from '../../focus/focusRestoration.js';
import { todayIsoDate } from '../../data/api/tmdbClient.js';
import { releaseDateOf, releaseStatus } from '../../data/models/releaseInfo.js';
import { releaseBadge } from '../releaseLabels.js';
import CollapsibleDescription from '../CollapsibleDescription.jsx';
import TiwiButton from '../TiwiButton.jsx';
import TiwiIconButton from '../TiwiIconButton.jsx';
import { IconDice, IconMoreVert, IconPlay, IconStar, IconTrailer } from '../Icons.jsx';

export default function PosterSection({
  detailedMedia,
  watchButtonState,
  trailerUrl,
  onPlayClick,
  onWatchTrailerClick,
  onMoreOptionsClick,
  watchButtonRef,
  downloadAction = null,
  // Set when the title was picked at random: draws the next one from the same category
  onNextRandomClick = null,
  isNextRandomBusy = false,
}) {
  if (!detailedMedia?.baseItem) return null;
  const base = detailedMedia.baseItem;
  const meta = detailedMedia.metaInfo;
  const categories = detailedMedia.categories || [];
  const rating = base.imdbRating ?? base.tiwiRating ?? base.filmanRating;
  const isTv = Boolean(base.isTvShow);
  const seasonsCount = base.seasons?.length || 0;

  const release = detailedMedia.releaseInfo;
  const status = release ? releaseStatus(release, todayIsoDate()) : null;
  const badge = release ? releaseBadge(status, releaseDateOf(release, status)) : null;

  const metaParts = [];
  if (isTv && seasonsCount > 0) {
    metaParts.push(tp('common_n_seasons', seasonsCount));
  }
  if (meta?.duration) metaParts.push(meta.duration);
  if (meta?.year) metaParts.push(String(meta.year));
  if (Array.isArray(meta?.countries) && meta.countries.length > 0) {
    metaParts.push(meta.countries.join(', '));
  }

  const visibleCategories = categories.slice(0, 3);
  const extraCategoriesCount = Math.max(0, categories.length - 3);

  return (
    <section className="hero-bleed hero-bleed--poster horizontal-bleed">
      {base.backgroundUrl ? (
        <img
          src={base.backgroundUrl}
          {...backdropImageProps(base.backgroundUrl)}
          decoding="async"
          alt={base.titlePl}
          className="hero-backdrop hero-backdrop--dim"
        />
      ) : (
        <div className="hero-backdrop" style={{ background: 'var(--color-surface)' }} />
      )}
      <div className="hero-scrim" />

      {onNextRandomClick && (
        <TiwiButton
          text={t('details_next_random')}
          icon={<IconDice size={20} />}
          isLoading={isNextRandomBusy}
          variant="tertiary"
          className="poster-next-random"
          focusKey={`${SectionFocusPrefix.FEATURED}next_random`}
          onClick={onNextRandomClick}
        />
      )}

      <div className="poster-info">
        <h1 className="featured-title type-display-medium">{base.titlePl}</h1>

        {(badge || rating || metaParts.length > 0) && (
          <div className="meta-info-row type-body-medium">
            {badge && <span className="release-badge type-label-small">{badge}</span>}
            {rating && (
              <>
                {base.imdbRating ? (
                  <span className="imdb-badge">{t('common_imdb')}</span>
                ) : (
                  <span style={{ color: 'var(--color-imdb)', display: 'inline-flex' }}>
                    <IconStar size={18} />
                  </span>
                )}
                <span style={{ color: 'var(--color-on-background)', fontWeight: 600 }}>
                  {Number(rating).toFixed(1)}
                </span>
                {metaParts.length > 0 && <span>•</span>}
              </>
            )}
            {metaParts.map((part, idx) => (
              <React.Fragment key={idx}>
                {idx > 0 && <span>•</span>}
                <span>{part}</span>
              </React.Fragment>
            ))}
          </div>
        )}

        {visibleCategories.length > 0 && (
          <div className="genre-pills-row">
            {visibleCategories.map((cat) => (
              <span key={cat.id || cat.name} className="genre-pill type-body-medium">
                {cat.name.charAt(0).toLocaleUpperCase() + cat.name.slice(1)}
              </span>
            ))}
            {extraCategoriesCount > 0 && (
              <span className="genre-pill type-body-medium">+{extraCategoriesCount}</span>
            )}
          </div>
        )}

        <CollapsibleDescription
          text={base.description}
          focusKey={`${SectionFocusPrefix.FEATURED}description`}
          resetKey={base.url}
        />

        <div className="poster-cta-row">
          <TiwiButton
            buttonRef={watchButtonRef}
            text={watchButtonState.label}
            icon={<IconPlay size={22} />}
            enabled={watchButtonState.enabled}
            isLoading={watchButtonState.isLoading}
            focusKey={`${SectionFocusPrefix.FEATURED}watch`}
            onClick={() => onPlayClick?.(watchButtonState.url)}
          />

          <TiwiButton
            text={t('common_watch_trailer')}
            icon={<IconTrailer size={20} />}
            enabled={Boolean(trailerUrl)}
            variant="secondary"
            focusKey={`${SectionFocusPrefix.FEATURED}trailer`}
            onClick={() => trailerUrl && onWatchTrailerClick?.(trailerUrl)}
          />

          {downloadAction}

          <TiwiIconButton
            icon={<IconMoreVert size={24} />}
            tooltip={t('common_more_options')}
            variant="subtle"
            focusKey={`${SectionFocusPrefix.FEATURED}more`}
            onClick={onMoreOptionsClick}
          />
        </div>
      </div>
    </section>
  );
}
