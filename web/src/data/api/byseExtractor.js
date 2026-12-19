import { diag } from '../../telemetry/telemetry.js';
const USER_AGENT = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36';
const CACHE_TTL_MS = 60 * 60 * 1000;
const MAX_CACHE_SIZE = 64;
const playbackCache = new Map();

function rotate(value, bits) {
  return ((value << bits) | (value >>> (32 - bits))) | 0;
}

function mix(state) {
  state[0] = (state[0] + state[1]) | 0;
  state[3] = rotate(state[3] ^ state[0], 16);
  state[2] = (state[2] + state[3]) | 0;
  state[1] = rotate(state[1] ^ state[2], 12);
  state[0] = (state[0] + state[1]) | 0;
  state[3] = rotate(state[3] ^ state[0], 8);
  state[2] = (state[2] + state[3]) | 0;
  state[1] = rotate(state[1] ^ state[2], 7);
}

function byseHash(input) {
  const state = new Int32Array([1779033703, 3144134277 | 0, 1013904242, 2773480762 | 0]);
  for (let i = 0; i < input.length; i++) {
    state[0] = (state[0] + (input.charCodeAt(i) & 255)) | 0;
    state[0] = rotate(state[0], 7);
    mix(state);
  }
  for (let i = 0; i < 8; i++) mix(state);

  const memory = new Int32Array(512);
  for (let i = 0; i < 512; i++) {
    mix(state);
    memory[i] = state[0] ^ state[2];
  }

  for (let round = 0; round < 2; round++) {
    for (let index = 0; index < 512; index++) {
      const address = memory[index] & 511;
      let value = rotate((memory[index] + memory[address]) | 0, 13);
      value = value ^ Math.imul(memory[(index + 1) & 511], 2654435761 | 0);
      memory[index] = value;
      state[0] = state[0] ^ value;
      mix(state);
    }
  }

  const result = new Int32Array(8);
  for (let index = 0; index < 8; index++) {
    mix(state);
    let value = state[0];
    for (let offset = 0; offset < 64; offset++) {
      const item = memory[index * 64 + offset];
      value = rotate((value + item) | 0, 5) ^ Math.imul(item, 2246822519 | 0);
    }
    result[index] = value ^ state[2];
  }
  return result;
}

function countLeadingZeros(hashArray) {
  let total = 0;
  for (let i = 0; i < hashArray.length; i++) {
    const word = hashArray[i];
    total += Math.clz32(word);
    if (word !== 0) break;
  }
  return total;
}

export function solveByseProofOfWork(nonce, difficulty, maxAttempts = 1000000) {
  if (!nonce || typeof nonce !== 'string' || nonce.length < 1 || nonce.length > 256) {
    throw new Error('Invalid Byse nonce');
  }
  for (let i = 0; i < nonce.length; i++) {
    if (nonce.charCodeAt(i) > 127) throw new Error('Nonce must be ASCII');
  }
  if (typeof difficulty !== 'number' || difficulty < 0 || difficulty > 24) {
    throw new Error('Invalid Byse difficulty');
  }
  if (maxAttempts <= 0) return null;

  for (let candidate = 0; candidate < maxAttempts; candidate++) {
    if (countLeadingZeros(byseHash(`${nonce}:${candidate}`)) >= difficulty) {
      return String(candidate);
    }
  }
  return null;
}

