import { DownloadStatus, newDownloadRecord } from './downloadModel.js';
import { createSpeedMeter, etaSeconds } from './chunkPlanner.js';
import { FailureAction, decideOnFailure } from './downloadPolicy.js';

const RUNNING_STATES = new Set([DownloadStatus.PROBING, DownloadStatus.DOWNLOADING]);
const PERSIST_EVERY_MS = 2000;

function abortError() {
  const error = new Error('Aborted');
  error.name = 'AbortError';
  return error;
}

/**
 * Download queue and state machine. Every tab may issue commands (they are record changes in the
 * shared store); only the tab holding the engine lock executes them.
 *
 * deps:
 *   store            downloadsStore
 *   engines          { [protocol]: { prepare(record) -> patch|null, download(record, ctx) } }
 *   probe            async (source, { signal }) -> probe result
 *   runWorker        (message, { onEvent, signal }) -> Promise
 *   deleteFile       async (opfsName) -> void
 *   listFiles        async () -> [{ name }]
 *   isOnline         () -> boolean
 *   getConcurrency   () -> number
 *   acquireLock      (fn) -> void  runs fn once this tab owns the engine
 */
export function createDownloadManager({
  store,
  engines,
  probe,
  runWorker,
  deleteFile = async () => {},
  listFiles = async () => [],
  isOnline = () => true,
  getConcurrency = () => 1,
  acquireLock = (fn) => fn(),
  now = () => Date.now(),
  setTimer = (fn, ms) => setTimeout(fn, ms),
  clearTimer = (id) => clearTimeout(id),
}) {
  const running = new Map(); // id -> { controller, promise }
  const extrasRunning = new Set();
  const enqueueHooks = [];
  const extraProcessors = [];
  const listeners = new Set();
  let isEngine = false;
  let wakeTimer = null;
  let reconcileQueued = false;

  const emit = (event) => listeners.forEach((l) => {
    try {
      l(event);
    } catch {
      // listeners never break the engine
    }
  });

  function scheduleReconcile() {
    if (reconcileQueued) return;
    reconcileQueued = true;
    Promise.resolve().then(() => {
      reconcileQueued = false;
      reconcile();
    });
  }

  function scheduleWake(atMs) {
    if (wakeTimer !== null) clearTimer(wakeTimer);
    wakeTimer = setTimer(() => {
      wakeTimer = null;
      reconcile();
    }, Math.max(0, atMs - now()));
  }

  function reconcile() {
    if (!isEngine) return;
    const byId = store.get().byId;

    for (const [id, job] of running) {
      const rec = byId[id];
      if (!rec || !RUNNING_STATES.has(rec.status)) job.controller.abort();
    }

    const slots = Math.max(1, getConcurrency()) - running.size;
    const t = now();
    let nextWake = Infinity;
    const queued = Object.values(byId)
      .filter((r) => r.status === DownloadStatus.QUEUED && !running.has(r.id))
      .sort((a, b) => a.createdAt - b.createdAt);
    let started = 0;
    for (const rec of queued) {
      const retryAt = rec.error?.retryAt || 0;
      if (retryAt > t) {
        nextWake = Math.min(nextWake, retryAt);
        continue;
      }
      if (!isOnline()) break;
      if (started >= slots) break;
      started += 1;
      startJob(rec.id);
    }
    if (Number.isFinite(nextWake)) scheduleWake(nextWake);
  }

  async function patch(id, changes, options) {
    return store.patch(id, changes, options);
  }

  async function handleFailure(id, error) {
    const rec = store.getRecord(id);
    if (!rec) return;
    const failure = error?.failure || { status: 0, name: error?.name, message: error?.message };

    if (failure.code === 'no_range') {
      // The server ignored Range: start over with one sequential request
      await patch(id, {
        status: DownloadStatus.QUEUED,
        media: { acceptsRanges: false, writtenBytes: 0 },
        error: null,
      });
      return;
    }

    const attempt = rec.retries || 0;
    const decision = decideOnFailure(failure, { attempt, online: isOnline() });
    const errorInfo = { code: decision.code, message: failure.message || '', at: now() };

    switch (decision.action) {
      case FailureAction.RETRY:
      case FailureAction.WAIT:
        await patch(id, {
          status: DownloadStatus.QUEUED,
          retries: decision.action === FailureAction.RETRY ? attempt + 1 : attempt,
          error: { ...errorInfo, retryAt: now() + decision.delayMs },
        });
        break;
      case FailureAction.PAUSE:
        await patch(id, { status: DownloadStatus.PAUSED, error: errorInfo });
        break;
      case FailureAction.NEEDS_SOURCE:
        await patch(id, { status: DownloadStatus.NEEDS_SOURCE, error: errorInfo });
        break;
      default:
        await patch(id, { status: DownloadStatus.FAILED, error: errorInfo });
    }
    emit({ type: 'failed', id, decision });
  }

  async function ensureProbed(id, signal) {
    const rec = store.getRecord(id);
    if (rec.media?.downloadUrl && rec.protocol) return rec;
    await patch(id, { status: DownloadStatus.PROBING });
    const result = await probe(rec.source, { signal });
    if (signal.aborted) throw abortError();
    if (!result.ok) {
      const error = new Error(result.reason || 'unsupported');
      error.failure = result.retryable
        ? { status: 429, retryAfterSec: 30, message: result.reason }
        : result.reason === 'unreachable'
          ? { status: result.status || 410, message: result.reason }
          : { code: result.reason === 'disabled' ? 'disabled' : 'unsupported', message: result.reason };
      throw error;
    }
    const prev = rec.media || {};
    if (prev.totalBytes > 0 && result.totalBytes > 0 && prev.totalBytes !== result.totalBytes) {
      const error = new Error('size_changed');
      error.failure = { code: 'size_changed', message: 'File changed on the server' };
      throw error;
    }
    return patch(id, {
      protocol: result.protocol,
      media: {
        downloadUrl: result.downloadUrl,
        direct: Boolean(result.direct),
        totalBytes: result.totalBytes || prev.totalBytes || 0,
        acceptsRanges: Boolean(result.acceptsRanges),
        mime: result.mime || prev.mime || '',
        etag: result.etag || '',
      },
    });
  }

  function startJob(id) {
    const controller = new AbortController();
    const jobState = { controller, promise: null, opfsName: store.getRecord(id)?.media?.opfsName || null };
    running.set(id, jobState);
    const speed = createSpeedMeter({ now });
    let lastPersist = 0;

    const promise = (async () => {
      try {
        let rec = await ensureProbed(id, controller.signal);
        const engine = engines[rec.protocol];
        if (!engine) {
          const error = new Error('unsupported');
          error.failure = { code: 'unsupported', message: `No engine for ${rec.protocol}` };
          throw error;
        }
        const prepared = engine.prepare?.(rec);
        if (prepared) rec = await patch(id, prepared);
        jobState.opfsName = rec.media?.opfsName || null;
        rec = await patch(id, { status: DownloadStatus.DOWNLOADING, error: null });
        emit({ type: 'started', id });

        const ctx = {
          signal: controller.signal,
          runWorker: (message, onEvent) => runWorker(message, { onEvent, signal: controller.signal }),
          /** Progress of the video bytes; persisted at most every couple of seconds. */
          progress: ({ writtenBytes, totalBytes, bytesDelta = 0, fraction = null }) => {
            if (bytesDelta > 0) speed.add(bytesDelta);
            const current = store.getRecord(id);
            if (!current) return;
            const total = totalBytes || current.media.totalBytes || 0;
            const bps = speed.bytesPerSecond();
            const t = now();
            const persist = t - lastPersist >= PERSIST_EVERY_MS;
            if (persist) lastPersist = t;
            const video = fraction ?? (total > 0 ? Math.min(1, writtenBytes / total) : current.progress.video);
            // HLS has no size up front: extrapolate it from the share of segments done
            const estimated = total > 0 ? total : fraction > 0 ? Math.round(writtenBytes / fraction) : 0;
            const remaining = Math.max(0, estimated - writtenBytes);
            store.patch(
              id,
              {
                media: { writtenBytes, totalBytes: total, estimatedBytes: estimated },
                progress: { video, speedBps: bps, etaSec: etaSeconds(remaining, bps) },
              },
              { persist },
            );
            emit({ type: 'progress', id });
          },
          patch: (changes, options) => patch(id, changes, options),
          getRecord: () => store.getRecord(id),
        };

        await engine.download(rec, ctx);
        if (controller.signal.aborted) throw abortError();

        const done = store.getRecord(id);
        await patch(id, {
          status: DownloadStatus.COMPLETED,
          completedAt: now(),
          retries: 0,
          error: null,
          progress: { video: 1, speedBps: 0, etaSec: null },
          media: { writtenBytes: done.media.totalBytes || done.media.writtenBytes, totalBytes: done.media.totalBytes || done.media.writtenBytes },
        });
        emit({ type: 'completed', id });
      } catch (error) {
        if (error?.name === 'AbortError' || controller.signal.aborted) {
          const rec = store.getRecord(id);
          // Removed (maybe from another tab) while running: the file goes with it
          if (!rec) await deleteFile(jobState.opfsName);
          else if (RUNNING_STATES.has(rec.status)) await patch(id, { status: DownloadStatus.QUEUED });
        } else {
          await handleFailure(id, error);
        }
      } finally {
        running.delete(id);
        scheduleReconcile();
      }
      const finished = store.getRecord(id);
      if (finished?.status === DownloadStatus.COMPLETED) runExtras(id);
    })();

    jobState.promise = promise;
    return promise;
  }

  /** Subtitles, voice-over and other files that follow the video. Never fail the download. */
  async function runExtras(id) {
    if (!isEngine || extrasRunning.has(id) || extraProcessors.length === 0) return;
    extrasRunning.add(id);
    try {
      for (const processor of extraProcessors) {
        const rec = store.getRecord(id);
        if (!rec || rec.status !== DownloadStatus.COMPLETED) break;
        try {
          await processor(rec, { patch: (changes, options) => patch(id, changes, options), getRecord: () => store.getRecord(id) });
        } catch {
          // each processor records its own state on the record
        }
      }
    } finally {
      extrasRunning.delete(id);
      emit({ type: 'extras', id });
    }
  }

  async function resetStale() {
    for (const rec of Object.values(store.get().byId)) {
      if (RUNNING_STATES.has(rec.status)) await patch(rec.id, { status: DownloadStatus.QUEUED });
    }
  }

  async function collectGarbage() {
    const known = new Set(Object.values(store.get().byId).map((r) => r.media?.opfsName).filter(Boolean));
    for (const file of await listFiles()) {
      if (!known.has(file.name)) await deleteFile(file.name);
    }
  }

  return {
    /** Starts listening; the engine part runs once this tab holds the lock. */
    async start() {
      store.subscribe(scheduleReconcile);
      await store.hydrate?.();
      acquireLock(async () => {
        isEngine = true;
        await resetStale();
        try {
          await collectGarbage();
        } catch {
          // best effort
        }
        reconcile();
        for (const rec of Object.values(store.get().byId)) {
          if (rec.status === DownloadStatus.COMPLETED) runExtras(rec.id);
        }
        // Keep the lock for the lifetime of the tab
        return new Promise(() => {});
      });
    },
    isEngine: () => isEngine,
    subscribe(listener) {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    /** Called with every new record (metadata snapshot and the like). */
    onEnqueue(hook) {
      enqueueHooks.push(hook);
    },
    /** Runs after the video finished, in registration order. */
    addExtraProcessor(processor) {
      extraProcessors.push(processor);
    },
    async enqueue({ url, isTvShow = null, title = '', posterUrl = '', source, options = {}, showTitle = null, episodeTitle = null, rating = null, context = {} }) {
      const existing = store.getRecord(url);
      if (existing && existing.status !== DownloadStatus.FAILED && existing.status !== DownloadStatus.NEEDS_SOURCE) {
        return existing;
      }
      const record = newDownloadRecord({ url, isTvShow, title, posterUrl, source, options, showTitle, episodeTitle, rating, now: now() });
      if (existing) {
        // Choosing a new source for a failed title starts from scratch
        await deleteFile(existing.media?.opfsName);
      }
      await store.upsert(record);
      for (const hook of enqueueHooks) {
        Promise.resolve()
          .then(() => hook(record, context))
          .catch(() => {});
      }
      emit({ type: 'queued', id: record.id });
      return record;
    },
    pause: (id) => patch(id, { status: DownloadStatus.PAUSED, error: null }),
    resume: (id) => patch(id, { status: DownloadStatus.QUEUED, error: null }),
    retry: (id) => patch(id, { status: DownloadStatus.QUEUED, error: null, retries: 0 }),
    /** Re-runs the subtitle/voice-over steps of a finished download. */
    retryExtras: (id) => runExtras(id),
    async remove(id) {
      const rec = store.getRecord(id);
      if (!rec) return;
      const job = running.get(id);
      await store.remove(id);
      if (job) {
        job.controller.abort();
        await job.promise?.catch(() => {});
      }
      await deleteFile(rec.media?.opfsName);
      emit({ type: 'removed', id, record: rec });
    },
    /** Network back: pick up downloads paused because the connection dropped. */
    async onReconnect() {
      for (const rec of Object.values(store.get().byId)) {
        if (rec.status === DownloadStatus.PAUSED && rec.error?.code === 'offline') {
          await patch(rec.id, { status: DownloadStatus.QUEUED, error: null });
        }
      }
      scheduleReconcile();
    },
    /** For tests. */
    _reconcile: reconcile,
    _runningCount: () => running.size,
  };
}
