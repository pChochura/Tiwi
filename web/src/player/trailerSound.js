/** The sound follows the picture; closer than this it is left alone, since moving it is audible. */
const MAX_DRIFT_SEC = 0.25;

/** Keeps `audio` playing `audioUrl` in step with `video`. Returns the function that stops it. */
export function followWithSound(video, audio, audioUrl, onBlocked) {
  if (audio.getAttribute('src') !== audioUrl) audio.src = audioUrl;
  const sync = () => {
    if (video.paused || video.seeking || video.readyState < HTMLMediaElement.HAVE_FUTURE_DATA) {
      audio.pause();
      return;
    }
    if (audio.seeking) return;
    // The sound may be slightly shorter than the picture
    if (audio.duration && video.currentTime >= audio.duration) return;
    if (Math.abs(audio.currentTime - video.currentTime) > MAX_DRIFT_SEC) {
      audio.currentTime = video.currentTime;
    }
    if (audio.paused) {
      audio.play().catch((err) => {
        if (err.name === 'NotAllowedError') onBlocked();
      });
    }
  };
  const events = ['playing', 'pause', 'waiting', 'seeking', 'seeked', 'timeupdate'];
  events.forEach((name) => video.addEventListener(name, sync));
  sync();
  return () => {
    events.forEach((name) => video.removeEventListener(name, sync));
    audio.pause();
  };
}
