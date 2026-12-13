import React, { useEffect, useRef, useState } from 'react';
import { t } from '../i18n/index.js';
import { TmdbFeed, fetchFeedPage, getHeroEnrichment } from '../data/api/tmdbClient.js';
import { toggleWatchlist, useWatchlist } from '../data/local/watchlistStore.js';
import { canonicalUrl } from '../data/models/mediaRef.js';
import TiwiButton from '../components/TiwiButton.jsx';
import { IconAdd, IconRemove } from '../components/Icons.jsx';
import { diag } from '../telemetry/telemetry.js';
import { analytics } from '../telemetry/analytics.js';
import { AnalyticsEvent, contentData } from '../telemetry/analyticsEvents.js';

export default function ScreensaverOverlay({
  slideDurationMs = 10_000,
  onDismiss,
  onPlay,
  onDetails,
  onToast,
}) {
  const [slides, setSlides] = useState([]);
  const [index, setIndex] = useState(0);
  const [extras, setExtras] = useState({});
  const watchlist = useWatchlist();
  const watchlistBtnRef = useRef(null);
  const detailsBtnRef = useRef(null);

  useEffect(() => {
    analytics.track(AnalyticsEvent.SCREENSAVER_SHOWN);
  }, []);

  useEffect(() => {
    let cancelled = false;

    async function loadFeeds() {
      try {
        const initialRes = await fetchFeedPage(TmdbFeed.TRENDING_ALL_DAY, 1);
        if (cancelled) return;
        const initial = (initialRes.movies || []).filter(
          (m) => m.backgroundUrl || m.posterUrl,
        );
        if (initial.length > 0) {
          setSlides(initial);
        }

        const [popularMovies, popularTv, topRated] = await Promise.all([
          fetchFeedPage(TmdbFeed.MOVIES_POPULAR, 1).catch(() => ({ movies: [] })),
          fetchFeedPage(TmdbFeed.TV_POPULAR, 1).catch(() => ({ movies: [] })),
          fetchFeedPage(TmdbFeed.MOVIES_TOP_RATED, 1).catch(() => ({ movies: [] })),
        ]);

        if (cancelled) return;

        const combinedPool = [
          ...initial,
          ...(popularMovies.movies || []),
          ...(popularTv.movies || []),
          ...(topRated.movies || []),
          ...watchlist,
        ].filter((m) => m && (m.backgroundUrl || m.posterUrl));

        const seen = new Set();
        const unique = [];
        for (const item of combinedPool) {
          const key = canonicalUrl(item.url);
          if (!seen.has(key)) {
            seen.add(key);
            unique.push(item);
          }
        }

        // Shuffle non-initial slides to ensure high variety
        for (let i = unique.length - 1; i > 0; i--) {
          const j = Math.floor(Math.random() * (i + 1));
          [unique[i], unique[j]] = [unique[j], unique[i]];
        }

        if (unique.length > 0) {
          setSlides(unique);
        }
      } catch (err) {
        diag.e('Failed to load screensaver slides', err);
      }
    }

    loadFeeds();
    return () => {
      cancelled = true;
    };
  }, []);

  useEffect(() => {
    watchlistBtnRef.current?.focus();
  }, [slides.length]);

  useEffect(() => {
    if (slides.length <= 1) return undefined;
    const timer = setInterval(() => {
      setIndex((prev) => (prev + 1) % slides.length);
    }, slideDurationMs);
    return () => clearInterval(timer);
  }, [slides.length, slideDurationMs, index]);

  useEffect(() => {
    const onKeyDown = (e) => {
      if (e.key === 'Escape' || e.key === 'Backspace') {
        e.preventDefault();
        e.stopPropagation();
        onDismiss?.();
        return;
      }

      if (e.key === 'ArrowUp' || e.key === 'ArrowDown') {
        e.preventDefault();
        e.stopPropagation();
        return;
      }

      if (e.key === 'ArrowLeft') {
        e.preventDefault();
        e.stopPropagation();
        if (slides.length === 0) return;

        if (document.activeElement === detailsBtnRef.current && watchlistBtnRef.current) {
          watchlistBtnRef.current.focus();
        } else {
          setIndex((prev) => (prev - 1 + slides.length) % slides.length);
        }
        return;
      }

      if (e.key === 'ArrowRight') {
        e.preventDefault();
        e.stopPropagation();
        if (slides.length === 0) return;

        if (document.activeElement === watchlistBtnRef.current && onDetails && detailsBtnRef.current) {
          detailsBtnRef.current.focus();
        } else {
          setIndex((prev) => (prev + 1) % slides.length);
        }
        return;
      }
    };
    window.addEventListener('keydown', onKeyDown, true);
    return () => window.removeEventListener('keydown', onKeyDown, true);
  }, [slides.length, onDismiss, onDetails]);

  const baseCurrent = slides[index] || null;
  const current = baseCurrent ? { ...baseCurrent, ...(extras[baseCurrent.url] || {}) } : null;

  // Logo and age rating for the visible slide (one append_to_response request per title).
  useEffect(() => {
    if (!baseCurrent || extras[baseCurrent.url]) return undefined;
    let cancelled = false;
    getHeroEnrichment(baseCurrent.detailsRequest || { url: baseCurrent.url, isTvShow: baseCurrent.isTvShow })
      .then((extra) => {
        if (cancelled || !extra) return;
        setExtras((prev) => ({
          ...prev,
          [baseCurrent.url]: { logoUrl: extra.logoUrl, certification: extra.certification },
        }));
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, [baseCurrent?.url]);
  const inWatchlist = current
    ? watchlist.some((w) => canonicalUrl(w.url) === canonicalUrl(current.url))
    : false;

  const handleToggleWatchlist = (e) => {
    e?.stopPropagation?.();
    if (!current) return;
    const added = toggleWatchlist(current);
    analytics.track(added ? AnalyticsEvent.WATCHLIST_ADDED : AnalyticsEvent.WATCHLIST_REMOVED, {
      ...contentData(current.url, current.isTvShow),
      source: 'screensaver',
    });
    onToast?.(
      added
        ? t('screensaver_toast_added_to_watchlist')
        : t('screensaver_toast_removed_from_watchlist'),
    );
  };

  return (
    <div className="screensaver-overlay" onClick={onDismiss}>
      {!current ? (
        <div className="fullscreen-loader">
          <div className="spinner" />
        </div>
      ) : (
        <>
          <img
            key={current.url}
            src={current.backgroundUrl || current.posterUrl}
            alt={current.titlePl}
            className="screensaver-bg"
          />
          <div className="hero-scrim" />

          <div className="screensaver-info" onClick={(e) => e.stopPropagation()}>
            {current.logoUrl ? (
              <h1 className="featured-title featured-title--logo">
                <img src={current.logoUrl} alt={current.titlePl} className="featured-logo" />
              </h1>
            ) : (
              <h1 className="featured-title type-display-medium">{current.titlePl}</h1>
            )}
            {current.certification && (
              <span className="featured-certification type-label-large">{current.certification}</span>
            )}
            <div className="meta-info-row type-body-medium">
              {(current.tiwiRating || current.filmanRating) && (
                <>
                  <span className="imdb-badge">{t('common_imdb')}</span>
                  <span style={{ color: 'var(--color-on-background)', fontWeight: 600 }}>
                    {Number(current.tiwiRating || current.filmanRating).toFixed(1)}
                  </span>
                </>
              )}
              {(current.tiwiRating || current.filmanRating) && current.year && <span>•</span>}
              {current.year && <span>{current.year}</span>}
            </div>
            {current.description && (
              <p className="featured-overview type-body-large">{current.description}</p>
            )}
            <div
              className="screensaver-actions"
              style={{
                display: 'flex',
                gap: 'var(--spacing-md)',
                marginTop: 'var(--spacing-md)',
              }}
            >
              <TiwiButton
                buttonRef={watchlistBtnRef}
                text={
                  inWatchlist
                    ? t('common_remove_from_watchlist')
                    : t('common_add_to_watchlist')
                }
                icon={
                  inWatchlist ? <IconRemove size={20} /> : <IconAdd size={20} />
                }
                onClick={handleToggleWatchlist}
              />
              {onDetails && (
                <TiwiButton
                  buttonRef={detailsBtnRef}
                  text={t('common_open_details')}
                  onClick={(e) => {
                    e?.stopPropagation?.();
                    onDismiss?.();
                    onDetails(current);
                  }}
                />
              )}
            </div>
          </div>
        </>
      )}
    </div>
  );
}
