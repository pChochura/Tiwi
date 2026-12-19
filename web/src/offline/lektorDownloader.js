import { hasIndexedDb, idbGet, idbGetByFirstKey, idbPut } from './db.js';
import { DownloadStatus } from './downloadModel.js';
import { loadSubtitles } from './subtitleDownloader.js';
import {
  LEKTOR_CACHE_NAME,
  clipUrl,
  packFingerprint,
  packPrefix,
  planLektorClips,
} from './lektorPlan.js';

export const LEKTOR_PACKS_STORE = 'lektorPacks';
export const LEKTOR_CONCURRENCY = 3;
export const CLIP_MAX_ATTEMPTS = 3;
const SAVE_EVERY_CLIPS = 25;

export const PackState = {
  RUNNING: 'running',
  COMPLETE: 'complete',
  PARTIAL: 'partial',
  NO_SUBTITLES: 'no_subtitles',
};

function sleep(ms, signal) {
  return new Promise((resolve) => {
    const id = setTimeout(resolve, ms);
    signal?.addEventListener?.('abort', () => {
      clearTimeout(id);
      resolve();
    });
  });
}

export async function loadLektorPack(downloadId, voiceName) {
  if (!hasIndexedDb()) return null;
  try {
    return await idbGet(LEKTOR_PACKS_STORE, [downloadId, voiceName]);
  } catch {
    return null;
  }
}

export async function loadLektorPacks(downloadId) {
  if (!hasIndexedDb()) return [];
  try {
    return await idbGetByFirstKey(LEKTOR_PACKS_STORE, downloadId);
  } catch {
    return [];
  }
}

/** Response stored for one clip; the speech-bound headers are what the player trims with. */
export function clipResponse(result) {
  const headers = { 'Content-Type': result.mimeType || 'audio/mpeg' };
  if (Number.isFinite(result.speechStartMs)) headers['X-Speech-Start-Ms'] = String(result.speechStartMs);
  if (Number.isFinite(result.speechEndMs)) headers['X-Speech-End-Ms'] = String(result.speechEndMs);
  return new Response(result.audioBytes, { status: 200, headers });
}

/**
 * Extra processor that renders the voice-over of a finished download into Cache Storage.
 * deps: { synthesize(params) -> { audioBytes, mimeType, speechStartMs, speechEndMs },
 *         openCache() -> Cache, isOnline() -> boolean }
 */
export function createLektorProcessor(deps) {
  return async function lektorProcessor(record, { patch }) {
    const lektor = record.options?.lektor;
    if (!lektor?.voiceName || record.status !== DownloadStatus.COMPLETED) return;

    const subtitles = await loadSubtitles(record.id);
    const polish = subtitles.find((s) => s.lang === 'pl');
    const packKey = [record.id, lektor.voiceName];
    if (!polish) {
      await idbPut(LEKTOR_PACKS_STORE, { downloadId: record.id, voiceName: lektor.voiceName, state: PackState.NO_SUBTITLES, total: 0, done: 0, failed: 0, bytes: 0 });
      await patch({ progress: { voiceover: 0 }, voiceover: { state: PackState.NO_SUBTITLES } });
      return;
    }

    const fingerprint = packFingerprint(polish.text, lektor);
    const existing = await idbGet(LEKTOR_PACKS_STORE, packKey).catch(() => null);
    if (existing?.state === PackState.COMPLETE && existing.fingerprint === fingerprint) return;

    const clips = planLektorClips(polish.text, lektor);
    const cache = await deps.openCache();
    const pack = {
      downloadId: record.id,
      voiceName: lektor.voiceName,
      voiceId: lektor.voiceId,
      fingerprint,
      options: lektor,
      total: clips.length,
      done: 0,
      failed: 0,
      bytes: 0,
      state: PackState.RUNNING,
      updatedAt: Date.now(),
    };

    // Already rendered clips (an interrupted run) are not synthesized again
    const todo = [];
    for (const clip of clips) {
      const hit = await cache.match(clipUrl(record.id, lektor.voiceName, clip.key));
      if (hit) pack.done += 1;
      else todo.push(clip);
    }

    const report = async (persist) => {
      pack.updatedAt = Date.now();
      if (persist) await idbPut(LEKTOR_PACKS_STORE, { ...pack });
      await patch(
        { progress: { voiceover: pack.total ? pack.done / pack.total : 1 }, voiceover: { state: pack.state, done: pack.done, total: pack.total, failed: pack.failed } },
        { persist },
      );
    };
    await report(true);

    let cursor = 0;
    let sinceSave = 0;
    let stopped = false;
    const worker = async () => {
      while (cursor < todo.length && !stopped) {
        const clip = todo[cursor];
        cursor += 1;
        let ok = false;
        for (let attempt = 0; attempt < CLIP_MAX_ATTEMPTS && !ok; attempt += 1) {
          if (!deps.isOnline()) {
            stopped = true;
            return;
          }
          try {
            const result = await deps.synthesize({
              text: clip.text,
              voiceName: lektor.voiceName,
              provider: 'edge',
              rate: clip.rate,
              pitch: lektor.pitch,
              volume: lektor.volume,
            });
            if (!result?.audioBytes?.byteLength) throw new Error('Empty audio');
            await cache.put(clipUrl(record.id, lektor.voiceName, clip.key), clipResponse(result));
            pack.bytes += result.audioBytes.byteLength;
            ok = true;
          } catch (error) {
            if (error?.name === 'QuotaExceededError') {
              stopped = true;
              return;
            }
            await sleep(1000 * 2 ** attempt);
          }
        }
        if (ok) pack.done += 1;
        else pack.failed += 1;
        sinceSave += 1;
        await report(sinceSave >= SAVE_EVERY_CLIPS);
        if (sinceSave >= SAVE_EVERY_CLIPS) sinceSave = 0;
      }
    };
    await Promise.all(Array.from({ length: LEKTOR_CONCURRENCY }, worker));

    pack.state = pack.done === pack.total ? PackState.COMPLETE : PackState.PARTIAL;
    await report(true);
  };
}

/** Removal hook: every clip of a download, all voices. */
export async function deleteLektorClips(record) {
  if (typeof caches === 'undefined') return;
  const cache = await caches.open(LEKTOR_CACHE_NAME);
  const prefix = packPrefix(record.id);
  for (const request of await cache.keys()) {
    if (new URL(request.url).pathname.startsWith(prefix)) await cache.delete(request);
  }
}
