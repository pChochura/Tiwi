import React, { useCallback, useEffect, useRef, useState } from 'react';
import { t } from '../i18n/index.js';
import { useDownloadRecord } from '../offline/downloadsStore.js';
import { openOfflineMedia, progressMovieOf } from '../offline/offlineMedia.js';
import { getProgressForUrl, savePlaybackProgress } from '../data/local/progressStore.js';
import { downloadsStore } from '../offline/downloadsStore.js';
import { DownloadStatus } from '../offline/downloadModel.js';
import { loadSubtitles, srtToVtt } from '../offline/subtitleDownloader.js';
import { loadLektorPacks } from '../offline/lektorDownloader.js';
import { createOfflineSynthesize } from '../offline/offlineClipProvider.js';
import { connectivity } from '../offline/connectivity.js';
import { createLektorPlaybackController } from '../player/lektor/lektorPlaybackController.js';
import { useSettings } from '../data/local/settingsStore.js';
import { IconMic } from '../components/Icons.jsx';
import { analytics } from '../telemetry/analytics.js';
import { AnalyticsEvent, contentData } from '../telemetry/analyticsEvents.js';
import { IconBack } from '../components/Icons.jsx';
import TiwiIconButton from '../components/TiwiIconButton.jsx';
import TiwiFullscreenLoader from '../components/TiwiFullscreenLoader.jsx';
import ErrorSection from '../components/sections/ErrorSection.jsx';

const PROGRESS_SAVE_INTERVAL_MS = 15_000;
const RESUME_MIN_MS = 10_000;

/**
 * Plays a downloaded title from local storage. Kept separate from the streaming player: there is
 * no source selection, proxying or network fallback here.
 */
