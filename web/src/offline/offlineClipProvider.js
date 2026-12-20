import { synthesizeEdgeTtsOverHttp } from '../player/lektor/edgeLektorPlayback.js';
import { LEKTOR_CACHE_NAME, clipKey, clipUrl } from './lektorPlan.js';

/** Parses a stored clip into what the Lektor player expects from a synthesis call. */
export async function clipResultFromResponse(response) {
  const start = response.headers.get('X-Speech-Start-Ms');
  const end = response.headers.get('X-Speech-End-Ms');
  const startMs = start !== null ? Number.parseInt(start, 10) : null;
  const endMs = end !== null ? Number.parseInt(end, 10) : null;
  return {
    audioBytes: new Uint8Array(await response.arrayBuffer()),
    mimeType: response.headers.get('Content-Type') || 'audio/mpeg',
    speechStartMs: Number.isFinite(startMs) ? startMs : null,
    speechEndMs: Number.isFinite(endMs) ? endMs : null,
  };
}

/**
 * `synthesize` for the Lektor player of a downloaded title: answers from the voice-over pack and,
 * only when online, falls back to the network for a line the pack does not have.
 */
export function createOfflineSynthesize({
  downloadId,
  isOnline,
  openCache = () => caches.open(LEKTOR_CACHE_NAME),
  fallback = synthesizeEdgeTtsOverHttp,
  // Voice settings the pack was rendered with; used when the player asks with other settings
  getPackOptions = () => null,
}) {
  let cachePromise = null;
  return async function synthesize(params) {
    cachePromise = cachePromise || openCache();
    const cache = await cachePromise;
    const key = clipKey(params.text, params);
    const hit = await cache.match(clipUrl(downloadId, params.voiceName, key));
    if (hit) return clipResultFromResponse(hit);
    const pack = getPackOptions();
    if (pack?.voiceName) {
      const packHit = await cache.match(clipUrl(downloadId, pack.voiceName, clipKey(params.text, pack)));
      if (packHit) return clipResultFromResponse(packHit);
    }
    if (isOnline()) return fallback(params);
    const error = new Error('Line not in the offline voice-over');
    error.name = 'OfflineClipMissing';
    throw error;
  };
}
