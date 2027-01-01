import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { t } from '../i18n/index.js';
import { createPlaybackHealthTracker, HealthVerdict, loadTimeoutFor } from '../data/api/playbackHealth.js';
import {
  extractYoutubeVideoId,
  findBestSource,
  isEmbedUrl,
  needsProxyByDefault,
  shouldRetryWithProxy,
} from '../data/api/videoUrlResolver.js';
import {
  findMatchingSubtitle,
  isPolishSubtitle,
  pickTimingSubtitle,
} from '../data/api/subtitleRepository.js';
import { SubtitleWarning, diagnoseSubtitle } from '../data/api/subtitleDiagnostics.js';
import {
  activeCuesAt,
  cleanDisplayCueText,
  createSubtitleTimeline,
  isDialogueCue,
  NextEpisodeStage,
  computeNextEpisodeStage,
  resolveNextEpisodeTimeline,
} from '../data/api/subtitleTimeline.js';
import { alignSubtitleTracks } from '../data/api/subtitleTrackAligner.js';
import { parseSrtOrVtt } from '../player/lektor/srtParser.js';
import { createLektorPlaybackController } from '../player/lektor/lektorPlaybackController.js';
import { createSpeechSync } from '../data/api/speechSync.js';
import { canNormalizeSource, createLoudnessController } from '../player/loudnessAudio.js';
import { getPolishSystemVoices } from '../player/lektor/systemLektorSpeech.js';
import {
  getProgressForUrl,
  markAsWatched,
  savePlaybackProgress,
} from '../data/local/progressStore.js';
import { triggerSync } from '../data/sync/syncManager.js';
import {
  getEffectiveSecondaryAppearanceType,
  updateSetting,
  useSettings,
} from '../data/local/settingsStore.js';
import {
  getTvShowSourceSettings,
  saveTvShowSourceSettings,
} from '../data/local/tvShowSettingsStore.js';
import { getMediaKey, getTvShowKey, parseMediaRef } from '../data/models/mediaRef.js';
import { IntroSource } from '../data/api/introSegments.js';
import { recommendationsStartMs, resolveCreditsStart } from '../data/api/creditsStart.js';
import { resolvePlaybackFinished } from '../data/api/watchCompletion.js';
import {
  alignSegmentToSubtitles,
  createLearnedEntry,
  isIntroButtonVisible,
  isIntroSeekCandidate,
  isNearLearnedEntry,
  pickLearnedEntry,
  registerLearnedAccept,
  registerLearnedMiss,
  resolveLearnedSegment,
} from '../data/api/introMemory.js';
import {
  clearLearnedIntro,
  saveLearnedIntro,
  useIntroMemory,
} from '../data/local/introMemoryStore.js';
import {
  AudioPreferenceMode,
  ContentCategory,
  DEFAULT_CONTENT_RULES,
  classifyContent,
  hasPolishSpokenAudio,
  isOriginallyPolish,
  resolveShouldEnableLektor,
  resolveSubtitlesEnabled,
} from '../data/models/contentClassification.js';
import {
  WatchMode,
  classifySource,
  needsAiLektor,
  needsSubtitles,
  pickFallbackForMode,
  pickSourceForMode,
  preferredKinds,
  resolveStartupWatchMode,
  pickSavedModeSource,
  SourceAudioKind,
} from '../data/models/watchModeResolver.js';
import {
  AspectRatio,
  EdgeType,
  MENU_SOURCES_ID,
  NextEpisodeAppearance,
} from '../data/models/playerConstants.js';
import { buildPlayerMenu } from '../menus/playerMenuBuilder.js';
import { useSession } from '../data/local/sessionStore.js';
import { fetchConnectedDevices, sendPlayCommandToDevice } from '../data/api/deviceApiClient.js';
import TiwiButton from '../components/TiwiButton.jsx';
import TiwiIconButton from '../components/TiwiIconButton.jsx';
import TiwiOverlayMenu from '../components/TiwiOverlayMenu.jsx';
import { IconBack, IconClose, IconStar } from '../components/Icons.jsx';
import ErrorSection from '../components/sections/ErrorSection.jsx';
import PlayerControls from './PlayerControls.jsx';
import TrailerPlayer from './TrailerPlayer.jsx';
import { diag, redactUrl, telemetry } from '../telemetry/telemetry.js';
import { createPlaybackAnalytics } from '../telemetry/playbackAnalytics.js';
import { onlinePlayerViewModel } from '../player/onlinePlayerViewModel.js';
import { createOfflinePlayerViewModel } from '../player/offlinePlayerViewModel.js';

function sourceTags(source) {
  const path = String(source?.url || '').split('?')[0].toLowerCase();
  return {
    provider: source?.serverName || undefined,
    quality: source?.quality || undefined,
    host: redactUrl(source?.url) || undefined,
    protocol: path.endsWith('.m3u8') ? 'hls' : path.endsWith('.mpd') ? 'dash' : 'progressive',
  };
}

const HUD_HIDE_DELAY_MS = 2000;
const BUFFERING_PROMPT_DELAY_MS = 5000;
const QUICK_SEEK_COMMIT_DELAY_MS = 1000;
const MODE_SWITCH_TIMEOUT_MS = 20_000;
const MAX_TRANSIENT_RETRIES = 3;
/** Backoff before in-place retry number `attempt` (0-based): 1 s, 2 s, 4 s. */
const transientRetryDelayMs = (attempt) => 1000 * 2 ** Math.min(Math.max(attempt, 0), 4);
const MODE_SWITCH_SOURCE_WAIT_MS = 3_000;
const STILL_WATCHING_INACTIVITY_MS = 2 * 60 * 60 * 1000;
const STILL_WATCHING_COUNTDOWN_SECONDS = 30;
const SPEECH_SYNC_INTERVAL_MS = 20_000;
/** Smaller subtitle corrections are not noticeable. */
const MIN_CORRECTION_MS = 150;
const PROGRESS_SAVE_INTERVAL_MS = 30_000;
const PREFETCH_THRESHOLD_MS = 180_000;
const NO_PROVIDER_INTRO = Object.freeze({ segment: null, credits: null, confirmedNone: false });

function isHlsUrl(rawUrl) {
  if (!rawUrl) return false;
  const lower = String(rawUrl).toLowerCase();
  return lower.includes('.m3u8') || lower.includes('m3u8-proxy') || lower.includes('/hls/') || lower.includes('/hls2/');
}

function buildProxiedUrl(rawUrl, headers = {}) {
  const base = `/api/proxy?url=${encodeURIComponent(rawUrl)}`;
  if (headers && Object.keys(headers).length > 0) {
    return `${base}&headers=${encodeURIComponent(JSON.stringify(headers))}`;
  }
  return base;
}

function getAspectClass(mode) {
  if (mode === AspectRatio.CROP) return 'player-video player-video--crop';
  if (mode === AspectRatio.STRETCH) return 'player-video player-video--stretch';
  return 'player-video player-video--fit';
}

