import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { t, tp } from '../i18n/index.js';
import {
  planHomePrompts,
  PromptType,
  PromptScope,
  DISMISSED_KEY,
  scopedSpotKey,
  titlesOf,
  withDiscoverPrompt,
  withoutDismissed,
} from '../data/api/homeSectionPlanner.js';
import { canonicalUrl } from '../data/models/mediaRef.js';
import { chooseSurpriseTitle, surpriseRoute, surpriseSource } from '../data/api/surprisePool.js';
import { createRng } from '../data/api/rowRandom.js';
import { favoritesStore, isFavorite, toggleFavorite } from '../data/local/favoritesStore.js';
import { isInWatchlist, toggleWatchlist, watchlistStore } from '../data/local/watchlistStore.js';
import { progressStore } from '../data/local/progressStore.js';
import { dislikeTitle, dislikedStore, dislikedKeyOf } from '../data/local/dislikedStore.js';
import { snoozePrompt, usePromptState } from '../data/local/promptStateStore.js';
import { promptFocusKey, pushFocusKey } from '../focus/focusRestoration.js';
import { showAppToast } from '../data/local/toaster.js';
import { analytics } from '../telemetry/analytics.js';
import { AnalyticsEvent, contentData } from '../telemetry/analyticsEvents.js';

/** The title (and year) of the movie or series, shown inside the card under the question. */
function titleLine(item) {
  return [item?.titlePl, item?.year ? `(${item.year})` : ''].filter(Boolean).join(' ');
}

/**
 * Spots dismissed with a card's close button (cards without a title, like Surprise me; title cards
 * snooze their title instead), as `scopedSpotKey`: closing a card on Home leaves the same spot on
 * Movies alone. Kept until the next visit. Mirrors PromptSessionDismissals.kt.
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

/** Plan state kept across screen mounts within a visit (a screen unmounts on navigation). */
const planMemories = new Map();

function planMemoryOf(scope) {
  if (!planMemories.has(scope.key)) {
    planMemories.set(scope.key, { seed: null, plan: null, shownBefore: new Set() });
  }
  return planMemories.get(scope.key);
}

/** Whether the details of this title open straight into playback (a movie; a series has episodes). */
const autoPlays = (item) => !item?.isTvShow;

/**
 * Plans the prompt cards of a screen (`scope`) and builds their text and actions.
 * `pinned` goes right below the top section, `inline` cards carry `afterRow`.
 * `candidates` are the titles the screen loaded; `newEpisodes` the series with a new episode out
 * (Home and TV Shows only). With `onOpenDiscover` the trailer feed card is shown too.
 */
