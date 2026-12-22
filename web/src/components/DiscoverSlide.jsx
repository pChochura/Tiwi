import React, { memo, useEffect, useRef, useState } from 'react';
import { t } from '../i18n/index.js';
import { posterImageProps } from '../data/api/imageUrls.js';
import { getTrailer } from '../data/api/trailerClient.js';
import { useStableCallback } from '../hooks/useStableCallback.js';
import DiscoverVideo from './DiscoverVideo.jsx';
import TiwiButton from './TiwiButton.jsx';
import {
  IconBlock,
  IconBookmark,
  IconBookmarkBorder,
  IconFavorite,
  IconFavoriteBorder,
  IconInfo,
  IconPlay,
  IconStar,
} from './Icons.jsx';

/** A second tap within this time likes the title instead of pausing. */
const DOUBLE_TAP_MS = 260;

function RailAction({ icon, label, pressed, onClick }) {
  return (
    <button
      type="button"
      className="discover-action"
      aria-pressed={pressed}
      onClick={onClick}
      data-focusable="true"
    >
      <span className="discover-action__icon">{icon}</span>
      <span className="discover-action__label">{label}</span>
    </button>
  );
}

/** Looks the trailer up: undefined while loading, null when there is none. */
function useTrailer(item) {
  const [trailer, setTrailer] = useState(undefined);
  useEffect(() => {
    let cancelled = false;
    getTrailer(item)
      .catch(() => null)
      .then((result) => !cancelled && setTrailer(result));
    return () => {
      cancelled = true;
    };
  }, [item]);
  return [trailer, setTrailer];
}

/**
 * One page of the trailer feed: the trailer fills the screen (a landscape one sits on the blurred
 * poster), the title is at the bottom and the actions are in a column on the right. A tap pauses,
 * a double tap likes.
 */
function DiscoverSlide({
  item,
  active,
  paused,
  muted,
  audioRef,
  isSaved,
  isFavorite,
  isDisliked,
  onTogglePlay,
  onSoundBlocked,
  onAutoplayBlocked,
  onTrailerFailed,
  onWatch,
  onDetails,
  onToggleSaved,
  onToggleFavorite,
  onToggleDisliked,
}) {
  const [trailer, setTrailer] = useTrailer(item);
  const [expanded, setExpanded] = useState(false);
  const [heart, setHeart] = useState(null);
  const failed = trailer === null;

  useEffect(() => {
    if (active && failed) onTrailerFailed(item);
  }, [active, failed, item, onTrailerFailed]);
  const handleFailed = useStableCallback(() => setTrailer(null));

  const tapTimer = useRef(null);
  useEffect(() => () => clearTimeout(tapTimer.current), []);
  const handleTap = (e) => {
    if (tapTimer.current) {
      clearTimeout(tapTimer.current);
      tapTimer.current = null;
      const box = e.currentTarget.getBoundingClientRect();
      setHeart({ key: Date.now(), x: e.clientX - box.left, y: e.clientY - box.top });
      if (!isFavorite) onToggleFavorite(item);
      return;
    }
    tapTimer.current = setTimeout(() => {
      tapTimer.current = null;
      if (!failed) onTogglePlay();
    }, DOUBLE_TAP_MS);
  };

  const rating = item.tiwiRating;
  const meta = [item.year, item.certification, item.duration].filter(Boolean);
  return (
    <article
      className={`discover-slide ${trailer?.portrait ? 'discover-slide--portrait' : ''}`}
      aria-label={item.titlePl}
      inert={active ? undefined : ''}
    >
      <img src={item.posterUrl} alt="" className="discover-slide__poster" {...posterImageProps(item.posterUrl)} />
      {failed && <img src={item.backgroundUrl} alt="" className="discover-slide__still" />}
      {trailer && (
        <DiscoverVideo
          trailer={trailer}
          active={active}
          paused={paused}
          muted={muted}
          audioRef={audioRef}
          onSoundBlocked={onSoundBlocked}
          onAutoplayBlocked={onAutoplayBlocked}
          onFailed={handleFailed}
        />
      )}
      {active && trailer === undefined && <span className="discover-slide__loading spinner" />}

      <button
        type="button"
        className="discover-slide__tap"
        onClick={handleTap}
        aria-label={paused ? t('player_play') : t('player_pause')}
      >
        {paused && !failed && (
          <span className="discover-slide__paused">
            <IconPlay size={36} />
          </span>
        )}
        {failed && (
          <span className="discover-slide__failed type-body-medium">
            {t('discover_trailer_unavailable')}
          </span>
        )}
        {heart && (
          <span
            key={heart.key}
            className="discover-slide__heart"
            style={{ left: heart.x, top: heart.y }}
            onAnimationEnd={() => setHeart(null)}
          >
            <IconFavorite size={96} />
          </span>
        )}
      </button>

      <div className="discover-slide__shade" aria-hidden="true" />

      <div className="discover-slide__info">
        {item.logoUrl ? (
          <h2>
            <img src={item.logoUrl} alt={item.titlePl} className="discover-slide__logo" />
          </h2>
        ) : (
          <h2 className="discover-slide__title">{item.titlePl}</h2>
        )}
        <p className="discover-slide__meta">
          {rating > 0 && (
            <span className="discover-slide__rating">
              <IconStar size={14} /> {rating.toFixed(1)}
            </span>
          )}
          {meta.map((value) => (
            <span key={value}>{value}</span>
          ))}
        </p>
        {item.genres.length > 0 && (
          <p className="discover-slide__genres">
            {item.genres.slice(0, 3).map((genre) => (
              <span key={genre}>{genre}</span>
            ))}
          </p>
        )}
        {item.description && (
          <button
            type="button"
            className={`discover-slide__desc ${expanded ? 'discover-slide__desc--expanded' : ''}`}
            aria-expanded={expanded}
            onClick={() => setExpanded((v) => !v)}
          >
            <span className="discover-slide__desc-text">{item.description}</span>
            <span className="discover-slide__desc-toggle">
              {t(expanded ? 'discover_less' : 'discover_more')}
            </span>
          </button>
        )}
        {/* A series has to be opened to choose an episode */}
        <TiwiButton
          className="discover-slide__watch"
          text={t(item.isTvShow ? 'common_open_details' : 'common_watch_now')}
          icon={item.isTvShow ? <IconInfo size={18} /> : <IconPlay size={18} />}
          onClick={() => (item.isTvShow ? onDetails(item) : onWatch(item))}
        />
      </div>

      <div className="discover-slide__rail">
        <RailAction
          icon={isFavorite ? <IconFavorite size={28} /> : <IconFavoriteBorder size={28} />}
          label={t('favorites_title')}
          pressed={isFavorite}
          onClick={() => onToggleFavorite(item)}
        />
        <RailAction
          icon={isSaved ? <IconBookmark size={28} /> : <IconBookmarkBorder size={28} />}
          label={t('common_watchlist')}
          pressed={isSaved}
          onClick={() => onToggleSaved(item)}
        />
        <RailAction
          icon={<IconBlock size={28} />}
          label={t('home_prompt_not_interested')}
          pressed={isDisliked}
          onClick={() => onToggleDisliked(item, isDisliked)}
        />
        {!item.isTvShow && (
          <RailAction
            icon={<IconInfo size={28} />}
            label={t('common_open_details')}
            onClick={() => onDetails(item)}
          />
        )}
      </div>
    </article>
  );
}

export default memo(DiscoverSlide);