function decodeBase64(value) {
  let normalized = String(value).replace(/-/g, '+').replace(/_/g, '/');
  while (normalized.length % 4 !== 0) normalized += '=';
  if (typeof Buffer !== 'undefined') return new Uint8Array(Buffer.from(normalized, 'base64'));
  const binary = atob(normalized);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

export function extractVideoId(url) {
  if (!url || typeof url !== 'string') return null;
  const match = url.match(/\/(?:e|embed|d)\/([a-zA-Z0-9_-]+)/i);
  return match ? match[1] : null;
}

export async function decodeBysePlayback(payload) {
  if (!payload || typeof payload !== 'object') throw new Error('Invalid Byse payload');
  if (payload.algorithm !== 'AES-GCM' && payload.algorithm !== 'AES-256-GCM') {
    throw new Error('Unsupported Byse encryption');
  }
  const parts = payload.key_parts;
  if (!Array.isArray(parts) || parts.length < 1 || parts.length > 64) {
    throw new Error('Invalid Byse key parts');
  }

  const version = parseInt(payload.version, 10);
  const indices = !Number.isNaN(version) && version >= 1 && version <= 20 && version <= parts.length && (31 - version) <= parts.length
    ? [version - 1, 30 - version]
    : parts.map((_, index) => index);

  const keyParts = indices.map((index) => decodeBase64(parts[index]));
  const keyLength = keyParts.reduce((sum, part) => sum + part.length, 0);
  const key = new Uint8Array(keyLength);
  let offset = 0;
  for (const part of keyParts) {
    key.set(part, offset);
    offset += part.length;
  }
  if (payload.algorithm === 'AES-256-GCM' && key.length !== 32) {
    throw new Error(`Invalid Byse AES key length: ${key.length}`);
  }

  const iv = decodeBase64(payload.iv);
  if (iv.length !== 12) throw new Error('Invalid Byse IV');
  const ciphertextAndTag = decodeBase64(payload.payload);
  if (ciphertextAndTag.length < 16) throw new Error('Invalid Byse ciphertext');

  const cryptoKey = await crypto.subtle.importKey('raw', key, { name: 'AES-GCM' }, false, ['decrypt']);
  const clear = await crypto.subtle.decrypt({ name: 'AES-GCM', iv, tagLength: 128 }, cryptoKey, ciphertextAndTag);
  return JSON.parse(new TextDecoder().decode(clear));
}

function selectSource(decoded) {
  const sources = Array.isArray(decoded?.sources) ? decoded.sources : [];
  const valid = sources.filter((source) => source && typeof source.url === 'string' && source.url);
  const hls = valid.find((source) => source.url.includes('.m3u8') || (source.mime_type && source.mime_type.includes('mpegurl')));
  return (hls || valid[0])?.url || null;
}

function cachedPlayback(embedUrl, now) {
  const entry = playbackCache.get(embedUrl);
  if (!entry) return null;
  if (now < entry.timestamp || now - entry.timestamp > CACHE_TTL_MS) {
    playbackCache.delete(embedUrl);
    return null;
  }
  return entry.stream;
}

function storePlayback(embedUrl, stream, now) {
  if (playbackCache.size >= MAX_CACHE_SIZE) {
    const oldest = [...playbackCache.entries()].sort((a, b) => a[1].timestamp - b[1].timestamp)[0];
    if (oldest) playbackCache.delete(oldest[0]);
  }
  playbackCache.set(embedUrl, { stream, timestamp: now });
}

async function postJson(fetchImpl, url, headers, body, timeout) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeout);
  try {
    const response = await fetchImpl(url, {
      method: 'POST',
      headers,
      body: JSON.stringify(body),
      signal: controller.signal,
    });
    if (!response.ok) throw new Error(`Byse request returned HTTP ${response.status}`);
    return await response.json();
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Browsers cannot call Byse directly (its CORS preflight fails), so on the web
 * the POST goes through the same-origin /api/proxy, which sets Origin/Referer server-side.
 */
function proxiedFetch(url, init = {}) {
  const { 'Content-Type': contentType, ...rest } = init.headers || {};
  const origin = new URL(url).origin;
  const upstreamHeaders = { ...rest, 'Content-Type': contentType || 'application/json', Origin: origin, Referer: `${origin}/` };
  const proxyUrl = `/api/proxy?url=${encodeURIComponent(url)}&headers=${encodeURIComponent(JSON.stringify(upstreamHeaders))}`;
  return fetch(proxyUrl, { ...init, headers: { 'Content-Type': 'application/json' } });
}

function defaultFetch() {
  return typeof window !== 'undefined' && typeof window.location !== 'undefined' ? proxiedFetch : globalThis.fetch;
}

/**
 * Extract a direct media URL from a Byse embed page.
 * Returns null when the challenge, proof, or playback payload cannot be completed.
 */
export async function extractBysePlayback(embedUrl, options = {}) {
  if (!embedUrl || typeof embedUrl !== 'string') return null;
  const now = options.now || Date.now;
  const cached = cachedPlayback(embedUrl, now());
  if (cached) return cached;

  let parsed;
  try {
    parsed = new URL(embedUrl);
  } catch {
    return null;
  }
  const videoId = extractVideoId(embedUrl);
  if (!videoId) return null;

  const fetchImpl = options.fetchImpl || defaultFetch();
  // The CDN binds the media URL to the network that requested it: when the server asked for it
  // (through /api/proxy), the media has to be fetched through the server too.
  const viaServer = fetchImpl === proxiedFetch;
  const timeout = options.timeout ?? 12000;
  const origin = `${parsed.protocol}//${parsed.host}`;
  const endpoint = `${origin}/api/videos/${videoId}/embed`;
  const headers = {
    Accept: 'application/json',
    'Content-Type': 'application/json',
  };

  try {
    const challenge = await postJson(fetchImpl, `${endpoint}/captcha`, headers, {}, timeout);
    if (!challenge?.pow_nonce || typeof challenge.pow_difficulty !== 'number') return null;
    const solution = solveByseProofOfWork(challenge.pow_nonce, challenge.pow_difficulty);
    if (!solution) return null;

    const verified = await postJson(fetchImpl, `${endpoint}/captcha/verify`, headers, {
      pow_token: challenge.pow_token,
      solution,
    }, timeout);
    if (!verified || verified.status !== 'ok' || !verified.token) return null;

    const playbackResponse = await postJson(fetchImpl, `${endpoint}/playback`, {
      ...headers,
      'X-Captcha-Token': verified.token,
    }, {
      fingerprint: { token: '', viewer_id: '', device_id: '' },
    }, timeout);
    const decoded = await decodeBysePlayback(playbackResponse?.playback);
    const url = selectSource(decoded);
    if (!url) return null;

    const stream = {
      url,
      headers: {
        'User-Agent': USER_AGENT,
        Referer: `${origin}/`,
        Origin: origin,
      },
      viaServer,
    };
    storePlayback(embedUrl, stream, now());
    return stream;
  } catch (error) {
    diag.w('[Byse] Local extraction failed', error);
    return null;
  }
}