function VideoPlayerCore({
  url,
  isTvShow: isTvShowProp,
  isKids: isKidsProp,
  offline = false,
  onBack,
  onNavigate,
  onToast,
  onPlaybackChange,
}) {
  // Where details, sources and subtitles come from: the network, or a download (`offline`)
  const viewModel = useMemo(
    () => (offline ? createOfflinePlayerViewModel(url) : onlinePlayerViewModel),
    [offline, url],
  );
  const vmRef = useRef(viewModel);
  vmRef.current = viewModel;
  const capabilities = viewModel.capabilities;
  useEffect(() => () => viewModel.release(), [viewModel]);
  const settings = useSettings();
  const session = useSession();
  const [connectedDevices, setConnectedDevices] = useState([]);
  const [isLoadingDevices, setIsLoadingDevices] = useState(false);

  const parsedRef = useMemo(() => parseMediaRef(url, isTvShowProp), [url, isTvShowProp]);
  const isTvShow = isTvShowProp !== undefined ? Boolean(isTvShowProp) : Boolean(parsedRef?.isTvShow);
  const isKids = Boolean(isKidsProp || (url && url.includes('forkids')));

  const [detailedMedia, setDetailedMedia] = useState(null);
  const [alternativeSources, setAlternativeSources] = useState([]);
  const [streamsSettled, setStreamsSettled] = useState(false);
  const [streamsMessage, setStreamsMessage] = useState(null);
  const [streamAttempt, setStreamAttempt] = useState(0);

  const [activeSource, setActiveSource] = useState(null);
  const [useProxyForSource, setUseProxyForSource] = useState(false);
  const [fatalError, setFatalError] = useState(null);
  const [isConnectionLost, setIsConnectionLost] = useState(false);
  const persistCurrentProgressRef = useRef(null);

  const [isPlaying, setIsPlaying] = useState(false);
  const [videoRevision, setVideoRevision] = useState(0);
  const [isBuffering, setIsBuffering] = useState(true);
  // False until the active source plays for the first time
  const [hasSourceStarted, setHasSourceStarted] = useState(false);
  const [showBufferingPrompt, setShowBufferingPrompt] = useState(false);
  const [positionMs, setPositionMs] = useState(0);
  const [durationMs, setDurationMs] = useState(0);
  const [seekTargetMs, setSeekTargetMs] = useState(null);
  const [isScrubbing, setIsScrubbing] = useState(false);
  const [quickSeekDeltaMs, setQuickSeekDeltaMs] = useState(null);
  const [hudVisible, setHudVisible] = useState(true);

  const [playbackSpeed, setPlaybackSpeed] = useState(1.0);
  const [aspectRatioMode, setAspectRatioMode] = useState(AspectRatio.FIT);
  const [audioTracks, setAudioTracks] = useState([]);
  const [selectedAudioTrackId, setSelectedAudioTrackId] = useState(null);

  const [downloadedSubtitles, setDownloadedSubtitles] = useState([]);
  const [selectedSubtitleUrl, setSelectedSubtitleUrl] = useState(null);
  const [subtitleSearchResults, setSubtitleSearchResults] = useState([]);
  const [isSearchingSubtitles, setIsSearchingSubtitles] = useState(false);
  const [subtitleOffsetMs, setSubtitleOffsetMs] = useState(0);
  const [subtitleFpsScale, setSubtitleFpsScale] = useState(1.0);
  const [isAutoAligning, setIsAutoAligning] = useState(false);
  const [subtitleSearchLanguage, setSubtitleSearchLanguage] = useState(null);
  const [activeSubtitleText, setActiveSubtitleText] = useState('');
  const [isLektorActive, setIsLektorActive] = useState(false);

  const [menuOpenTarget, setMenuOpenTarget] = useState(null);
  const [systemVoices, setSystemVoices] = useState(() => getPolishSystemVoices());
  // hls.js is loaded on demand so it stays out of the initial bundle
  const [Hls, setHls] = useState(null);
  useEffect(() => {
    let alive = true;
    import('hls.js')
      .then((mod) => { if (alive) setHls(() => mod.default); })
      .catch((error) => {
        diag.w('[Player] Failed to load hls.js', error);
        if (alive) setHls(false);
      });
    return () => { alive = false; };
  }, []);

  const loadDevices = useCallback(async () => {
    if (!session?.isLoggedIn || !vmRef.current.capabilities.casting) return;
    setIsLoadingDevices(true);
    try {
      const devs = await fetchConnectedDevices();
      setConnectedDevices(devs);
    } finally {
      setIsLoadingDevices(false);
    }
  }, [session?.isLoggedIn]);

  useEffect(() => {
    if (menuOpenTarget) {
      loadDevices();
    }
  }, [menuOpenTarget, loadDevices]);

  const handleCastToDevice = useCallback(
    async (targetDevice) => {
      try {
        if (videoRef.current) {
          videoRef.current.pause();
          setIsPlaying(false);
        }
        const currentProgressMs = Math.round((videoRef.current?.currentTime || 0) * 1000);
        const mediaTitle = detailedMedia?.baseItem?.titlePl || detailedMedia?.baseItem?.title || null;

        const seriesUrl = isTvShow ? (parsedRef?.parentKey || detailedMedia?.baseItem?.url || url) : url;
        const targetEpisodeUrl = isTvShow ? url : null;

        await sendPlayCommandToDevice(targetDevice.deviceId, {
          url: seriesUrl,
          episodeUrl: targetEpisodeUrl,
          title: mediaTitle,
          progressMs: currentProgressMs,
          autoPlay: true,
        });

        onToast?.(t('player_devices_sent_success', targetDevice.deviceName));
      } catch (err) {
        onToast?.(t('player_devices_sent_error', err.message || targetDevice.deviceName));
      }
    },
    [detailedMedia, isTvShow, onToast, parsedRef, url],
  );

  const [nextEpisodeTimerProgress, setNextEpisodeTimerProgress] = useState(null);
  const [nextEpisodeCancelled, setNextEpisodeCancelled] = useState(false);
  const [introDismissed, setIntroDismissed] = useState(false);
  const [isFullscreen, setIsFullscreen] = useState(false);
  const [stillWatchingOpen, setStillWatchingOpen] = useState(false);
  const [stillWatchingSeconds, setStillWatchingSeconds] = useState(STILL_WATCHING_COUNTDOWN_SECONDS);

  const playerRootRef = useRef(null);
  const videoRef = useRef(null);
  const hlsRef = useRef(null);
  const playBtnRef = useRef(null);
  const seekBarRef = useRef(null);
  const lektorRef = useRef(null);
  const loudnessRef = useRef(null);
  const onToastRef = useRef(onToast);
  onToastRef.current = onToast;
  const clickTimerRef = useRef(null);

  const resumeMsRef = useRef(0);
  const resumePlaybackAfterRebuildRef = useRef(null);
  const initialResumeMsRef = useRef(0);
  const hasResumedPlaybackRef = useRef(false);
  const failedUrlsRef = useRef(new Set());
  const useProxyRef = useRef(false);
  const baseItemRef = useRef(null);
  // Where a service says the credits start, for deciding whether the viewer finished (see watchCompletion.js).
  const creditsStartRef = useRef(null);
  const positionRef = useRef(0);
  const durationRef = useRef(0);
  const playbackSpeedRef = useRef(1.0);
  const duckVolumeRef = useRef(1.0);
  const isPlayingRef = useRef(false);
  const isBufferingRef = useRef(true);
  const isEmbedRef = useRef(false);
  const subtitleOffsetRef = useRef(0);
  const speechSyncRef = useRef(null);
  speechSyncRef.current ??= createSpeechSync();
  // Latest timing heard in the video: `{ url, offsetMs, fpsScale }`. Better than any reference subtitle.
  const speechTimingRef = useRef(null);
  // The user chose the timing of the current subtitle, so it must not change by itself
  const isUserTimedRef = useRef(false);
  // Subtitle the current offset and speed belong to
  const timedSubtitleRef = useRef(null);
  const subtitleFpsRef = useRef(1.0);
  const parsedCuesRef = useRef([]);
  const subtitleTimelineRef = useRef(null);
  // Timing-only timeline for the next-episode button when no subtitle is selected. Never displayed.
  const timingTimelineRef = useRef(null);
  const timingKeyRef = useRef({ videoUrl: null, subtitleUrl: null });
  const timingSearchedRef = useRef(new Set());
  const lastSubtitleTextRef = useRef('');
  const autoLektorSourceKeyRef = useRef(null);
  const autoAlignedKeyRef = useRef(null);
  const alignAbortControllerRef = useRef(null);
  const initialSubtitlePickedRef = useRef(null);
  const userDisabledSubtitlesRef = useRef(false);
  const prefetchedNextRef = useRef(false);
  const mediaErrorRecoveryUsedRef = useRef(false);

  // Quick mode row (Original / Subtitles / Voice-over / Dubbing). Mirrors PlayerWatchModeDelegate.kt.
  // watchModeRef: the user's pick (or a manual source pick); null = follow the content rule.
  const watchModeRef = useRef(null);
  const userChoseSourceRef = useRef(false);
  const modeSwitchRef = useRef(null);
  const [isSwitchingWatchMode, setIsSwitchingWatchMode] = useState(false);
  const [pendingWatchMode, setPendingWatchMode] = useState(null);
  // Background Polish subtitle prefetch: video URL -> search promise / found subtitle URL; raw bodies by URL.
  const polishSearchByVideoRef = useRef(new Map());
  const polishSubByVideoRef = useRef(new Map());
  const rawSubtitleCacheRef = useRef(new Map());
  const polishFetchCountRef = useRef(0);
  const subtitleLoadingRef = useRef(false);
  const isLektorActiveRef = useRef(false);
  const activeSourceRef = useRef(null);

  const hudTimerRef = useRef(null);
  const quickSeekTimerRef = useRef(null);
  const quickSeekCountRef = useRef(0);
  const quickSeekDeltaRef = useRef(0);
  const quickSeekBaseRef = useRef(0);
  const stillWatchingTimerRef = useRef(null);
  const stillWatchingContinueRef = useRef(null);

  const isMenuOpen = Boolean(menuOpenTarget);
  const isEmbed = Boolean(activeSource && isEmbedUrl(activeSource.url));
  const videoKey = settings.volumeNormalizationEnabled
    ? `${activeSource?.url || ''}:${useProxyForSource}:${videoRevision}`
    : `native:${videoRevision}`;
  isEmbedRef.current = isEmbed;
  playbackSpeedRef.current = playbackSpeed;
  subtitleOffsetRef.current = subtitleOffsetMs;
  subtitleFpsRef.current = subtitleFpsScale;
  isBufferingRef.current = isBuffering;
  positionRef.current = positionMs;
  durationRef.current = durationMs;

  const tvShowKey = useMemo(() => {
    const base = detailedMedia?.baseItem;
    return getMediaKey(base || { url, isTvShow });
  }, [detailedMedia, url, isTvShow]);

  const tvShowSettings = useMemo(
    () => (tvShowKey ? getTvShowSourceSettings(tvShowKey) : null),
    [tvShowKey],
  );
  const tvShowSettingsRef = useRef(tvShowSettings);
  tvShowSettingsRef.current = tvShowSettings;
  const settingsRef = useRef(settings);
  settingsRef.current = settings;
  const detailedMediaRef = useRef(detailedMedia);
  detailedMediaRef.current = detailedMedia;
  isLektorActiveRef.current = isLektorActive;
  activeSourceRef.current = activeSource;

  // Polish-production flag and content rule for a source; read through a ref from stale closures.
  const contentContextRef = useRef(null);
  contentContextRef.current = (source, sources) => {
    const dm = detailedMediaRef.current;
    const baseItem = dm?.baseItem;
    const countries = dm?.metaInfo?.countries || [];
    const isPolishProduction = isOriginallyPolish({
      originalLanguage: baseItem?.originalLanguage,
      countries,
      sourceVersion: source?.version,
      sourceFilename: source?.filename,
      allSources: sources || [],
    });
    const category = classifyContent(
      {
        genreIds: baseItem?.genreIds || [],
        originalLanguage: baseItem?.originalLanguage || '',
        countries,
      },
      isKids,
    );
    const effectiveCategory = isPolishProduction ? ContentCategory.NATIVE_DOMESTIC : category;
    const contentRule =
      settingsRef.current.contentRules?.[effectiveCategory] || DEFAULT_CONTENT_RULES[effectiveCategory];
    return { isPolishProduction, contentRule };
  };

  // Mode the player aims for: the user's pick, the saved per-title pick, or the content rule's start mode.
  // Playback analytics: one tracker per player screen; the context is rebuilt from the latest render.
  const playbackAnalyticsRef = useRef(null);
  if (!playbackAnalyticsRef.current) playbackAnalyticsRef.current = createPlaybackAnalytics();
  const playbackCtxRef = useRef(() => ({}));
  playbackCtxRef.current = () => ({
    item: baseItemRef.current || detailedMedia?.baseItem || null,
    source: activeSource || null,
    positionMs: positionRef.current,
    durationMs: durationRef.current,
    watchMode: effectiveModeRef.current?.(alternativeSources) || null,
    lektor: isLektorActive,
  });
  const playbackCtx = () => playbackCtxRef.current();

  const effectiveModeRef = useRef(null);
  effectiveModeRef.current = (sources) => {
    if (watchModeRef.current) return watchModeRef.current;
    const saved = tvShowSettingsRef.current?.watchMode;
    if (saved) return saved;
    const ctx = contentContextRef.current(null, sources);
    return resolveStartupWatchMode({
      audioMode: ctx.contentRule?.audioMode,
      isPolishProduction: ctx.isPolishProduction,
      sources,
      isAiLektorAllowed: Boolean(settingsRef.current.lektorEnabled),
      subtitlesPreferred: Boolean(ctx.contentRule?.subtitlesEnabled),
    });
  };
  // A manual pick of the voice-over mode is consent for AI Lektor on this title.
  const isAiLektorAllowed = () =>
    Boolean(settingsRef.current.lektorEnabled) ||
    watchModeRef.current === WatchMode.LEKTOR ||
    tvShowSettingsRef.current?.watchMode === WatchMode.LEKTOR;

  // New title: forget mode picks and prefetched subtitles.
  useEffect(() => {
    watchModeRef.current = null;
    userChoseSourceRef.current = false;
    polishSearchByVideoRef.current = new Map();
    polishSubByVideoRef.current = new Map();
    rawSubtitleCacheRef.current = new Map();
    timingTimelineRef.current = null;
    timingKeyRef.current = { videoUrl: null, subtitleUrl: null };
    timingSearchedRef.current = new Set();
    modeSwitchRef.current?.cleanup?.();
    modeSwitchRef.current = null;
    setIsSwitchingWatchMode(false);
    setPendingWatchMode(null);
  }, [url]);

  // Inform App shell so screensaver stays suppressed
  useEffect(() => {
    onPlaybackChange?.(true);
    return () => onPlaybackChange?.(false);
  }, [onPlaybackChange]);

  // Listen for browser system voice updates
  const refreshSystemVoices = useCallback(() => {
    setSystemVoices(getPolishSystemVoices());
  }, []);

  useEffect(() => {
    refreshSystemVoices();
    if (typeof window === 'undefined' || !window.speechSynthesis) return undefined;
    window.speechSynthesis.addEventListener?.('voiceschanged', refreshSystemVoices);
    return () => {
      window.speechSynthesis.removeEventListener?.('voiceschanged', refreshSystemVoices);
    };
  }, [refreshSystemVoices]);

  // Initialize Lektor TTS controller
  useEffect(() => {
    const ctrl = createLektorPlaybackController({
      onDuckingVolumeChange: (vol) => {
        const clamped = Math.max(0, Math.min(1, Number(vol) || 1));
        duckVolumeRef.current = clamped;
        if (loudnessRef.current) {
          loudnessRef.current.setDucking(clamped);
        } else if (videoRef.current) {
          videoRef.current.volume = clamped;
        }
      },
      nativePosition: () => {
        const v = videoRef.current;
        if (!v || !Number.isFinite(v.currentTime)) return null;
        const rawMs = Math.round(v.currentTime * 1000);
        const scale = Math.max(0.001, subtitleFpsRef.current || 1.0);
        return Math.max(0, Math.trunc((rawMs - subtitleOffsetRef.current) / scale));
      },
      nativeIsPlaying: () => {
        const v = videoRef.current;
        if (!v) return false;
        return !v.paused && !v.ended && v.readyState >= 2;
      },
      onError: (msg) => onToast?.(msg),
      synthesize: vmRef.current.lektorSynthesize || undefined,
    });
    lektorRef.current = ctrl;
    return () => {
      ctrl.release();
      lektorRef.current = null;
    };
  }, [onToast]);

  // Sync settings changes to Lektor controller
  useEffect(() => {
    const ctrl = lektorRef.current;
    if (!ctrl) return;
    ctrl.setVoiceId(settings.lektorVoice);
    ctrl.setDuckingVolume(settings.lektorDuckingVolume);
    ctrl.setTimingOffsetMs(settings.lektorTimingOffsetMs);
    ctrl.setEdgeVoiceOptions({
      rate: settings.lektorEdgeRate,
      pitch: settings.lektorEdgePitch,
      volume: settings.lektorEdgeVolume,
      calmMode: settings.lektorEdgeCalmMode,
    });
    const enabled = Boolean(isLektorActive && !isEmbed);
    ctrl.setEnabled(enabled);
    if (!enabled) {
      ctrl.clearSubtitles();
    }
  }, [
    isLektorActive,
    settings.lektorVoice,
    settings.lektorDuckingVolume,
    settings.lektorTimingOffsetMs,
    settings.lektorEdgeRate,
    settings.lektorEdgePitch,
    settings.lektorEdgeVolume,
    settings.lektorEdgeCalmMode,
    isEmbed,
  ]);

  // Load media details & initial resume position
  useEffect(() => {
    let cancelled = false;
    prefetchedNextRef.current = false;
    failedUrlsRef.current.clear();
    resumeMsRef.current = 0;
    initialResumeMsRef.current = 0;
    hasResumedPlaybackRef.current = false;
    positionRef.current = 0;
    durationRef.current = 0;
    setDetailedMedia(null);
    setPositionMs(0);
    setDurationMs(0);
    setNextEpisodeTimerProgress(null);
    setNextEpisodeCancelled(false);
    setIntroDismissed(false);
    setMovieCreditsDismissed(false);
    setStillWatchingOpen(false);
    setStillWatchingSeconds(STILL_WATCHING_COUNTDOWN_SECONDS);

    const existing = getProgressForUrl(url);
    if (existing && existing.kind === 'InProgress' && existing.progressMs > 0) {
      resumeMsRef.current = existing.progressMs;
      initialResumeMsRef.current = existing.progressMs;
      positionRef.current = existing.progressMs;
      setPositionMs(existing.progressMs);
    }

    vmRef.current.loadDetails(url)
      .then((details) => {
        if (cancelled || !details) return;
        setDetailedMedia(details);
        baseItemRef.current = details.baseItem;
        if (details.baseItem?.isTvShow) {
          const showKey = getTvShowKey(details.baseItem);
          const saved = showKey ? getTvShowSourceSettings(showKey) : null;
          if (saved) {
            if (typeof saved.playbackSpeed === 'number') setPlaybackSpeed(saved.playbackSpeed);
            if (typeof saved.aspectRatioMode === 'number') setAspectRatioMode(saved.aspectRatioMode);
            if (saved.manualSubtitleOffsetMs) setSubtitleOffsetMs(saved.manualSubtitleOffsetMs);
          }
        }
      })
      .catch(() => {});

    return () => {
      cancelled = true;
    };
  }, [url]);

  const selectSourceInternal = useCallback((src, preserveCurrentTime = false) => {
    if (!src) return;
    alignAbortControllerRef.current?.abort();
    alignAbortControllerRef.current = null;
    setIsAutoAligning(false);
    if (preserveCurrentTime) {
      const currentMs =
        videoRef.current && Number.isFinite(videoRef.current.currentTime) && videoRef.current.currentTime > 5
          ? Math.round(videoRef.current.currentTime * 1000)
          : positionRef.current > 5000
            ? positionRef.current
            : resumeMsRef.current > 0
              ? resumeMsRef.current
              : initialResumeMsRef.current;
      if (currentMs > 0) {
        resumeMsRef.current = currentMs;
        initialResumeMsRef.current = currentMs;
      }
    }
    hasResumedPlaybackRef.current = false;
    const useProxy = needsProxyByDefault(src, window.location.protocol);
    useProxyRef.current = useProxy;
    mediaErrorRecoveryUsedRef.current = false;
    setFatalError(null);
    setIsConnectionLost(false);
    setAudioTracks([]);
    setSelectedAudioTrackId(null);
    setSelectedSubtitleUrl(null);
    // Another source is another release: only a shift picked by hand for the show carries over
    setSubtitleOffsetMs(tvShowSettingsRef.current?.manualSubtitleOffsetMs || 0);
    setSubtitleFpsScale(1.0);
    isUserTimedRef.current = false;
    userDisabledSubtitlesRef.current = false;
    setActiveSubtitleText('');
    setUseProxyForSource(useProxy);
    setActiveSource(src);
    setIsBuffering(!isEmbedUrl(src.url));
  }, []);

  // Resolve streams (live SSE updates + failover recovery when late sources arrive)
  useEffect(() => {
    setAlternativeSources([]);
    setStreamsSettled(false);
    setStreamsMessage(null);
    setActiveSource(null);
    setFatalError(null);
    setIsConnectionLost(false);
    setIsBuffering(true);

    const unsubscribe = vmRef.current.subscribeSources({
      mediaUrl: url,
      onSourcesUpdate: (sorted, status, msg) => {
        setAlternativeSources(sorted);
        if (msg) setStreamsMessage(msg);
        if (sorted.length > 0) {
          setActiveSource((prev) => {
            const hasPrev = prev && !failedUrlsRef.current.has(prev.url);
            const candidates = sorted.filter((s) => !failedUrlsRef.current.has(s.url));
            if (candidates.length === 0) return prev;
            const saved = tvShowSettingsRef.current;
            const mode = effectiveModeRef.current(candidates);
            const { isPolishProduction } = contentContextRef.current(null, candidates);

            let picked = null;
            if (hasPrev) {
              // A better match for the mode that arrived late (e.g. a lektor source), applied only while the
              // user has not picked a source or mode. Polish audio (lektor, dubbing) is worth switching to at
              // any point, other modes only early in playback.
              const isVoiceOver = mode === 'lektor' || mode === 'dubbing';
              const canUpgrade =
                !userChoseSourceRef.current &&
                !watchModeRef.current &&
                !modeSwitchRef.current &&
                (isVoiceOver || (!saved?.version && positionRef.current < 10_000));
              if (!canUpgrade) return prev;
              picked = pickSourceForMode(mode, candidates, prev, failedUrlsRef.current, isPolishProduction);
              if (!picked) return prev;
            } else {
              const savedSource = saved?.version ? findBestSource(candidates, saved) : null;
              const savedMode = watchModeRef.current || saved?.watchMode || null;
              picked =
                (savedMode
                  ? pickSavedModeSource(savedMode, savedSource, candidates, isPolishProduction)
                  : savedSource) ||
                pickSourceForMode(mode, candidates, null, new Set(), isPolishProduction) ||
                findBestSource(candidates, saved) ||
                candidates[0];
            }
            if (picked) {
              const useProxy = needsProxyByDefault(picked, window.location.protocol);
              useProxyRef.current = useProxy;
              mediaErrorRecoveryUsedRef.current = false;
              setFatalError(null);
              setUseProxyForSource(useProxy);
              setIsBuffering(!isEmbedUrl(picked.url));
              return picked;
            }
            return prev;
          });
        }
        if (status === 'READY' || status === 'ERROR') {
          setStreamsSettled(true);
        }
      },
      onSettled: ({ links, message }) => {
        setAlternativeSources(links || []);
        if (message) setStreamsMessage(message);
        setStreamsSettled(true);
      },
    });

    return () => {
      unsubscribe();
    };
  }, [url, streamAttempt]);

  // A provider the server just disabled: drop its streams from the list.
  useEffect(
    () =>
      vmRef.current.subscribeProviderDisabled((provider) => {
        setAlternativeSources((prev) => prev.filter((s) => s.reportProvider !== provider));
      }),
    [],
  );

  const handleReportSource = useCallback(
    (source) => {
      void vmRef.current.reportBrokenStream(source);
      onToast?.(t('player_report_sent'));
    },
    [onToast],
  );

  const handleRetryStreams = useCallback(() => {
    if (isConnectionLost) {
      // Keep the viewer's place: the reload below resumes from the saved progress.
      persistCurrentProgressRef.current?.();
      setIsConnectionLost(false);
    }
    failedUrlsRef.current.clear();
    setStreamAttempt((n) => n + 1);
  }, [isConnectionLost]);

  // After a lost connection, reload by itself as soon as the browser reports it is back.
  useEffect(() => {
    if (!isConnectionLost) return undefined;
    const onOnline = () => handleRetryStreams();
    window.addEventListener('online', onOnline);
    return () => window.removeEventListener('online', onOnline);
  }, [isConnectionLost, handleRetryStreams]);

  const handleSourcePlaybackFailure = useCallback(() => {
    const current = activeSource;
    if (!current) return;
    // Local media has no other source to try and no connection to blame
    if (!vmRef.current.capabilities.failover) {
      telemetry.event('playback_offline_failed', 'warning', sourceTags(current));
      setIsBuffering(false);
      setFatalError(t('offline_player_missing_file'));
      return;
    }
    // Offline: every source would fail the same way. Say so instead of burning through all of them
    // and blaming the providers.
    if (typeof navigator !== 'undefined' && navigator.onLine === false) {
      telemetry.breadcrumb('playback', 'connection_lost');
      setIsBuffering(false);
      setIsConnectionLost(true);
      setFatalError(t('player_no_connection'));
      return;
    }
    telemetry.event('playback_source_failed', 'warning', sourceTags(current));

    // Step 1: retry same source via /api/proxy if not already proxied
    if (shouldRetryWithProxy(current, useProxyRef.current)) {
      if (videoRef.current && Number.isFinite(videoRef.current.currentTime)) {
        resumeMsRef.current = Math.round(videoRef.current.currentTime * 1000);
      }
      useProxyRef.current = true;
      setUseProxyForSource(true);
      setIsBuffering(true);
      return;
    }

    // Step 2: mark current failed and advance to next untried alternative source
    failedUrlsRef.current.add(current.url);
    // Fire and forget: the report never blocks failover. Offline failures are not the provider's fault.
    void vmRef.current.reportBrokenStream(current, { skipWhenOffline: true });
    const nextCandidate = pickFallbackForMode(
      alternativeSources,
      current,
      failedUrlsRef.current,
      effectiveModeRef.current(alternativeSources),
      contentContextRef.current(current, alternativeSources).isPolishProduction,
    );
    if (nextCandidate) {
      playbackAnalyticsRef.current.onSourceSwitched(playbackCtx(), 'error');
      selectSourceInternal(nextCandidate, true);
      return;
    }

    if (streamsSettled) {
      playbackAnalyticsRef.current.onAllSourcesFailed(playbackCtx(), alternativeSources.length);
      telemetry.event('playback_all_sources_failed', 'error', sourceTags(current), {
        sources: alternativeSources.length,
        failed: failedUrlsRef.current.size,
      });
      setIsBuffering(false);
      setFatalError(t('player_all_sources_failed'));
    }
  }, [activeSource, alternativeSources, streamsSettled, selectSourceInternal]);

  // Silent mirror switch: same provider first, never changes language or upgrades resolution when sameGroupOnly.
  const silentSwitchRef = useRef(null);
  silentSwitchRef.current = (sameGroupOnly) => {
    const current = activeSource;
    if (!current) return;
    telemetry.event(sameGroupOnly ? 'playback_unhealthy' : 'playback_load_timeout', 'warning', sourceTags(current));
    // Only "never started" counts as a load failure; stalls and rebuffers are not reported.
    if (!sameGroupOnly) void vmRef.current.reportBrokenStream(current, { skipWhenOffline: true });
    const failed = new Set(failedUrlsRef.current);
    failed.add(current.url);
    const next = pickFallbackForMode(
      alternativeSources,
      current,
      failed,
      effectiveModeRef.current(alternativeSources),
      contentContextRef.current(current, alternativeSources).isPolishProduction,
      { sameGroupOnly },
    );
    if (!next) return;
    failedUrlsRef.current.add(current.url);
    playbackAnalyticsRef.current.onSourceSwitched(playbackCtx(), sameGroupOnly ? 'unhealthy' : 'load_timeout');
    selectSourceInternal(next, true);
  };

  // Watchdog: abandon a mirror that does not load in time, stalls, or rebuffers repeatedly.
  useEffect(() => {
    const video = videoRef.current;
    if (!video || !activeSource || isEmbed) return undefined;
    const now = () => performance.now();
    const tracker = createPlaybackHealthTracker(now(), loadTimeoutFor(activeSource.url));
    const onLoadStart = () => tracker.onLoadStart(now());
    const onReady = () => tracker.onReady();
    const onWaiting = () => tracker.onBuffering(now(), !video.paused);
    const onSeeking = () => tracker.onSeek(now());
    video.addEventListener('loadstart', onLoadStart);
    video.addEventListener('playing', onReady);
    video.addEventListener('canplay', onReady);
    video.addEventListener('waiting', onWaiting);
    video.addEventListener('seeking', onSeeking);
    const timer = setInterval(() => {
      const verdict = tracker.evaluate(now());
      if (verdict === HealthVerdict.LOAD_TIMEOUT) silentSwitchRef.current?.(false);
      else if (verdict === HealthVerdict.UNHEALTHY) silentSwitchRef.current?.(true);
    }, 500);
    return () => {
      clearInterval(timer);
      video.removeEventListener('loadstart', onLoadStart);
      video.removeEventListener('playing', onReady);
      video.removeEventListener('canplay', onReady);
      video.removeEventListener('waiting', onWaiting);
      video.removeEventListener('seeking', onSeeking);
    };
  }, [activeSource?.url, isEmbed, videoKey, useProxyForSource]);

  const preservePlaybackForRebuild = useCallback((video) => {
    resumeMsRef.current = Number.isFinite(video.currentTime) ? Math.round(video.currentTime * 1000) : 0;
    initialResumeMsRef.current = resumeMsRef.current;
    hasResumedPlaybackRef.current = false;
    resumePlaybackAfterRebuildRef.current = !video.paused;
  }, []);

  const rebuildNativeAudio = useCallback((video) => {
    preservePlaybackForRebuild(video);
    setVideoRevision((revision) => revision + 1);
  }, [preservePlaybackForRebuild]);

  useEffect(() => {
    const video = videoRef.current;
    if (!video || !activeSource || isEmbed) return undefined;
    video.volume = duckVolumeRef.current;
    if (Hls === null && isHlsUrl(activeSource.url)) return undefined;
    const supported = canNormalizeSource(activeSource, useProxyForSource, Hls ? Hls.isSupported() : false, window.location.origin);
    const controller = createLoudnessController(video, supported, (error) => {
      diag.w('[Player] Volume matching unavailable', error);
      onToastRef.current?.(t('player_volume_normalization_unavailable'));
      if (error.name === 'LoudnessBindingError') {
        updateSetting('volumeNormalizationEnabled', false);
        rebuildNativeAudio(video);
      }
    }, (mediaMs, loudnessDb) => speechSyncRef.current.add(mediaMs, loudnessDb));
    loudnessRef.current = controller;
    const onSeek = () => controller.reset();
    video.addEventListener('seeking', onSeek);
    return () => {
      video.removeEventListener('seeking', onSeek);
      controller.dispose();
      if (loudnessRef.current === controller) loudnessRef.current = null;
    };
  }, [videoKey, isEmbed, rebuildNativeAudio, Hls]);

  useEffect(() => {
    if (isEmbed && settings.volumeNormalizationEnabled) {
      onToastRef.current?.(t('player_volume_normalization_unavailable'));
    } else if (!settings.volumeNormalizationEnabled && loudnessRef.current?.isBound() && videoRef.current) {
      rebuildNativeAudio(videoRef.current);
    } else {
      loudnessRef.current?.setEnabled(Boolean(settings.volumeNormalizationEnabled));
    }
  }, [settings.volumeNormalizationEnabled, videoKey, isEmbed, rebuildNativeAudio]);

  useEffect(() => {
    loudnessRef.current?.reset();
  }, [selectedAudioTrackId]);

  // Attach HLS or native HTML5 video whenever activeSource or proxy mode changes
  useEffect(() => {
    if (!activeSource || isEmbedUrl(activeSource.url)) {
      if (hlsRef.current) {
        hlsRef.current.destroy();
        hlsRef.current = null;
      }
      setIsBuffering(false);
      return undefined;
    }

    const videoEl = videoRef.current;
    if (!videoEl) return undefined;

    if (hlsRef.current) {
      hlsRef.current.destroy();
      hlsRef.current = null;
    }

    // Wait for the lazily loaded hls.js before attaching an HLS source
    if (isHlsUrl(activeSource.url) && Hls === null) return undefined;

    const playbackUrl = useProxyForSource && !activeSource.directOnly
      ? buildProxiedUrl(activeSource.url, activeSource.headers)
      : activeSource.url;

    let cancelled = false;
    setIsBuffering(true);
    setHasSourceStarted(false);

    const applyPostLoadSetup = () => {
      if (cancelled) return;
      const resumeTarget =
        resumeMsRef.current > 0
          ? resumeMsRef.current
          : !hasResumedPlaybackRef.current
            ? initialResumeMsRef.current
            : 0;

      if (resumeTarget > 0) {
        const sec = resumeTarget / 1000;
        try {
          if (Number.isFinite(videoEl.duration) && videoEl.duration > 0) {
            videoEl.currentTime = Math.min(Math.max(0, videoEl.duration - 1), sec);
          } else {
            videoEl.currentTime = sec;
          }
        } catch {}
      }
      videoEl.playbackRate = playbackSpeedRef.current;
      if (loudnessRef.current) loudnessRef.current.setDucking(duckVolumeRef.current);
      else videoEl.volume = duckVolumeRef.current;
      const shouldPlay = resumePlaybackAfterRebuildRef.current ?? true;
      resumePlaybackAfterRebuildRef.current = null;
      if (shouldPlay) {
        videoEl.play().catch(() => {
          setIsBuffering(false);
          setHudVisible(true);
        });
      }
    };

    if (isHlsUrl(activeSource.url) && Hls && Hls.isSupported()) {
      const targetResume =
        resumeMsRef.current > 0
          ? resumeMsRef.current
          : !hasResumedPlaybackRef.current
            ? initialResumeMsRef.current
            : 0;
      const startPosSec = targetResume > 0 ? targetResume / 1000 : -1;
      let hlsHasLoadedFragment = false;
      let hlsNetworkRetries = 0;
      let hlsRetryTimer = null;
      const hls = new Hls({
        enableWorker: true,
        lowLatencyMode: false,
        // Load far ahead. The size limit and the short back buffer together stay below the browser's
        // SourceBuffer quota (about 150 MB); the length applies when the playlist gives no bitrate.
        maxBufferLength: 120,
        maxBufferSize: 100 * 1000 * 1000,
        backBufferLength: 30,
        startPosition: startPosSec,
        ...(activeSource.hlsConfig || {}),
      });
      hlsRef.current = hls;

      const pickPreferredAudioTrack = (tracks) => {
        const isResuming = (resumeMsRef.current > 0 || initialResumeMsRef.current > 0 || positionRef.current > 5000);
        const savedLang = tvShowSettingsRef.current?.audioLanguage?.toLowerCase();
        const savedTrack = savedLang
          ? tracks.find((t) => (t.lang || '').toLowerCase() === savedLang || (t.name || t.label || '').toLowerCase().includes(savedLang))
          : null;

        if (isResuming && savedTrack) {
          return savedTrack.id;
        } else if (isResuming) {
          return hls.audioTrack ?? tracks[0]?.id ?? null;
        }

        const isPolish = (t) => {
          const l = (t.lang || '').toLowerCase();
          const n = (t.name || t.label || '').toLowerCase();
          return (
            l === 'pl' ||
            l === 'pol' ||
            l.startsWith('pl-') ||
            n.includes('polski') ||
            n.includes('polish') ||
            n.includes('lektor') ||
            n.includes('dubbing')
          );
        };
        const polishTrack = tracks.find(isPolish);
        return polishTrack ? polishTrack.id : (hls.audioTrack ?? tracks[0]?.id ?? null);
      };

      hls.on(Hls.Events.MANIFEST_PARSED, () => {
        if (cancelled) return;
        const tracks = (hls.audioTracks || []).map((tr, idx) => ({
          id: tr.id ?? idx,
          label: tr.name || tr.lang || t('player_audio_track_default', idx + 1),
          lang: tr.lang || '',
          name: tr.name || '',
        }));
        setAudioTracks(tracks);
        const chosenId = pickPreferredAudioTrack(tracks);
        if (chosenId !== null && chosenId !== undefined) {
          hls.audioTrack = chosenId;
        }
        setSelectedAudioTrackId(chosenId ?? null);
        applyPostLoadSetup();
      });

      hls.on(Hls.Events.AUDIO_TRACKS_UPDATED, () => {
        if (cancelled) return;
        const tracks = (hls.audioTracks || []).map((tr, idx) => ({
          id: tr.id ?? idx,
          label: tr.name || tr.lang || t('player_audio_track_default', idx + 1),
          lang: tr.lang || '',
          name: tr.name || '',
        }));
        setAudioTracks(tracks);
        const chosenId = pickPreferredAudioTrack(tracks);
        if (chosenId !== null && chosenId !== undefined) {
          hls.audioTrack = chosenId;
        }
        setSelectedAudioTrackId(chosenId ?? null);
      });

      hls.on(Hls.Events.AUDIO_TRACK_SWITCHED, (_evt, data) => {
        if (!cancelled) setSelectedAudioTrackId(data?.id ?? null);
      });

      hls.on(Hls.Events.ERROR, (_evt, data) => {
        if (cancelled || !data?.fatal) return;
        telemetry.breadcrumb('playback', 'player_error', {
          type: data.type,
          details: data.details,
          http_status: data.response?.code,
          host: redactUrl(playbackUrl),
        });
        if (data.type === Hls.ErrorTypes.MEDIA_ERROR && !mediaErrorRecoveryUsedRef.current) {
          mediaErrorRecoveryUsedRef.current = true;
          hls.recoverMediaError();
          return;
        }
        // A dropped connection mid-session is retried in place. Failing over would switch the viewer to another
        // source and blame a healthy one.
        if (
          data.type === Hls.ErrorTypes.NETWORK_ERROR &&
          hlsHasLoadedFragment &&
          hlsNetworkRetries < MAX_TRANSIENT_RETRIES
        ) {
          const delayMs = transientRetryDelayMs(hlsNetworkRetries++);
          // The film keeps playing from the buffer while the connection recovers
          if (videoEl.readyState < HTMLMediaElement.HAVE_FUTURE_DATA) setIsBuffering(true);
          hlsRetryTimer = setTimeout(() => {
            if (!cancelled) hls.startLoad();
          }, delayMs);
          return;
        }
        hls.destroy();
        if (hlsRef.current === hls) hlsRef.current = null;
        handleSourcePlaybackFailure();
      });
      hls.on(Hls.Events.FRAG_LOADED, () => {
        hlsHasLoadedFragment = true;
        hlsNetworkRetries = 0;
      });

      hls.loadSource(playbackUrl);
      hls.attachMedia(videoEl);

      return () => {
        cancelled = true;
        clearTimeout(hlsRetryTimer);
        hls.destroy();
        if (hlsRef.current === hls) hlsRef.current = null;
      };
    }

    const onLoadedMetadata = () => {
      applyPostLoadSetup();
    };
    const onCanPlayThrough = () => {
      const resumeTarget =
        resumeMsRef.current > 0
          ? resumeMsRef.current
          : !hasResumedPlaybackRef.current
            ? initialResumeMsRef.current
            : 0;
      if (resumeTarget > 0 && videoEl.currentTime < 1) {
        try {
          videoEl.currentTime = resumeTarget / 1000;
        } catch {}
      }
    };
    let nativeHasPlayed = false;
    let nativeRetries = 0;
    let nativeRetryTimer = null;
    let nativeRetryResume = null;
    const onNativePlaying = () => {
      nativeHasPlayed = true;
      nativeRetries = 0;
    };
    const onNativeError = () => {
      telemetry.breadcrumb('playback', 'player_error', {
        type: 'MediaError',
        details: videoEl.error?.code,
        host: redactUrl(playbackUrl),
      });
      if (cancelled) return;
      // MEDIA_ERR_NETWORK (2) after playback started: reload in place at the same position.
      if (nativeHasPlayed && videoEl.error?.code === 2 && nativeRetries < MAX_TRANSIENT_RETRIES) {
        const resumeAt = Number.isFinite(videoEl.currentTime) ? videoEl.currentTime : 0;
        const delayMs = transientRetryDelayMs(nativeRetries++);
        setIsBuffering(true);
        nativeRetryTimer = setTimeout(() => {
          if (cancelled) return;
          nativeRetryResume = resumeAt;
          videoEl.src = playbackUrl;
          videoEl.load();
        }, delayMs);
        return;
      }
      handleSourcePlaybackFailure();
    };
    const onRetryLoadedMetadata = () => {
      if (nativeRetryResume === null) return;
      try {
        videoEl.currentTime = nativeRetryResume;
      } catch {}
      nativeRetryResume = null;
      videoEl.play().catch(() => {});
    };

    videoEl.addEventListener('loadedmetadata', onLoadedMetadata);
    videoEl.addEventListener('canplay', onCanPlayThrough);
    videoEl.addEventListener('error', onNativeError);
    videoEl.addEventListener('playing', onNativePlaying);
    videoEl.addEventListener('loadedmetadata', onRetryLoadedMetadata);
    videoEl.src = playbackUrl;
    videoEl.load();

    return () => {
      cancelled = true;
      videoEl.removeEventListener('loadedmetadata', onLoadedMetadata);
      videoEl.removeEventListener('canplay', onCanPlayThrough);
      videoEl.removeEventListener('error', onNativeError);
      videoEl.removeEventListener('playing', onNativePlaying);
      videoEl.removeEventListener('loadedmetadata', onRetryLoadedMetadata);
      clearTimeout(nativeRetryTimer);
      videoEl.pause();
      videoEl.removeAttribute('src');
      videoEl.load();
    };
  }, [activeSource, useProxyForSource, videoKey, handleSourcePlaybackFailure, Hls]);

  // Apply playbackSpeed live
  useEffect(() => {
    if (videoRef.current) {
      videoRef.current.playbackRate = playbackSpeed;
    }
  }, [playbackSpeed]);

  // Persist progress helper
  const persistCurrentProgress = useCallback(() => {
    const base = baseItemRef.current;
    const pos = positionRef.current;
    const dur = durationRef.current;
    const pendingResume =
      resumeMsRef.current > 0
        ? resumeMsRef.current
        : !hasResumedPlaybackRef.current
          ? initialResumeMsRef.current
          : 0;

    // Never overwrite a valid saved progress if position is still 0 or resume is pending
    if (pendingResume > 5000 && pos < 5000 && !hasResumedPlaybackRef.current) {
      return;
    }

    if (base && dur > 0 && pos > 5000) {
      // Finished means the viewer reached the credits (or came close), not just a share of the runtime.
      const verdict = resolvePlaybackFinished({
        positionMs: pos,
        durationMs: dur,
        creditsStartMs: creditsStartRef.current,
        timeline: resolveNextEpisodeTimeline(subtitleTimelineRef.current, timingTimelineRef.current),
      });
      savePlaybackProgress(base, pos, dur, verdict ? verdict.finished : null);
    }
  }, []);
  persistCurrentProgressRef.current = persistCurrentProgress;

  const navigateNextEpisode = useCallback(() => {
    const nextUrl = detailedMedia?.baseItem?.nextEpisodeUrl;
    if (!nextUrl) return;
    playbackAnalyticsRef.current.onNextEpisode(playbackCtx());
    if (baseItemRef.current) {
      markAsWatched(baseItemRef.current);
    }
    onNavigate?.(vmRef.current.nextEpisodeRoute(nextUrl));
  }, [detailedMedia, onNavigate]);

  // Video DOM event bindings (play/pause/timeupdate/waiting/playing/ended)
  useEffect(() => {
    const videoEl = videoRef.current;
    if (!videoEl || isEmbed) return undefined;

    const onPlay = () => {
      isPlayingRef.current = true;
      setIsPlaying(true);
      playbackAnalyticsRef.current.onPlaying(playbackCtx());
    };
    const onPause = () => {
      isPlayingRef.current = false;
      setIsPlaying(false);
      persistCurrentProgress();
    };
    const onWaiting = () => {
      setIsBuffering(true);
    };
    const onPlaying = () => {
      setIsBuffering(false);
      setHasSourceStarted(true);
      setSeekTargetMs(null);
    };
    const onCanPlay = () => {
      setIsBuffering(false);
    };
    const onDurationChange = () => {
      if (Number.isFinite(videoEl.duration) && videoEl.duration > 0) {
        const ms = Math.round(videoEl.duration * 1000);

        const expectedRuntimeMin = detailedMedia?.metaInfo?.runtimeMinutes;
        if (expectedRuntimeMin && expectedRuntimeMin > 0) {
          const expectedMs = expectedRuntimeMin * 60_000;
          const isTrailer = ms < 5 * 60_000 && expectedMs > 15 * 60_000;
          const diff = Math.abs(ms - expectedMs);
          const maxAllowedDiff = Math.max(15 * 60_000, expectedMs * 0.25);

          if (isTrailer || diff > maxAllowedDiff) {
            diag.w(
              `[Player] Duration mismatch (stream=${Math.round(ms / 60000)}m, expected=${expectedRuntimeMin}m). Failing over to next source.`,
            );
            if (activeSource?.url) {
              failedUrlsRef.current.add(activeSource.url);
            }
            const nextCandidate = pickFallbackForMode(
              alternativeSources,
              activeSource,
              failedUrlsRef.current,
              effectiveModeRef.current(alternativeSources),
              contentContextRef.current(activeSource, alternativeSources).isPolishProduction,
            );
            if (nextCandidate) {
              selectSourceInternal(nextCandidate, true);
              return;
            }
          }
        }

        durationRef.current = ms;
        setDurationMs(ms);
      }
    };
    const onTimeUpdate = () => {
      if (Number.isFinite(videoEl.currentTime)) {
        const ms = Math.round(videoEl.currentTime * 1000);
        const pendingResume =
          resumeMsRef.current > 0
            ? resumeMsRef.current
            : !hasResumedPlaybackRef.current
              ? initialResumeMsRef.current
              : 0;

        // Ignore transient 0:00 timeupdate during initial seek/buffer so we don't clobber position
        if (pendingResume > 5000 && ms < 2000 && !hasResumedPlaybackRef.current) {
          return;
        }

        if (pendingResume > 0 && ms >= pendingResume - 3000) {
          hasResumedPlaybackRef.current = true;
          resumeMsRef.current = 0;
        } else if (ms > 5000) {
          hasResumedPlaybackRef.current = true;
        }

        positionRef.current = ms;
        setPositionMs(ms);
        playbackAnalyticsRef.current.onPosition(playbackCtx());
      }
    };
    const onEnded = () => {
      isPlayingRef.current = false;
      setIsPlaying(false);
      if (baseItemRef.current) {
        markAsWatched(baseItemRef.current);
      }
      if (detailedMedia?.baseItem?.nextEpisodeUrl && settings.autoPlayNext) {
        navigateNextEpisode();
      } else {
        handleExitPlayer();
      }
    };

    videoEl.addEventListener('play', onPlay);
    videoEl.addEventListener('pause', onPause);
    videoEl.addEventListener('waiting', onWaiting);
    videoEl.addEventListener('playing', onPlaying);
    videoEl.addEventListener('canplay', onCanPlay);
    videoEl.addEventListener('durationchange', onDurationChange);
    videoEl.addEventListener('timeupdate', onTimeUpdate);
    videoEl.addEventListener('ended', onEnded);

    return () => {
      videoEl.removeEventListener('play', onPlay);
      videoEl.removeEventListener('pause', onPause);
      videoEl.removeEventListener('waiting', onWaiting);
      videoEl.removeEventListener('playing', onPlaying);
      videoEl.removeEventListener('canplay', onCanPlay);
      videoEl.removeEventListener('durationchange', onDurationChange);
      videoEl.removeEventListener('timeupdate', onTimeUpdate);
      videoEl.removeEventListener('ended', onEnded);
    };
  }, [isEmbed, videoKey, detailedMedia, settings.autoPlayNext, persistCurrentProgress, navigateNextEpisode]);

  // Save progress every 30s while playing + on unmount
  useEffect(() => {
    const timer = setInterval(() => {
      if (isPlayingRef.current) persistCurrentProgress();
    }, PROGRESS_SAVE_INTERVAL_MS);
    return () => {
      clearInterval(timer);
      persistCurrentProgress();
      triggerSync().catch(() => {});
    };
  }, [persistCurrentProgress]);

  // 5-second escape prompt while a source loads. In the middle of playback only the spinner is shown.
  useEffect(() => {
    if (!isBuffering || hasSourceStarted || alternativeSources.length <= 1 || isEmbed || fatalError) {
      setShowBufferingPrompt(false);
      return undefined;
    }
    const timer = setTimeout(() => {
      setShowBufferingPrompt(true);
    }, BUFFERING_PROMPT_DELAY_MS);
    return () => clearTimeout(timer);
  }, [isBuffering, hasSourceStarted, alternativeSources.length, isEmbed, fatalError]);

  // Initial subtitle selection & Polish subtitle auto-fetch when Lektor is enabled
  const sourceSubtitles = activeSource?.subtitles || [];
  const allSubtitles = useMemo(
    () => [...sourceSubtitles, ...downloadedSubtitles],
    [sourceSubtitles, downloadedSubtitles],
  );

  // Caches a subtitle body so selecting it later needs no network request.
  const cacheSubtitleBody = useCallback((subUrl, isDownloaded, headers) => {
    if (!subUrl || rawSubtitleCacheRef.current.has(subUrl)) return;
    vmRef.current.fetchSubtitleText({ url: subUrl, isDownloaded, videoHeaders: headers || {} })
      .then((res) => {
        if (res.ok && String(res.body || '').includes('-->')) rawSubtitleCacheRef.current.set(subUrl, res.body);
      })
      .catch(() => {});
  }, []);

  // Best Polish subtitle for a source: embedded first, then a search. One search per video URL, shared by
  // the background prefetch and the mode buttons.
  const findPolishSubtitleFor = useCallback(
    (source) => {
      if (!source || isEmbedUrl(source.url)) return Promise.resolve({ found: false });
      const embedded = (source.subtitles || []).find((s) => isPolishSubtitle(s));
      if (embedded) {
        polishSubByVideoRef.current.set(source.url, embedded.url);
        cacheSubtitleBody(embedded.url, false, source.headers);
        return Promise.resolve({ found: true, subtitle: embedded });
      }
      const existing = polishSearchByVideoRef.current.get(source.url);
      if (existing) return existing;
      const dm = detailedMediaRef.current;
      if (!dm) return Promise.resolve({ found: false });
      polishFetchCountRef.current += 1;
      const saved = tvShowSettingsRef.current;
      const promise = vmRef.current.findPolishSubtitle({
        detailedMedia: dm,
        videoUrl: source.url,
        videoHeaders: source.headers,
        durationMs: durationRef.current,
        serverName: source.serverName,
        quality: source.quality,
        filename: source.filename,
        preferredGroup: saved?.preferredSubtitleGroup,
        preferredSource: saved?.preferredRipSource,
      })
        .catch(() => ({ found: false, searchFailed: true }))
        .then((res) => {
          if (res?.found && res.subtitle) {
            polishSubByVideoRef.current.set(source.url, res.subtitle.url);
            setDownloadedSubtitles((prev) =>
              prev.some((s) => s.url === res.subtitle.url) ? prev : [...prev, res.subtitle],
            );
            cacheSubtitleBody(res.subtitle.url, true, source.headers);
          } else {
            // Allow a later retry (e.g. after the duration is known).
            polishSearchByVideoRef.current.delete(source.url);
          }
          return res;
        })
        .finally(() => {
          polishFetchCountRef.current = Math.max(0, polishFetchCountRef.current - 1);
        });
      polishSearchByVideoRef.current.set(source.url, promise);
      return promise;
    },
    [cacheSubtitleBody],
  );

  // Selects the best Polish subtitle for the source (prefetched, embedded or searched). With
  // allowAnyLanguage, falls back to the first available subtitle when no Polish one exists.
  const ensurePolishLektorSubtitle = useCallback(
    async (explicitSource = activeSource, { allowAnyLanguage = false } = {}) => {
      if (!explicitSource || isEmbedUrl(explicitSource.url)) return;
      const available = [...(explicitSource.subtitles || []), ...downloadedSubtitles];
      const prefetchedUrl = polishSubByVideoRef.current.get(explicitSource.url);
      const existingPolish =
        available.find((s) => s.url === prefetchedUrl) || available.find((s) => isPolishSubtitle(s));
      if (existingPolish) {
        setSelectedSubtitleUrl(existingPolish.url);
        return;
      }

      const res = await findPolishSubtitleFor(explicitSource);
      if (activeSourceRef.current?.url !== explicitSource.url || userDisabledSubtitlesRef.current) return;
      if (res.found && res.subtitle) {
        setSelectedSubtitleUrl(res.subtitle.url);
        return;
      }
      const anyLanguage = allowAnyLanguage ? available[0] : null;
      if (anyLanguage) {
        setSelectedSubtitleUrl(anyLanguage.url);
        return;
      }
      const sourceKey = `${url}::${explicitSource.url}`;
      if (autoLektorSourceKeyRef.current === sourceKey) return;
      autoLektorSourceKeyRef.current = sourceKey;
      onToast?.(
        res.searchFailed ? t('player_subtitle_search_failed') : t('player_lektor_subtitles_not_found'),
      );
    },
    [activeSource, downloadedSubtitles, url, onToast, findPolishSubtitleFor],
  );

  // Background prefetch of the default Polish subtitle so switching to Subtitles / Voice-over is instant.
  // Skipped for Polish productions under the "original only" rule (they rarely need it).
  useEffect(() => {
    if (!activeSource || isEmbed || !detailedMedia || detailedMedia.baseItem?.isTrailer) return;
    const ctx = contentContextRef.current(activeSource, alternativeSources);
    if (ctx.isPolishProduction && ctx.contentRule?.audioMode === AudioPreferenceMode.ORIGINAL_ONLY) return;
    findPolishSubtitleFor(activeSource);
  }, [activeSource?.url, isEmbed, detailedMedia, findPolishSubtitleFor]);

  // Intro skip: the services (TheIntroDB, IntroDB, SkipDB) are asked first; when none of them knows the
  // episode, the jump the user made in an earlier episode of the show is offered again near the same time.
  const introMemory = useIntroMemory();
  const introMedia = detailedMedia?.baseItem || null;
  const introSeason = introMedia?.isTvShow ? introMedia.seasonNumber : null;
  const introEpisode = introMedia?.isTvShow ? introMedia.episodeNumber : null;
  const introShowKey = introMedia?.isTvShow ? getTvShowKey(introMedia) : null;
  const introEligible =
    !isEmbed && introSeason != null && introEpisode != null && !introMedia?.isTrailer;
  // Movies are looked up too, only for their credits (the skip button stays TV only).
  const lookupEligible =
    introEligible || (!isEmbed && Boolean(introMedia) && !introMedia.isTvShow && !introMedia.isTrailer);
  const introDurationKey = durationMs > 0 ? Math.round(durationMs / 5000) : 0;
  const [providerIntro, setProviderIntro] = useState(NO_PROVIDER_INTRO);

  useEffect(() => {
    if (!lookupEligible || introDurationKey === 0) {
      setProviderIntro(NO_PROVIDER_INTRO);
      return undefined;
    }
    const controller = new AbortController();
    const accept = (result) => {
      if (!controller.signal.aborted) setProviderIntro(result);
    };
    vmRef.current.fetchIntroSegment({
      tmdbId: detailedMedia?.tmdbId,
      imdbId: detailedMedia?.imdbId,
      season: introSeason,
      episode: introEpisode,
      isMovie: !introEligible,
      durationMs: durationRef.current,
      signal: controller.signal,
      onUpdate: accept,
    })
      .then(accept)
      .catch(() => {});
    return () => controller.abort();
  }, [lookupEligible, introEligible, detailedMedia?.tmdbId, detailedMedia?.imdbId, introSeason, introEpisode, introDurationKey]);

  const introHasProviderSegment = introEligible && Boolean(providerIntro.segment);
  const learnedIntroEntry =
    introEligible && introShowKey && !introHasProviderSegment && !providerIntro.confirmedNone
      ? pickLearnedEntry(introMemory[introShowKey], introSeason)
      : null;
  const introTimeline = resolveNextEpisodeTimeline(subtitleTimelineRef.current, timingTimelineRef.current);
  const creditsStartMs = useMemo(
    () => (lookupEligible ? resolveCreditsStart(providerIntro.credits, introTimeline, durationMs) : null),
    [lookupEligible, providerIntro.credits, introTimeline, durationMs],
  );
  creditsStartRef.current = creditsStartMs;
  const learnedIntroCacheRef = useRef({ entry: null, timeline: null, durationMs: 0, value: null });
  const introSegment = useMemo(() => {
    if (!introEligible) return null;
    if (providerIntro.segment) return alignSegmentToSubtitles(providerIntro.segment, introTimeline);
    if (!learnedIntroEntry) return null;
    const cache = learnedIntroCacheRef.current;
    if (cache.entry === learnedIntroEntry && cache.timeline === introTimeline && cache.durationMs === durationMs) {
      return cache.value;
    }
    const value = resolveLearnedSegment(learnedIntroEntry, introTimeline, durationMs);
    learnedIntroCacheRef.current = { entry: learnedIntroEntry, timeline: introTimeline, durationMs, value };
    return value;
  }, [introEligible, providerIntro, learnedIntroEntry, introTimeline, durationMs]);
  const introSkipVisible = introEligible && !introDismissed && isIntroButtonVisible(introSegment, positionMs);

  // Latest intro state for callbacks that must not be recreated on every position tick.
  const introCtxRef = useRef(null);
  introCtxRef.current = {
    eligible: introEligible,
    showKey: introShowKey,
    season: introSeason,
    hasProvider: introHasProviderSegment,
    confirmedNone: providerIntro.confirmedNone,
    entry: learnedIntroEntry,
    segment: introSegment,
    visible: introSkipVisible,
  };
  const introSkipInFlightRef = useRef(false);

  // Timing-only subtitle for the next-episode button. Original audio, built-in voice-over and dubbing select no
  // subtitle, so one is fetched silently (Polish first, then English or any other language) just to find the
  // last spoken line. Never selected or displayed, so Lektor is unaffected. TV shows with a next episode only.
  const hasNextEpisodeForTiming =
    Boolean(detailedMedia?.baseItem?.nextEpisodeUrl) || Boolean(learnedIntroEntry) || introHasProviderSegment ||
    (introEligible && Boolean(providerIntro.credits));
  const isTrailerForTiming = Boolean(detailedMedia?.baseItem?.isTrailer);
  useEffect(() => {
    const videoUrl = activeSource?.url || null;
    if (timingKeyRef.current.videoUrl !== videoUrl) {
      timingTimelineRef.current = null;
      timingKeyRef.current = { videoUrl, subtitleUrl: null };
    }
    if (!activeSource || isEmbed || !detailedMedia || !hasNextEpisodeForTiming || isTrailerForTiming) {
      return undefined;
    }

    let cancelled = false;
    const source = activeSource;
    (async () => {
      const candidates = [...(source.subtitles || []), ...downloadedSubtitles];
      let picked = pickTimingSubtitle(candidates);
      if ((!picked || !isPolishSubtitle(picked)) && !timingSearchedRef.current.has(source.url)) {
        timingSearchedRef.current.add(source.url);
        const res = await findPolishSubtitleFor(source);
        if (cancelled) return;
        if (res?.found && res.subtitle) {
          picked = pickTimingSubtitle([...candidates, res.subtitle]);
        }
      }
      if (!picked) return;
      if (timingKeyRef.current.subtitleUrl === picked.url && timingTimelineRef.current) return;

      const isDownloaded = !(source.subtitles || []).some((s) => s.url === picked.url);
      let body = rawSubtitleCacheRef.current.get(picked.url);
      if (!body) {
        const res = await vmRef.current.fetchSubtitleText({
          url: picked.url,
          isDownloaded,
          videoHeaders: source.headers || {},
        });
        if (cancelled) return;
        if (!res.ok || !String(res.body || '').includes('-->')) return;
        body = res.body;
        rawSubtitleCacheRef.current.set(picked.url, body);
      }
      if (cancelled) return;
      timingTimelineRef.current = createSubtitleTimeline(parseSrtOrVtt(body), 0, 1.0);
      timingKeyRef.current = { videoUrl: source.url, subtitleUrl: picked.url };
    })().catch(() => {});

    return () => {
      cancelled = true;
    };
  }, [
    activeSource?.url,
    isEmbed,
    detailedMedia,
    hasNextEpisodeForTiming,
    isTrailerForTiming,
    downloadedSubtitles,
    findPolishSubtitleFor,
  ]);

  useEffect(() => {
    if (!activeSource || isEmbed) return;
    const sourceKey = activeSource.url;
    const { isPolishProduction, contentRule } = contentContextRef.current(activeSource, alternativeSources);
    const saved = tvShowSettings;
    const savedMode = watchModeRef.current || saved?.watchMode || null;
    let mode = effectiveModeRef.current(alternativeSources);

    const hasPolishSpoken = hasPolishSpokenAudio(
      isPolishProduction,
      activeSource.version,
      activeSource.filename,
    );
    // AI Lektor only for the voice-over mode on a source without Polish audio.
    const shouldEnableLektor =
      needsAiLektor(mode, activeSource, isPolishProduction) && !hasPolishSpoken && isAiLektorAllowed();
    if (mode === WatchMode.LEKTOR && !shouldEnableLektor && needsAiLektor(mode, activeSource, isPolishProduction)) {
      mode = WatchMode.ORIGINAL;
    }
    setIsLektorActive(shouldEnableLektor);

    let subtitlesDefault;
    if (shouldEnableLektor || mode === WatchMode.SUBTITLES) subtitlesDefault = true;
    else if (savedMode) subtitlesDefault = false;
    else if (mode === WatchMode.ORIGINAL)
      subtitlesDefault = Boolean(saved?.subtitlesEnabled) && contentRule?.audioMode !== AudioPreferenceMode.ORIGINAL_ONLY;
    else subtitlesDefault = saved?.subtitlesEnabled ?? Boolean(contentRule?.subtitlesEnabled);

    if (initialSubtitlePickedRef.current !== sourceKey) {
      initialSubtitlePickedRef.current = sourceKey;
      if (subtitlesDefault) {
        const targetPrefs = saved?.subtitlesEnabled
          ? saved
          : { subtitlesEnabled: true, subtitleLanguage: 'pl', subtitleLabel: null };
        const prefetchedUrl = polishSubByVideoRef.current.get(activeSource.url);
        const matched =
          (allSubtitles.some((s) => s.url === prefetchedUrl) ? prefetchedUrl : null) ||
          findMatchingSubtitle(allSubtitles, targetPrefs);
        if (matched) {
          setSelectedSubtitleUrl(matched);
          return;
        }
      } else {
        setSelectedSubtitleUrl(null);
        return;
      }
    }

    if (!subtitlesDefault || !detailedMedia || userDisabledSubtitlesRef.current) return;
    const selectedObj = allSubtitles.find((s) => s.url === selectedSubtitleUrl);
    if (shouldEnableLektor ? !selectedObj || !isPolishSubtitle(selectedObj) : !selectedObj) {
      ensurePolishLektorSubtitle(activeSource, { allowAnyLanguage: !shouldEnableLektor });
    }
  }, [
    activeSource,
    isEmbed,
    isKids,
    tvShowSettings,
    settings.lektorEnabled,
    settings.contentRules,
    detailedMedia,
    allSubtitles,
    selectedSubtitleUrl,
    alternativeSources,
    ensurePolishLektorSubtitle,
  ]);

  // Uses the timing heard in the video; false when there is none for this subtitle yet
  const applySpeechTiming = useCallback((subtitleUrl) => {
    const timing = speechTimingRef.current;
    if (timing?.url !== subtitleUrl) return false;
    const isSameScale = Math.abs(timing.fpsScale - subtitleFpsRef.current) < 0.0001;
    if (!isSameScale || Math.abs(timing.offsetMs - subtitleOffsetRef.current) >= MIN_CORRECTION_MS) {
      setSubtitleOffsetMs(timing.offsetMs);
      setSubtitleFpsScale(timing.fpsScale);
    }
    return true;
  }, []);

  // Fetch & parse selected subtitle whenever selectedSubtitleUrl changes
  useEffect(() => {
    if (!selectedSubtitleUrl) {
      timedSubtitleRef.current = null;
      parsedCuesRef.current = [];
      subtitleTimelineRef.current = null;
      lastSubtitleTextRef.current = '';
      setActiveSubtitleText('');
      lektorRef.current?.clearSubtitles();
      return undefined;
    }

    if (timedSubtitleRef.current && timedSubtitleRef.current !== selectedSubtitleUrl) {
      // The timing of another subtitle says nothing about this one
      subtitleOffsetRef.current = 0;
      subtitleFpsRef.current = 1.0;
      setSubtitleOffsetMs(0);
      setSubtitleFpsScale(1.0);
      isUserTimedRef.current = false;
    }
    timedSubtitleRef.current = selectedSubtitleUrl;

    let cancelled = false;
    const isDownloaded = downloadedSubtitles.some((s) => s.url === selectedSubtitleUrl);
    const cachedBody = rawSubtitleCacheRef.current.get(selectedSubtitleUrl);
    subtitleLoadingRef.current = !cachedBody;

    const load = cachedBody
      ? Promise.resolve({ ok: true, body: cachedBody })
      : vmRef.current.fetchSubtitleText({
          url: selectedSubtitleUrl,
          isDownloaded,
          videoHeaders: activeSource?.headers || {},
        });
    load.then((res) => {
      if (cancelled) return;
      subtitleLoadingRef.current = false;
      if (res.ok && String(res.body || '').includes('-->')) {
        rawSubtitleCacheRef.current.set(selectedSubtitleUrl, res.body);
      }
      if (!res.ok) {
        parsedCuesRef.current = [];
        subtitleTimelineRef.current = null;
        lektorRef.current?.clearSubtitles();
        onToast?.(
          res.notifyDownloadError
            ? t('player_subtitle_download_failed')
            : t('player_subtitle_unreadable'),
        );
        return;
      }

      const warning = diagnoseSubtitle(res.body, durationRef.current);
      if (warning === SubtitleWarning.UNREADABLE) {
        onToast?.(t('player_subtitle_unreadable'));
      } else if (warning === SubtitleWarning.POSSIBLY_INCOMPLETE) {
        onToast?.(t('player_subtitle_incomplete'));
      }

      const cues = parseSrtOrVtt(res.body);
      parsedCuesRef.current = cues;
      subtitleTimelineRef.current = createSubtitleTimeline(
        cues,
        subtitleOffsetRef.current,
        subtitleFpsRef.current,
      );
      lektorRef.current?.setSubtitles(res.body);

      if (videoRef.current && Number.isFinite(videoRef.current.currentTime)) {
        const rawMs = Math.round(videoRef.current.currentTime * 1000);
        const scale = Math.max(0.001, subtitleFpsRef.current || 1.0);
        const adj = Math.max(0, Math.trunc((rawMs - subtitleOffsetRef.current) / scale));
        lektorRef.current?.onSeek(adj);
      }

      if (subtitleOffsetRef.current === 0) {
        handleAutoAlign({ silent: true });
      }
    });

    return () => {
      cancelled = true;
      subtitleLoadingRef.current = false;
    };
  }, [selectedSubtitleUrl, downloadedSubtitles, activeSource?.headers, onToast]);

  // Rebuild SubtitleTimeline whenever offset or FPS changes
  useEffect(() => {
    if (parsedCuesRef.current.length > 0) {
      subtitleTimelineRef.current = createSubtitleTimeline(
        parsedCuesRef.current,
        subtitleOffsetMs,
        subtitleFpsScale,
      );
    }
    // The voice-over follows on its next heartbeat; a small correction must not cut off the line being spoken.
  }, [subtitleOffsetMs, subtitleFpsScale]);

  useEffect(() => {
    speechSyncRef.current = createSpeechSync();
    speechTimingRef.current = null;
  }, [activeSource?.url]);

  // Match the subtitle with the speech heard in the video
  useEffect(() => {
    if (!selectedSubtitleUrl || isEmbed) return undefined;
    let cues = null;
    let spoken = [];
    const timer = setInterval(() => {
      if (parsedCuesRef.current !== cues) {
        cues = parsedCuesRef.current;
        spoken = cues.filter(isDialogueCue);
      }
      const timing = speechSyncRef.current.align(spoken, subtitleOffsetRef.current, subtitleFpsRef.current);
      if (!timing) return;
      speechTimingRef.current = { url: selectedSubtitleUrl, ...timing };
      if (!isUserTimedRef.current) applySpeechTiming(selectedSubtitleUrl);
    }, SPEECH_SYNC_INTERVAL_MS);
    return () => clearInterval(timer);
  }, [selectedSubtitleUrl, activeSource?.url, isEmbed, applySpeechTiming]);

  // 50ms cue renderer + 100ms Lektor heartbeat loop
  useEffect(() => {
    if (isEmbed) return undefined;
    let tickCount = 0;

    const timer = setInterval(() => {
      const videoEl = videoRef.current;
      const rawMs =
        videoEl && Number.isFinite(videoEl.currentTime)
          ? Math.round(videoEl.currentTime * 1000)
          : positionRef.current;

      const hideVisual = Boolean(isLektorActiveRef.current && settings.lektorHideSubtitles);
      if (selectedSubtitleUrl && !hideVisual && subtitleTimelineRef.current) {
        const cuesNow = activeCuesAt(subtitleTimelineRef.current, rawMs);
        const nextText = cuesNow
          .map((c) => cleanDisplayCueText(c.text))
          .filter(Boolean)
          .join('\n');
        if (nextText !== lastSubtitleTextRef.current) {
          lastSubtitleTextRef.current = nextText;
          setActiveSubtitleText(nextText);
        }
      } else if (lastSubtitleTextRef.current !== '') {
        lastSubtitleTextRef.current = '';
        setActiveSubtitleText('');
      }

      tickCount++;
      if (tickCount % 2 === 0 && lektorRef.current) {
        const scale = Math.max(0.001, subtitleFpsRef.current || 1.0);
        const adj = Math.max(0, Math.trunc((rawMs - subtitleOffsetRef.current) / scale));
        const playing = videoEl ? !videoEl.paused && !videoEl.ended : false;
        lektorRef.current.updatePlaybackState(adj, playing, isBufferingRef.current);
      }
    }, 50);

    return () => clearInterval(timer);
  }, [isEmbed, selectedSubtitleUrl, settings.lektorHideSubtitles]);

  // 3-minute next-episode prefetch + 2-phase Next Episode appearance state
  const nextEpisodeUrl = detailedMedia?.baseItem?.nextEpisodeUrl || null;

  useEffect(() => {
    if (!nextEpisodeUrl || durationMs <= 0 || prefetchedNextRef.current) return;
    const remainingMs = Math.max(0, durationMs - positionMs);
    if (remainingMs <= PREFETCH_THRESHOLD_MS) {
      prefetchedNextRef.current = true;
      vmRef.current.prefetchNext(nextEpisodeUrl);
    }
  }, [nextEpisodeUrl, durationMs, positionMs]);

  const nextEpisodePhase = useMemo(() => {
    if (!nextEpisodeUrl || durationMs <= 10_000) {
      return NextEpisodeAppearance.HIDE;
    }
    const stage = computeNextEpisodeStage({
      timeline: resolveNextEpisodeTimeline(subtitleTimelineRef.current, timingTimelineRef.current),
      durationMs,
      positionMs,
      initialDelaySec: settings.initialAfterDialogueDelay,
      secondaryDelaySec: settings.secondaryAfterDialogueDelay,
      creditsStartMs,
    });

    if (stage === NextEpisodeStage.SECONDARY) {
      return getEffectiveSecondaryAppearanceType(settings);
    }
    if (stage === NextEpisodeStage.INITIAL) {
      return settings.initialAppearanceType;
    }
    return NextEpisodeAppearance.HIDE;
  }, [nextEpisodeUrl, durationMs, positionMs, settings, creditsStartMs]);

  const movieRecommendations = useMemo(() => {
    if (nextEpisodeUrl || !detailedMedia?.recommendations?.length) return [];
    return detailedMedia.recommendations.filter((rec) => Boolean(rec.posterUrl || rec.posterPath));
  }, [nextEpisodeUrl, detailedMedia]);

  const [movieCreditsDismissed, setMovieCreditsDismissed] = useState(false);
  const firstRecCardRef = useRef(null);

  // A fixed time: asking whether someone speaks right now would toggle the panel at every pause.
  const movieRecommendationsStartMs = useMemo(
    () => recommendationsStartMs({ creditsStartMs, timeline: introTimeline, durationMs }),
    [creditsStartMs, introTimeline, durationMs],
  );
  const isMovieCredits =
    !movieCreditsDismissed &&
    durationMs > 10_000 &&
    movieRecommendations.length > 0 &&
    positionMs >= movieRecommendationsStartMs;

  useEffect(() => {
    if (isMovieCredits) {
      const timer = setTimeout(() => {
        firstRecCardRef.current?.focus();
      }, 50);
      return () => clearTimeout(timer);
    }
  }, [isMovieCredits]);

  useEffect(() => {
    if (
      nextEpisodePhase !== NextEpisodeAppearance.SHOW_WITH_TIMER ||
      !isPlaying ||
      isBuffering ||
      nextEpisodeCancelled
    ) {
      setNextEpisodeTimerProgress(null);
      return undefined;
    }

    const totalMs = Math.max(1000, (settings.secondaryTimerAmount || 10) * 1000);
    const startedAt = Date.now();
    setNextEpisodeTimerProgress(0);

    const timer = setInterval(() => {
      const elapsed = Date.now() - startedAt;
      const frac = Math.min(1, elapsed / totalMs);
      setNextEpisodeTimerProgress(frac);
      if (frac >= 1) {
        clearInterval(timer);
        navigateNextEpisode();
      }
    }, 50);

    return () => clearInterval(timer);
  }, [
    nextEpisodePhase,
    isPlaying,
    isBuffering,
    nextEpisodeCancelled,
    settings.secondaryTimerAmount,
    navigateNextEpisode,
  ]);

  // HUD 5-second auto-hide timer
  const resetHudTimer = useCallback(() => {
    clearTimeout(hudTimerRef.current);
    if (isPlaying && !isMenuOpen && !isScrubbing && !fatalError) {
      hudTimerRef.current = setTimeout(() => {
        setHudVisible(false);
      }, HUD_HIDE_DELAY_MS);
    }
  }, [isPlaying, isMenuOpen, isScrubbing, fatalError]);

  useEffect(() => {
    resetHudTimer();
    return () => clearTimeout(hudTimerRef.current);
  }, [hudVisible, resetHudTimer]);

  const revealHud = useCallback(() => {
    setHudVisible(true);
    clearTimeout(hudTimerRef.current);
    if (isPlayingRef.current && !isMenuOpen && !isScrubbing) {
      hudTimerRef.current = setTimeout(() => {
        setHudVisible(false);
      }, HUD_HIDE_DELAY_MS);
    }
  }, [isMenuOpen, isScrubbing]);

  const commitSeekMs = useCallback(
    (targetMs) => {
      lektorRef.current?.unlockAudio();
      const dur = durationRef.current;
      const clamped = dur > 0 ? Math.max(0, Math.min(dur - 500, targetMs)) : Math.max(0, targetMs);
      const fromMs = positionRef.current;
      const fromIntroSkip = introSkipInFlightRef.current;
      if (fromIntroSkip) {
        introSkipInFlightRef.current = false;
      } else {
        // A manual forward jump of 15 s to 3 min early in an episode no service knows is remembered as the intro.
        const intro = introCtxRef.current;
        if (
          intro?.eligible &&
          intro.showKey &&
          !intro.hasProvider &&
          !intro.confirmedNone &&
          isIntroSeekCandidate({ fromMs, toMs: clamped, durationMs: dur }) &&
          (!intro.entry || isNearLearnedEntry(intro.entry, fromMs))
        ) {
          saveLearnedIntro(intro.showKey, intro.season, createLearnedEntry({ fromMs, toMs: clamped }));
        }
      }
      setSeekTargetMs(clamped);
      setIsScrubbing(false);

      // A seek made while the source is still loading overrides the saved resume position. Otherwise the load
      // handlers (metadata, manifest, first timeupdate) would jump back to the saved position.
      if (!hasResumedPlaybackRef.current || resumeMsRef.current > 0) {
        resumeMsRef.current = clamped;
        initialResumeMsRef.current = clamped;
        hasResumedPlaybackRef.current = false;
      }

      if (videoRef.current) {
        videoRef.current.currentTime = clamped / 1000;
      }
      positionRef.current = clamped;
      setPositionMs(clamped);

      const scale = Math.max(0.001, subtitleFpsRef.current || 1.0);
      const adj = Math.max(0, Math.trunc((clamped - subtitleOffsetRef.current) / scale));
      lektorRef.current?.onSeek(adj);
      if (fromIntroSkip) {
        // Skipping the intro should not pop the overlay up over the episode.
        clearTimeout(hudTimerRef.current);
        setHudVisible(false);
      } else {
        revealHud();
      }
    },
    [revealHud],
  );

  const skipIntro = useCallback(() => {
    const intro = introCtxRef.current;
    if (!intro?.segment) return;
    introSkipInFlightRef.current = true;
    setIntroDismissed(true);
    if (intro.segment.source === IntroSource.LEARNED && intro.entry) {
      saveLearnedIntro(intro.showKey, intro.season, registerLearnedAccept(intro.entry));
    }
    commitSeekMs(intro.segment.endMs);
  }, [commitSeekMs]);

  // Back or Escape while the button is up: hide it for this episode. A remembered intro that is
  // ignored twice in a row is forgotten.
  const dismissIntro = useCallback(() => {
    const intro = introCtxRef.current;
    setIntroDismissed(true);
    if (intro?.segment?.source === IntroSource.LEARNED && intro.entry) {
      const next = registerLearnedMiss(intro.entry);
      if (next) saveLearnedIntro(intro.showKey, intro.season, next);
      else clearLearnedIntro(intro.showKey);
    }
  }, []);

  const cancelQuickSeek = useCallback(() => {
    clearTimeout(quickSeekTimerRef.current);
    quickSeekCountRef.current = 0;
    quickSeekDeltaRef.current = 0;
    setQuickSeekDeltaMs(null);
  }, []);

  const togglePlayPause = useCallback(() => {
    lektorRef.current?.unlockAudio();
    const v = videoRef.current;
    if (!v || isEmbedRef.current) return;
    const modeSwitch = modeSwitchRef.current;
    if (modeSwitch) {
      // Playback is held until the switch is ready; the press only changes whether it resumes afterwards.
      modeSwitch.wasPlaying = !modeSwitch.wasPlaying;
      revealHud();
      return;
    }
    if (v.paused || v.ended) {
      v.play().catch(() => {});
    } else {
      v.pause();
    }
    revealHud();
  }, [revealHud]);

  const exitBrowserFullscreen = useCallback(() => {
    if (typeof document === 'undefined') return;
    const activeEl = document.fullscreenElement || document.webkitFullscreenElement;
    if (!activeEl) return;
    (document.exitFullscreen || document.webkitExitFullscreen)?.call(document)?.catch?.(() => {});
  }, []);

  const toggleFullscreen = useCallback(() => {
    lektorRef.current?.unlockAudio();
    if (typeof document === 'undefined') return;
    const activeEl = document.fullscreenElement || document.webkitFullscreenElement;
    if (activeEl) {
      exitBrowserFullscreen();
      return;
    }
    const target = playerRootRef.current;
    const req = target?.requestFullscreen || target?.webkitRequestFullscreen;
    if (req) {
      Promise.resolve(req.call(target)).catch(() => {
        videoRef.current?.webkitEnterFullscreen?.();
      });
    } else if (videoRef.current?.webkitEnterFullscreen) {
      videoRef.current.webkitEnterFullscreen();
    }
  }, [exitBrowserFullscreen]);

  useEffect(() => {
    if (typeof document === 'undefined') return undefined;
    const syncFullscreen = () => {
      const activeEl = document.fullscreenElement || document.webkitFullscreenElement;
      setIsFullscreen(Boolean(activeEl));
    };
    document.addEventListener('fullscreenchange', syncFullscreen);
    document.addEventListener('webkitfullscreenchange', syncFullscreen);
    return () => {
      document.removeEventListener('fullscreenchange', syncFullscreen);
      document.removeEventListener('webkitfullscreenchange', syncFullscreen);
      clearTimeout(clickTimerRef.current);
      const activeEl = document.fullscreenElement || document.webkitFullscreenElement;
      if (activeEl && activeEl === playerRootRef.current) {
        exitBrowserFullscreen();
      }
    };
  }, [exitBrowserFullscreen]);

  const handleExitPlayer = useCallback(
    (e) => {
      if (e && typeof e.stopPropagation === 'function') {
        e.stopPropagation();
      }
      if (e && typeof e.preventDefault === 'function') {
        e.preventDefault();
      }
      exitBrowserFullscreen();
      persistCurrentProgress();
      onBack?.();
    },
    [exitBrowserFullscreen, persistCurrentProgress, onBack],
  );

  const resetStillWatchingTimer = useCallback(() => {
    clearTimeout(stillWatchingTimerRef.current);
    if (!isPlayingRef.current || stillWatchingOpen) return;
    stillWatchingTimerRef.current = setTimeout(() => {
      videoRef.current?.pause();
      setStillWatchingSeconds(STILL_WATCHING_COUNTDOWN_SECONDS);
      setStillWatchingOpen(true);
    }, STILL_WATCHING_INACTIVITY_MS);
  }, [stillWatchingOpen]);

  useEffect(() => {
    if (!isPlaying || stillWatchingOpen) {
      clearTimeout(stillWatchingTimerRef.current);
      return undefined;
    }

    resetStillWatchingTimer();
    const onActivity = () => resetStillWatchingTimer();
    const events = ['keydown', 'pointerdown', 'pointermove', 'wheel'];
    for (const eventName of events) {
      window.addEventListener(eventName, onActivity, { passive: true });
    }
    return () => {
      clearTimeout(stillWatchingTimerRef.current);
      for (const eventName of events) {
        window.removeEventListener(eventName, onActivity);
      }
    };
  }, [isPlaying, resetStillWatchingTimer, stillWatchingOpen]);

  useEffect(() => {
    if (!stillWatchingOpen) return undefined;
    stillWatchingContinueRef.current?.focus();
    const countdown = setInterval(() => {
      setStillWatchingSeconds((current) => {
        if (current <= 1) {
          clearInterval(countdown);
          handleExitPlayer();
          return 0;
        }
        return current - 1;
      });
    }, 1000);
    return () => clearInterval(countdown);
  }, [stillWatchingOpen, handleExitPlayer]);

  const continueWatching = useCallback(() => {
    setStillWatchingOpen(false);
    setStillWatchingSeconds(STILL_WATCHING_COUNTDOWN_SECONDS);
    videoRef.current?.play().catch(() => {});
  }, []);

  const stopWatching = useCallback((e) => {
    setStillWatchingOpen(false);
    handleExitPlayer(e);
  }, [handleExitPlayer]);

  // Keyboard / D-pad / Remote controls + Back precedence + Quick-Seek
  useEffect(() => {
    const onKeyDown = (e) => {
      if (isMenuOpen) return;

      if (e.key === 'Escape' || e.key === 'Backspace') {
        e.preventDefault();
        e.stopPropagation();
        if (e.key === 'Escape' && (document.fullscreenElement || document.webkitFullscreenElement)) {
          exitBrowserFullscreen();
          return;
        }
        if (quickSeekDeltaRef.current !== 0) {
          cancelQuickSeek();
          return;
        }
        if (isMovieCredits) {
          setMovieCreditsDismissed(true);
          return;
        }
        if (nextEpisodeTimerProgress !== null) {
          setNextEpisodeCancelled(true);
          return;
        }
        if (introCtxRef.current?.visible) {
          dismissIntro();
          return;
        }
        if (hudVisible && !fatalError && !(streamsSettled && alternativeSources.length === 0)) {
          setHudVisible(false);
          return;
        }
        handleExitPlayer();
        return;
      }

      if ((e.key === 'f' || e.key === 'F') && !e.metaKey && !e.ctrlKey && !e.altKey && !fatalError) {
        e.preventDefault();
        e.stopPropagation();
        toggleFullscreen();
        return;
      }

      if (isEmbedRef.current || fatalError) return;

      if (e.key === ' ' || e.key === 'MediaPlayPause') {
        if (document.activeElement?.getAttribute?.('data-seekbar-capture') === 'true' && hudVisible) {
          return;
        }
        e.preventDefault();
        e.stopPropagation();
        togglePlayPause();
        return;
      }

      if (!hudVisible) {
        if (e.key === 'Enter') {
          e.preventDefault();
          e.stopPropagation();
          togglePlayPause();
          return;
        }
        if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') {
          if (durationRef.current <= 0) return;
          e.preventDefault();
          e.stopPropagation();

          if (quickSeekDeltaRef.current === 0) {
            quickSeekBaseRef.current = positionRef.current;
          }
          quickSeekCountRef.current += 1;
          const count = quickSeekCountRef.current;
          const step = count <= 2 ? 10_000 : count <= 4 ? 20_000 : 30_000;
          const dir = e.key === 'ArrowRight' ? 1 : -1;
          const nextDelta = quickSeekDeltaRef.current + dir * step;
          const clampedTarget = Math.max(
            0,
            Math.min(durationRef.current - 500, quickSeekBaseRef.current + nextDelta),
          );
          const effectiveDelta = clampedTarget - quickSeekBaseRef.current;

          quickSeekDeltaRef.current = effectiveDelta;
          setQuickSeekDeltaMs(effectiveDelta);

          clearTimeout(quickSeekTimerRef.current);
          quickSeekTimerRef.current = setTimeout(() => {
            const target = quickSeekBaseRef.current + quickSeekDeltaRef.current;
            quickSeekCountRef.current = 0;
            quickSeekDeltaRef.current = 0;
            setQuickSeekDeltaMs(null);
            commitSeekMs(target);
          }, QUICK_SEEK_COMMIT_DELAY_MS);
          return;
        }
        if (e.key === 'ArrowUp' || e.key === 'ArrowDown') {
          e.preventDefault();
          e.stopPropagation();
          setHudVisible(true);
          setTimeout(() => {
            (seekBarRef.current || playBtnRef.current)?.focus();
          }, 30);
          return;
        }
      } else {
        resetHudTimer();
      }
    };

    window.addEventListener('keydown', onKeyDown, true);
    return () => {
      window.removeEventListener('keydown', onKeyDown, true);
      clearTimeout(quickSeekTimerRef.current);
    };
  }, [
    isMenuOpen,
    hudVisible,
    fatalError,
    streamsSettled,
    alternativeSources.length,
    nextEpisodeTimerProgress,
    dismissIntro,
    cancelQuickSeek,
    exitBrowserFullscreen,
    handleExitPlayer,
    toggleFullscreen,
    togglePlayPause,
    commitSeekMs,
    resetHudTimer,
  ]);

  // Menu action handlers
  const handleSelectSubtitle = useCallback(
    (subUrl) => {
      playbackAnalyticsRef.current.onSubtitleSelected(playbackCtx(), Boolean(subUrl));
      autoAlignedKeyRef.current = null;
      isUserTimedRef.current = false;
      lektorRef.current?.unlockAudio();
      userDisabledSubtitlesRef.current = !subUrl;
      parsedCuesRef.current = [];
      subtitleTimelineRef.current = null;
      lastSubtitleTextRef.current = '';
      setActiveSubtitleText('');
      setSubtitleOffsetMs(0);
      setSubtitleFpsScale(1.0);
      setSelectedSubtitleUrl(subUrl);
      if (tvShowKey) {
        const sub = allSubtitles.find((s) => s.url === subUrl);
        saveTvShowSourceSettings(tvShowKey, {
          subtitlesEnabled: Boolean(subUrl),
          subtitleLanguage: sub?.language || null,
          subtitleLabel: sub?.label || null,
          manualSubtitleOffsetMs: 0,
        });
      }
    },
    [tvShowKey, allSubtitles],
  );

  const handleSearchSubtitles = useCallback(
    async (lang) => {
      if (!activeSource) return;
      setSubtitleSearchLanguage(lang);
      setIsSearchingSubtitles(true);
      try {
        const { candidates } = await vmRef.current.searchSubtitleCandidates({
          detailedMedia,
          language: lang,
          videoUrl: activeSource.url,
          videoHeaders: activeSource.headers,
          serverName: activeSource.serverName,
          quality: activeSource.quality,
          filename: activeSource.filename,
        });
        setSubtitleSearchResults(candidates);
        if (candidates.length === 0) {
          onToast?.(t('player_no_subtitles_found', lang.toUpperCase()));
        }
      } catch {
        onToast?.(t('player_subtitle_search_failed'));
      } finally {
        setIsSearchingSubtitles(false);
      }
    },
    [activeSource, detailedMedia, onToast],
  );

  const handleDownloadCandidate = useCallback(
    async (cand) => {
      try {
        const track = await vmRef.current.downloadSubtitleCandidate(cand);
        if (!track) {
          onToast?.(t('player_subtitle_download_failed'));
          return;
        }
        setDownloadedSubtitles((prev) =>
          prev.some((s) => s.url === track.url) ? prev : [...prev, track],
        );
        handleSelectSubtitle(track.url);
      } catch {
        onToast?.(t('player_subtitle_download_failed'));
      }
    },
    [handleSelectSubtitle, onToast],
  );

  const keepUserTiming = useCallback(() => {
    isUserTimedRef.current = true;
    alignAbortControllerRef.current?.abort();
    setIsAutoAligning(false);
  }, []);

  const updateOffset = useCallback(
    (nextOffset) => {
      keepUserTiming();
      setSubtitleOffsetMs(nextOffset);
      if (tvShowKey) {
        saveTvShowSourceSettings(tvShowKey, { manualSubtitleOffsetMs: nextOffset });
      }
    },
    [tvShowKey, keepUserTiming],
  );

  const updateFpsScale = useCallback(
    (nextScale) => {
      keepUserTiming();
      setSubtitleFpsScale(nextScale);
    },
    [keepUserTiming],
  );

  const applyAlignmentResult = useCallback(
    (result) => {
      if (!result) {
        onToast?.(t('player_subtitle_alignment_failed'));
        return;
      }
      if (result.confidence < 0.15) {
        onToast?.(t('player_subtitle_alignment_low_confidence'));
        return;
      }
      setSubtitleOffsetMs(result.bestOffsetMs);
      setSubtitleFpsScale(result.bestFpsRatio);
    },
    [onToast],
  );

  const handleAlignWithTrack = useCallback(
    async (refUrl, { isStale = () => false } = {}) => {
      let targetCues = parsedCuesRef.current;
      if (!targetCues || targetCues.length < 5) {
        if (!selectedSubtitleUrl) {
          onToast?.(t('player_subtitles_off'));
          return;
        }
        const isDownloaded = downloadedSubtitles.some((s) => s.url === selectedSubtitleUrl);
        const curRes = await vmRef.current.fetchSubtitleText({
          url: selectedSubtitleUrl,
          isDownloaded,
          videoHeaders: activeSource?.headers || {},
        });
        if (curRes.ok && curRes.body) {
          targetCues = parseSrtOrVtt(curRes.body);
          parsedCuesRef.current = targetCues;
        }
      }
      if (!targetCues || targetCues.length < 5) {
        onToast?.(t('player_subtitle_alignment_failed'));
        return;
      }

      setIsAutoAligning(true);
      try {
        const isDownloaded = downloadedSubtitles.some((s) => s.url === refUrl);
        const raw = await vmRef.current.fetchSubtitleText({
          url: refUrl,
          isDownloaded,
          videoHeaders: activeSource?.headers || {},
        });
        if (!raw.ok) {
          onToast?.(t('player_subtitle_alignment_failed'));
          return;
        }
        const refCues = parseSrtOrVtt(raw.body);
        const result = alignSubtitleTracks(refCues, targetCues);
        if (!isStale()) applyAlignmentResult(result);
      } finally {
        setIsAutoAligning(false);
      }
    },
    [selectedSubtitleUrl, downloadedSubtitles, activeSource?.headers, applyAlignmentResult, onToast],
  );

  const handleAutoAlign = useCallback(
    async (options = {}) => {
      const { silent = false } = options;
      if (!selectedSubtitleUrl) {
        if (!silent) onToast?.(t('player_subtitles_off'));
        return;
      }

      alignAbortControllerRef.current?.abort();
      const abortController = new AbortController();
      alignAbortControllerRef.current = abortController;

      const alignKey = `${activeSource?.url}_${selectedSubtitleUrl}`;
      if (silent && (autoAlignedKeyRef.current === alignKey || isUserTimedRef.current)) {
        return;
      }
      if (!silent) isUserTimedRef.current = false;
      if (applySpeechTiming(selectedSubtitleUrl)) {
        setIsAutoAligning(false);
        return;
      }
      const attemptTags = { ...sourceTags(activeSource), trigger: silent ? 'auto' : 'manual' };
      const reportAttempt = (outcome, level, extras = {}) =>
        telemetry.event(`Subtitle alignment: ${outcome}`, level, { ...attemptTags, outcome }, { tmdbId: detailedMedia?.tmdbId, ...extras });
      telemetry.breadcrumb('subtitles', 'alignment_start', attemptTags);

      let targetCues = parsedCuesRef.current;
      if (!targetCues || targetCues.length < 5) {
        const isDownloaded = downloadedSubtitles.some((s) => s.url === selectedSubtitleUrl);
        const curRes = await vmRef.current.fetchSubtitleText({
          url: selectedSubtitleUrl,
          isDownloaded,
          videoHeaders: activeSource?.headers || {},
        });
        if (abortController.signal.aborted) return;
        if (curRes.ok && curRes.body) {
          targetCues = parseSrtOrVtt(curRes.body);
          parsedCuesRef.current = targetCues;
        }
      }
      if (abortController.signal.aborted) return;
      if (!targetCues || targetCues.length < 5) {
        reportAttempt('no_subtitle_content', 'warning');
        if (!silent) onToast?.(t('player_subtitle_alignment_failed'));
        return;
      }

      // 1. Try finding an alternative track in the video's stream subtitles (sourceSubtitles, NEVER from downloadedSubtitles)
      const streamAlternatives = sourceSubtitles.filter((s) => s.url !== selectedSubtitleUrl);
      const preferredRef = streamAlternatives.find((s) => {
        const l = String(s.language || '').toLowerCase();
        const lbl = String(s.label || '').toLowerCase();
        return l === 'en' || l === 'eng' || lbl.includes('ang') || lbl.includes('eng');
      }) || streamAlternatives[0];

      if (preferredRef) {
        await handleAlignWithTrack(preferredRef.url, {
          isStale: () => abortController.signal.aborted || applySpeechTiming(selectedSubtitleUrl),
        });
        if (!abortController.signal.aborted) {
          autoAlignedKeyRef.current = alignKey;
          reportAttempt('stream_reference', 'info');
        }
        return;
      }

      setIsAutoAligning(true);
      try {
        const currentSub =
          downloadedSubtitles.find((s) => s.url === selectedSubtitleUrl) ||
          sourceSubtitles.find((s) => s.url === selectedSubtitleUrl);
        const refBody = await vmRef.current.findReferenceSubtitle({
          detailedMedia,
          videoUrl: activeSource?.url,
          videoHeaders: activeSource?.headers,
          serverName: activeSource?.serverName,
          quality: activeSource?.quality,
          filename: activeSource?.filename,
          durationMs: durationRef.current || (detailedMedia?.metaInfo?.duration ? detailedMedia.metaInfo.duration : 0),
          currentTargetSubtitleLabel: currentSub?.label || null,
        });
        if (abortController.signal.aborted) return;
        if (!refBody) {
          reportAttempt('no_reference', 'warning');
          if (!silent) onToast?.(t('player_subtitle_alignment_low_confidence'));
          return;
        }
        const refCues = parseSrtOrVtt(refBody);
        const alignResult = alignSubtitleTracks(refCues, targetCues);
        if (abortController.signal.aborted) return;
        if (alignResult) {
          autoAlignedKeyRef.current = alignKey;
          reportAttempt('success', 'info', {
            confidence: alignResult.confidence,
            offsetMs: alignResult.bestOffsetMs,
            fpsRatio: alignResult.bestFpsRatio,
          });
          if (!applySpeechTiming(selectedSubtitleUrl)) applyAlignmentResult(alignResult);
        } else {
          reportAttempt('low_confidence', 'warning');
          if (!silent) onToast?.(t('player_subtitle_alignment_low_confidence'));
        }
      } catch (error) {
        telemetry.error(error, { ...attemptTags, feature: 'subtitle_alignment' });
        throw error;
      } finally {
        if (!abortController.signal.aborted) {
          setIsAutoAligning(false);
        }
      }
    },
    [
      selectedSubtitleUrl,
      downloadedSubtitles,
      activeSource,
      sourceSubtitles,
      handleAlignWithTrack,
      detailedMedia,
      applyAlignmentResult,
      applySpeechTiming,
      onToast,
    ],
  );

  const handleSelectAudioTrack = useCallback((trackId) => {
    if (hlsRef.current) {
      hlsRef.current.audioTrack = trackId;
      setSelectedAudioTrackId(trackId);
    }
    const tr = audioTracks.find((t) => t.id === trackId);
    if (tr && tvShowKey) {
      saveTvShowSourceSettings(tvShowKey, { audioLanguage: tr.lang || tr.label });
    }
  }, [audioTracks, tvShowKey]);

  const activeAudioTrack = audioTracks.find((t) => t.id === selectedAudioTrackId) || audioTracks[0];
  const activeAudioLabel = (activeAudioTrack?.label || activeAudioTrack?.language || '').toLowerCase();
  const isDubbingTrack = activeAudioLabel.includes('dubbing');
  const isLektorTrack = activeAudioLabel.includes('lektor');
  const isPolishProductionTitle = useMemo(
    () => contentContextRef.current(null, alternativeSources).isPolishProduction,
    [detailedMedia, alternativeSources],
  );
  const activeSourceKind = activeSource ? classifySource(activeSource, isPolishProductionTitle) : null;

  let currentWatchMode = WatchMode.ORIGINAL;
  if (isSwitchingWatchMode && pendingWatchMode) {
    currentWatchMode = pendingWatchMode;
  } else if (isDubbingTrack) {
    currentWatchMode = WatchMode.DUBBING;
  } else if (isLektorActive || isLektorTrack) {
    currentWatchMode = WatchMode.LEKTOR;
  } else if (activeSourceKind === SourceAudioKind.DUBBING) {
    currentWatchMode = WatchMode.DUBBING;
  } else if (activeSourceKind === SourceAudioKind.LEKTOR) {
    currentWatchMode = WatchMode.LEKTOR;
  } else if (selectedSubtitleUrl && !(isLektorActive && settings.lektorHideSubtitles)) {
    currentWatchMode = WatchMode.SUBTITLES;
  }

  const hasDubbing =
    audioTracks.some((t) => (t.label || t.language || '').toLowerCase().includes('dubbing')) ||
    alternativeSources.some(
      (s) =>
        !failedUrlsRef.current.has(s.url) &&
        classifySource(s, isPolishProductionTitle) === SourceAudioKind.DUBBING,
    );

  // Makes audio track, AI Lektor and subtitles on the current source match `mode`.
  // Voice-over uses a Polish audio track when the source has one, AI Lektor otherwise.
  const applyWatchModeOnCurrent = (mode) => {
    const src = activeSourceRef.current;
    const isLek = (tr) => (tr.label || tr.language || '').toLowerCase().includes('lektor');
    const isDub = (tr) => (tr.label || tr.language || '').toLowerCase().includes('dubbing');
    let trackId = null;
    if (mode === WatchMode.ORIGINAL || mode === WatchMode.SUBTITLES) {
      if (audioTracks.length > 1) trackId = audioTracks.find((tr) => !isLek(tr) && !isDub(tr))?.id ?? null;
    } else if (mode === WatchMode.LEKTOR) {
      trackId = audioTracks.find(isLek)?.id ?? audioTracks.find(isDub)?.id ?? null;
    } else if (mode === WatchMode.DUBBING) {
      trackId = audioTracks.find(isDub)?.id ?? null;
    }
    let ai = needsAiLektor(mode, src, isPolishProductionTitle);
    if (mode === WatchMode.LEKTOR && trackId != null) ai = false;
    if (trackId != null && trackId !== selectedAudioTrackId) handleSelectAudioTrack(trackId);

    setIsLektorActive(ai);
    isLektorActiveRef.current = ai;
    if (ai) {
      lektorRef.current?.unlockAudio();
      userDisabledSubtitlesRef.current = false;
      const selectedObj = allSubtitles.find((s) => s.url === selectedSubtitleUrl);
      if (!selectedObj || !isPolishSubtitle(selectedObj)) ensurePolishLektorSubtitle(src);
    } else {
      lektorRef.current?.clearSubtitles();
      if (mode === WatchMode.SUBTITLES) {
        userDisabledSubtitlesRef.current = false;
        if (!selectedSubtitleUrl) ensurePolishLektorSubtitle(src, { allowAnyLanguage: true });
      } else if (selectedSubtitleUrl) {
        handleSelectSubtitle(null);
      }
    }
  };
  const applyWatchModeRef = useRef(null);
  applyWatchModeRef.current = applyWatchModeOnCurrent;

  const persistWatchMode = (mode, source) => {
    if (!tvShowKey) return;
    saveTvShowSourceSettings(tvShowKey, {
      watchMode: mode,
      subtitlesEnabled: needsSubtitles(mode, source, isPolishProductionTitle),
      ...(source && source.url !== activeSourceRef.current?.url
        ? {
            serverName: source.serverName,
            version: source.version,
            quality: source.quality,
            sourceWebsite: source.sourceWebsite,
          }
        : {}),
    });
  };

  const finishModeSwitch = useCallback((switchState, { timedOut = false } = {}) => {
    if (!switchState || modeSwitchRef.current !== switchState) return;
    switchState.cleanup();
    modeSwitchRef.current = null;
    setIsSwitchingWatchMode(false);
    setPendingWatchMode(null);
    if (timedOut) {
      onToastRef.current?.(t('player_mode_switch_timeout'));
    } else if (switchState.mode === WatchMode.LEKTOR && isLektorActiveRef.current) {
      onToastRef.current?.(t('player_mode_ai_lektor_fallback'));
    }
    if (switchState.wasPlaying) videoRef.current?.play().catch(() => {});
  }, []);

  const switchSourceForMode = (source, mode) => {
    persistWatchMode(mode, source);
    failedUrlsRef.current.delete(source.url);
    // Load paused; the switch resumes playback once audio and subtitles are ready.
    resumePlaybackAfterRebuildRef.current = false;
    selectSourceInternal(source, true);
  };

  // Ready when the new source can play and no subtitle search or download is in flight.
  const isModeSwitchReady = (switchState) => {
    if (switchState.phase === 'awaitSource') return false;
    if (Date.now() - switchState.phaseStartedAt < 150) return false; // let React effects settle
    if (fatalError) return true;
    if (switchState.sourceUrl) {
      // Whatever source is active now (an automatic fallback may have replaced the target) must be playable.
      const v = videoRef.current;
      if (!isEmbedRef.current && (!v || v.readyState < 3 || !(v.duration > 0))) return false;
    }
    const needsSubs = switchState.mode === WatchMode.SUBTITLES || isLektorActiveRef.current;
    if (needsSubs && (polishFetchCountRef.current > 0 || subtitleLoadingRef.current)) return false;
    // The voice-over must have a cue ready before playback resumes, otherwise the first lines are missed.
    const lektor = lektorRef.current;
    if (isLektorActiveRef.current && !isEmbedRef.current && lektor?.hasCues() && !lektor.isReadyToSpeak()) {
      return false;
    }
    return true;
  };
  const modeSwitchStepRef = useRef(null);
  modeSwitchStepRef.current = () => {
    const sw = modeSwitchRef.current;
    if (!sw) return;
    if (sw.phase === 'awaitSource') {
      const { isPolishProduction } = contentContextRef.current(null, alternativeSources);
      const target = pickSourceForMode(
        sw.mode,
        alternativeSources,
        activeSourceRef.current,
        failedUrlsRef.current,
        isPolishProduction,
      );
      const waitedOut = Date.now() - sw.startedAt >= MODE_SWITCH_SOURCE_WAIT_MS || streamsSettled;
      if (target) {
        sw.phase = 'loading';
        sw.phaseStartedAt = Date.now();
        sw.sourceUrl = target.url;
        switchSourceForMode(target, sw.mode);
      } else if (waitedOut) {
        sw.phase = 'loading';
        sw.phaseStartedAt = Date.now();
        persistWatchMode(sw.mode, null);
        applyWatchModeRef.current(sw.mode);
      }
      return;
    }
    if (isModeSwitchReady(sw)) finishModeSwitch(sw);
  };

  const handleSelectWatchMode = (mode) => {
    const src = activeSource;
    if (!src) return;
    const v = videoRef.current;
    const previous = modeSwitchRef.current;
    const wasPlaying = previous ? previous.wasPlaying : Boolean(v && !v.paused && !v.ended);
    if (previous) {
      previous.cleanup();
      modeSwitchRef.current = null;
    }
    watchModeRef.current = mode;
    userChoseSourceRef.current = true;
    lektorRef.current?.unlockAudio();

    const target = isEmbed
      ? null
      : pickSourceForMode(mode, alternativeSources, src, failedUrlsRef.current, isPolishProductionTitle);
    const currentFitsBest = classifySource(src, isPolishProductionTitle) === preferredKinds(mode)[0];
    const mayWaitForSources = !target && !streamsSettled && !currentFitsBest && !isEmbed;
    const needsLoading =
      Boolean(target) || mayWaitForSources || (!isEmbed && needsSubtitles(mode, src, isPolishProductionTitle));

    if (!needsLoading) {
      persistWatchMode(mode, null);
      applyWatchModeOnCurrent(mode);
      if (wasPlaying && v?.paused) v.play().catch(() => {});
      return;
    }

    const now = Date.now();
    const switchState = {
      mode,
      wasPlaying,
      phase: mayWaitForSources ? 'awaitSource' : 'loading',
      startedAt: now,
      phaseStartedAt: now,
      sourceUrl: target?.url || null,
      cleanup: () => {
        clearInterval(switchState.timer);
        clearTimeout(switchState.timeout);
      },
    };
    modeSwitchRef.current = switchState;
    setPendingWatchMode(mode);
    setIsSwitchingWatchMode(true);
    v?.pause();

    if (target) {
      switchSourceForMode(target, mode);
    } else if (!mayWaitForSources) {
      persistWatchMode(mode, null);
      applyWatchModeOnCurrent(mode);
    }
    switchState.timer = setInterval(() => modeSwitchStepRef.current?.(), 100);
    switchState.timeout = setTimeout(
      () => finishModeSwitch(switchState, { timedOut: true }),
      MODE_SWITCH_TIMEOUT_MS,
    );
  };

  useEffect(() => () => modeSwitchRef.current?.cleanup(), []);

  const playerMenuData = useMemo(() => {
    if (!menuOpenTarget) return null;
    return buildPlayerMenu({
      alternativeSources: capabilities.sources ? alternativeSources : [],
      isLoadingSources: capabilities.sources && !streamsSettled,
      videoUrl: activeSource?.url,
      audioTracks,
      selectedAudioTrackId,
      sourceSubtitles,
      downloadedSubtitles,
      selectedSubtitleUrl,
      subtitleSearchResults,
      subtitleSearchLanguage,
      isSearchingSubtitles,
      subtitleOffsetMs,
      subtitleFpsScale,
      isAutoAligning,
      playbackSpeed,
      aspectRatioMode,
      settings,
      systemVoices,
      initialMenuId: menuOpenTarget === MENU_SOURCES_ID ? MENU_SOURCES_ID : null,
      isLoggedIn: Boolean(session?.isLoggedIn && capabilities.casting),
      connectedDevices,
      isLoadingDevices,
      onCastToDevice: handleCastToDevice,
      onReportSource: capabilities.reportSource ? handleReportSource : undefined,
      onSelectSource: (src) => {
        playbackAnalyticsRef.current.onSourceSwitched(playbackCtx(), 'user');
        failedUrlsRef.current.delete(src.url);
        // A mode switch in flight had paused the video; its play intent must survive the manual pick.
        const interruptedSwitch = modeSwitchRef.current;
        interruptedSwitch?.cleanup();
        modeSwitchRef.current = null;
        setIsSwitchingWatchMode(false);
        setPendingWatchMode(null);
        if (interruptedSwitch) resumePlaybackAfterRebuildRef.current = interruptedSwitch.wasPlaying;
        // A manual source pick decides the mode by what the source carries (and the rule for AI Lektor).
        const { isPolishProduction: isPolishProd, contentRule: rule } = contentContextRef.current(
          src,
          alternativeSources,
        );
        const hasPlSpoken = hasPolishSpokenAudio(isPolishProd, src.version, src.filename);
        const shouldEnableLek = resolveShouldEnableLektor({
          isPolishProduction: isPolishProd,
          hasPolishSpokenAudio: hasPlSpoken,
          contentRule: rule,
          isLektorSettingEnabled: Boolean(settings.lektorEnabled),
        });
        const subsDef = resolveSubtitlesEnabled({
          isPolishProduction: isPolishProd,
          hasPolishSpokenAudio: hasPlSpoken,
          contentRule: rule,
          shouldEnableLektor: shouldEnableLek,
          savedSubtitlesEnabled: null,
        });
        const kind = classifySource(src, isPolishProd);
        watchModeRef.current = shouldEnableLek
          ? WatchMode.LEKTOR
          : kind === SourceAudioKind.LEKTOR
            ? WatchMode.LEKTOR
            : kind === SourceAudioKind.DUBBING
              ? WatchMode.DUBBING
              : subsDef
                ? WatchMode.SUBTITLES
                : WatchMode.ORIGINAL;
        userChoseSourceRef.current = true;
        setIsLektorActive(shouldEnableLek);
        if (tvShowKey) {
          saveTvShowSourceSettings(tvShowKey, {
            serverName: src.serverName,
            version: src.version,
            quality: src.quality,
            sourceWebsite: src.sourceWebsite,
            subtitlesEnabled: subsDef,
            watchMode: null,
          });
        }
        selectSourceInternal(src, true);
      },
      onSelectAudioTrack: handleSelectAudioTrack,
      onSelectSubtitle: handleSelectSubtitle,
      onSearchSubtitles: capabilities.subtitleSearch ? handleSearchSubtitles : undefined,
      onDownloadSubtitleCandidate: handleDownloadCandidate,
      onAutoAlign: handleAutoAlign,
      onAlignWithTrack: (refUrl) => {
        keepUserTiming();
        return handleAlignWithTrack(refUrl);
      },
      onAdjustSubtitleOffset: (delta) => updateOffset(subtitleOffsetMs + delta),
      onSetSubtitleOffset: updateOffset,
      onSetSubtitleFpsScale: updateFpsScale,
      onToggleLektorEnabled: (nextEnabled) => {
        playbackAnalyticsRef.current.onLektorToggled(playbackCtx(), nextEnabled);
        updateSetting('lektorEnabled', nextEnabled);
        setIsLektorActive(nextEnabled);
        lektorRef.current?.unlockAudio();
        if (nextEnabled) {
          userDisabledSubtitlesRef.current = false;
          ensurePolishLektorSubtitle(activeSource);
          if (subtitleOffsetRef.current === 0 && parsedCuesRef.current?.length >= 5) {
            handleAutoAlign({ silent: true });
          }
        } else {
          lektorRef.current?.clearSubtitles();
        }
      },
      onRefreshSystemVoices: refreshSystemVoices,
      onSetPlaybackSpeed: (spd) => {
        setPlaybackSpeed(spd);
        if (tvShowKey) saveTvShowSourceSettings(tvShowKey, { playbackSpeed: spd });
      },
      onSetAspectRatio: (mode) => {
        setAspectRatioMode(mode);
        if (tvShowKey) saveTvShowSourceSettings(tvShowKey, { aspectRatioMode: mode });
      },
      onSetVolumeNormalization: (enabled) => {
        if (enabled !== Boolean(settings.volumeNormalizationEnabled) && videoRef.current) {
          preservePlaybackForRebuild(videoRef.current);
        }
        updateSetting('volumeNormalizationEnabled', enabled);
      },
      onClose: () => setMenuOpenTarget(null),
      onToast,
    });
  }, [
    menuOpenTarget,
    alternativeSources,
    streamsSettled,
    activeSource,
    audioTracks,
    selectedAudioTrackId,
    sourceSubtitles,
    downloadedSubtitles,
    selectedSubtitleUrl,
    subtitleSearchResults,
    subtitleSearchLanguage,
    isSearchingSubtitles,
    subtitleOffsetMs,
    subtitleFpsScale,
    isAutoAligning,
    playbackSpeed,
    aspectRatioMode,
    settings,
    systemVoices,
    session?.isLoggedIn,
    connectedDevices,
    isLoadingDevices,
    handleCastToDevice,
    handleReportSource,
    preservePlaybackForRebuild,
    tvShowKey,
    selectSourceInternal,
    handleSelectSubtitle,
    handleSearchSubtitles,
    handleDownloadCandidate,
    handleAutoAlign,
    handleAlignWithTrack,
    updateOffset,
    updateFpsScale,
    keepUserTiming,
    ensurePolishLektorSubtitle,
    refreshSystemVoices,
    onToast,
    capabilities,
  ]);

  // Subtitle visual styles
  const subStyle = settings.subtitleStyle;
  const subEdgeShadow =
    subStyle.edgeType === EdgeType.OUTLINE
      ? '-1.5px -1.5px 0 #000, 1.5px -1.5px 0 #000, -1.5px 1.5px 0 #000, 1.5px 1.5px 0 #000'
      : subStyle.edgeType === EdgeType.SHADOW
        ? '2px 2px 6px rgba(0, 0, 0, 0.92)'
        : 'none';

  const noSourcesAtAll = streamsSettled && alternativeSources.length === 0 && !activeSource;

  if (fatalError || noSourcesAtAll) {
    return (
      <div className="player-root" data-hud-visible="true">
        <div className="player-top-controls">
          <TiwiIconButton
            icon={<IconBack size={20} />}
            tooltip={t('common_back')}
            tooltipPosition="below"
            variant="surface"
            focusZone="player"
            onClick={handleExitPlayer}
          />
        </div>
        <div
          style={{
            height: '100%',
            display: 'flex',
            flexDirection: 'column',
            alignItems: 'center',
            justifyContent: 'center',
            gap: 'var(--spacing-md)',
          }}
        >
          <ErrorSection
            message={
              fatalError || streamsMessage || t('stream_api_unavailable')
            }
            onRetry={handleRetryStreams}
          />
          {(alternativeSources.length > 0 || !streamsSettled) && (
            <TiwiButton
              text={t('player_video_source')}
              variant="secondary"
              focusZone="player"
              onClick={() => setMenuOpenTarget(MENU_SOURCES_ID)}
            />
          )}
        </div>
        <TiwiOverlayMenu
          menuData={playerMenuData}
          onClose={() => setMenuOpenTarget(null)}
        />
      </div>
    );
  }

  return (
    <div
      ref={playerRootRef}
      className="player-root"
      data-hud-visible={hudVisible ? 'true' : 'false'}
      onPointerMove={() => revealHud()}
      onClick={(e) => {
        lektorRef.current?.unlockAudio();
        if (e.target === videoRef.current || e.target === e.currentTarget) {
          clearTimeout(clickTimerRef.current);
          if (e.detail >= 2) return;
          const wasHudVisible = hudVisible;
          clickTimerRef.current = setTimeout(() => {
            if (!wasHudVisible) revealHud();
            else togglePlayPause();
          }, 220);
        }
      }}
      onDoubleClick={(e) => {
        if (e.target === videoRef.current || e.target === e.currentTarget) {
          clearTimeout(clickTimerRef.current);
          toggleFullscreen();
        }
      }}
    >
      <div className={`player-video-stage ${isMovieCredits ? 'player-video-stage--credits' : ''}`}>
        {isEmbed && activeSource ? (
          <iframe
            className="player-iframe"
            src={activeSource.url}
            title={detailedMedia?.baseItem?.titlePl || 'Player'}
            allow="autoplay; fullscreen; encrypted-media"
            allowFullScreen
          />
        ) : (
          <video
            key={videoKey}
            ref={videoRef}
            className={getAspectClass(aspectRatioMode)}
            preload="auto"
            playsInline
          />
        )}

        {!isEmbed && selectedSubtitleUrl && activeSubtitleText && !(isLektorActive && settings.lektorHideSubtitles) && (
          <div
            className="player-subtitles-layer"
            style={{
              bottom: `${((subStyle.verticalPaddingFraction ?? 0.05) * 100).toFixed(1)}%`,
            }}
          >
            <span
              className="player-subtitle-cue"
              style={{
                color: subStyle.textColorHex,
                backgroundColor: subStyle.backgroundColorHex,
                textShadow: subEdgeShadow,
                fontSize: `clamp(14px, ${(subStyle.fontSizeFraction * 100).toFixed(2)}vh, 64px)`,
              }}
            >
              {activeSubtitleText}
            </span>
          </div>
        )}

        {isSwitchingWatchMode && (
          <div className="player-mode-switch-overlay" role="status" aria-live="polite">
            <span className="type-title-medium">{t('player_mode_switching')}</span>
          </div>
        )}

        <PlayerControls
          hudVisible={hudVisible}
          isEmbed={isEmbed}
          isPlaying={isPlaying}
          isFullscreen={isFullscreen}
          isBuffering={isBuffering}
          showLoader={isBuffering || isSwitchingWatchMode}
          showBufferingPrompt={showBufferingPrompt}
          hasAlternativeSources={alternativeSources.length > 1}
          positionMs={positionMs}
          durationMs={durationMs}
          seekTargetMs={seekTargetMs}
          quickSeekDeltaMs={quickSeekDeltaMs}
          mediaItem={detailedMedia?.baseItem}
          activeSource={activeSource}
          nextEpisodeUrl={nextEpisodeUrl}
          nextEpisodeState={{
            appearance: nextEpisodePhase,
            timerProgress: nextEpisodeTimerProgress,
          }}
          watchMode={currentWatchMode}
          hasDubbing={hasDubbing}
          isSwitchingWatchMode={isSwitchingWatchMode}
          onSelectWatchMode={handleSelectWatchMode}
          playBtnRef={playBtnRef}
          seekBarRef={seekBarRef}
          onBackClick={handleExitPlayer}
          onTogglePlay={togglePlayPause}
          onScrubStart={() => {
            setIsScrubbing(true);
            clearTimeout(hudTimerRef.current);
          }}
          onCancelScrub={() => {
            setIsScrubbing(false);
            resetHudTimer();
          }}
          onSeekCommit={commitSeekMs}
          onOpenSettings={() => {
            lektorRef.current?.unlockAudio();
            setMenuOpenTarget('root');
          }}
          onOpenSourcesMenu={() => {
            lektorRef.current?.unlockAudio();
            setMenuOpenTarget(MENU_SOURCES_ID);
          }}
          onNextEpisodeClick={navigateNextEpisode}
          introSkipVisible={introSkipVisible}
          onSkipIntroClick={skipIntro}
          onToggleFullscreen={toggleFullscreen}
          isMovieCredits={isMovieCredits}
        />
      </div>

      <div
        className={`player-credits-recommendations-section ${
          isMovieCredits ? '' : 'player-credits-recommendations-section--hidden'
        }`}
        aria-hidden={!isMovieCredits}
      >
        <h3 className="player-credits-header">{t('common_continue_watching')}</h3>
        <div className="player-credits-recommendations-cards">
          {movieRecommendations.slice(0, 3).map((rec, idx) => {
            const title = rec.titlePl || rec.title || rec.titleEn || '';
            const ratingVal =
              rec.imdbRating?.rating ||
              rec.filmanRating?.rating ||
              (rec.voteAverage ? Number(rec.voteAverage).toFixed(1) : (rec.tiwiRating ? Number(rec.tiwiRating).toFixed(1) : null));
            const imageSrc = rec.backgroundUrl || rec.backdropUrl || rec.posterUrl || rec.posterPath || '';
            const desc = rec.description || rec.overview || '';

            return (
              <button
                key={rec.url || rec.id || idx}
                ref={idx === 0 ? firstRecCardRef : null}
                type="button"
                className="player-credits-card selectable-pulse"
                data-focusable="true"
                data-focus-zone="player"
                onClick={() => onNavigate?.({ name: 'details', url: rec.url, replace: true })}
              >
                {imageSrc && (
                  <img
                    src={imageSrc}
                    alt={title}
                    className="player-credits-card-image"
                    loading="lazy"
                  />
                )}
                <div className="player-credits-card-scrim" />
                <div className="player-credits-card-content">
                  <div className="player-credits-card-header">
                    <span className="player-credits-card-title">{title}</span>
                    <div className="player-credits-card-meta">
                      {rec.year && <span>{rec.year}</span>}
                      {ratingVal && (
                        <span className="player-credits-card-rating">
                          <IconStar size={12} />
                          <span>{ratingVal}</span>
                        </span>
                      )}
                    </div>
                  </div>
                  {desc && <p className="player-credits-card-desc">{desc}</p>}
                </div>
              </button>
            );
          })}
        </div>

        <button
          type="button"
          className="player-credits-roll-button selectable-pulse"
          data-focusable="true"
          data-focus-zone="player"
          onClick={() => setMovieCreditsDismissed(true)}
        >
          <IconClose size={16} />
          <span>{t('player_roll_credits')}</span>
        </button>
      </div>

      {stillWatchingOpen && (
        <div
          className="still-watching-backdrop"
          role="dialog"
          aria-modal="true"
          aria-labelledby="still-watching-title"
          aria-describedby="still-watching-description"
          onPointerDown={(e) => e.stopPropagation()}
          onKeyDown={(e) => e.stopPropagation()}
        >
          <div className="still-watching-dialog">
            <h2 id="still-watching-title" className="still-watching-title type-title-large">
              {t('player_still_watching_title')}
            </h2>
            <p id="still-watching-description" className="still-watching-description type-body-medium">
              {t('player_still_watching_description', stillWatchingSeconds)}
            </p>
            <div className="still-watching-actions">
              <TiwiButton
                text={t('player_still_watching_stop')}
                variant="secondary"
                focusZone="player"
                onClick={stopWatching}
              />
              <TiwiButton
                buttonRef={stillWatchingContinueRef}
                text={t('player_still_watching_continue')}
                variant="primaryFocus"
                focusZone="player"
                onClick={continueWatching}
              />
            </div>
          </div>
        </div>
      )}

      <TiwiOverlayMenu
        menuData={playerMenuData}
        onClose={() => setMenuOpenTarget(null)}
      />
    </div>
  );
}

export default function PlayerScreen(props) {
  const youtubeId = extractYoutubeVideoId(props.url);
  if (youtubeId) {
    return (
      <TrailerPlayer
        youtubeId={youtubeId}
        title={props.title}
        description={props.description}
        isTrailer={props.isTrailer ?? true}
        onBack={props.onBack}
        onPlaybackChange={props.onPlaybackChange}
      />
    );
  }
  return <VideoPlayerCore {...props} />;
}
