import React, { memo } from 'react';
import { t, tp } from '../../i18n/index.js';
import { backdropImageProps, posterImageProps } from '../../data/api/imageUrls.js';
import { IconPlay } from '../Icons.jsx';

const POSTER_COUNT = 3;

/**
 * Wide banner of a collection: blurred backdrop, the collection title, its size, a "See
 * collection" button (it only shows what a click does; the whole banner opens the movie, whose
 * details show the collection) and a fan of three posters. Mirrors the Android banner.
 */
function CollectionBannerSection({ movie, parts, focusKey = 'collection_banner', onOpen }) {
  const posters = parts.map((p) => p.posterUrl).filter(Boolean);
  // Always three posters; a collection with fewer posters repeats them.
  const fan =
    posters.length > 0 ? Array.from({ length: POSTER_COUNT }, (_, i) => posters[i % posters.length]) : [];
  const backdrop = movie.backgroundUrl || parts.find((p) => p.backgroundUrl)?.backgroundUrl || '';
  return (
    <section className="collection-banner-section">
      <button
        type="button"
        className="collection-banner selectable-pulse"
        data-focusable="true"
        data-focus-key={focusKey}
        data-focus-zone="content"
        onClick={() => onOpen?.(movie)}
      >
        {backdrop && (
          <img
            src={backdrop}
            alt=""
            className="collection-banner__backdrop"
            {...backdropImageProps(backdrop)}
            loading="lazy"
            decoding="async"
          />
        )}
        <div className="collection-banner__scrim" aria-hidden="true" />
        <div className="collection-banner__text">
          <h3 className="collection-banner__title type-display-small">
            {t('common_collection_title', movie.titlePl)}
          </h3>
          <p className="collection-banner__subtitle type-body-large">
            {tp('common_n_titles', parts.length)}
          </p>
          <span className="tiwi-btn collection-banner__cta" aria-hidden="true">
            <IconPlay size={18} />
            <span>{t('common_see_collection')}</span>
          </span>
        </div>
        <div className="collection-banner__posters" aria-hidden="true">
          {fan.map((url, index) => (
            <img
              key={index}
              src={url}
              alt=""
              className={`collection-banner__poster collection-banner__poster--${index}`}
              {...posterImageProps(url)}
              loading="lazy"
              decoding="async"
            />
          ))}
        </div>
      </button>
    </section>
  );
}

export default memo(CollectionBannerSection);
