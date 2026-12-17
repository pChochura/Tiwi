import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { t } from '../i18n/index.js';
import { analytics } from '../telemetry/analytics.js';
import { AnalyticsEvent } from '../telemetry/analyticsEvents.js';
import { fetchFeedPage } from '../data/api/tmdbClient.js';
import {
  ONBOARDING_ROWS,
  applyOnboardingSelection,
  collagePosters,
  dedupeRows,
} from '../data/api/onboardingCatalog.js';
import { setOnboardingPending } from '../data/local/onboardingStore.js';
import { triggerSync } from '../data/sync/syncManager.js';
import TiwiButton from '../components/TiwiButton.jsx';
import { IconCheck, IconFavorite, IconFavoriteBorder } from '../components/Icons.jsx';

const COLLAGE_COLUMNS = 7;

function Collage({ posters }) {
  const columns = useMemo(() => {
    const cols = Array.from({ length: COLLAGE_COLUMNS }, () => []);
    posters.forEach((src, i) => cols[i % COLLAGE_COLUMNS].push(src));
    return cols;
  }, [posters]);

  return (
    <div className="onboarding-collage" aria-hidden="true">
      {columns.map((col, i) => (
        <div
          key={i}
          className={`onboarding-collage-col ${i % 2 === 0 ? 'is-up' : 'is-down'}`}
          style={{ animationDuration: `${60 + (i % 3) * 14}s` }}
        >
          {[...col, ...col].map((src, j) => (
            <img key={`${src}-${j}`} src={src} alt="" loading="lazy" />
          ))}
        </div>
      ))}
    </div>
  );
}

export default function OnboardingScreen({ onFinish }) {
  const [rows, setRows] = useState(null);
  const [phase, setPhase] = useState('intro'); // 'intro' | 'pick'
  const [watched, setWatched] = useState(() => new Map());
  const [liked, setLiked] = useState(() => new Map());

  useEffect(() => {
    analytics.track(AnalyticsEvent.ONBOARDING_STARTED);
    let cancelled = false;
    Promise.all(
      ONBOARDING_ROWS.map((row) =>
        fetchFeedPage(row.feed, 1)
          .then((res) => ({ ...row, items: res.movies || [] }))
          .catch(() => ({ ...row, items: [] })),
      ),
    ).then((loaded) => {
      if (!cancelled) setRows(dedupeRows(loaded));
    });
    return () => {
      cancelled = true;
    };
  }, []);

  const posters = useMemo(() => (rows ? collagePosters(rows) : []), [rows]);

  const toggle = useCallback((setter, item) => {
    setter((prev) => {
      const next = new Map(prev);
      if (next.has(item.url)) next.delete(item.url);
      else next.set(item.url, item);
      return next;
    });
  }, []);

  const finish = useCallback(
    (skipped) => {
      if (!skipped) {
        applyOnboardingSelection({
          watched: Array.from(watched.values()),
          liked: Array.from(liked.values()),
        });
      }
      setOnboardingPending(false);
      analytics.track(skipped ? AnalyticsEvent.ONBOARDING_SKIPPED : AnalyticsEvent.ONBOARDING_COMPLETED, {
        watched: skipped ? 0 : watched.size,
        liked: skipped ? 0 : liked.size,
      });
      triggerSync();
      onFinish?.();
    },
    [watched, liked, onFinish],
  );

  const selectedCount = new Set([...watched.keys(), ...liked.keys()]).size;

  if (phase === 'intro') {
    return (
      <div className="onboarding-screen">
        <Collage posters={posters} />
        <div className="onboarding-scrim" />
        <div className="onboarding-hero">
          <h1 className="type-headline-medium">{t('onboarding_title')}</h1>
          <p className="type-body-large">{t('onboarding_subtitle')}</p>
          <div className="onboarding-actions">
            <TiwiButton
              text={t('onboarding_start')}
              isLoading={rows === null}
              enabled={rows !== null}
              onClick={() => setPhase('pick')}
            />
            <TiwiButton text={t('onboarding_skip')} variant="secondary" onClick={() => finish(true)} />
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="onboarding-screen onboarding-screen--pick">
      <header className="onboarding-pick-header">
        <div>
          <h1 className="type-headline-small">{t('onboarding_pick_title')}</h1>
          <p className="type-body-medium" style={{ color: 'var(--color-on-surface-variant)' }}>
            {t('onboarding_pick_hint')}
          </p>
        </div>
        <div className="onboarding-actions">
          <TiwiButton text={t('onboarding_skip')} variant="secondary" onClick={() => finish(true)} />
          <TiwiButton
            text={selectedCount > 0 ? `${t('onboarding_done')} (${selectedCount})` : t('onboarding_done')}
            onClick={() => finish(false)}
          />
        </div>
      </header>

      <div className="onboarding-rows">
        {(rows || []).map((row) => (
          <section key={row.id} className="onboarding-row">
            <h2 className="type-title-medium">{t(row.titleKey)}</h2>
            <div className="onboarding-row-items">
              {row.items.map((item) => {
                const isWatched = watched.has(item.url);
                const isLiked = liked.has(item.url);
                return (
                  <div key={item.url} className={`onboarding-card${isWatched ? ' is-watched' : ''}`}>
                    <button
                      type="button"
                      className="onboarding-card-poster"
                      data-focusable="true"
                      aria-pressed={isWatched}
                      aria-label={`${item.titlePl} - ${t('onboarding_watched')}`}
                      onClick={() => toggle(setWatched, item)}
                    >
                      <img src={item.posterUrl} alt="" loading="lazy" />
                      {isWatched && (
                        <span className="onboarding-badge">
                          <IconCheck size={22} />
                        </span>
                      )}
                    </button>
                    <button
                      type="button"
                      className={`onboarding-heart${isLiked ? ' is-on' : ''}`}
                      data-focusable="true"
                      aria-pressed={isLiked}
                      aria-label={`${item.titlePl} - ${t('onboarding_liked')}`}
                      onClick={() => toggle(setLiked, item)}
                    >
                      {isLiked ? <IconFavorite size={20} /> : <IconFavoriteBorder size={20} />}
                    </button>
                    <span className="onboarding-card-title type-body-small">{item.titlePl}</span>
                  </div>
                );
              })}
            </div>
          </section>
        ))}
      </div>
    </div>
  );
}
