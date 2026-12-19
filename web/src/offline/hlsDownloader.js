import { parseQualityResolution } from '../data/api/videoUrlResolver.js';
import { settingsStore } from '../data/local/settingsStore.js';
import { hasIndexedDb, idbGet, idbPut } from './db.js';
import { opfsNameFor } from './opfs.js';
import {
  isMasterPlaylist,
  parseMasterPlaylist,
  parseMediaPlaylist,
  pickAudioRendition,
  pickVariant,
  playlistDuration,
} from './hlsPlaylist.js';

export const HLS_INDEX_STORE = 'hlsIndex';
export const HLS_PARALLEL_SEGMENTS = 4;
const INDEX_SAVE_EVERY = 20;

/** Proxied playlist entries must carry the download flag so the server applies download limits. */
export function withDownloadFlag(url) {
  if (!String(url).includes('/api/proxy?') || /[?&]download=1/.test(url)) return url;
  return `${url}&download=1`;
}

function failure(code, message, status = 0) {
  const error = new Error(message);
  error.failure = { code, status, message };
  return error;
}

async function fetchText(url, signal, direct) {
  let res;
  try {
    res = await fetch(url, { signal, credentials: direct ? 'omit' : 'same-origin' });
  } catch (error) {
    if (error?.name === 'AbortError') throw error;
    throw failure('network', error?.message || 'Network error');
  }
  if (!res.ok) {
    const error = failure(res.headers.get('X-Download-Error') || '', `HTTP ${res.status}`, res.status);
    error.failure.retryAfterSec = Number(res.headers.get('Retry-After')) || null;
    throw error;
  }
  return res.text();
}

async function fetchKey(url, signal, direct) {
  const res = await fetch(url, { signal, credentials: direct ? 'omit' : 'same-origin' });
  if (!res.ok) throw failure('', `HTTP ${res.status}`, res.status);
  const bytes = new Uint8Array(await res.arrayBuffer());
  let binary = '';
  for (const b of bytes) binary += String.fromCharCode(b);
  return btoa(binary);
}

