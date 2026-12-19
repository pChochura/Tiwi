/* eslint-env worker */
// Dedicated worker that moves bytes from the network into OPFS. The page owns all state; this only
// executes one job description at a time per job id and reports back.
import { contiguousEnd, parseContentRange, planChunks } from './chunkPlanner.js';
import { DOWNLOADS_DIR } from './opfs.js';

const jobs = new Map(); // jobId -> { controller, handle }

async function openHandle(name) {
  const root = await navigator.storage.getDirectory();
  const dir = await root.getDirectoryHandle(DOWNLOADS_DIR, { create: true });
  const file = await dir.getFileHandle(name, { create: true });
  return file.createSyncAccessHandle();
}

function post(msg) {
  self.postMessage(msg);
}

function failureFrom(error, response) {
  if (response) {
    return {
      status: response.status,
      code: response.headers.get('X-Download-Error') || '',
      retryAfterSec: Number(response.headers.get('Retry-After')) || null,
      message: `HTTP ${response.status}`,
    };
  }
  return {
    status: 0,
    name: error?.name || '',
    code: error?.code || '',
    message: error?.message || 'Network error',
  };
}

class JobError extends Error {
  constructor(failure) {
    super(failure.message || 'Download failed');
    this.failure = failure;
  }
}

async function fetchChecked(url, init) {
  let res;
  try {
    res = await fetch(url, { credentials: 'same-origin', ...init });
  } catch (error) {
    if (error?.name === 'AbortError') throw error;
    throw new JobError(failureFrom(error));
  }
  if (!res.ok) throw new JobError(failureFrom(null, res));
  return res;
}

/** Downloads the rest of a file with parallel Range requests. */
async function runRanged(job, msg) {
  const { url, total, from = 0, chunkBytes, parallel = 2 } = msg;
  const pending = planChunks(total, from, chunkBytes);
  const completed = [];
  let reported = from;

  const worker = async () => {
    while (pending.length > 0) {
      const [start, end] = pending.shift();
      const res = await fetchChecked(url, {
        headers: { Range: `bytes=${start}-${end}` },
        signal: job.controller.signal,
      });
      if (res.status !== 206) {
        throw new JobError({ status: res.status, code: start === 0 ? 'no_range' : 'no_range', message: 'Range ignored' });
      }
      const range = parseContentRange(res.headers.get('Content-Range'));
      if (!range || range.start !== start || (range.total !== null && range.total !== total)) {
        throw new JobError({ status: 0, code: 'size_changed', message: 'File changed on the server' });
      }
      const buffer = new Uint8Array(await res.arrayBuffer());
      if (buffer.byteLength !== end - start + 1) {
        throw new JobError({ status: 0, code: 'network', message: 'Short read' });
      }
      job.handle.write(buffer, { at: start });
      completed.push([start, end]);
      const contiguous = contiguousEnd(from, completed);
      if (contiguous > reported) {
        // Flush before reporting so the stored resume point is always on disk
        job.handle.flush();
      }
      post({ type: 'progress', jobId: msg.jobId, bytesDelta: buffer.byteLength, contiguous, total });
      reported = Math.max(reported, contiguous);
    }
  };

  await Promise.all(Array.from({ length: Math.max(1, parallel) }, worker));
  job.handle.flush();
  post({ type: 'done', jobId: msg.jobId, total });
}

/** Single sequential GET when the server cannot do ranges or the size is unknown. Not resumable. */
async function runStream(job, msg) {
  const res = await fetchChecked(msg.url, { signal: job.controller.signal });
  job.handle.truncate(0);
  const reader = res.body.getReader();
  let offset = 0;
  let sinceFlush = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    job.handle.write(value, { at: offset });
    offset += value.byteLength;
    sinceFlush += value.byteLength;
    if (sinceFlush >= 8 * 1024 * 1024) {
      job.handle.flush();
      sinceFlush = 0;
      post({ type: 'progress', jobId: msg.jobId, bytesDelta: 0, contiguous: offset, total: msg.total || 0, streaming: true });
    }
  }
  job.handle.flush();
  post({ type: 'progress', jobId: msg.jobId, bytesDelta: 0, contiguous: offset, total: offset, streaming: true });
  post({ type: 'done', jobId: msg.jobId, total: offset });
}

/**
 * HLS: fetches segments in parallel but appends them in playlist order, reporting each segment's
 * place in the file so the playlist can be rebuilt offline.
 */
async function runSegments(job, msg) {
  const { items, parallel = 4 } = msg;
  let offset = msg.offset || 0;
  job.handle.truncate(offset);
  const results = new Map();
  let nextToWrite = 0;
  let nextToFetch = 0;

  const flushReady = () => {
    while (results.has(nextToWrite)) {
      const buffer = results.get(nextToWrite);
      results.delete(nextToWrite);
      job.handle.write(buffer, { at: offset });
      const item = items[nextToWrite];
      post({ type: 'segment', jobId: msg.jobId, n: item.n, offset, length: buffer.byteLength });
      offset += buffer.byteLength;
      nextToWrite += 1;
      if (nextToWrite % 10 === 0) job.handle.flush();
    }
  };

  const worker = async () => {
    while (nextToFetch < items.length) {
      const index = nextToFetch;
      nextToFetch += 1;
      const item = items[index];
      const res = await fetchChecked(item.url, {
        headers: item.range ? { Range: item.range } : undefined,
        signal: job.controller.signal,
      });
      results.set(index, new Uint8Array(await res.arrayBuffer()));
      post({ type: 'progress', jobId: msg.jobId, bytesDelta: results.get(index).byteLength });
      flushReady();
      // Keep memory bounded when one segment is slow: wait for the writer to catch up
      while (nextToFetch - nextToWrite > parallel * 4 && !job.controller.signal.aborted) {
        await new Promise((r) => setTimeout(r, 50));
      }
    }
  };

  await Promise.all(Array.from({ length: Math.max(1, parallel) }, worker));
  flushReady();
  job.handle.flush();
  post({ type: 'done', jobId: msg.jobId, total: offset });
}

async function startJob(msg) {
  const controller = new AbortController();
  const job = { controller, handle: null };
  jobs.set(msg.jobId, job);
  try {
    job.handle = await openHandle(msg.opfsName);
    if (msg.mode === 'segments') await runSegments(job, msg);
    else if (msg.mode === 'stream') await runStream(job, msg);
    else await runRanged(job, msg);
  } catch (error) {
    if (error?.name === 'AbortError' || controller.signal.aborted) {
      post({ type: 'aborted', jobId: msg.jobId });
    } else {
      const failure = error instanceof JobError ? error.failure : failureFrom(error);
      post({ type: 'error', jobId: msg.jobId, failure });
    }
  } finally {
    try {
      job.handle?.flush();
      job.handle?.close();
    } catch {
      // already closed
    }
    jobs.delete(msg.jobId);
  }
}

self.onmessage = (event) => {
  const msg = event.data || {};
  if (msg.type === 'capabilities') {
    const syncAccess = typeof FileSystemFileHandle !== 'undefined' && 'createSyncAccessHandle' in FileSystemFileHandle.prototype;
    self.postMessage({ type: 'capabilities', syncAccess });
    return;
  }
  if (msg.type === 'start') startJob(msg);
  else if (msg.type === 'abort') jobs.get(msg.jobId)?.controller.abort();
};
