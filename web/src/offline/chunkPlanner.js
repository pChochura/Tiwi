// Pure helpers for ranged downloads: chunk planning, resume points and HTTP header parsing.

export const DEFAULT_CHUNK_BYTES = 8 * 1024 * 1024;

/** Byte ranges still to fetch, as inclusive [start, end] pairs, starting at `from`. */
export function planChunks(totalBytes, from = 0, chunkBytes = DEFAULT_CHUNK_BYTES) {
  const chunks = [];
  if (!(totalBytes > 0) || !(chunkBytes > 0)) return chunks;
  for (let start = Math.max(0, from); start < totalBytes; start += chunkBytes) {
    chunks.push([start, Math.min(totalBytes, start + chunkBytes) - 1]);
  }
  return chunks;
}

/**
 * End of the gap-free prefix that is on disk. Chunks finish out of order, so only bytes before
 * the first missing one are safe to resume from.
 */
export function contiguousEnd(from, completed) {
  const sorted = [...completed].sort((a, b) => a[0] - b[0]);
  let end = from;
  for (const [s, e] of sorted) {
    if (s > end) break;
    end = Math.max(end, e + 1);
  }
  return end;
}

/** `Content-Range: bytes 0-0/12345` → { start, end, total } (total null when `*`). */
export function parseContentRange(value) {
  const m = /^\s*bytes\s+(\d+)-(\d+)\/(\d+|\*)\s*$/i.exec(String(value || ''));
  if (!m) return null;
  return { start: Number(m[1]), end: Number(m[2]), total: m[3] === '*' ? null : Number(m[3]) };
}

/** `Range: bytes=10-` / `bytes=10-20` / `bytes=-500` against a file size; null when unsatisfiable. */
export function parseRangeHeader(value, size) {
  const m = /^\s*bytes=(\d*)-(\d*)\s*$/i.exec(String(value || ''));
  if (!m || size <= 0) return null;
  let start;
  let end;
  if (m[1] === '' && m[2] === '') return null;
  if (m[1] === '') {
    const suffix = Number(m[2]);
    if (!(suffix > 0)) return null;
    start = Math.max(0, size - suffix);
    end = size - 1;
  } else {
    start = Number(m[1]);
    end = m[2] === '' ? size - 1 : Math.min(Number(m[2]), size - 1);
  }
  if (start > end || start >= size) return null;
  return { start, end };
}

/** Moving speed estimate over the last `windowMs`. */
export function createSpeedMeter({ windowMs = 8000, now = () => Date.now() } = {}) {
  const samples = [];
  return {
    add(bytes) {
      const t = now();
      samples.push([t, bytes]);
      while (samples.length > 1 && t - samples[0][0] > windowMs) samples.shift();
    },
    bytesPerSecond() {
      if (samples.length === 0) return 0;
      const t = now();
      const first = samples[0][0];
      const span = Math.max(1000, t - first);
      const bytes = samples.reduce((n, [, b]) => n + b, 0);
      return Math.round((bytes * 1000) / span);
    },
    reset() {
      samples.length = 0;
    },
  };
}

export function etaSeconds(remainingBytes, bytesPerSecond) {
  if (!(remainingBytes > 0) || !(bytesPerSecond > 0)) return null;
  return Math.ceil(remainingBytes / bytesPerSecond);
}

/** File extension (and so the playback MIME type) of a downloaded file. */
export function extensionFor(mime, url = '') {
  const m = String(mime || '').toLowerCase();
  if (m.includes('webm')) return 'webm';
  if (m.includes('matroska') || m.includes('mkv')) return 'mkv';
  if (m.includes('mp2t')) return 'ts';
  if (m.includes('mp4') || m.includes('quicktime')) return 'mp4';
  const path = String(url).split('?')[0].toLowerCase();
  const ext = /\.(mp4|m4v|webm|mkv|ts|mov)$/.exec(path)?.[1];
  if (ext === 'm4v' || ext === 'mov') return 'mp4';
  return ext || 'mp4';
}

export function mimeForExtension(ext) {
  switch (ext) {
    case 'webm':
      return 'video/webm';
    case 'mkv':
      return 'video/x-matroska';
    case 'ts':
      return 'video/mp2t';
    default:
      return 'video/mp4';
  }
}