function absolute(url) {
  if (/^https?:\/\//i.test(url)) return url;
  const origin = typeof location !== 'undefined' ? location.origin : 'http://localhost';
  return new URL(url, origin).toString();
}

/**
 * Turns a playlist into the list of files to fetch. `kind` is 'v' (video) or 'a' (audio); item ids
 * are `${kind}:map:${i}` and `${kind}:${i}` so the index can find each byte range later.
 */
export function segmentItems(kind, track) {
  const items = [];
  track.maps.forEach((map, i) => {
    items.push({ n: `${kind}:map:${i}`, url: withDownloadFlag(map.uri), range: map.range ? `bytes=${map.range.start}-${map.range.end}` : null, duration: 0 });
  });
  track.segments.forEach((seg, i) => {
    items.push({ n: `${kind}:${i}`, url: withDownloadFlag(seg.uri), range: seg.range ? `bytes=${seg.range.start}-${seg.range.end}` : null, duration: seg.duration });
  });
  return items;
}

/** Strips what the offline copy does not need: absolute URLs and byte ranges (each part is stored whole). */
function storedTrack(track, keyData) {
  return {
    targetDuration: track.targetDuration,
    maps: track.maps.map(() => ({})),
    keys: track.keys.map((k, i) => ({ method: k.method, iv: k.iv, data: keyData[i] })),
    segments: track.segments.map((s) => ({ duration: s.duration, keyIndex: s.keyIndex, mapIndex: s.mapIndex, discontinuity: s.discontinuity })),
  };
}

/** Where to continue: items not yet in the index, and the file offset after the last stored one. */
export function resumePoint(items, entries) {
  let offset = 0;
  for (const [o, len] of Object.values(entries)) offset = Math.max(offset, o + len);
  const remaining = items.filter((it) => !entries[it.n]);
  return { offset, remaining };
}

async function loadIndex(id) {
  if (!hasIndexedDb()) return null;
  try {
    return await idbGet(HLS_INDEX_STORE, id);
  } catch {
    return null;
  }
}

async function saveIndex(index) {
  if (!hasIndexedDb()) return;
  await idbPut(HLS_INDEX_STORE, index);
}

/** Reads the playlists and decides exactly what to save. */
export async function planHlsDownload(record, { signal }) {
  const direct = Boolean(record.media?.direct);
  const masterUrl = absolute(record.media.downloadUrl);
  const text = await fetchText(masterUrl, signal, direct);
  let variant = null;
  let audio = null;
  let videoUrl = masterUrl;
  let videoText = text;

  if (isMasterPlaylist(text)) {
    const master = parseMasterPlaylist(text, masterUrl);
    const targetHeight =
      parseQualityResolution(record.source?.quality) || parseQualityResolution(settingsStore.get().preferredQuality);
    variant = pickVariant(master.variants, targetHeight);
    if (!variant) throw failure('unsupported', 'No playable variant');
    audio = pickAudioRendition(master.media, variant.audioGroup);
    videoUrl = variant.uri;
    videoText = await fetchText(videoUrl, signal, direct);
  }

  const video = parseMediaPlaylist(videoText, videoUrl);
  let audioTrack = null;
  if (audio) audioTrack = parseMediaPlaylist(await fetchText(audio.uri, signal, direct), audio.uri);

  for (const track of [video, audioTrack].filter(Boolean)) {
    if (track.encryptedWithDrm) throw failure('unsupported', 'DRM protected stream');
    if (!track.endList) throw failure('unsupported', 'Live stream');
    if (track.segments.length === 0) throw failure('unsupported', 'Empty playlist');
  }

  const keyData = async (track) => Promise.all(track.keys.map((k) => fetchKey(withDownloadFlag(k.uri), signal, direct)));
  return {
    variant,
    audioName: audio?.name || audio?.language || null,
    video,
    audio: audioTrack,
    videoKeys: await keyData(video),
    audioKeys: audioTrack ? await keyData(audioTrack) : [],
  };
}

export const hlsEngine = {
  protocol: 'hls',
  prepare(record) {
    if (record.media?.opfsName) return null;
    return { media: { opfsName: opfsNameFor(record.id, 'hls'), ext: 'hls', mime: 'application/vnd.apple.mpegurl' } };
  },
  async download(record, ctx) {
    const plan = await planHlsDownload(record, { signal: ctx.signal });
    const items = [...segmentItems('v', plan.video), ...(plan.audio ? segmentItems('a', plan.audio) : [])];
    const totalDuration = playlistDuration(plan.video.segments) + (plan.audio ? playlistDuration(plan.audio.segments) : 0);

    const previous = await loadIndex(record.id);
    // A changed playlist (other variant or length) cannot continue the old file
    const sameShape = previous && previous.itemCount === items.length;
    const index = {
      downloadId: record.id,
      itemCount: items.length,
      variant: plan.variant ? { bandwidth: plan.variant.bandwidth, peakBandwidth: plan.variant.peakBandwidth, resolution: plan.variant.resolution, codecs: plan.variant.codecs } : null,
      audioName: plan.audioName,
      video: storedTrack(plan.video, plan.videoKeys),
      audio: plan.audio ? storedTrack(plan.audio, plan.audioKeys) : null,
      durationSec: playlistDuration(plan.video.segments),
      entries: sameShape ? previous.entries || {} : {},
      complete: false,
    };
    const { offset, remaining } = resumePoint(items, index.entries);
    const durationOf = Object.fromEntries(items.map((it) => [it.n, it.duration]));
    let doneDuration = items.filter((it) => index.entries[it.n]).reduce((s, it) => s + it.duration, 0);
    let written = offset;
    let sinceSave = 0;

    await saveIndex(index);
    ctx.patch({ media: { durationSec: index.durationSec } });

    if (remaining.length > 0) {
      await ctx.runWorker(
        { mode: 'segments', opfsName: record.media.opfsName, offset, items: remaining, parallel: HLS_PARALLEL_SEGMENTS },
        (event) => {
          if (event.type === 'progress') {
            ctx.progress({ writtenBytes: written, totalBytes: 0, bytesDelta: event.bytesDelta || 0, fraction: totalDuration > 0 ? doneDuration / totalDuration : null });
          } else if (event.type === 'segment') {
            index.entries[event.n] = [event.offset, event.length];
            written = event.offset + event.length;
            doneDuration += durationOf[event.n] || 0;
            sinceSave += 1;
            if (sinceSave >= INDEX_SAVE_EVERY) {
              sinceSave = 0;
              saveIndex({ ...index, entries: { ...index.entries } }).catch(() => {});
            }
          }
        },
      );
    }

    const missing = items.filter((it) => !index.entries[it.n]);
    if (missing.length > 0) throw failure('network', `${missing.length} parts missing`);
    index.complete = true;
    await saveIndex(index);
    ctx.progress({ writtenBytes: written, totalBytes: written, bytesDelta: 0, fraction: 1 });
  },
};

export { loadIndex as loadHlsIndex };
