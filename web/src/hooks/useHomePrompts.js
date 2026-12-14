import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { t, tp } from '../i18n/index.js';
import {
  planHomePrompts,
  PromptType,
  DISMISSED_KEY,
  spotKey,
  titlesOf,
  withoutDismissed,
} from '../data/api/homeSectionPlanner.js';
import { canonicalUrl } from '../data/models/mediaRef.js';
import { chooseSurpriseTitle } from '../data/api/surprisePool.js';
import { createRng } from '../data/api/rowRandom.js';
import { favoritesStore, isFavorite, toggleFavorite } from '../data/local/favoritesStore.js';
import { isInWatchlist, toggleWatchlist, watchlistStore } from '../data/local/watchlistStore.js';
import { progressStore } from '../data/local/progressStore.js';
import { dislikeTitle, dislikedStore, dislikedKeyOf } from '../data/local/dislikedStore.js';
import { snoozePrompt, usePromptState } from '../data/local/promptStateStore.js';
import { showAppToast } from '../data/local/toaster.js';
import { analytics } from '../telemetry/analytics.js';
import { AnalyticsEvent, contentData } from '../telemetry/analyticsEvents.js';

/**
 * Plans the Home prompt cards and builds their text and actions.
 * `pinned` goes right below the hero, `inline` cards carry `afterRow`.
 */
/** The title (and year) of the movie or series, shown inside the card under the question. */
function titleLine(item) {
  return [item?.titlePl, item?.year ? `(${item.year})` : ''].filter(Boolean).join(' ');
}

/**
 * Spots dismissed with a card's close button (cards without a title, like Surprise me; title cards
 * snooze their title instead). Kept until the next visit.
 */
const sessionDismissedSpots = new Set();

/** Shorter trips away (another tab for a moment) keep the visit and its cards. */
const MIN_AWAY_MS = 5 * 60 * 1000;

/**
 * One visit: from opening the page (or coming back after MIN_AWAY_MS hidden) until it is hidden
 * again. Each visit draws its prompt cards with a new seed, so the questions differ every time the
 * app is opened, while staying put during the visit. Mirrors PromptVisit.kt.
 */
const visit = { seed: newSeed(), hiddenAt: null, listeners: new Set() };

function newSeed() {
  return Math.floor(Math.random() * 4294967296) >>> 0;
}

if (typeof document !== 'undefined') {
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'hidden') {
      visit.hiddenAt = Date.now();
      return;
    }
    const away = visit.hiddenAt == null ? 0 : Date.now() - visit.hiddenAt;
    visit.hiddenAt = null;
    if (away < MIN_AWAY_MS) return;
    sessionDismissedSpots.clear();
    visit.seed = newSeed();
    visit.listeners.forEach((listener) => listener(visit.seed));
  });
}

function useVisitSeed() {
  const [seed, setSeed] = useState(visit.seed);
  useEffect(() => {
    visit.listeners.add(setSeed);
    setSeed(visit.seed);
    return () => visit.listeners.delete(setSeed);
  }, []);
  return seed;
}

/** Plan state kept across Home mounts within a visit (Home unmounts on navigation). */
const planMemory = { seed: null, plan: null, shownBefore: new Set() };

