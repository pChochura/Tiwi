// One shared download worker; each job is a promise that settles when the worker reports back.

let worker = null;
const capabilityResolvers = [];
let capabilityPromise = null;

/** Asks the worker whether it can write files (sync access handles exist only in workers). */
export function checkWorkerCanWrite(timeoutMs = 5000) {
  if (capabilityPromise) return capabilityPromise;
  capabilityPromise = new Promise((resolve) => {
    const timer = setTimeout(() => resolve(false), timeoutMs);
    capabilityResolvers.push((value) => {
      clearTimeout(timer);
      resolve(value);
    });
    try {
      ensureWorker().postMessage({ type: 'capabilities' });
    } catch {
      clearTimeout(timer);
      resolve(false);
    }
  });
  return capabilityPromise;
}
let nextJobId = 1;
const jobs = new Map(); // jobId -> { onEvent, resolve, reject }

function ensureWorker() {
  if (worker) return worker;
  worker = new Worker(new URL('./downloadWorker.js', import.meta.url), { type: 'module' });
  worker.onmessage = (event) => {
    const msg = event.data || {};
    if (msg.type === 'capabilities') {
      capabilityResolvers.splice(0).forEach((resolve) => resolve(Boolean(msg.syncAccess)));
      return;
    }
    const job = jobs.get(msg.jobId);
    if (!job) return;
    if (msg.type === 'done') {
      jobs.delete(msg.jobId);
      job.resolve(msg);
    } else if (msg.type === 'error') {
      jobs.delete(msg.jobId);
      const error = new Error(msg.failure?.message || 'Download failed');
      error.failure = msg.failure;
      job.reject(error);
    } else if (msg.type === 'aborted') {
      jobs.delete(msg.jobId);
      const error = new Error('Aborted');
      error.name = 'AbortError';
      job.reject(error);
    } else {
      job.onEvent?.(msg);
    }
  };
  worker.onerror = (event) => {
    // A crashed worker fails every running job; the manager retries them
    for (const [id, job] of jobs) {
      const error = new Error(event?.message || 'Download worker crashed');
      error.failure = { status: 0, code: 'network', message: error.message };
      job.reject(error);
      jobs.delete(id);
    }
    worker = null;
  };
  return worker;
}

/** Runs one job description in the worker. `signal` aborts it. */
export function runWorkerJob(message, { onEvent, signal } = {}) {
  const jobId = nextJobId++;
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      const error = new Error('Aborted');
      error.name = 'AbortError';
      reject(error);
      return;
    }
    jobs.set(jobId, { onEvent, resolve, reject });
    const w = ensureWorker();
    signal?.addEventListener('abort', () => w.postMessage({ type: 'abort', jobId }), { once: true });
    w.postMessage({ ...message, type: 'start', jobId });
  });
}
