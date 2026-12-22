import React, { useEffect, useRef, useState } from 'react';
import { followWithSound } from '../player/trailerSound.js';

/**
 * The trailer of one feed page. The picture is always muted, which every browser may autoplay; the
 * sound is a separate stream (YouTube serves them apart) in the feed's one `audioRef` element, so
 * the permission to play sound, once given by a tap, holds for all pages.
 *
 * `onSoundBlocked`: the browser refused sound. `onAutoplayBlocked`: it refused to play at all until
 * the user taps. `onFailed`: the video cannot be played.
 */
export default function DiscoverVideo({
  trailer,
  active,
  paused,
  muted,
  audioRef,
  onSoundBlocked,
  onAutoplayBlocked,
  onFailed,
}) {
  const videoRef = useRef(null);
  const progressRef = useRef(null);
  const [ready, setReady] = useState(false);
  const [waiting, setWaiting] = useState(false);
  const playing = active && !paused;

  useEffect(() => {
    const video = videoRef.current;
    if (!playing) {
      video.pause();
      return;
    }
    video.play().catch((err) => {
      if (err.name === 'NotAllowedError') onAutoplayBlocked();
    });
  }, [playing, onAutoplayBlocked]);

  // Coming back to a page starts its trailer over
  useEffect(() => {
    if (!active && videoRef.current.currentTime > 0) videoRef.current.currentTime = 0;
  }, [active]);

  const { audioUrl } = trailer;
  useEffect(() => {
    if (!active || muted || !audioUrl) return undefined;
    return followWithSound(videoRef.current, audioRef.current, audioUrl, onSoundBlocked);
  }, [active, muted, audioUrl, audioRef, onSoundBlocked]);

  const showProgress = () => {
    const { currentTime, duration } = videoRef.current;
    if (duration) progressRef.current.style.transform = `scaleX(${currentTime / duration})`;
  };

  return (
    <>
      <video
        ref={videoRef}
        className={`discover-video ${trailer.portrait ? 'discover-video--portrait' : ''} ${ready ? 'discover-video--ready' : ''}`}
        src={trailer.videoUrl}
        muted
        loop
        playsInline
        disablePictureInPicture
        preload="auto"
        tabIndex={-1}
        aria-hidden="true"
        onLoadedData={() => setReady(true)}
        onWaiting={() => setWaiting(true)}
        onPlaying={() => setWaiting(false)}
        onTimeUpdate={showProgress}
        onError={onFailed}
      />
      {playing && (!ready || waiting) && <span className="discover-slide__loading spinner" />}
      <div className="discover-slide__progress" aria-hidden="true">
        <div ref={progressRef} />
      </div>
    </>
  );
}
