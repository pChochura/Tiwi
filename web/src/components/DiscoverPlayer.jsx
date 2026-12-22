import React, { useEffect, useRef, useState } from 'react';
import { loadYoutubeApi } from '../player/youtubeApi.js';

/** A pause this soon after unmuting comes from the browser refusing sound, not from the user. */
const SOUND_BLOCK_WINDOW_MS = 1500;

/**
 * The one YouTube player of the trailer feed. It stays mounted and switches videos: browsers tie
 * the permission to play with sound to the player the user unmuted. Every player starts muted,
 * since browsers only autoplay muted videos, and is unmuted once it plays. The iframe takes no
 * touches, so swipes over the video scroll the feed.
 *
 * `onSoundBlocked`: the browser refused sound, the trailer goes on muted. `onAutoplayBlocked`: it
 * refused to play at all until the user taps. `onFailed`: the video cannot be played here.
 */
export default function DiscoverPlayer({
  videoId,
  muted,
  paused,
  onSoundBlocked,
  onAutoplayBlocked,
  onFailed,
}) {
  const wrapRef = useRef(null);
  const playerRef = useRef(null);
  const unmutedAt = useRef(0);
  // The video whose picture is on screen; until then the title's image shows through.
  const [visibleId, setVisibleId] = useState(null);
  const latest = useRef(null);
  latest.current = { videoId, muted, paused, onSoundBlocked, onAutoplayBlocked, onFailed };

  const unmute = (player) => {
    unmutedAt.current = Date.now();
    player.unMute();
  };

  useEffect(() => {
    let disposed = false;
    let created = null;
    const wrap = wrapRef.current;
    loadYoutubeApi()
      .then((YT) => {
        if (disposed) return;
        const host = document.createElement('div');
        wrap.appendChild(host);
        const initialId = latest.current.videoId;
        created = new YT.Player(host, {
          host: 'https://www.youtube-nocookie.com',
          width: '100%',
          height: '100%',
          videoId: initialId,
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
            onReady: ({ target }) => {
              if (disposed) return;
              playerRef.current = target;
              target.getIframe().tabIndex = -1;
              // The user may have swiped on while the player was starting.
              if (latest.current.videoId !== initialId) target.loadVideoById(latest.current.videoId);
              else if (!latest.current.paused) target.playVideo();
            },
            onStateChange: ({ target, data }) => {
              if (disposed) return;
              const now = latest.current;
              if (data === YT.PlayerState.PLAYING) {
                // A late event of the previous video must not uncover the new one.
                if (!target.getVideoUrl().includes(now.videoId)) return;
                if (now.paused || document.hidden) {
                  target.pauseVideo();
                  return;
                }
                setVisibleId(now.videoId);
                if (!now.muted && target.isMuted()) unmute(target);
              } else if (data === YT.PlayerState.ENDED) {
                target.seekTo(0);
                target.playVideo();
              } else if (
                data === YT.PlayerState.PAUSED &&
                !now.paused &&
                !document.hidden &&
                Date.now() - unmutedAt.current < SOUND_BLOCK_WINDOW_MS
              ) {
                unmutedAt.current = 0;
                target.mute();
                target.playVideo();
                now.onSoundBlocked();
              }
            },
            onAutoplayBlocked: () => !disposed && latest.current.onAutoplayBlocked(),
            onError: () => !disposed && latest.current.onFailed(latest.current.videoId),
          },
        });
      })
      .catch(() => !disposed && latest.current.onFailed(latest.current.videoId));

    const onVisibility = () => {
      if (document.hidden) playerRef.current?.pauseVideo();
      else if (!latest.current.paused) playerRef.current?.playVideo();
    };
    document.addEventListener('visibilitychange', onVisibility);
    return () => {
      disposed = true;
      document.removeEventListener('visibilitychange', onVisibility);
      playerRef.current = null;
      created?.destroy();
      wrap.replaceChildren();
    };
  }, []);

  useEffect(() => {
    playerRef.current?.loadVideoById(videoId);
  }, [videoId]);

  useEffect(() => {
    if (paused) playerRef.current?.pauseVideo();
    else playerRef.current?.playVideo();
  }, [paused]);

  useEffect(() => {
    const player = playerRef.current;
    if (!player) return;
    if (muted) player.mute();
    else unmute(player);
  }, [muted]);

  return (
    <div
      ref={wrapRef}
      className={`discover-player ${visibleId === videoId ? 'discover-player--visible' : ''}`}
      aria-hidden="true"
    />
  );
}
