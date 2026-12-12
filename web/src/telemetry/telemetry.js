// Diagnostics for GlitchTip (Sentry-compatible ingestion). Mirrors the Android `Telemetry` facade:
// breadcrumb / event / error / setContext. GlitchTip handles errors, messages, breadcrumbs, tags and
// extras and (6.1+) structured logs; every breadcrumb, event and error is also written as a log line for the
// Logs tab. Tracing is not used. A small hand-written client
// keeps the entry bundle small (the Sentry browser SDK is ~25 kB gzip).

const URL_REGEX = /https?:\/\/[^\s"'<>)\]]+/gi;
const EXTENSION_REGEX = /^[A-Za-z0-9]{1,5}$/;

/** Removes query strings and fragments from every URL found in `text`. */
export function scrubUrls(text) {
  if (typeof text !== 'string') return text;
  return text.replace(URL_REGEX, (m) => m.split('?')[0].split('#')[0]);
}

/** Reduces a URL to `scheme://host/….ext`. Path, query and credentials are dropped. */
export function redactUrl(url) {
  if (typeof url !== 'string' || !url.trim()) return null;
  const schemeEnd = url.indexOf('://');
  if (schemeEnd <= 0) return 'invalid-url';
  const scheme = url.slice(0, schemeEnd);
  const rest = url.slice(schemeEnd + 3);
  const authorityEnd = rest.search(/[/?#]/);
  const authorityRaw = authorityEnd === -1 ? rest : rest.slice(0, authorityEnd);
  const host = authorityRaw.split('@').pop().split(':')[0];
  if (!host) return 'invalid-url';
  const path = rest.split('?')[0].split('#')[0];
  const lastSegment = path.includes('/') ? path.slice(path.indexOf('/') + 1).split('/').pop() : '';
  const dot = lastSegment.lastIndexOf('.');
  const ext = dot >= 0 ? lastSegment.slice(dot + 1) : '';
  let out = `${scheme}://${host}`;
  if (path.includes('/')) out += '/…';
  if (EXTENSION_REGEX.test(ext)) out += `.${ext.toLowerCase()}`;
  return out;
}

/** Describes how the route stack changed, or null when it did not. */
export function describeNavigation(previous, current) {
  if (previous.length === current.length && previous.every((v, i) => v === current[i])) return null;
  if (current.length > previous.length) return `push ${current[current.length - 1]}`;
  if (current.length < previous.length) return `pop to ${current[current.length - 1] ?? 'empty'}`;
  return `replace ${previous[previous.length - 1]} with ${current[current.length - 1]}`;
}

/** At most `max` events per key within `windowMs`. */
export function createThrottle({ max = 5, windowMs = 60_000, now = () => Date.now() } = {}) {
  const hits = new Map();
  return {
    allow(key) {
      const t = now();
      const queue = (hits.get(key) || []).filter((ts) => t - ts < windowMs);
      if (queue.length >= max) {
        hits.set(key, queue);
        return false;
      }
      queue.push(t);
      hits.set(key, queue);
      return true;
    },
  };
}

export function parseDsn(dsn) {
  const m = /^(https?):\/\/([^@]+)@([^/]+)\/(\d+)$/.exec(dsn || '');
  if (!m) return null;
  return { protocol: m[1], key: m[2], host: m[3], projectId: m[4] };
}

export function envelopeUrl(dsn) {
  const p = parseDsn(dsn);
  if (!p) return null;
  return `${p.protocol}://${p.host}/api/${p.projectId}/envelope/?sentry_key=${p.key}&sentry_version=7`;
}

export function buildEnvelope(event, dsn, sentAt = new Date().toISOString()) {
  return [
    JSON.stringify({ event_id: event.event_id, sent_at: sentAt, dsn }),
    JSON.stringify({ type: 'event' }),
    JSON.stringify(event),
  ].join('\n');
}

/** Envelope carrying a batch of structured log items (shown in GlitchTip's Logs tab). */
export function buildLogEnvelope(items, dsn, sentAt = new Date().toISOString()) {
  return [
    JSON.stringify({ sent_at: sentAt, dsn }),
    JSON.stringify({ type: 'log', item_count: items.length, content_type: 'application/vnd.sentry.items.log+json' }),
    JSON.stringify({ items }),
  ].join('\n');
}

function logAttributes(map) {
  const out = {};
  for (const [k, v] of Object.entries(map || {})) {
    if (v === null || v === undefined) continue;
    if (typeof v === 'number') out[k] = { value: v, type: Number.isInteger(v) ? 'integer' : 'double' };
    else out[k] = { value: scrubUrls(String(v)), type: 'string' };
  }
  return out;
}

function randomId() {
  const bytes = new Uint8Array(16);
  (globalThis.crypto || { getRandomValues: (a) => a.map(() => Math.floor(Math.random() * 256)) }).getRandomValues(bytes);
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
}

function scrubMap(map) {
  const out = {};
  for (const [k, v] of Object.entries(map || {})) {
    if (v === null || v === undefined) continue;
    out[k] = scrubUrls(String(v));
  }
  return out;
}

const LEVELS = new Set(['info', 'warning', 'error']);

/**
 * `send(event)` delivers a finished event. Nothing is recorded or sent while `isEnabled()` is false.
 */
export function createTelemetry({
  send,
  isEnabled = () => true,
  now = () => Date.now(),
  maxBreadcrumbs = 100,
  throttle = createThrottle({ now }),
  baseTags = {},
  release,
  environment,
  userId,
  sendLogs = () => {},
  maxLogBatch = 20,
} = {}) {
  const breadcrumbs = [];
  let logBuffer = [];
  const traceId = randomId();

  function log(level, body, data) {
    logBuffer.push({
      timestamp: now() / 1000,
      trace_id: traceId,
      level,
      body: scrubUrls(String(body)).slice(0, 1000),
      attributes: {
        ...logAttributes({ ...baseTags, ...context, ...data }),
        'sentry.release': { value: release || '', type: 'string' },
        'sentry.environment': { value: environment || '', type: 'string' },
      },
    });
    if (logBuffer.length >= maxLogBatch) flush();
  }

  function flush() {
    if (!logBuffer.length) return;
    const items = logBuffer;
    logBuffer = [];
    if (isEnabled()) sendLogs(items);
  }
  const context = {};

  function snapshotBreadcrumbs() {
    return breadcrumbs.map((b) => ({ ...b }));
  }

  function build(level, extra) {
    return {
      event_id: randomId(),
      timestamp: now() / 1000,
      platform: 'javascript',
      level: LEVELS.has(level) ? level : 'error',
      release,
      environment,
      user: userId ? { id: userId } : undefined,
      tags: { ...baseTags, ...context },
      breadcrumbs: { values: snapshotBreadcrumbs() },
      sdk: { name: 'tiwi.web', version: '1' },
      ...extra,
    };
  }

  return {
    breadcrumb(category, message, data = {}) {
      if (!isEnabled()) return;
      breadcrumbs.push({
        timestamp: now() / 1000,
        category,
        message: scrubUrls(String(message)),
        level: 'info',
        data: scrubMap(data),
      });
      if (breadcrumbs.length > maxBreadcrumbs) breadcrumbs.shift();
      log('info', `${category}: ${message}`, { ...data, category });
    },

    event(name, level = 'info', tags = {}, extras = {}) {
      if (!isEnabled()) return;
      log(level === 'warning' ? 'warn' : level, name, { ...tags, ...extras, event_name: name });
      if (!throttle.allow(`event:${name}`)) return;
      send(
        build(level, {
          message: { formatted: scrubUrls(name) },
          tags: { ...baseTags, ...context, event_name: name, ...scrubMap(tags) },
          extra: scrubMap(extras),
        }),
      );
    },

    error(err, tags = {}, extras = {}) {
      if (!isEnabled()) return;
      const error = err instanceof Error ? err : new Error(String(err));
      log('error', `${error.name}: ${String(error.message).slice(0, 200)}`, { ...tags, ...extras });
      const key = `error:${error.name}:${String(error.message).slice(0, 80)}`;
      if (!throttle.allow(key)) return;
      send(
        build('error', {
          exception: { values: [{ type: error.name, value: scrubUrls(String(error.message)) }] },
          tags: { ...baseTags, ...context, ...scrubMap(tags) },
          extra: { ...scrubMap(extras), stack: scrubUrls(String(error.stack || '')).slice(0, 4000) },
        }),
      );
    },

    setContext(key, value) {
      if (value === null || value === undefined) delete context[key];
      else context[key] = String(value);
    },

    flush,
    getBreadcrumbs: snapshotBreadcrumbs,
  };
}

/**
 * Wraps `fetch` to report failures. Successful requests are not logged. Only host, method, status and
 * duration are recorded. Failures on `monitoredHosts` (our own API) also become events.
 */
export function wrapFetch(fetchImpl, { telemetry, monitoredHosts = [], slowMs = 5000, now = () => Date.now() }) {
  const monitored = new Set(monitoredHosts);
  return async function wrapped(input, init) {
    let host = '';
    let method = (init && init.method) || 'GET';
    try {
      const raw = typeof input === 'string' ? input : input?.url || String(input);
      host = new URL(raw, globalThis.location?.href || 'http://localhost').host;
      if (typeof input !== 'string' && input?.method) method = input.method;
    } catch {
      // keep empty host
    }
    const start = now();
    try {
      const response = await fetchImpl(input, init);
      const ms = now() - start;
      const data = { host, method, status: response.status, ms };
      if (response.status >= 500) {
        telemetry.breadcrumb('network', 'http_5xx', data);
        if (monitored.has(host)) {
          telemetry.event('http_server_error', 'warning', { host, method, status: response.status }, { ms });
        }
      } else if (monitored.has(host) && response.status >= 400) {
        telemetry.breadcrumb('network', 'http_4xx', data);
      } else if (ms >= slowMs) {
        telemetry.breadcrumb('network', 'slow_request', data);
      }
      return response;
    } catch (e) {
      if (e?.name === 'AbortError') throw e;
      const data = { host, method, type: e?.name || 'Error', ms: now() - start };
      telemetry.breadcrumb('network', 'io_failure', data);
      if (monitored.has(host)) {
        telemetry.event('network_failure', 'warning', { host, method, type: data.type }, { ms: data.ms });
      }
      throw e;
    }
  };
}

// ---- singleton wiring -------------------------------------------------------------------------

const NOOP = {
  breadcrumb() {},
  event() {},
  error() {},
  setContext() {},
  flush() {},
  getBreadcrumbs: () => [],
};

let current = NOOP;

/** Stable handle: safe to import anywhere, delegates to the instance created by `initTelemetry`. */
export const telemetry = {
  breadcrumb: (...a) => current.breadcrumb(...a),
  event: (...a) => current.event(...a),
  error: (...a) => current.error(...a),
  setContext: (...a) => current.setContext(...a),
  flush: () => current.flush(),
  getBreadcrumbs: () => current.getBreadcrumbs(),
};

export function setTelemetryInstance(instance) {
  current = instance || NOOP;
}

function splitArgs(args) {
  const err = args.find((a) => a instanceof Error);
  const message = args
    .filter((a) => typeof a === 'string')
    .join(' ')
    .slice(0, 300);
  return { err, message };
}

const isNetworkNoise = (err) => err && (err.name === 'AbortError' || /failed to fetch|networkerror|load failed/i.test(String(err.message)));

/**
 * Drop-in for console.error / console.warn that also feeds telemetry (mirrors Android's `Diag`).
 * `e` with an Error becomes an error event (offline-type failures only a breadcrumb); `e` without one
 * becomes a `log_error` event. `w` is always just a breadcrumb.
 */
export const diag = {
  e(...args) {
    console.error(...args);
    const { err, message } = splitArgs(args);
    if (err && isNetworkNoise(err)) current.breadcrumb('error', message, { type: err.name });
    else if (err) current.error(err, { source: 'diag' }, { log_message: message });
    else current.event('log_error', 'error', {}, { log_message: message });
  },
  w(...args) {
    console.warn(...args);
    const { err, message } = splitArgs(args);
    current.breadcrumb('warning', message, err ? { type: err.name } : {});
  },
};
