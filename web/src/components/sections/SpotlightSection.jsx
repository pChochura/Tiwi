import React, { memo, useCallback, useEffect, useRef, useState } from 'react';
import { t } from '../../i18n/index.js';
import { backdropImageProps } from '../../data/api/imageUrls.js';
import SectionHeader from '../SectionHeader.jsx';
import { IconPlay, IconStar } from '../Icons.jsx';

export const SPOTLIGHT_MAX_SLIDES = 6;
export const SPOTLIGHT_ADVANCE_MS = 7000;

/**
 * Rating and year of a title, like the details hero: the IMDb rating when there is one (shown with
 * the IMDb badge), otherwise the Tiwi rating (shown with a star).
 */
export function spotlightMeta(item) {
  const valid = (value) => (typeof value === 'number' && value > 0 ? value : null);
  const imdb = valid(item.imdbRating);
  const rating = imdb ?? valid(item.tiwiRating) ?? valid(item.filmanRating);
  return {
    rating: rating != null ? rating.toFixed(1) : null,
    isImdb: imdb != null,
    year: item.year || null,
  };
}

const Slide = memo(function Slide({
  item,
  focusKey,
  focusGroup,
  slideRef,
  onItemClick,
  onItemLongClick,
  onFocusSlide,
}) {
  const buttonRef = useRef(null);
  useEffect(() => {
    const el = buttonRef.current;
    if (!el || !onItemLongClick) return undefined;
    const onLong = () => onItemLongClick(item);
    el.addEventListener('tv-long-press', onLong);
    return () => el.removeEventListener('tv-long-press', onLong);
  }, [item, onItemLongClick]);

  const meta = spotlightMeta(item);
  return (
    <button
      ref={(node) => {
        buttonRef.current = node;
        slideRef(node);
      }}
      type="button"
      className="spotlight__slide selectable-pulse"
      data-focusable="true"
      data-focus-key={focusKey}
      data-focus-group={focusGroup}
      data-focus-zone="content"
      data-has-context-menu={onItemLongClick ? 'true' : undefined}
      onClick={() => onItemClick?.(item)}
      onFocus={onFocusSlide}
      onContextMenu={
        onItemLongClick
          ? (e) => {
              e.preventDefault();
              onItemLongClick(item);
            }
          : undefined
      }
    >
      <img
        src={item.backgroundUrl}
        alt=""
        className="spotlight__backdrop"
        {...backdropImageProps(item.backgroundUrl)}
        loading="lazy"
        decoding="async"
      />
      <div className="spotlight__scrim" aria-hidden="true" />
      <div className="spotlight__content">
        {(meta.rating || meta.year) && (
          <span className="spotlight__meta meta-info-row type-label-large">
            {meta.rating && (
              <>
                {meta.isImdb ? (
                  <span className="imdb-badge">{t('common_imdb')}</span>
                ) : (
                  <span style={{ color: 'var(--color-imdb)', display: 'inline-flex' }}>
                    <IconStar size={18} />
                  </span>
                )}
                <span style={{ color: 'var(--color-on-background)', fontWeight: 600 }}>{meta.rating}</span>
                {meta.year && <span>•</span>}
              </>
            )}
            {meta.year && <span>{meta.year}</span>}
          </span>
        )}
        <h3 className="spotlight__title type-display-small">{item.titlePl}</h3>
        {item.description && (
          <p className="spotlight__desc type-body-large">{item.description}</p>
        )}
        {/* Only shows what pressing the slide does; the slide is the focus target. */}
        <span className="tiwi-btn spotlight__cta" aria-hidden="true">
          <IconPlay size={18} />
          <span>{t('common_watch_now')}</span>
        </span>
      </div>
    </button>
  );
});

/**
 * Horizontal slideshow of up to SPOTLIGHT_MAX_SLIDES big backdrops. A slide is about 78% of the
 * width, so the next one peeks in. The whole slide opens the title. It moves on by itself every
 * SPOTLIGHT_ADVANCE_MS while nothing inside has focus or the pointer; Left and Right move focus
 * between slides. Mirrors the Android spotlight.
 */
function SpotlightSection({
  title = null,
  headerAction = null,
  items = [],
  focusPrefix = 'spotlight_',
  onItemClick,
  onItemLongClick,
}) {
  const slides = (items || []).filter((m) => m.backgroundUrl).slice(0, SPOTLIGHT_MAX_SLIDES);
  const scrollerRef = useRef(null);
  const slideRefs = useRef([]);
  const [current, setCurrent] = useState(0);
  const [isHovered, setIsHovered] = useState(false);
  const [isFocusWithin, setIsFocusWithin] = useState(false);

  const count = slides.length;
  const safeCurrent = count > 0 ? Math.min(current, count - 1) : 0;

  const scrollTo = useCallback((index) => {
    const scroller = scrollerRef.current;
    const slide = slideRefs.current[index];
    if (!scroller || !slide) return;
    const padding = parseFloat(getComputedStyle(scroller).paddingLeft) || 0;
    scroller.scrollTo({ left: Math.max(0, slide.offsetLeft - padding), behavior: 'smooth' });
  }, []);

  useEffect(() => {
    if (count <= 1 || isHovered || isFocusWithin) return undefined;
    const timer = setInterval(() => setCurrent((prev) => (prev + 1) % count), SPOTLIGHT_ADVANCE_MS);
    return () => clearInterval(timer);
  }, [count, isHovered, isFocusWithin]);

  useEffect(() => {
    if (count > 0) scrollTo(safeCurrent);
  }, [safeCurrent, count, scrollTo]);

  if (count === 0) return null;
  const focusGroup = `spotlight_${focusPrefix}`;
  return (
    <section>
      <SectionHeader title={title} action={headerAction} />
      <div
        ref={scrollerRef}
        className="spotlight horizontal-bleed"
        onMouseEnter={() => setIsHovered(true)}
        onMouseLeave={() => setIsHovered(false)}
        onFocus={() => setIsFocusWithin(true)}
        onBlur={(e) => {
          if (!e.currentTarget.contains(e.relatedTarget)) setIsFocusWithin(false);
        }}
      >
        {slides.map((item, index) => (
          <Slide
            key={item.url}
            item={item}
            focusKey={`${focusPrefix}${item.url}`}
            focusGroup={focusGroup}
            slideRef={(node) => {
              slideRefs.current[index] = node;
            }}
            onItemClick={onItemClick}
            onItemLongClick={onItemLongClick}
            onFocusSlide={() => setCurrent(index)}
          />
        ))}
      </div>
    </section>
  );
}

export default memo(SpotlightSection);