export function useHomePrompts({
  candidates,
  progressItems,
  favorites,
  watchlist,
  dislikedKeys,
  onOpenDetails,
  onResume,
}) {
  const promptState = usePromptState();
  const [surpriseBusy, setSurpriseBusy] = useState(false);
  const surpriseRound = useRef(0);
  const [dismissedSpots, setDismissedSpots] = useState(() => new Set(sessionDismissedSpots));
  const seed = useVisitSeed();
  // A new visit clears the dismissed spots.
  useEffect(() => setDismissedSpots(new Set(sessionDismissedSpots)), [seed]);

  // The plan on screen: still valid "what do you think" cards keep their place in the next one.
  // A new visit forgets it and draws titles of the previous visit less often.
  const plan = useMemo(() => {
    if (planMemory.seed !== seed) {
      if (planMemory.seed !== null) planMemory.shownBefore = titlesOf(planMemory.plan);
      planMemory.plan = null;
      planMemory.seed = seed;
    }
    const next = planHomePrompts({
      now: Date.now(),
      progress: progressItems,
      favorites,
      watchlist,
      dislikedKeys,
      promptState,
      candidates,
      rng: createRng(seed, 'home', 'prompts'),
      previous: planMemory.plan,
      shownBefore: planMemory.shownBefore,
    });
    planMemory.plan = next;
    return next;
  }, [progressItems, favorites, watchlist, dislikedKeys, promptState, candidates, seed]);

  const visible = useMemo(() => withoutDismissed(plan, dismissedSpots), [plan, dismissedSpots]);

  // A card about a title hides that title from every prompt card for a while (it stays in the
  // rows; this is not "Don't recommend"); Surprise me keeps its spot empty for the visit.
  const dismiss = useCallback((prompt) => {
    if (prompt.item?.url) {
      snoozePrompt(DISMISSED_KEY, canonicalUrl(prompt.item.url));
      return;
    }
    sessionDismissedSpots.add(spotKey(prompt));
    setDismissedSpots(new Set(sessionDismissedSpots));
  }, []);

  const describe = useCallback((prompt) => {
    const { item } = prompt;
    switch (prompt.type) {
      case PromptType.DID_YOU_LIKE:
        return {
          title: t('home_prompt_did_you_like_title'),
          subtitle: titleLine(item),
          description:
            prompt.daysAgo === 0
              ? t('home_prompt_finished_today')
              : tp('home_prompt_finished_days_ago', prompt.daysAgo),
          primaryLabel: t('home_prompt_like_it'),
          secondaryLabel: t('common_dont_recommend'),
        };
      case PromptType.FINISH_STARTED:
        return {
          title: t('home_prompt_finish_title'),
          subtitle: titleLine(item),
          description:
            prompt.season != null && prompt.episode != null
              ? t('home_prompt_finish_desc_episode', prompt.season, prompt.episode, prompt.percent)
              : t('home_prompt_finish_desc', prompt.percent),
          primaryLabel: t('home_prompt_resume'),
          secondaryLabel: t('common_dont_recommend'),
        };
      case PromptType.WHAT_THINK:
        return {
          title: t('home_prompt_think_title'),
          subtitle: titleLine(item),
          description: item.description || t('home_prompt_think_fallback'),
          primaryLabel: t('common_add_to_watchlist'),
          secondaryLabel: t('common_dont_recommend'),
        };
      default:
        return {
          title: t('home_prompt_surprise_title'),
          description: t('home_prompt_surprise_desc'),
          primaryLabel: t('home_prompt_surprise_button'),
          secondaryLabel: null,
        };
    }
  }, []);

  const dislike = useCallback((prompt) => {
    const { item } = prompt;
    const movie = { ...item, url: dislikedKeyOf(item.url, item.isTvShow) };
    if (dislikeTitle(movie)) {
      analytics.track(AnalyticsEvent.DONT_RECOMMEND, contentData(movie.url, movie.isTvShow));
      showAppToast(t('toast_dont_recommend'));
    }
    if (prompt.type !== PromptType.WHAT_THINK) snoozePrompt(prompt.type, item.url);
  }, []);

  const runSurprise = useCallback(async () => {
    if (surpriseBusy) return;
    setSurpriseBusy(true);
    try {
      surpriseRound.current += 1;
      const rng = createRng((Math.random() * 4294967296) >>> 0, 'surprise', surpriseRound.current);
      const pick = await chooseSurpriseTitle({
        favorites: favoritesStore.get(),
        watchlist: watchlistStore.get(),
        progress: progressStore.get(),
        dislikedKeys: new Set(dislikedStore.get().items.map((i) => i.url)),
        rng,
        extra: candidates,
      });
      if (!pick) {
        showAppToast(t('home_prompt_surprise_failed'));
        return;
      }
      onOpenDetails(
        pick.detailsRequest || { url: pick.url, isTvShow: pick.isTvShow },
        false,
        null,
        null,
      );
    } finally {
      setSurpriseBusy(false);
    }
  }, [surpriseBusy, candidates, onOpenDetails]);

  const primary = useCallback(
    (prompt) => {
      const { item } = prompt;
      switch (prompt.type) {
        case PromptType.DID_YOU_LIKE:
          if (!isFavorite(item.url)) {
            toggleFavorite(item);
            analytics.track(AnalyticsEvent.FAVORITE_ADDED, contentData(item.url, item.isTvShow));
            showAppToast(t('toast_added_to_favorites'));
          }
          snoozePrompt(prompt.type, item.url);
          break;
        case PromptType.FINISH_STARTED:
          onResume(prompt.progressItem);
          break;
        case PromptType.WHAT_THINK:
          if (!isInWatchlist(item.url)) {
            toggleWatchlist(item);
            analytics.track(AnalyticsEvent.WATCHLIST_ADDED, contentData(item.url, item.isTvShow));
            showAppToast(t('toast_added_to_watchlist'));
          }
          break;
        default:
          runSurprise();
      }
    },
    [onResume, runSurprise],
  );

  const secondary = useCallback((prompt) => dislike(prompt), [dislike]);

  const open = useCallback(
    (prompt) => {
      if (!prompt.item) return;
      onOpenDetails(
        prompt.item.detailsRequest || { url: prompt.item.url, isTvShow: prompt.item.isTvShow },
        false,
        null,
        null,
      );
    },
    [onOpenDetails],
  );

  return {
    pinned: visible.pinned,
    inline: visible.inline,
    describe,
    dismiss,
    primary,
    secondary,
    open,
    surpriseBusy,
  };
}
