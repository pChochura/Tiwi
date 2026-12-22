import { Readable } from 'node:stream';
import { pipeline } from 'node:stream/promises';
import { sendJson } from './env.js';
import { resolveTrailer } from './youtubeTrailer.js';
import { fetchStream, getVideo } from './youtubeVideo.js';

const CACHE_TTL_MS = 3 * 60 * 60 * 1000;
/** Titles without a trailer, or without its streams, are looked up again sooner. */
const MISS_TTL_MS = 10 * 60 * 1000;
const MAX_CACHED = 500;

/** Enough for a phone, where the feed is. */
const FEED_HEIGHT = 720;
const FULLSCREEN_HEIGHT = 1080;
const VIDEO_ID = /^[\w-]{11}$/;
const RELAYED_HEADERS = ['content-type', 'content-length', 'content-range', 'accept-ranges'];

/** Lookup -> { promise, expiresAt }; also joins requests for a title being looked up. */
const cache = new Map();

function lookUp(title) {
  const key = JSON.stringify(title);
  const cached = cache.get(key);
  if (cached && cached.expiresAt > Date.now()) return cached.promise;
  const entry = { expiresAt: Date.now() + CACHE_TTL_MS, promise: resolveTrailer(title).then(describe) };
  entry.promise.then(
    (trailer) => {
      if (!trailer || trailer.embedOnly) entry.expiresAt = Date.now() + MISS_TTL_MS;
    },
    () => {
      if (cache.get(key) === entry) cache.delete(key);
    },
  );
  cache.delete(key);
  cache.set(key, entry);
  if (cache.size > MAX_CACHED) cache.delete(cache.keys().next().value);
  return entry.promise;
}

/** Only what is worth keeping: the stream links end sooner than the choice of the trailer. */
const describe = (video) =>
  video && { videoId: video.videoId, portrait: video.portrait, sound: Boolean(video.audio), embedOnly: Boolean(video.embedOnly) };

function sendTrailer(res, trailer, height) {
  if (!trailer) {
    sendJson(res, 404, { error: 'NOT_FOUND' });
    return;
  }
  const link = (play) => `/api/trailer?play=${play}&video_id=${trailer.videoId}&height=${height}`;
  sendJson(res, 200, {
    youtubeId: trailer.videoId,
    videoUrl: trailer.embedOnly ? null : link('video'),
    audioUrl: trailer.sound ? link('audio') : null,
    portrait: trailer.portrait,
  });
}

async function relayStream(req, res, videoId, params) {
  const abort = new AbortController();
  res.on('close', () => abort.abort());
  const upstream = await fetchStream(videoId, {
    sound: params.get('play') === 'audio',
    maxHeight: Number(params.get('height')) || FEED_HEIGHT,
    range: req.headers.range,
    signal: abort.signal,
  });
  if (!upstream) {
    sendJson(res, 404, { error: 'NOT_FOUND' });
    return;
  }
  if (!upstream.ok) {
    await upstream.body?.cancel();
    sendJson(res, upstream.status === 416 ? 416 : 502, { error: 'UPSTREAM_UNAVAILABLE' });
    return;
  }
  res.statusCode = upstream.status;
  for (const name of RELAYED_HEADERS) {
    const value = upstream.headers.get(name);
    if (value) res.setHeader(name, value);
  }
  res.setHeader('Cache-Control', 'private, max-age=3600');
  await pipeline(Readable.fromWeb(upstream.body), res);
}

/**
 * GET /api/trailer, answering with `{ youtubeId, videoUrl, audioUrl, portrait }`, sound apart from the
 * picture and no `videoUrl` when only YouTube's own player can play it:
 * - ?title_en&title_pl&year&tv&lang&video_id: the trailer of a title, for the feed
 * - ?video_id: that very video, for the fullscreen player
 * The links in the answer (?play=video|audio&video_id&height) lead back here for the streams.
 */
export async function handleTrailerRequest(req, res) {
  if (req.method !== 'GET') {
    sendJson(res, 405, { error: 'METHOD_NOT_ALLOWED' });
    return;
  }
  const url = new URL(req.originalUrl || req.url || '/', 'http://localhost');
  const text = (name) => (url.searchParams.get(name) || '').trim();
  const title = {
    titleEn: text('title_en') || null,
    titlePl: text('title_pl') || null,
    year: /^\d{4}$/.test(text('year')) ? Number(text('year')) : null,
    isTvShow: text('tv') === '1',
    language: text('lang') === 'pl' ? 'pl' : 'en',
    videoId: text('video_id') || null,
  };
  const hasTitle = Boolean(title.titleEn || title.titlePl);
  if (
    (!hasTitle && !title.videoId) ||
    [title.titleEn, title.titlePl].some((t) => t && t.length > 200) ||
    (title.videoId && !VIDEO_ID.test(title.videoId))
  ) {
    sendJson(res, 400, { error: 'BAD_REQUEST' });
    return;
  }
  try {
    if (url.searchParams.has('play')) {
      if (title.videoId) await relayStream(req, res, title.videoId, url.searchParams);
      else sendJson(res, 400, { error: 'BAD_REQUEST' });
    } else if (hasTitle) {
      sendTrailer(res, await lookUp(title), FEED_HEIGHT);
    } else {
      sendTrailer(res, describe(await getVideo(title.videoId)), FULLSCREEN_HEIGHT);
    }
  } catch (err) {
    if (res.headersSent || res.destroyed) {
      res.destroy(); // the viewer left, or the stream broke off
      return;
    }
    console.error('[Trailer] Lookup failed:', err.message);
    sendJson(res, 502, { error: 'UPSTREAM_UNAVAILABLE' });
  }
}
