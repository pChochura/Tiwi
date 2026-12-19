import { languageCode } from '../../i18n/locale.js';
import { extractBysePlayback } from './byseExtractor.js';
import { diag } from '../../telemetry/telemetry.js';

const CACHE_TTL_MS = 5 * 60 * 1000;
const ERROR_CACHE_TTL_MS = 5 * 1000;
const MAX_CACHE_SIZE = 100;
const SESSION_PREFIX = 'tiwi_stream_cache_v2_';

const memoryCache = new Map();
const inFlightControllers = new Map();
const subscribers = new Map();
let generation = 0;

export function getIsStreamApiConfigured() {
  return Boolean(
    (typeof window !== 'undefined' && window.__ENV__ && window.__ENV__.VITE_STREAM_API_CONFIGURED) ||
    (typeof import.meta !== 'undefined' && import.meta.env && import.meta.env.VITE_STREAM_API_CONFIGURED) ||
    false
  );
}

export let isStreamApiConfigured = getIsStreamApiConfigured();

export function linkKey(tmdbId, season = null, episode = null) {
  const lang = typeof languageCode === 'function' ? languageCode() : '';
  const base = season !== null && season !== undefined && episode !== null && episode !== undefined
    ? `show:${tmdbId}:${season}:${episode}`
    : `movie:${tmdbId}`;
  return lang ? `${base}:${lang}` : base;
}

export function wakeUpStreamApi() {
  if (!getIsStreamApiConfigured()) return;
  fetch('/api/stream?health=1').catch(() => {});
}

