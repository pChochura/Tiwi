import React, { useCallback, useEffect, useRef, useState } from 'react';
import { t } from '../i18n/index.js';
import { getYoutubeVideo } from '../data/api/trailerClient.js';
import { followWithSound } from '../player/trailerSound.js';
import PlayerControls from './PlayerControls.jsx';

const HUD_HIDE_DELAY_MS = 2000;
const SEEK_STEP_SEC = 10;

function fullTitleOf(title, isTrailer) {
  if (!title || !isTrailer || /trailer|zwiastun/i.test(title)) return title || '';
  return `${title} - ${t('player_trailer')}`;
}

/** Plays a YouTube video (a trailer) fullscreen with the controls of the regular player. */
export default function TrailerPlayer({ youtubeId, title, description, isTrailer = true, onBack, onPlaybackChange }) {
  const rootRef = useRef(null);
  const videoRef = useRef(null);
  const audioRef = useRef(null);
  const hudTimerRef = useRef(null);
  const scrubbingRef = useRef(false);
  const [streams, setStreams] = useState(null);
  /** YouTube's own player, for videos the server cannot get. */
  const [embedded, setEmbedded] = useState(false);
  const [hudVisible, setHudVisible] = useState(true);
  const [isPlaying, setIsPlaying] = useState(false);
  const [isBuffering, setIsBuffering] = useState(true);
  const [isFullscreen, setIsFullscreen] = useState(false);
  const [positionMs, setPositionMs] = useState(0);
  const [durationMs, setDurationMs] = useState(0);

  useEffect(() => {
    let cancelled = false;
    setStreams(null);
    setEmbedded(false);
    getYoutubeVideo(youtubeId)
      .catch(() => null)
      .then((found) => {
        if (cancelled) return;
        if (found) setStreams(found);
        else setEmbedded(true);
      });
    return () => {
      cancelled = true;
    };
  }, [youtubeId]);

  useEffect(() => {
    onPlaybackChange?.(true);
    return () => onPlaybackChange?.(false);
  }, [onPlaybackChange]);

  useEffect(() => {
    if (!streams || embedded) return undefined;
    const video = videoRef.current;
    // Without sound it would play like a broken trailer, so it waits for a tap on Play instead
    const waitForTap = () => video.pause();
    const stop = streams.audioUrl
      ? followWithSound(video, audioRef.current, streams.audioUrl, waitForTap)
      : undefined;
    video.play().catch(() => {
      setIsBuffering(false);
    });
    return stop;
  }, [streams, embedded]);

  const revealHud = useCallback(() => {
    setHudVisible(true);
    clearTimeout(hudTimerRef.current);
    hudTimerRef.current = setTimeout(() => {
      if (!scrubbingRef.current) setHudVisible(false);
    }, HUD_HIDE_DELAY_MS);
  }, []);

  useEffect(() => {
    revealHud();
    return () => clearTimeout(hudTimerRef.current);
  }, [revealHud, isPlaying]);

  const togglePlay = useCallback(() => {
    const video = videoRef.current;
    if (!video) return;
    if (!video.paused) {
      video.pause();
      return;
    }
    // Started right in the tap: some browsers allow sound only there
    if (streams.audioUrl) audioRef.current.play().catch(() => {});
    video.play().catch(() => {});
  }, [streams]);

  const seekTo = useCallback((ms) => {
    scrubbingRef.current = false;
    const video = videoRef.current;
    if (!video?.duration) return;
    video.currentTime = Math.max(0, Math.min(video.duration, ms / 1000));
    setPositionMs(video.currentTime * 1000);
  }, []);

  const toggleFullscreen = useCallback(() => {
    if (document.fullscreenElement) document.exitFullscreen();
    else if (rootRef.current.requestFullscreen) rootRef.current.requestFullscreen().catch(() => {});
    else videoRef.current?.webkitEnterFullscreen?.(); // iPhone
  }, []);

  useEffect(() => {
    const sync = () => setIsFullscreen(Boolean(document.fullscreenElement));
    document.addEventListener('fullscreenchange', sync);
    return () => {
      document.removeEventListener('fullscreenchange', sync);
      if (document.fullscreenElement) document.exitFullscreen();
    };
  }, []);

  useEffect(() => {
    const onKeyDown = (e) => {
      revealHud();
      if (e.key === 'Escape' || e.key === 'Backspace') {
        if (scrubbingRef.current) return; // the seek bar cancels its scrubbing
        e.preventDefault();
        e.stopPropagation();
        onBack?.();
        return;
      }
      const video = videoRef.current;
      if (!video) return;
      const onControl = hudVisible && e.target.closest?.('[data-focusable]');
      if ((e.key === ' ' || e.key === 'Enter') && !onControl) togglePlay();
      else if (e.key === 'ArrowLeft' && !hudVisible) seekTo((video.currentTime - SEEK_STEP_SEC) * 1000);
      else if (e.key === 'ArrowRight' && !hudVisible) seekTo((video.currentTime + SEEK_STEP_SEC) * 1000);
      else return;
      e.preventDefault();
      e.stopPropagation();
    };
    window.addEventListener('keydown', onKeyDown, true);
    return () => window.removeEventListener('keydown', onKeyDown, true);
  }, [hudVisible, onBack, revealHud, seekTo, togglePlay]);

  const fullTitle = fullTitleOf(title, isTrailer);

  return (
    <div
      ref={rootRef}
      className="player-root"
      data-hud-visible={hudVisible ? 'true' : 'false'}
      onPointerMove={revealHud}
      onPointerDown={revealHud}
    >
      {embedded ? (
        <iframe
          className="player-iframe"
          src={`https://www.youtube-nocookie.com/embed/${encodeURIComponent(youtubeId)}?autoplay=1&rel=0`}
          title={fullTitle || t('player_trailer')}
          allow="autoplay; encrypted-media; fullscreen"
          allowFullScreen
        />
      ) : (
        <>
          <video
            ref={videoRef}
            className="player-video player-video--fit"
            src={streams?.videoUrl}
            playsInline
            onClick={togglePlay}
            onDoubleClick={toggleFullscreen}
            onPlay={() => setIsPlaying(true)}
            onPause={() => setIsPlaying(false)}
            onWaiting={() => setIsBuffering(true)}
            onPlaying={() => setIsBuffering(false)}
            onSeeked={() => setIsBuffering(false)}
            onDurationChange={(e) => setDurationMs((e.target.duration || 0) * 1000)}
            onTimeUpdate={(e) => setPositionMs(e.target.currentTime * 1000)}
            onError={() => setEmbedded(true)}
          />
          <audio ref={audioRef} preload="auto" />
        </>
      )}
      <PlayerControls
        hudVisible={hudVisible}
        isEmbed={embedded}
        isPlaying={isPlaying}
        isFullscreen={isFullscreen}
        isBuffering={isBuffering}
        positionMs={positionMs}
        durationMs={durationMs}
        seekTargetMs={null}
        quickSeekDeltaMs={null}
        mediaItem={{ titlePl: fullTitle }}
        description={description}
        onBackClick={onBack}
        onTogglePlay={togglePlay}
        onScrubStart={() => {
          scrubbingRef.current = true;
        }}
        onCancelScrub={() => {
          scrubbingRef.current = false;
          revealHud();
        }}
        onSeekCommit={(ms) => {
          seekTo(ms);
          revealHud();
        }}
        onToggleFullscreen={toggleFullscreen}
      />
    </div>
  );
}
