import { getDownloadedFile } from './opfs.js';
import { buildOfflineMasterPlaylist, buildOfflineMediaPlaylist } from './hlsPlaylist.js';

// Offline HLS plays through hls.js with a loader that answers from OPFS instead of the network.
// URLs use a reserved host (.invalid never resolves), so nothing can leak to the network.
export const OFFLINE_HLS_ORIGIN = 'https://offline.tiwi.invalid';

export function offlineHlsUrl(id, path) {
  return `${OFFLINE_HLS_ORIGIN}/${encodeURIComponent(id)}/${path}`;
}

function base64ToBytes(b64) {
  const binary = atob(b64);
  const out = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i += 1) out[i] = binary.charCodeAt(i);
  return out;
}

/** Maps every offline URL of one download to what it should return. */
export function createOfflineHlsResolver(id, index) {
  const prefix = `${OFFLINE_HLS_ORIGIN}/${encodeURIComponent(id)}/`;
  const uriFor = (kind) => (part, i) => {
    if (part === 'seg') return offlineHlsUrl(id, `${kind}/seg/${i}`);
    if (part === 'map') return offlineHlsUrl(id, `${kind}/map/${i}`);
    return offlineHlsUrl(id, `${kind}/key/${i}`);
  };
  const playlists = {
    'master.m3u8': buildOfflineMasterPlaylist({
      variant: index.variant,
      audioName: index.audioName,
      videoUri: offlineHlsUrl(id, 'v.m3u8'),
      audioUri: index.audio ? offlineHlsUrl(id, 'a.m3u8') : null,
    }),
    'v.m3u8': buildOfflineMediaPlaylist(index.video, uriFor('v')),
  };
  if (index.audio) playlists['a.m3u8'] = buildOfflineMediaPlaylist(index.audio, uriFor('a'));

  /** @returns { type: 'text', text } | { type: 'bytes', bytes } | { type: 'range', offset, length } | null */
  return function resolve(url) {
    if (!String(url).startsWith(prefix)) return null;
    const path = String(url).slice(prefix.length).split('?')[0];
    if (playlists[path]) return { type: 'text', text: playlists[path] };
    const m = /^([va])\/(seg|map|key)\/(\d+)$/.exec(path);
    if (!m) return null;
    const [, kind, part, num] = m;
    const track = kind === 'a' ? index.audio : index.video;
    if (!track) return null;
    if (part === 'key') {
      const key = track.keys[Number(num)];
      return key?.data ? { type: 'bytes', bytes: base64ToBytes(key.data) } : null;
    }
    const entry = index.entries[part === 'map' ? `${kind}:map:${num}` : `${kind}:${num}`];
    return entry ? { type: 'range', offset: entry[0], length: entry[1] } : null;
  };
}

function newStats() {
  const now = typeof performance !== 'undefined' ? performance.now() : Date.now();
  return {
    aborted: false,
    loaded: 0,
    total: 0,
    retry: 0,
    chunkCount: 0,
    bwEstimate: 0,
    loading: { start: now, first: now, end: now },
    parsing: { start: now, end: now },
    buffering: { start: now, first: now, end: now },
  };
}

/** hls.js loader class bound to one download. */
export function createOfflineLoaderClass(resolve, file) {
  return class OfflineHlsLoader {
    constructor() {
      this.context = null;
      this.stats = newStats();
      this.aborted = false;
    }

    load(context, _config, callbacks) {
      this.context = context;
      this.stats = newStats();
      const target = resolve(context.url);
      const fail = (text) => callbacks.onError({ code: 404, text }, context, null, this.stats);
      if (!target) {
        fail('Not in the offline copy');
        return;
      }
      const finish = (data) => {
        if (this.aborted) return;
        const size = typeof data === 'string' ? data.length : data.byteLength;
        const end = typeof performance !== 'undefined' ? performance.now() : Date.now();
        this.stats.loaded = size;
        this.stats.total = size;
        this.stats.loading.first = end;
        this.stats.loading.end = end;
        callbacks.onSuccess({ url: context.url, data, code: 200 }, this.stats, context, null);
      };
      const wantsText = context.responseType !== 'arraybuffer';
      if (target.type === 'text') {
        finish(wantsText ? target.text : new TextEncoder().encode(target.text).buffer);
      } else if (target.type === 'bytes') {
        finish(target.bytes.buffer.slice(target.bytes.byteOffset, target.bytes.byteOffset + target.bytes.byteLength));
      } else {
        const start = target.offset + (context.rangeStart || 0);
        const end = context.rangeEnd ? target.offset + context.rangeEnd : target.offset + target.length;
        file
          .slice(start, end)
          .arrayBuffer()
          .then(finish)
          .catch((error) => !this.aborted && fail(error?.message || 'Read failed'));
      }
    }

    abort() {
      this.aborted = true;
      this.stats.aborted = true;
    }

    destroy() {
      this.abort();
    }

    getCacheAge() {
      return null;
    }

    getResponseHeader() {
      return null;
    }
  };
}

/** Opener for OfflinePlayerScreen: attaches hls.js with the offline loader to a video element. */
export async function openOfflineHls(record, loadIndex) {
  const index = await loadIndex(record.id);
  if (!index?.complete) throw new Error('Offline copy is incomplete');
  const file = await getDownloadedFile(record.media.opfsName);
  const resolve = createOfflineHlsResolver(record.id, index);
  const Loader = createOfflineLoaderClass(resolve, file);
  return {
    kind: 'hls',
    attach(video) {
      let hls = null;
      let disposed = false;
      import('hls.js').then(({ default: Hls }) => {
        if (disposed) return;
        if (!Hls.isSupported()) {
          video.dispatchEvent(new CustomEvent('offline-unsupported'));
          return;
        }
        hls = new Hls({ loader: Loader, enableWorker: true, maxBufferLength: 60 });
        hls.loadSource(offlineHlsUrl(record.id, 'master.m3u8'));
        hls.attachMedia(video);
      });
      return () => {
        disposed = true;
        hls?.destroy();
      };
    },
  };
}
