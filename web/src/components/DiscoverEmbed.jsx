import React, { useEffect, useRef, useState } from 'react';
import { loadYoutubeApi } from '../player/youtubeApi.js';
import { useStableCallback } from '../hooks/useStableCallback.js';

/** A pause this soon after unmuting comes from the browser refusing sound, not from the user. */
const SOUND_BLOCK_WINDOW_MS = 1500;
/** How long YouTube shows its title and logo over the video after every start, resume and rewind. */
const OVERLAY_MS = 4300;
/** A trailer waiting for its page plays on, as a pause brings the overlay back, but hardly advances. */
const WAITING_RATE = 0.25;

/**
 * The trailer of a feed page in YouTube's own player, for videos the server cannot get. It is hidden
 * while YouTube's overlay is on it, so the next page's player starts before the page is `active`.
 * Starts muted, since browsers only autoplay muted videos, and gets its sound when it is shown. It
 * takes no touches, so swipes and taps reach the page. The callbacks are those of DiscoverVideo.
 */
export default function DiscoverEmbed({ youtubeId, portrait, active, paused, muted, onSoundBlocked, onAutoplayBlocked, onFailed }) {
  const wrapRef = useRef(null);
  const playerRef = useRef(null);
  const unmutedAt = useRef(0);
  const overlayTimer = useRef(null);
  const [clean, setClean] = useState(false);

  const coverOverlay = () => {
    clearTimeout(overlayTimer.current);
    overlayTimer.current = null;
    setClean(false);
  };

  const audible = active && clean && !muted;
  const applySound = (player) => {
    if (!audible) {
      player.mute();
    } else if (player.isMuted()) {
      unmutedAt.current = Date.now();
      player.unMute();
    }
  };

  const handleReady = useStableCallback(({ target }) => {
    playerRef.current = target;
    target.getIframe().tabIndex = -1;
    target.setPlaybackRate(active ? 1 : WAITING_RATE);
    if (!paused) target.playVideo();
  });
  const handleState = useStableCallback(({ target, data }) => {
    const { PLAYING, PAUSED, ENDED } = window.YT.PlayerState;
    if (data === PLAYING) {
      if (paused) {
        target.pauseVideo();
        return;
      }
      if (!clean && !overlayTimer.current) overlayTimer.current = setTimeout(() => setClean(true), OVERLAY_MS);
    } else if (data === ENDED) {
      coverOverlay();
      target.seekTo(0);
      target.playVideo();
    } else if (data === PAUSED) {
      coverOverlay();
      if (!paused && Date.now() - unmutedAt.current < SOUND_BLOCK_WINDOW_MS) {
        unmutedAt.current = 0;
        target.mute();
        target.playVideo();
        onSoundBlocked();
      }
    }
  });
  const handleAutoplayBlocked = useStableCallback(() => {
    if (active) onAutoplayBlocked();
  });
  const handleFailed = useStableCallback(() => onFailed());

  useEffect(() => {
    let disposed = false;
    let created = null;
    const wrap = wrapRef.current;
    const unlessDisposed = (handler) => (event) => {
      if (!disposed) handler(event);
    };
    loadYoutubeApi().then(
      unlessDisposed((YT) => {
        const host = document.createElement('div');
        wrap.appendChild(host);
        created = new YT.Player(host, {
          host: 'https://www.youtube-nocookie.com',
          width: '100%',
          height: '100%',
          videoId: youtubeId,
          playerVars: {
            autoplay: 1,
            mute: 1,
            controls: 0,
            disablekb: 1,
            fs: 0,
            playsinline: 1,
            rel: 0,
            iv_load_policy: 3,
            origin: window.location.origin,
          },
          events: {
            onReady: unlessDisposed(handleReady),
            onStateChange: unlessDisposed(handleState),
            onAutoplayBlocked: unlessDisposed(handleAutoplayBlocked),
            onError: unlessDisposed(handleFailed),
          },
        });
      }),
      unlessDisposed(handleFailed),
    );
    return () => {
      disposed = true;
      coverOverlay();
      playerRef.current = null;
      created?.destroy();
      wrap.replaceChildren();
    };
  }, [youtubeId, handleReady, handleState, handleAutoplayBlocked, handleFailed]);

  useEffect(() => {
    const player = playerRef.current;
    if (!player) return;
    player.setPlaybackRate(active ? 1 : WAITING_RATE);
    if (paused) player.pauseVideo();
    else player.playVideo();
  }, [active, paused]);

  useEffect(() => {
    if (playerRef.current) applySound(playerRef.current);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [audible]);

  return (
    <>
      <div
        ref={wrapRef}
        className={`discover-embed ${portrait ? 'discover-embed--portrait' : ''} ${clean ? 'discover-embed--ready' : ''}`}
        aria-hidden="true"
      />
      {active && !clean && !paused && <span className="discover-slide__loading spinner" />}
    </>
  );
}