export function toExtractedVideo(stream) {
  if (!stream || typeof stream.url !== 'string' || !/^https?:\/\//i.test(stream.url)) {
    return null;
  }
  const subtitles = (Array.isArray(stream.subtitles) ? stream.subtitles : [])
    .filter((sub) => sub && typeof sub.url === 'string' && /^https?:\/\//i.test(sub.url))
    .map((sub) => ({
      url: sub.url,
      label: sub.label || sub.lang || '',
      language: sub.lang || '',
    }));

  const providerLower = (stream.provider || '').toLowerCase();
  const rawNameLower = (stream.name || '').toLowerCase();
  let serverName = stream.name || stream.provider || '';
  if (providerLower === 'febbox fid' || rawNameLower.startsWith('febbox fid') || rawNameLower.includes('febbox fid')) {
    serverName = 'Febbox FID';
  } else if (providerLower === 'febbox direct' || rawNameLower.startsWith('febbox direct')) {
    serverName = 'Febbox Direct';
  }
  const resolvedFilename =
    stream.filename && stream.filename.trim()
      ? stream.filename.trim()
      : stream.title && stream.title.includes('\n')
      ? stream.title.split('\n')[1].trim()
      : stream.title && stream.title.trim()
      ? stream.title.trim()
      : '';

  let detectedVersion = '';
  const titleLower = (stream.title || '').toLowerCase();
  const nameLower = (stream.name || '').toLowerCase();
  if (titleLower.includes('dubbing') || titleLower.includes('dub') || nameLower.includes('dub')) {
    detectedVersion = 'Dubbing';
  } else if (titleLower.includes('lektor') || titleLower.includes('lek') || nameLower.includes('lektor')) {
    detectedVersion = 'Lektor';
  } else if (titleLower.includes('napisy') || nameLower.includes('napisy')) {
    detectedVersion = 'Napisy';
  } else if (providerLower === 'polish' || nameLower.includes('polish') || titleLower.includes('[pl')) {
    detectedVersion = 'PL';
  }

  return {
    url: stream.url,
    serverName: serverName || 'Stream API',
    filename: resolvedFilename,
    version: detectedVersion,
    sourceWebsite: 'stream_api',
    quality: stream.quality || '',
    headers: stream.headers && typeof stream.headers === 'object' ? stream.headers : {},
    subtitles,
    // Identity for broken-stream reports: the API's own provider and url, never the extracted media URL.
    reportProvider: typeof stream.provider === 'string' ? stream.provider : '',
    reportUrl: stream.url,
  };
}

export async function resolveExtractedVideo(stream, extract = extractBysePlayback) {
  const video = toExtractedVideo(stream);
  if (!video) return null;
  if (stream.byseEmbed == null) return video;
  const embedUrl = stream?.byseEmbed?.url;
  if (typeof embedUrl !== 'string' || !/^https?:\/\//i.test(embedUrl)) {
    diag.w('[Stream API] Skipping Byse stream with invalid embed URL');
    return null;
  }
  try {
    const extracted = await extract(embedUrl);
    if (!extracted?.url || !/^https?:\/\//i.test(extracted.url) ||
        extracted.url === stream.url || extracted.url === embedUrl) {
      diag.w('[Stream API] Skipping Byse stream: local extraction did not produce a media URL');
      return null;
    }
    return {
      ...video,
      url: extracted.url,
      headers: extracted.headers && typeof extracted.headers === 'object' ? extracted.headers : video.headers,
      // Extracted in the browser: only the browser's network may fetch it. Extracted through the
      // server: only the server may (the CDN answers 404 to any other network).
      ...(extracted.viaServer ? { proxyOnly: true } : { directOnly: true }),
    };
  } catch (error) {
    diag.w('[Stream API] Local Byse extraction failed', error);
    return null;
  }
}

async function mapStreams(streams, extract) {
  return (await Promise.all((Array.isArray(streams) ? streams : []).map((stream) => resolveExtractedVideo(stream, extract))))
    .filter(Boolean);
}

function readDiskCache(key) {
  try {
    if (typeof window === 'undefined' || !window.sessionStorage) return null;
    const raw = window.sessionStorage.getItem(`${SESSION_PREFIX}${key}`);
    if (!raw) return null;
    const parsed = JSON.parse(raw);
    const now = Date.now();
    if (!parsed || !parsed.timestamp || now < parsed.timestamp || now - parsed.timestamp > CACHE_TTL_MS) {
      window.sessionStorage.removeItem(`${SESSION_PREFIX}${key}`);
      return null;
    }
    return parsed.response;
  } catch {
    return null;
  }
}

function writeDiskCache(key, response) {
  try {
    if (typeof window === 'undefined' || !window.sessionStorage) return;
    window.sessionStorage.setItem(
      `${SESSION_PREFIX}${key}`,
      JSON.stringify({ timestamp: Date.now(), response }),
    );
  } catch {
    // ignore storage quota errors
  }
}

function removeDiskCache(key) {
  try {
    if (typeof window !== 'undefined' && window.sessionStorage) {
      window.sessionStorage.removeItem(`${SESSION_PREFIX}${key}`);
    }
  } catch {
    // ignore
  }
}

export function getCachedLinks(key) {
  const entry = memoryCache.get(key);
  if (!entry) {
    const fromDisk = readDiskCache(key);
    if (fromDisk) {
      memoryCache.set(key, { timestamp: Date.now(), response: fromDisk });
      return fromDisk;
    }
    return null;
  }
  const ttl = entry.response.status === 'ERROR' ? ERROR_CACHE_TTL_MS : CACHE_TTL_MS;
  const now = Date.now();
  if ((now < entry.timestamp || now - entry.timestamp > ttl) && !inFlightControllers.has(key)) {
    memoryCache.delete(key);
    return null;
  }
  return entry.response;
}

function notifySubscribers(key, response) {
  const subs = subscribers.get(key);
  if (!subs) return;
  for (const cb of subs) {
    try {
      cb(response);
    } catch {
      // ignore subscriber errors
    }
  }
}

export function subscribeStreamKey(key, callback) {
  if (!subscribers.has(key)) subscribers.set(key, new Set());
  subscribers.get(key).add(callback);
  return () => {
    const set = subscribers.get(key);
    if (set) {
      set.delete(callback);
      if (set.size === 0) subscribers.delete(key);
    }
  };
}

function evictIfNeeded() {
  if (memoryCache.size < MAX_CACHE_SIZE) return;
  let oldestKey = null;
  let oldestTs = Infinity;
  for (const [k, v] of memoryCache.entries()) {
    if (!inFlightControllers.has(k) && v.timestamp < oldestTs) {
      oldestTs = v.timestamp;
      oldestKey = k;
    }
  }
  if (oldestKey) memoryCache.delete(oldestKey);
}

export function startExtraction({ tmdbId, isTvShow = false, season = null, episode = null, force = false }) {
  const key = linkKey(tmdbId, isTvShow ? season : null, isTvShow ? episode : null);
  if (!isStreamApiConfigured) {
    return { status: 'ERROR', links: [], message: 'STREAM_API_BASE_URL not configured' };
  }

  if (!force) {
    const existing = getCachedLinks(key);
    if (existing) return existing;
  } else {
    removeDiskCache(key);
    memoryCache.delete(key);
  }

  if (inFlightControllers.has(key)) {
    return memoryCache.get(key)?.response || { status: 'PENDING', links: [] };
  }

  evictIfNeeded();
  const reqGen = generation;
  const controller = new AbortController();
  inFlightControllers.set(key, controller);

  const pending = { status: 'PENDING', links: [] };
  memoryCache.set(key, { timestamp: Date.now(), response: pending });

  const lang = typeof languageCode === 'function' ? languageCode() : '';
  const langQuery = lang ? `&lang=${encodeURIComponent(lang)}` : '';
  const streamPath = isTvShow
    ? `series/${tmdbId}?season=${season}&episode=${episode}&stream=1${langQuery}`
    : `movie/${tmdbId}?stream=1${langQuery}`;
  const jsonPath = isTvShow
    ? `series/${tmdbId}?season=${season}&episode=${episode}${lang ? `?lang=${encodeURIComponent(lang)}` : ''}`
    : `movie/${tmdbId}${lang ? `?lang=${encodeURIComponent(lang)}` : ''}`;

  const sseEndpoint = `/api/stream?path=${encodeURIComponent(streamPath)}`;
  const fallbackEndpoint = `/api/stream?path=${encodeURIComponent(jsonPath)}`;

  (async () => {
    const links = [];
    const updatePartial = (nextLinks) => {
      if (reqGen !== generation) return;
      const resp = { status: 'PARTIAL', links: [...nextLinks] };
      memoryCache.set(key, { timestamp: Date.now(), response: resp });
      notifySubscribers(key, resp);
    };

    try {
      const res = await fetch(sseEndpoint, {
        headers: { Accept: 'text/event-stream' },
        signal: controller.signal,
      });
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const contentType = res.headers.get('content-type') || '';

      if (contentType.includes('application/json')) {
        const json = await res.json();
        const mapped = await mapStreams(json.streams);
        links.push(...mapped);
      } else if (res.body) {
        const reader = res.body.getReader();
        const decoder = new TextDecoder();
        let buffer = '';
        let eventName = '';
        let dataLines = [];
        let complete = false;

        const dispatchEvent = async () => {
          if (dataLines.length === 0) {
            eventName = '';
            return;
          }
          const payload = dataLines.join('\n');
          dataLines = [];
          const ev = eventName;
          eventName = '';
          try {
            const parsed = JSON.parse(payload);
            if ((ev === 'provider' || !ev) && Array.isArray(parsed.streams)) {
              if (parsed.success !== false) {
                const mapped = await mapStreams(parsed.streams);
                if (mapped.length > 0) {
                  links.push(...mapped);
                  updatePartial(links);
                }
              }
            } else if (ev === 'complete') {
              complete = true;
            } else if (ev === 'error') {
              throw new Error(parsed.error || 'Stream API error');
            }
          } catch (parseErr) {
            if (ev === 'error') throw parseErr;
          }
        };

        while (!complete) {
          const { done, value } = await reader.read();
          if (done) {
            if (buffer.trim()) {
              for (const rem of buffer.split(/\r?\n/)) {
                if (rem.startsWith('event:')) eventName = rem.slice(6).trim();
                else if (rem.startsWith('data:')) dataLines.push(rem.slice(5).trimStart());
              }
            }
            await dispatchEvent();
            break;
          }
          buffer += decoder.decode(value, { stream: true });
          const lines = buffer.split(/\r?\n/);
          buffer = lines.pop() ?? '';
          for (const line of lines) {
            if (line === '') {
              await dispatchEvent();
            } else if (!line.startsWith(':')) {
              if (line.startsWith('event:')) {
                eventName = line.slice(6).trim();
              } else if (line.startsWith('data:')) {
                dataLines.push(line.slice(5).trimStart());
              }
            }
          }
        }
      }

      if (reqGen !== generation) return;
      const finalResp = {
        status: links.length === 0 ? 'ERROR' : 'READY',
        links,
        message: links.length === 0 ? 'Stream API returned no streams' : null,
      };
      if (finalResp.status === 'READY') {
        writeDiskCache(key, finalResp);
      }
      memoryCache.set(key, { timestamp: Date.now(), response: finalResp });
      notifySubscribers(key, finalResp);
    } catch (err) {
      if (err?.name === 'AbortError' || reqGen !== generation) return;

      // Fallback to non-streaming JSON endpoint if SSE fails before yielding streams
      if (links.length === 0) {
        try {
          const fbRes = await fetch(fallbackEndpoint, { signal: controller.signal });
          if (fbRes.ok) {
            const json = await fbRes.json();
            const mapped = await mapStreams(json.streams);
            if (mapped.length > 0) {
              const fbResp = { status: 'READY', links: mapped, message: null };
              writeDiskCache(key, fbResp);
              memoryCache.set(key, { timestamp: Date.now(), response: fbResp });
              notifySubscribers(key, fbResp);
              return;
            }
          }
        } catch {
          // fall through to error
        }
      }

      const errResp = {
        status: 'ERROR',
        links,
        message: err?.message || 'Stream API failed',
      };
      memoryCache.set(key, { timestamp: Date.now(), response: errResp });
      notifySubscribers(key, errResp);
    } finally {
      inFlightControllers.delete(key);
    }
  })();

  return pending;
}

export function clearStreamCache() {
  generation++;
  for (const ctrl of inFlightControllers.values()) {
    ctrl.abort();
  }
  inFlightControllers.clear();
  memoryCache.clear();
  try {
    if (typeof window !== 'undefined' && window.sessionStorage) {
      const toRemove = [];
      for (let i = 0; i < window.sessionStorage.length; i++) {
        const k = window.sessionStorage.key(i);
        if (k && k.startsWith(SESSION_PREFIX)) toRemove.push(k);
      }
      for (const k of toRemove) window.sessionStorage.removeItem(k);
    }
  } catch {
    // ignore
  }
}

// Drops a disabled provider's streams from the caches without disturbing requests in flight.
export function dropProviderFromCache(provider) {
  for (const entry of memoryCache.values()) {
    const links = entry.response?.links;
    if (Array.isArray(links)) {
      entry.response = { ...entry.response, links: links.filter((l) => l.reportProvider !== provider) };
    }
  }
  try {
    if (typeof window !== 'undefined' && window.sessionStorage) {
      const toRemove = [];
      for (let i = 0; i < window.sessionStorage.length; i++) {
        const k = window.sessionStorage.key(i);
        if (k && k.startsWith(SESSION_PREFIX)) toRemove.push(k);
      }
      for (const k of toRemove) window.sessionStorage.removeItem(k);
    }
  } catch {
    // ignore
  }
}
