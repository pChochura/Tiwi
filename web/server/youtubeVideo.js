import { loadServerConfig } from './env.js';

// YouTube videos through TMDB-Embed-API, whose /api/youtube/extract runs NewPipe Extractor, the
// library the Android app uses. YouTube ties stream links to the address that asked for them, so
// that server also relays the streams.

/** The server extracts again when YouTube hands out bad links, which takes a while. */
const TIMEOUT_MS = 50_000;
/** Short, because stream links end when the other server restarts; it caches the extraction itself. */
const CACHE_TTL_MS = 10 * 60 * 1000;
const MAX_CACHED = 200;
const MIN_HEIGHT = 360;

/** Video id -> { promise, expiresAt } */
const cache = new Map();

function apiFetch(path, init = {}) {
  const { streamApiBaseUrl, streamApiKey } = loadServerConfig(process.cwd());
  if (!streamApiBaseUrl) throw new Error('STREAM_API_BASE_URL is not configured');
  return fetch(`${streamApiBaseUrl}${path}`, {
    ...init,
    headers: { ...init.headers, ...(streamApiKey ? { 'X-Api-Key': streamApiKey } : {}) },
  });
}

/** Dubbed videos come with a sound per language; the original one comes first. */
const isDubbed = (audio) => Boolean(audio.trackType) && audio.trackType !== 'ORIGINAL';

async function extract(videoId) {
  const res = await apiFetch(`/api/youtube/extract?id=${videoId}`, { signal: AbortSignal.timeout(TIMEOUT_MS) });
  const data = await res.json().catch(() => ({}));
  if (data.error === 'VIDEO_UNAVAILABLE') return null;
  if (!res.ok || !data.success) throw new Error(`YouTube extraction answered ${res.status} ${data.error || ''} ${data.message || ''}`);
  // H.264 and AAC play in every browser
  const videos = data.video.filter((v) => /^avc1/.test(v.codec) && v.width && v.height);
  if (!videos.length) return null;
  const [audio] = data.audio
    .filter((a) => /^mp4a/.test(a.codec))
    .sort((a, b) => isDubbed(a) - isDubbed(b) || (b.bitrate || 0) - (a.bitrate || 0));
  return { videoId, durationMs: data.durationMs, portrait: videos[0].height > videos[0].width, videos, audio: audio || null };
}

/** The video's streams (`{ videoId, durationMs, portrait, videos, audio }`), or null when it cannot be played. */
export function getVideo(videoId) {
  const cached = cache.get(videoId);
  if (cached && cached.expiresAt > Date.now()) return cached.promise;
  const entry = { expiresAt: Date.now() + CACHE_TTL_MS, promise: extract(videoId) };
  entry.promise.catch(() => {
    if (cache.get(videoId) === entry) cache.delete(videoId);
  });
  cache.delete(videoId);
  cache.set(videoId, entry);
  if (cache.size > MAX_CACHED) cache.delete(cache.keys().next().value);
  return entry.promise;
}

/** The short side, so a portrait 720x1280 video counts as 720p too. */
const heightOf = (stream) => Math.min(stream.width, stream.height);

/** The best stream up to `maxHeight`, else the smallest above it. */
export function pickStream(streams, maxHeight) {
  const sorted = [...streams].sort((a, b) => heightOf(b) - heightOf(a));
  return (
    sorted.find((s) => heightOf(s) <= maxHeight && heightOf(s) >= MIN_HEIGHT) ||
    sorted.filter((s) => heightOf(s) > maxHeight).pop() ||
    sorted[0] ||
    null
  );
}

/**
 * Requests the picture (up to `maxHeight`) or the sound of a video. Null when there is none. A
 * refused link is asked for once more, as it may be from before the other server restarted.
 */
export async function fetchStream(videoId, { sound, maxHeight, range, signal }) {
  for (let attempt = 0; ; attempt += 1) {
    const video = await getVideo(videoId);
    const stream = video && (sound ? video.audio : pickStream(video.videos, maxHeight));
    if (!stream) return null;
    const { pathname, search } = new URL(stream.url);
    const res = await apiFetch(pathname + search, { headers: range ? { Range: range } : {}, signal });
    if (res.status !== 403 || attempt > 0) return res;
    await res.body?.cancel();
    cache.delete(videoId);
  }
}
