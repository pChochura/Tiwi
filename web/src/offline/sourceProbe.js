import { isEmbedUrl } from '../data/api/videoUrlResolver.js';
import { parseContentRange } from './chunkPlanner.js';

export const ProbeState = {
  CHECKING: 'checking',
  OK: 'ok',
  UNSUPPORTED: 'unsupported',
};

export function isHlsSourceUrl(rawUrl) {
  const lower = String(rawUrl || '').toLowerCase();
  return lower.includes('.m3u8') || lower.includes('m3u8-proxy') || lower.includes('/hls/') || lower.includes('/hls2/');
}

/** Proxied URL for a download request; `download=1` makes the server apply the download limits. */
export function buildDownloadUrl(rawUrl, headers = {}) {
  let url = `/api/proxy?url=${encodeURIComponent(rawUrl)}`;
  if (headers && Object.keys(headers).length > 0) {
    url += `&headers=${encodeURIComponent(JSON.stringify(headers))}`;
  }
  return `${url}&download=1`;
}

/** Turns the answer to a `Range: bytes=0-0` request into what the engine needs to know. */
export function mapProbeResponse(status, getHeader, rawUrl = '') {
  const contentType = String(getHeader('Content-Type') || '').toLowerCase();
  if (status === 429) return { ok: false, reason: 'rate_limited', retryable: true };
  if (status === 403 && getHeader('X-Download-Error') === 'disabled') return { ok: false, reason: 'disabled' };
  if (status < 200 || status >= 300) return { ok: false, reason: 'unreachable', status };
  if (contentType.includes('mpegurl') || isHlsSourceUrl(getHeader('X-Final-Url') || rawUrl)) {
    return { ok: true, protocol: 'hls', totalBytes: 0, acceptsRanges: false, mime: 'application/vnd.apple.mpegurl' };
  }
  if (contentType.includes('text/html') || contentType.includes('application/json')) {
    return { ok: false, reason: 'not_media' };
  }
  if (status === 206) {
    const range = parseContentRange(getHeader('Content-Range'));
    if (range?.total > 0) {
      return { ok: true, protocol: 'file', totalBytes: range.total, acceptsRanges: true, mime: contentType, etag: getHeader('ETag') || '' };
    }
  }
  const length = Number(getHeader('Content-Length')) || 0;
  return { ok: true, protocol: 'file', totalBytes: length, acceptsRanges: false, mime: contentType };
}

/**
 * Checks that a source can be saved: reachable through the proxy (or, for sources the player
 * only plays directly, through CORS), real media, and how big it is.
 */
export async function probeSource(source, { signal, fetchImpl = fetch } = {}) {
  if (!source?.url) return { ok: false, reason: 'not_media' };
  if (isEmbedUrl(source.url)) return { ok: false, reason: 'streaming_only' };

  const attempts = source.directOnly
    ? [{ url: source.url, direct: true }]
    : [{ url: buildDownloadUrl(source.url, source.headers), direct: false }];

  for (const attempt of attempts) {
    let res;
    try {
      res = await fetchImpl(attempt.url, {
        headers: { Range: 'bytes=0-0' },
        signal,
        credentials: attempt.direct ? 'omit' : 'same-origin',
        mode: attempt.direct ? 'cors' : 'same-origin',
      });
    } catch (error) {
      if (error?.name === 'AbortError') throw error;
      return { ok: false, reason: attempt.direct ? 'streaming_only' : 'unreachable' };
    }
    try {
      res.body?.cancel?.();
    } catch {
      // nothing to release
    }
    const result = mapProbeResponse(res.status, (h) => res.headers.get(h), source.url);
    if (result.ok) return { ...result, downloadUrl: attempt.url, direct: attempt.direct };
    if (!attempt.direct || result.reason !== 'unreachable') return result;
  }
  return { ok: false, reason: 'unreachable' };
}