export function useHomePrompts({
  scope = PromptScope.HOME,
  candidates,
  newEpisodes = [],
  progressItems,
  favorites,
  watchlist,
  dislikedKeys,
  onOpenDetails,
  onNavigate,
  onResume,
  onOpenDiscover = null,
}) {
  const promptState = usePromptState();
  // Which button is waiting for a title: 'surprise' or a mood key.
  const [busy, setBusy] = useState(null);
  const surpriseRound = useRef(0);
  const [dismissedSpots, setDismissedSpots] = useState(() => new Set(sessionDismissedSpots));
  const seed = useVisitSeed();
  // A new visit clears the dismissed spots.
  useEffect(() => setDismissedSpots(new Set(sessionDismissedSpots)), [seed]);

  // The plan on screen: still valid "what do you think" cards keep their place in the next one.
  // A new visit forgets it and draws titles of the previous visit less often.
  const plan = useMemo(() => {
    const memory = planMemoryOf(scope);
    if (memory.seed !== seed) {
      if (memory.seed !== null) memory.shownBefore = titlesOf(memory.plan);
      memory.plan = null;
      memory.seed = seed;
    }
    const next = planHomePrompts({
      now: Date.now(),
      progress: progressItems,
      favorites,
      watchlist,
      dislikedKeys,
      promptState,
      candidates,
      rng: createRng(seed, scope.key, 'prompts'),
      previous: memory.plan,
      shownBefore: memory.shownBefore,
      scope,
      newEpisodes,
    });
    memory.plan = next;
    return next;
  }, [
    scope,
    progressItems,
    favorites,
    watchlist,
    dislikedKeys,
    promptState,
    candidates,
    newEpisodes,
    seed,
  ]);

  const hasDiscover = Boolean(onOpenDiscover);
  const visible = useMemo(
    () => withoutDismissed(hasDiscover ? withDiscoverPrompt(plan) : plan, dismissedSpots, scope),
    [plan, hasDiscover, dismissedSpots, scope],
  );

  // A card about a title hides that title from every prompt card for a while (it stays in the
  // rows; this is not "Don't recommend"); cards without a title keep their spot empty for the visit.
  const dismiss = useCallback(
    (prompt) => {
      if (prompt.item?.url) {
        snoozePrompt(DISMISSED_KEY, canonicalUrl(prompt.item.url));
        return;
      }
      sessionDismissedSpots.add(scopedSpotKey(prompt, scope));
      setDismissedSpots(new Set(sessionDismissedSpots));
    },
    [scope],
  );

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
      case PromptType.REWATCH:
        return {
          title: t('home_prompt_rewatch_title'),
          subtitle: titleLine(item),
          description: prompt.relatedTitle
            ? t('home_prompt_rewatch_desc', prompt.relatedTitle)
            : item.description || '',
          primaryLabel: t('home_prompt_rewatch_button'),
          secondaryLabel: t('home_prompt_not_now'),
        };
      case PromptType.SIMILAR:
        return {
          title: prompt.relatedTitle
            ? t('home_prompt_similar_title', prompt.relatedTitle)
            : t('home_prompt_think_title'),
          subtitle: titleLine(item),
          description: item.description || t('home_prompt_similar_desc'),
          primaryLabel: t('home_prompt_open'),
          secondaryLabel: t('home_prompt_not_interested'),
        };
      case PromptType.NEW_SEASON:
        return {
          title: t('home_prompt_new_season_title'),
          subtitle: titleLine(item),
          description: t('home_prompt_new_season_desc', prompt.season),
          primaryLabel: t('common_watch_now'),
          secondaryLabel: t('home_prompt_later'),
        };
      case PromptType.RATE:
        return {
          title: t('home_prompt_rate_title'),
          subtitle: titleLine(item),
          description: t('home_prompt_rate_desc'),
          primaryLabel: t('home_prompt_rate_loved'),
          secondaryLabel: t('home_prompt_rate_ok'),
          tertiaryLabel: t('home_prompt_rate_not_for_me'),
        };
      case PromptType.WATCHLIST_NUDGE:
        return {
          title: t('home_prompt_watchlist_title'),
          subtitle: titleLine(item),
          description: t('home_prompt_watchlist_desc'),
          primaryLabel: t('common_watch_now'),
          secondaryLabel: t('home_prompt_remove'),
        };
      case PromptType.MOOD:
        return {
          title: t('home_prompt_mood_title'),
          description: t('home_prompt_mood_desc'),
          primaryLabel: t(`home_prompt_mood_${prompt.moods[0].key}`),
          secondaryLabel: t(`home_prompt_mood_${prompt.moods[1].key}`),
          tertiaryLabel: t(`home_prompt_mood_${prompt.moods[2].key}`),
        };
      case PromptType.DISCOVER:
        return {
          title: t('home_prompt_discover_title'),
          description: t('home_prompt_discover_desc'),
          primaryLabel: t('home_prompt_discover_button'),
          secondaryLabel: null,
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

  const addToFavorites = useCallback((item) => {
    if (isFavorite(item.url)) return;
    toggleFavorite(item);
    analytics.track(AnalyticsEvent.FAVORITE_ADDED, contentData(item.url, item.isTvShow));
    showAppToast(t('toast_added_to_favorites'));
  }, []);

  const addToWatchlist = useCallback((item) => {
    if (isInWatchlist(item.url)) return;
    toggleWatchlist(item);
    analytics.track(AnalyticsEvent.WATCHLIST_ADDED, contentData(item.url, item.isTvShow));
    showAppToast(t('toast_added_to_watchlist'));
  }, []);

  const openTitle = useCallback(
    ({ id, item }, autoPlay = false, episodeUrl = null) =>
      onOpenDetails(
        item.detailsRequest || { url: item.url, isTvShow: item.isTvShow },
        autoPlay,
        episodeUrl,
        promptFocusKey(id),
      ),
    [onOpenDetails],
  );

  // "Surprise me" (no mood) or a mood button: a random title of the screen's kind, opened.
  // `focusKey` is the pressed button, focused again on the way back.
  const runSurprise = useCallback(
    async (focusKey, mood = null) => {
      if (busy) return;
      setBusy(mood ? mood.key : 'surprise');
      try {
        surpriseRound.current += 1;
        const rng = createRng(
          (Math.random() * 4294967296) >>> 0,
          'surprise',
          scope.key,
          surpriseRound.current,
        );
        const source = surpriseSource({ scope, mood });
        const pick = await chooseSurpriseTitle({
          favorites: favoritesStore.get(),
          watchlist: watchlistStore.get(),
          progress: progressStore.get(),
          dislikedKeys: new Set(dislikedStore.get().items.map((i) => i.url)),
          rng,
          extra: candidates,
          source,
        });
        if (!pick) {
          showAppToast(t('home_prompt_surprise_failed'));
          return;
        }
        pushFocusKey(focusKey);
        onNavigate?.(surpriseRoute(pick, source));
      } finally {
        setBusy(null);
      }
    },
    [busy, candidates, onNavigate, scope],
  );

  const primary = useCallback(
    (prompt) => {
      const { item } = prompt;
      switch (prompt.type) {
        case PromptType.DID_YOU_LIKE:
          addToFavorites(item);
          snoozePrompt(prompt.type, item.url);
          break;
        case PromptType.FINISH_STARTED:
          onResume(prompt.progressItem, promptFocusKey(prompt.id));
          break;
        case PromptType.WHAT_THINK:
          addToWatchlist(item);
          break;
        case PromptType.REWATCH:
        case PromptType.WATCHLIST_NUDGE:
          openTitle(prompt, autoPlays(item));
          break;
        case PromptType.SIMILAR:
          openTitle(prompt);
          break;
        case PromptType.NEW_SEASON:
          openTitle(prompt, true, prompt.episodeUrl);
          break;
        case PromptType.RATE:
          addToFavorites(item);
          snoozePrompt(prompt.type, item.url);
          break;
        case PromptType.MOOD:
          runSurprise(promptFocusKey(prompt.id), prompt.moods[0]);
          break;
        case PromptType.DISCOVER:
          onOpenDiscover();
          break;
        default:
          runSurprise(promptFocusKey(prompt.id));
      }
    },
    [addToFavorites, addToWatchlist, onOpenDiscover, onResume, openTitle, runSurprise],
  );

  const secondary = useCallback(
    (prompt) => {
      const { item } = prompt;
      switch (prompt.type) {
        case PromptType.REWATCH:
        case PromptType.RATE:
          snoozePrompt(prompt.type, item.url);
          break;
        case PromptType.NEW_SEASON:
          addToWatchlist(item);
          snoozePrompt(prompt.type, item.url);
          break;
        case PromptType.WATCHLIST_NUDGE:
          if (isInWatchlist(item.url)) {
            toggleWatchlist(item);
            showAppToast(t('toast_removed_from_watchlist'));
          }
          snoozePrompt(prompt.type, item.url);
          break;
        case PromptType.MOOD:
          runSurprise(promptFocusKey(prompt.id, 'secondary'), prompt.moods[1]);
          break;
        default:
          dislike(prompt);
      }
    },
    [addToWatchlist, dislike, runSurprise],
  );

  const tertiary = useCallback(
    (prompt) => {
      if (prompt.type === PromptType.MOOD) {
        runSurprise(promptFocusKey(prompt.id, 'tertiary'), prompt.moods[2]);
      } else {
        dislike(prompt);
      }
    },
    [dislike, runSurprise],
  );

  const open = useCallback(
    (prompt) => {
      if (prompt.item) openTitle(prompt);
    },
    [openTitle],
  );

  return {
    pinned: visible.pinned,
    inline: visible.inline,
    describe,
    dismiss,
    primary,
    secondary,
    tertiary,
    open,
    busy,
  };
}
