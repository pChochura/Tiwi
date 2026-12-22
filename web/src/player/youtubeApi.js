const API_URL = 'https://www.youtube.com/iframe_api';

let pending = null;

/** Loads the YouTube IFrame Player API once; resolves to `window.YT`. A failed load can be retried. */
export function loadYoutubeApi() {
  if (window.YT?.Player) return Promise.resolve(window.YT);
  if (!pending) {
    pending = new Promise((resolve, reject) => {
      const script = document.createElement('script');
      window.onYouTubeIframeAPIReady = () => resolve(window.YT);
      script.src = API_URL;
      script.onerror = () => {
        script.remove();
        pending = null;
        reject(new Error('YouTube API failed to load'));
      };
      document.head.appendChild(script);
    });
  }
  return pending;
}
