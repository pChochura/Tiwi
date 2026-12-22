import React, { useEffect, useRef, useState } from 'react';
import { loadYoutubeApi } from '../player/youtubeApi.js';
import { useStableCallback } from '../hooks/useStableCallback.js';

/** A pause this soon after unmuting comes from the browser refusing sound, not from the user. */
const SOUND_BLOCK_WINDOW_MS = 1500;

/**
 * The trailer of the current feed page in YouTube's own player, for videos the server cannot get.
 * Starts muted, since browsers only autoplay muted videos, and is unmuted once it plays. It takes no
 * touches, so swipes and taps reach the page. The callbacks are those of DiscoverVideo.
 */
export default function DiscoverEmbed({ youtubeId, portrait, paused, muted, onSoundBlocked, onAutoplayBlocked, onFailed }) {
  const wrapRef = useRef(null);
  const playerRef = useRef(null);
  const unmutedAt = useRef(0);
  const [ready, setReady] = useState(false);

  const applySound = (player) => {
    if (muted) {
      player.mute();
    } else if (player.isMuted()) {
      unmutedAt.current = Date.now();
      player.unMute();
    }
  };

  const handleReady = useStableCallback(({ target }) => {
    playerRef.current = target;
    target.getIframe().tabIndex = -1;
    if (!paused) target.playVideo();
  });
  const handleState = useStableCallback(({ target, data }) => {
    const { PLAYING, PAUSED, ENDED } = window.YT.PlayerState;
    if (data === PLAYING) {
      if (paused) {
        target.pauseVideo();
        return;
      }
      setReady(true);
      applySound(target);
    } else if (data === ENDED) {
      target.seekTo(0);
      target.playVideo();
    } else if (data === PAUSED && !paused && Date.now() - unmutedAt.current < SOUND_BLOCK_WINDOW_MS) {
      unmutedAt.current = 0;
      target.mute();
      target.playVideo();
      onSoundBlocked();
    }
  });
  const handleAutoplayBlocked = useStableCallback(() => onAutoplayBlocked());
  const handleFailed = useStableCallback(() => onFailed());

  useEffect(() => {
    let disposed = false;
    let created = null;
    const wrap = wrapRef.current;
    const unlessDisposed = (handler) => (event) => {
      if (!disposed) handler(event);
    };
    setReady(false);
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
      playerRef.current = null;
      created?.destroy();
      wrap.replaceChildren();
    };
  }, [youtubeId, handleReady, handleState, handleAutoplayBlocked, handleFailed]);

  useEffect(() => {
    if (paused) playerRef.current?.pauseVideo();
    else playerRef.current?.playVideo();
  }, [paused]);

  useEffect(() => {
    if (playerRef.current) applySound(playerRef.current);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [muted]);

  return (
    <>
      <div
        ref={wrapRef}
        className={`discover-embed ${portrait ? 'discover-embed--portrait' : ''} ${ready ? 'discover-embed--ready' : ''}`}
        aria-hidden="true"
      />
      {!ready && !paused && <span className="discover-slide__loading spinner" />}
    </>
  );
}