export default function OfflinePlayerScreen({ id, onBack, onPlaybackChange }) {
  const record = useDownloadRecord(id);
  const videoRef = useRef(null);
  const [media, setMedia] = useState(null);
  const [error, setError] = useState(null);
  const lastSaveRef = useRef(0);

  const ready = record?.status === DownloadStatus.COMPLETED;
  const [tracks, setTracks] = useState([]);
  const settings = useSettings();
  const [lektorPack, setLektorPack] = useState(null);
  const [lektorOn, setLektorOn] = useState(false);
  const lektorRef = useRef(null);
  const polishSrtRef = useRef(null);

  // Voice-over: a downloaded pack plays the same way as online Lektor, from local clips
  useEffect(() => {
    let cancelled = false;
    Promise.all([loadLektorPacks(id), loadSubtitles(id)]).then(([packs, subs]) => {
      if (cancelled) return;
      const pack = packs.find((p) => p.done > 0) || null;
      polishSrtRef.current = subs.find((sub) => sub.lang === 'pl')?.text || null;
      if (pack && polishSrtRef.current) {
        setLektorPack(pack);
        setLektorOn(Boolean(settings.lektorEnabled));
      }
    });
    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [id]);

  useEffect(() => {
    if (!lektorPack || !polishSrtRef.current) return undefined;
    const ctrl = createLektorPlaybackController({
      onDuckingVolumeChange: (vol) => {
        if (videoRef.current) videoRef.current.volume = Math.max(0, Math.min(1, Number(vol) || 1));
      },
      nativePosition: () => {
        const v = videoRef.current;
        return v && Number.isFinite(v.currentTime) ? Math.round(v.currentTime * 1000) : null;
      },
      nativeIsPlaying: () => {
        const v = videoRef.current;
        return Boolean(v && !v.paused && !v.ended && v.readyState >= 2);
      },
      synthesize: createOfflineSynthesize({ downloadId: id, isOnline: () => connectivity.isOnline() }),
    });
    const o = lektorPack.options || {};
    ctrl.setVoiceId(o.voiceId || settings.lektorVoice);
    ctrl.setDuckingVolume(settings.lektorDuckingVolume);
    ctrl.setTimingOffsetMs(settings.lektorTimingOffsetMs);
    ctrl.setEdgeVoiceOptions({ rate: o.rate, pitch: o.pitch, volume: o.volume, calmMode: o.calmMode });
    ctrl.setSubtitles(polishSrtRef.current);
    lektorRef.current = ctrl;
    const timer = setInterval(() => {
      const v = videoRef.current;
      if (v) ctrl.updatePlaybackState(Math.round(v.currentTime * 1000), !v.paused);
    }, 100);
    return () => {
      clearInterval(timer);
      ctrl.release();
      lektorRef.current = null;
    };
    // Settings are read once per pack: they must match how the pack was rendered
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [lektorPack, id]);

  useEffect(() => {
    lektorRef.current?.setEnabled(lektorOn);
    if (lektorOn) lektorRef.current?.unlockAudio();
  }, [lektorOn, lektorPack]);

  // Saved subtitles become <track> elements (blob URLs of WebVTT); Polish is shown by default
  useEffect(() => {
    let cancelled = false;
    const urls = [];
    loadSubtitles(id).then((subs) => {
      if (cancelled) return;
      const ordered = [...subs].sort((a, b) => (a.lang === 'pl' ? -1 : b.lang === 'pl' ? 1 : 0));
      setTracks(
        ordered.map((sub, i) => {
          const url = URL.createObjectURL(new Blob([srtToVtt(sub.text)], { type: 'text/vtt' }));
          urls.push(url);
          return { key: `${sub.lang}_${i}`, lang: sub.lang, label: sub.label || sub.lang.toUpperCase(), url, isDefault: i === 0 };
        }),
      );
    });
    return () => {
      cancelled = true;
      urls.forEach((u) => URL.revokeObjectURL(u));
    };
  }, [id]);

  useEffect(() => {
    if (!ready) return undefined;
    let cancelled = false;
    let opened = null;
    openOfflineMedia(record)
      .then((m) => {
        if (cancelled) {
          m.revoke?.();
          return;
        }
        opened = m;
        setMedia(m);
      })
      .catch((err) => !cancelled && setError(err?.message || t('offline_player_missing_file')));
    downloadsStore.patch(id, { lastPlayedAt: Date.now() });
    analytics.track(AnalyticsEvent.OFFLINE_PLAY_STARTED, {
      ...contentData(record.url, record.isTvShow),
      online: connectivity.isOnline(),
      protocol: record.protocol,
    });
    return () => {
      cancelled = true;
      opened?.revoke?.();
    };
    // Re-open only when the download itself changes
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [id, ready]);

  const saveProgress = useCallback((force = false) => {
    const video = videoRef.current;
    if (!video || !record || !Number.isFinite(video.duration) || video.duration <= 0) return;
    const now = Date.now();
    if (!force && now - lastSaveRef.current < PROGRESS_SAVE_INTERVAL_MS) return;
    lastSaveRef.current = now;
    savePlaybackProgress(progressMovieOf(record), video.currentTime * 1000, video.duration * 1000);
  }, [record]);

  useEffect(() => () => saveProgress(true), [saveProgress]);

  // HLS (and other non-native) media attach themselves to the element
  useEffect(() => {
    const video = videoRef.current;
    if (!video || !media) return undefined;
    if (media.attach) {
      const onUnsupported = () => setError(t('offline_player_hls_unsupported'));
      const onFatal = (event) => setError(`${t('offline_player_missing_file')} (${event.detail || 'error'})`);
      video.addEventListener('offline-unsupported', onUnsupported);
      video.addEventListener('offline-error', onFatal);
      const detach = media.attach(video);
      return () => {
        video.removeEventListener('offline-error', onFatal);
        video.removeEventListener('offline-unsupported', onUnsupported);
        detach?.();
      };
    }
    video.src = media.url;
    return () => {
      video.removeAttribute('src');
      video.load();
    };
  }, [media]);

  const onLoadedMetadata = () => {
    const video = videoRef.current;
    const saved = getProgressForUrl(id);
    if (video && saved && saved.kind === 'InProgress' && saved.progressMs > RESUME_MIN_MS) {
      const target = saved.progressMs / 1000;
      if (target < video.duration - 5) video.currentTime = target;
    }
    video?.play().catch(() => {});
  };

  if (!record) {
    return (
      <div className="screen-content">
        <div className="screen-top-spacer" />
        <ErrorSection message={t('offline_player_missing')} />
      </div>
    );
  }
  if (error) {
    return (
      <div className="screen-content">
        <div className="screen-top-spacer" />
        <ErrorSection message={error} />
      </div>
    );
  }
  if (!media) return <TiwiFullscreenLoader />;

  return (
    <div className="offline-player">
      <video
        ref={videoRef}
        className="offline-player__video"
        controls
        playsInline
        preload="auto"
        crossOrigin="anonymous"
        onLoadedMetadata={onLoadedMetadata}
        onPlay={() => onPlaybackChange?.(true)}
        onPause={() => {
          onPlaybackChange?.(false);
          saveProgress(true);
        }}
        onEnded={() => {
          onPlaybackChange?.(false);
          saveProgress(true);
        }}
        onTimeUpdate={() => saveProgress(false)}
        onSeeked={() => {
          const v = videoRef.current;
          if (v) lektorRef.current?.onSeek(Math.round(v.currentTime * 1000));
        }}
      >
        {tracks.map((tr) => (
          <track
            key={tr.key}
            kind="subtitles"
            srcLang={tr.lang}
            label={tr.label}
            src={tr.url}
            default={tr.isDefault && !(lektorOn && settings.lektorHideSubtitles)}
          />
        ))}
      </video>
      <div className="offline-player__top">
        <TiwiIconButton icon={<IconBack size={20} />} tooltip={t('common_back')} tooltipPosition="below" variant="surface" onClick={onBack} />
        <div className="offline-player__title type-title-medium">{record.title}</div>
        {lektorPack && (
          <TiwiIconButton
            icon={<IconMic size={20} />}
            tooltip={lektorOn ? t('offline_player_lektor_off') : t('offline_player_lektor_on')}
            tooltipPosition="below"
            variant="surface"
            primaryTint={lektorOn}
            onClick={() => setLektorOn((v) => !v)}
          />
        )}
      </div>
    </div>
  );
}
